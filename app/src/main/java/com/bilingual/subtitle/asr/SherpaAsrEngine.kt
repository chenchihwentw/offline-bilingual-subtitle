package com.bilingual.subtitle.asr

import android.os.SystemClock
import android.util.Log
import com.bilingual.subtitle.audio.AudioCaptureManager
import com.bilingual.subtitle.model.AsrBackend
import com.bilingual.subtitle.model.MicSensitivity
import com.bilingual.subtitle.model.ResolvedAsrConfig
import com.bilingual.subtitle.model.SpokenLanguage
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 第一階段 ASR 單句定稿結果（含自動偵測或鎖定的語種：中／英／日／韓／粵）
 */
data class AsrFinalResult(
    val text: String,
    val spokenLanguage: SpokenLanguage
)

/**
 * 第一階段 ASR 引擎：Sherpa-ONNX（Silero VAD + 雙模型切換：Moonshine-Medium-EN / SenseVoice-Small）
 *
 * 行為規格：
 * - CPU 4 執行緒 INT8 模式，同一時間僅常駐當前所選 ASR 模型以節省記憶體
 * - 每 0.2 秒刷新一次上排即時原文草稿（淺灰斜體）
 * - Silero VAD 偵測約 0.55 秒無聲停頓後輸出定稿（白色正體），並判定本句翻譯方向
 */
class SherpaAsrEngine : Closeable {

    companion object {
        private const val TAG = "SherpaAsrEngine"
        private const val SAMPLE_RATE = AudioCaptureManager.SAMPLE_RATE // 16000 Hz

        private const val DRAFT_INTERVAL_MOONSHINE_MS = 380L
        private const val DRAFT_INTERVAL_MOONSHINE_LONG_MS = 650L
        private const val DRAFT_INTERVAL_SENSEVOICE_MS = 280L
        private const val DRAFT_INTERVAL_SENSEVOICE_LONG_MS = 480L
        private const val LONG_SPEECH_SAMPLES = SAMPLE_RATE * 5
        private const val ASR_CPU_THREADS = 2
        private const val MIN_DRAFT_SAMPLES = (SAMPLE_RATE * 0.25f).toInt()
        private const val MIN_DECODE_SAMPLES = (SAMPLE_RATE * 0.15f).toInt()
        /**
         * 草稿用前導緩衝 0.35 秒（每塊音訊都寫入，永遠是「觸發前最近 0.35 秒」，不會過期）。
         * 註：定稿不再補前導 —— Silero VAD 段落本身已往前包含約 min_speech + 2 個 window 的句首音訊，
         * 再補前導會造成句首重複（如 "The the…"）。
         */
        private const val PRE_ROLL_SAMPLES = (SAMPLE_RATE * 0.35f).toInt()
        /** 辨識前補 0.12 秒前後靜音，提升 Moonshine / SenseVoice 句首與句尾完整度 */
        private const val PAD_SILENCE_SAMPLES = (SAMPLE_RATE * 0.12f).toInt()
        /**
         * 單段連續語音強制切分上限（10 秒）：
         * 防止背景底噪或連續演講導致 Silero VAD 遲遲不切段，造成畫面無定稿直到按 Stop 才一次蹦出。
         */
        private const val MAX_DRAFT_SAMPLES = SAMPLE_RATE * 10

        /**
         * 若 VAD 進入說話狀態後轉回靜音超過 0.95 秒（明顯大於 minSilenceDuration=0.55s）
         * 卻仍未吐出 segment，代表 Silero VAD 內部捨棄了輕聲片段；主動補定稿避免草稿蒸發。
         */
        private const val STALE_SPEECH_FINALIZE_SAMPLES = (SAMPLE_RATE * 0.95f).toInt()

        /**
         * 除錯開關（預設關閉）：設為 true 後，每個定稿片段（含 pad）會存成 WAV 至 filesDir/asr_debug/，
         * 可用 `adb pull` 取出檢查是否掐頭或句首重複。需由呼叫端設定 [debugDumpDir]。
         */
        const val DEBUG_DUMP_SEGMENTS = false
        const val DEBUG_DUMP_DIR_NAME = "asr_debug"
        private const val DEBUG_DUMP_MAX_FILES = 200

        private val SPECIAL_TAG_REGEX = Regex("<\\|[^|]+\\|>")
        private val MULTI_SPACE_REGEX = Regex("\\s+")
    }

    private val lock = Any()

    private var vad: Vad? = null
    private var recognizer: OfflineRecognizer? = null
    private var currentConfig: ResolvedAsrConfig = ResolvedAsrConfig(
        backend = AsrBackend.MOONSHINE_EN,
        senseVoiceLanguage = "",
        fixedSpokenLanguage = SpokenLanguage.EN,
        displayLabel = "Moonshine-Medium-EN"
    )
    private var currentVadThreshold: Float = -1f
    private var currentMinSpeechDuration: Float = -1f

    private val preRollBuffer = FloatRingBuffer(PRE_ROLL_SAMPLES)
    private val activeSpeechBuffer = FloatSampleBuffer(SAMPLE_RATE * 4)
    /** 本句觸發時的前導長度（僅供 log） */
    private var preRollSizeAtStart = 0

    /** 非 null 時將定稿片段存成 WAV（僅除錯；見 [DEBUG_DUMP_SEGMENTS]） */
    @Volatile
    var debugDumpDir: File? = null
    private var debugDumpCounter = 0

    private var inSpeech = false
    private var silenceAfterSpeechSamples = 0
    private var lastDraftDecodeMs = 0L
    private var lastDraftSampleCount = 0
    private var lastDraftText = ""
    private var consecutiveShortDraftCount = 0

    @Volatile
    var isInitialized: Boolean = false
        private set

    /**
     * 依據指定 ASR 組態與收音靈敏度載入 Silero VAD 與對應的 ASR 辨識器（Moonshine 或 SenseVoice）
     */
    suspend fun initialize(
        paths: AsrModelPaths,
        config: ResolvedAsrConfig,
        sensitivity: MicSensitivity = MicSensitivity.HIGH
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            synchronized(lock) {
                // 釋放舊 Recognizer；若 VAD 靈敏度相同則重複使用，降低模式切換耗時
                releaseRecognizerLocked()
                configureVadLocked(paths.sileroVadPath, sensitivity)

                val modelConfig = when (config.backend) {
                    AsrBackend.MOONSHINE_EN -> {
                        val ms = requireNotNull(paths.moonshine) {
                            "找不到 Moonshine-Medium-EN 模型，請確認 assets/asr/moonshine/ 檔案完整"
                        }
                        OfflineModelConfig(
                            moonshine = OfflineMoonshineModelConfig(
                                preprocessor = ms.preprocessorPath,
                                encoder = ms.encoderPath,
                                uncachedDecoder = ms.uncachedDecoderPath,
                                cachedDecoder = ms.cachedDecoderPath
                            ),
                            tokens = ms.tokensPath,
                            numThreads = ASR_CPU_THREADS,
                            debug = false,
                            provider = "cpu"
                        )
                    }

                    AsrBackend.SENSE_VOICE -> {
                        val sv = requireNotNull(paths.senseVoice) {
                            "尚未放入 SenseVoice-Small 模型（assets/asr/sensevoice/model.int8.onnx 與 tokens.txt）"
                        }
                        OfflineModelConfig(
                            senseVoice = OfflineSenseVoiceModelConfig(
                                model = sv.modelPath,
                                language = config.senseVoiceLanguage,
                                useInverseTextNormalization = true
                            ),
                            tokens = sv.tokensPath,
                            numThreads = ASR_CPU_THREADS,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                }

                val recognizerConfig = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(
                        sampleRate = SAMPLE_RATE,
                        featureDim = 80
                    ),
                    modelConfig = modelConfig,
                    decodingMethod = "greedy_search"
                )

                recognizer = OfflineRecognizer(assetManager = null, config = recognizerConfig)
                currentConfig = config
                resetStateLocked()
                isInitialized = true
                Log.i(
                    TAG,
                    "Sherpa-ONNX initialized: ${config.displayLabel} (backend=${config.backend}, lang=${config.senseVoiceLanguage}, vad=${sensitivity.vadThreshold}, 4T CPU)"
                )
            }
            Unit
        }
    }

    /**
     * 僅重建輕量級 Silero VAD 以套用新的收音靈敏度（不重載大型辨識模型，幾乎無感切換）
     */
    suspend fun updateVadSensitivity(
        sileroVadPath: String,
        sensitivity: MicSensitivity
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            synchronized(lock) {
                configureVadLocked(sileroVadPath, sensitivity)
                resetStateLocked()
            }
            Unit
        }
    }

    private fun configureVadLocked(sileroVadPath: String, sensitivity: MicSensitivity) {
        val needsRecreate = vad == null ||
            currentVadThreshold != sensitivity.vadThreshold ||
            currentMinSpeechDuration != sensitivity.minSpeechDuration
        if (needsRecreate) {
            try {
                vad?.release()
            } catch (e: Throwable) {
                Log.w(TAG, "Error releasing previous VAD", e)
            }
            val vadConfig = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = sileroVadPath,
                    threshold = sensitivity.vadThreshold,
                    minSilenceDuration = 0.55f,
                    minSpeechDuration = sensitivity.minSpeechDuration,
                    windowSize = 512,
                    maxSpeechDuration = 8.0f
                ),
                sampleRate = SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false
            )
            vad = Vad(assetManager = null, config = vadConfig)
            currentVadThreshold = sensitivity.vadThreshold
            currentMinSpeechDuration = sensitivity.minSpeechDuration
            Log.i(
                TAG,
                "Silero VAD configured: sensitivity=${sensitivity.name} threshold=${sensitivity.vadThreshold} minSpeech=${sensitivity.minSpeechDuration}"
            )
        } else {
            vad?.reset()
        }
    }

    /**
     * 批次餵入錄音塊：更新 VAD、優先輸出已達 0.55 秒停頓的定稿句子，並每 0.2 秒刷新即時草稿
     */
    fun processAudioChunks(
        chunks: List<FloatArray>,
        onSpeechStateChanged: (Boolean) -> Unit = {},
        onDraftUpdated: (String) -> Unit,
        onSentenceFinalized: (AsrFinalResult) -> Unit
    ) {
        synchronized(lock) {
            val activeVad = vad ?: return
            if (chunks.isEmpty()) return

            var latestSpeechDetected = inSpeech
            var emittedFinal = false

            // 逐塊處理並在每塊後立刻檢查 vad.empty()，避免把「下一句的開頭」和「上一句結尾」混在一起誤刪！
            for (chunk in chunks) {
                if (chunk.isEmpty()) continue
                activeVad.acceptWaveform(chunk)
                val speechDetected = activeVad.isSpeechDetected()
                latestSpeechDetected = speechDetected

                if (speechDetected) {
                    silenceAfterSpeechSamples = 0
                } else if (inSpeech) {
                    silenceAfterSpeechSamples += chunk.size
                }

                if (speechDetected && !inSpeech) {
                    inSpeech = true
                    silenceAfterSpeechSamples = 0
                    consecutiveShortDraftCount = 0
                    // 新句開始時歸零草稿節流時間，確保首字草稿立刻觸發不被前句節流擋掉
                    lastDraftDecodeMs = 0L
                    activeSpeechBuffer.clear()
                    // 前導僅用於草稿顯示（定稿用 Silero 段落本身，已含句首）
                    val preRoll = preRollBuffer.snapshot()
                    preRollSizeAtStart = preRoll.size
                    if (preRoll.isNotEmpty()) {
                        activeSpeechBuffer.append(preRoll)
                    }
                    Log.d(TAG, "VAD speech started (preRoll=${preRoll.size} samples)")
                }
                if (inSpeech) {
                    activeSpeechBuffer.append(chunk)
                }
                // 每塊都寫入前導環形緩衝（不論是否在說話），確保下次觸發時前導永遠是最新音訊
                preRollBuffer.append(chunk)

                // 立刻取出本 chunk 剛觸發的定稿語音段，不吞掉後續 chunk 的新句子開頭
                while (!activeVad.empty()) {
                    val segment = activeVad.front()
                    activeVad.pop()

                    val segmentSamples = segment.samples
                    val padded = padSilence(segmentSamples)
                    Log.d(
                        TAG,
                        "VAD segment: segment=${segmentSamples.size} preRollAtStart=$preRollSizeAtStart " +
                            "activeBuffer=${activeSpeechBuffer.size} lastDraft=\"$lastDraftText\""
                    )
                    dumpSegmentIfEnabledLocked(padded, "seg")

                    val segDecoded = decodeSamplesLocked(padded)
                    val decoded = resolveFinalResultLocked(segDecoded)
                    clearDraftStateLocked()
                    latestSpeechDetected = activeVad.isSpeechDetected()
                    emittedFinal = true

                    if (decoded != null) {
                        Log.i(TAG, "ASR finalized [${decoded.spokenLanguage}]: ${decoded.text}")
                        onSentenceFinalized(decoded)
                    } else {
                        onDraftUpdated("")
                    }

                    // 若定稿瞬間 VAD 仍判定在講下一句，立刻銜接新草稿緩衝避免遺漏
                    if (latestSpeechDetected) {
                        inSpeech = true
                        lastDraftDecodeMs = 0L
                        val nextPreRoll = preRollBuffer.snapshot()
                        preRollSizeAtStart = nextPreRoll.size
                        if (nextPreRoll.isNotEmpty()) {
                            activeSpeechBuffer.append(nextPreRoll)
                        }
                    }
                }

                // 防卡死：若連續語音或環境底噪導致超過 MAX_DRAFT_SAMPLES（10 秒）仍未切段，
                // 主動把已累積緩衝定稿並重置 VAD，避免畫面長期無顯示直到按 Stop 才一口氣跑出來
                if (inSpeech && activeSpeechBuffer.size >= MAX_DRAFT_SAMPLES) {
                    val forced = resolveFinalResultLocked(segDecoded = null)
                    activeVad.reset()
                    clearDraftStateLocked()
                    latestSpeechDetected = false
                    emittedFinal = true
                    if (forced != null) {
                        Log.i(TAG, "ASR force-finalized long speech [${forced.spokenLanguage}]: ${forced.text}")
                        onSentenceFinalized(forced)
                    } else {
                        onDraftUpdated("")
                    }
                }

                // 防蒸發：若 VAD 已退出說話狀態超過 0.95 秒仍未吐出 segment，將已累積的草稿／語音補定稿
                if (inSpeech &&
                    !speechDetected &&
                    silenceAfterSpeechSamples >= STALE_SPEECH_FINALIZE_SAMPLES
                ) {
                    val recovered = resolveFinalResultLocked(segDecoded = null)
                    clearDraftStateLocked()
                    emittedFinal = true
                    if (recovered != null) {
                        Log.i(TAG, "ASR recovered stale speech [${recovered.spokenLanguage}]: ${recovered.text}")
                        onSentenceFinalized(recovered)
                    } else {
                        onDraftUpdated("")
                    }
                }
            }

            onSpeechStateChanged(latestSpeechDetected)

            if (emittedFinal && !inSpeech) {
                return
            }

            // 2. 動態節流更新上排即時原文草稿（以最新時間計算，避免因前段定稿耗時誤判節流）
            val draftNowMs = SystemClock.elapsedRealtime()
            val draftIntervalMs = when (currentConfig.backend) {
                AsrBackend.MOONSHINE_EN ->
                    if (activeSpeechBuffer.size >= LONG_SPEECH_SAMPLES) DRAFT_INTERVAL_MOONSHINE_LONG_MS else DRAFT_INTERVAL_MOONSHINE_MS
                AsrBackend.SENSE_VOICE ->
                    if (activeSpeechBuffer.size >= LONG_SPEECH_SAMPLES) DRAFT_INTERVAL_SENSEVOICE_LONG_MS else DRAFT_INTERVAL_SENSEVOICE_MS
            }
            if (inSpeech &&
                activeSpeechBuffer.size >= MIN_DRAFT_SAMPLES &&
                activeSpeechBuffer.size > lastDraftSampleCount &&
                (lastDraftDecodeMs == 0L || draftNowMs - lastDraftDecodeMs >= draftIntervalMs)
            ) {
                val snapshot = padSilence(activeSpeechBuffer.toFloatArray())
                val decoded = decodeSamplesLocked(snapshot)
                lastDraftDecodeMs = SystemClock.elapsedRealtime()
                lastDraftSampleCount = activeSpeechBuffer.size

                val draftText = decoded?.text.orEmpty()
                if (draftText.isNotEmpty() && draftText != lastDraftText) {
                    val isSuddenShrink = lastDraftText.length >= 12 &&
                        draftText.length < (lastDraftText.length * 0.45f).toInt()
                    if (isSuddenShrink && consecutiveShortDraftCount < 1) {
                        // 單次解碼抖動變短時先保留舊草稿，避免英文字幕閃一下又消失
                        consecutiveShortDraftCount++
                    } else {
                        consecutiveShortDraftCount = 0
                        lastDraftText = draftText
                        onDraftUpdated(draftText)
                    }
                }
            }
        }
    }

    /**
     * 停止收音時刷新 VAD 緩衝區，將最後一句尚未停頓完畢的語音定稿輸出
     */
    fun flushRemaining(
        onDraftCleared: () -> Unit,
        onSentenceFinalized: (AsrFinalResult) -> Unit
    ) {
        synchronized(lock) {
            val activeVad = vad ?: return
            activeVad.flush()

            var emittedFinal = false
            while (!activeVad.empty()) {
                val segment = activeVad.front()
                activeVad.pop()

                val padded = padSilence(segment.samples)
                Log.d(TAG, "VAD flush segment: segment=${segment.samples.size} activeBuffer=${activeSpeechBuffer.size}")
                dumpSegmentIfEnabledLocked(padded, "flush")
                val decoded = decodeSamplesLocked(padded) ?: draftFallbackLocked()
                lastDraftText = ""
                if (decoded != null) {
                    emittedFinal = true
                    onSentenceFinalized(decoded)
                }
            }

            if (!emittedFinal && activeSpeechBuffer.size >= MIN_DRAFT_SAMPLES) {
                val fallback = decodeSamplesLocked(padSilence(activeSpeechBuffer.toFloatArray()))
                    ?: draftFallbackLocked()
                if (fallback != null) {
                    onSentenceFinalized(fallback)
                }
            }

            activeVad.reset()
            resetStateLocked()
            onDraftCleared()
        }
    }

    fun resetSession() {
        synchronized(lock) {
            vad?.reset()
            resetStateLocked()
        }
    }

    override fun close() {
        synchronized(lock) {
            releaseAllLocked()
        }
    }

    private fun decodeSamplesLocked(samples: FloatArray): AsrFinalResult? {
        val activeRecognizer = recognizer ?: return null
        if (samples.size < MIN_DECODE_SAMPLES) {
            return null
        }
        val stream = activeRecognizer.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            activeRecognizer.decode(stream)
            val result = activeRecognizer.getResult(stream)
            val cleaned = cleanTranscript(result.text)
            if (cleaned.isEmpty()) {
                null
            } else {
                val spokenLang = detectSpokenLanguage(currentConfig, cleaned, result.lang)
                AsrFinalResult(text = cleaned, spokenLanguage = spokenLang)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "ASR decode failed (config=${currentConfig.displayLabel})", e)
            null
        } finally {
            stream.release()
        }
    }

    /**
     * 判斷單句實際說出的語種（支援中／英／日／韓／粵）：
     * - 鎖定單語模式直接沿用指定語種
     * - 多語自動／雙向模式結合文字特徵（平片假名→日、諺文→韓、漢字→中、拉丁→英）與 SenseVoice lang 標籤
     */
    private fun detectSpokenLanguage(
        config: ResolvedAsrConfig,
        text: String,
        detectedLang: String
    ): SpokenLanguage {
        config.fixedSpokenLanguage?.let { return it }

        var kanaCount = 0
        var hangulCount = 0
        var cjkCount = 0
        var latinCount = 0
        for (ch in text) {
            when {
                ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\uFF66'..'\uFF9F' -> kanaCount++
                ch in '\uAC00'..'\uD7AF' || ch in '\u1100'..'\u11FF' || ch in '\u3130'..'\u318F' -> hangulCount++
                ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF' -> cjkCount++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latinCount++
            }
        }

        val normLang = detectedLang.lowercase()
        return when {
            hangulCount >= 1 -> SpokenLanguage.KO
            kanaCount >= 1 -> SpokenLanguage.JA
            normLang.contains("ko") -> SpokenLanguage.KO
            // 短純漢字日語（如「了解」「大丈夫」「本当」）保留 SenseVoice 的 <|ja|> 判定；
            // 若長達 6 個以上漢字卻完全無假名，避免把純中文誤判成日文
            normLang.contains("ja") && cjkCount < 6 -> SpokenLanguage.JA
            normLang.contains("yue") -> SpokenLanguage.YUE
            // 含 2 個以上漢字，或漢字占比高（涵蓋「這個 API 很慢」等中英夾雜）
            cjkCount >= 2 || (cjkCount >= 1 && cjkCount * 2 >= latinCount) -> SpokenLanguage.ZH
            normLang.contains("ja") -> SpokenLanguage.JA
            latinCount > 0 -> SpokenLanguage.EN
            normLang.contains("zh") -> SpokenLanguage.ZH
            else -> SpokenLanguage.EN
        }
    }

    private fun cleanTranscript(raw: String): String {
        val cleaned = raw
            .replace(SPECIAL_TAG_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        // 過濾純標點／符號雜訊（例如 Moonshine 偶爾對靜音輸出 "."），避免蓋掉有效英文字幕
        return if (cleaned.any { it.isLetterOrDigit() }) cleaned else ""
    }

    private fun clearDraftStateLocked() {
        inSpeech = false
        silenceAfterSpeechSamples = 0
        lastDraftSampleCount = 0
        lastDraftText = ""
        consecutiveShortDraftCount = 0
        preRollSizeAtStart = 0
        activeSpeechBuffer.clear()
    }

    /**
     * 定稿防蒸發／防截斷：
     * - 若 VAD 段落解碼為空，嘗試以完整 activeSpeechBuffer 重解，再不行則沿用畫面上的最後草稿。
     * - 若 VAD 段落因聲音偏小被切短，導致定稿字數遠少於已顯示的草稿，補解 activeSpeechBuffer 取較完整句。
     */
    private fun resolveFinalResultLocked(segDecoded: AsrFinalResult?): AsrFinalResult? {
        if (segDecoded == null) {
            val fromBuf = if (activeSpeechBuffer.size >= MIN_DECODE_SAMPLES) {
                decodeSamplesLocked(padSilence(activeSpeechBuffer.toFloatArray()))
            } else {
                null
            }
            return fromBuf ?: draftFallbackLocked()
        }

        if (lastDraftText.length >= 12 &&
            segDecoded.text.length < (lastDraftText.length * 0.45f).toInt()
        ) {
            val fromBuf = if (activeSpeechBuffer.size >= MIN_DECODE_SAMPLES) {
                decodeSamplesLocked(padSilence(activeSpeechBuffer.toFloatArray()))
            } else {
                null
            }
            val draftRes = draftFallbackLocked()
            val best = listOfNotNull(segDecoded, fromBuf, draftRes).maxByOrNull { it.text.length }
            if (best != null && best.text != segDecoded.text) {
                Log.w(
                    TAG,
                    "VAD final decode too short (\"${segDecoded.text}\"), preserved richer text: \"${best.text}\""
                )
            }
            return best ?: segDecoded
        }

        return segDecoded
    }

    /**
     * 防蒸發：定稿重新解碼結果為空時，若畫面上已有草稿文字，直接以草稿作為定稿，
     * 不再呼叫 onDraftUpdated("") 讓已顯示的文字消失。
     */
    private fun draftFallbackLocked(): AsrFinalResult? {
        val draft = lastDraftText
        if (draft.isEmpty()) return null
        Log.w(TAG, "Final decode empty; keeping last draft as final: $draft")
        return AsrFinalResult(
            text = draft,
            spokenLanguage = detectSpokenLanguage(currentConfig, draft, "")
        )
    }

    /** 除錯用：將定稿片段（16kHz mono float）存成 16-bit PCM WAV */
    private fun dumpSegmentIfEnabledLocked(samples: FloatArray, tag: String) {
        val dir = debugDumpDir ?: return
        if (debugDumpCounter >= DEBUG_DUMP_MAX_FILES) return
        try {
            if (!dir.exists()) dir.mkdirs()
            val stamp = SimpleDateFormat("HHmmss_SSS", Locale.US).format(Date())
            val file = File(dir, "${stamp}_${tag}_${debugDumpCounter++}.wav")
            writeWav16(file, samples, SAMPLE_RATE)
            Log.d(TAG, "Dumped ${samples.size} samples to ${file.absolutePath}")
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to dump debug WAV", e)
        }
    }

    private fun writeWav16(file: File, samples: FloatArray, sampleRate: Int) {
        val dataBytes = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        for (s in samples) {
            buf.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        }
        FileOutputStream(file).use { it.write(buf.array()) }
    }

    private fun padSilence(samples: FloatArray): FloatArray {
        val out = FloatArray(PAD_SILENCE_SAMPLES + samples.size + PAD_SILENCE_SAMPLES)
        System.arraycopy(samples, 0, out, PAD_SILENCE_SAMPLES, samples.size)
        return out
    }

    private fun resetStateLocked() {
        clearDraftStateLocked()
        lastDraftDecodeMs = 0L
        preRollBuffer.clear()
    }

    private fun releaseRecognizerLocked() {
        isInitialized = false
        try {
            recognizer?.release()
        } catch (e: Throwable) {
            Log.w(TAG, "Error releasing OfflineRecognizer", e)
        }
        recognizer = null
    }

    private fun releaseAllLocked() {
        releaseRecognizerLocked()
        try {
            vad?.release()
        } catch (e: Throwable) {
            Log.w(TAG, "Error releasing VAD", e)
        }
        vad = null
        currentVadThreshold = -1f
        currentMinSpeechDuration = -1f
        resetStateLocked()
    }
}

private class FloatSampleBuffer(initialCapacity: Int) {
    private var data = FloatArray(initialCapacity.coerceAtLeast(1024))
    var size: Int = 0
        private set

    fun append(samples: FloatArray) {
        if (samples.isEmpty()) return
        val required = size + samples.size
        if (required > data.size) {
            var newCapacity = data.size
            while (newCapacity < required) {
                newCapacity *= 2
            }
            data = data.copyOf(newCapacity)
        }
        System.arraycopy(samples, 0, data, size, samples.size)
        size = required
    }

    fun toFloatArray(): FloatArray = data.copyOf(size)

    fun clear() {
        size = 0
    }
}

private class FloatRingBuffer(private val capacity: Int) {
    private val buffer = FloatArray(capacity)
    private var writeIndex = 0
    private var count = 0

    fun append(samples: FloatArray) {
        if (samples.isEmpty() || capacity <= 0) return
        if (samples.size >= capacity) {
            System.arraycopy(samples, samples.size - capacity, buffer, 0, capacity)
            writeIndex = 0
            count = capacity
            return
        }
        val firstPart = minOf(samples.size, capacity - writeIndex)
        System.arraycopy(samples, 0, buffer, writeIndex, firstPart)
        val remaining = samples.size - firstPart
        if (remaining > 0) {
            System.arraycopy(samples, firstPart, buffer, 0, remaining)
        }
        writeIndex = (writeIndex + samples.size) % capacity
        count = minOf(capacity, count + samples.size)
    }

    fun snapshot(): FloatArray {
        if (count == 0) return FloatArray(0)
        val out = FloatArray(count)
        val start = (writeIndex - count + capacity) % capacity
        val firstPart = minOf(count, capacity - start)
        System.arraycopy(buffer, start, out, 0, firstPart)
        val remaining = count - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, out, firstPart, remaining)
        }
        return out
    }

    fun clear() {
        writeIndex = 0
        count = 0
    }
}
