package com.bilingual.subtitle.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.bilingual.subtitle.llm.ChineseConverter
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 本地離線神經網路 TTS 引擎（複用專案既有的 `sherpa-onnx` `.aar`）：
 *
 * 支援三種使用者於模型管理頁按需下載的離線語音包（存放於 `filesDir/tts/`）：
 * 1. `tts/supertonic3`：Supertonic-3 INT8 多語語音包（~123 MB，一顆同時支援中／英／日／韓）
 * 2. `tts/zh`：vits-icefall-zh-aishell3 超輕量純中文語音包（~30 MB，專為日／韓／歐美裝置補中文發音）
 * 3. `tts/ko`：vits-mimic3-ko_KO-kss_low 韓文語音包（~64 MB）
 */
class SherpaTtsEngine(context: Context) {

    companion object {
        private const val TAG = "SherpaTtsEngine"
        const val TTS_ROOT_DIR = "tts"
        const val SUBDIR_SUPERTONIC3 = "tts/supertonic3"
        const val SUBDIR_ZH_VITS = "tts/zh"
        const val SUBDIR_KO_VITS = "tts/ko"

        private const val TTS_THREADS = 2

        /** 將 Android Locale 對應為 Supertonic / VITS 使用的 ISO 語種代碼 */
        fun normalizeLangCode(locale: Locale): String = when (locale.language.lowercase(Locale.US)) {
            "ja" -> "ja"
            "ko" -> "ko"
            "zh", "yue" -> "zh"
            else -> "en"
        }
    }

    private enum class PackKind {
        SUPERTONIC3,
        VITS_ZH,
        VITS_KO
    }

    private data class ActiveTtsPack(
        val kind: PackKind,
        val dirPath: String,
        val tts: OfflineTts
    )

    private val appContext = context.applicationContext
    private val ttsExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SherpaTtsThread").apply { isDaemon = true }
    }
    private val stopRequested = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var activePack: ActiveTtsPack? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    /** 檢查指定語言目前是否已有本機已下載的 Sherpa-ONNX 離線語音包可用 */
    fun hasOfflinePackFor(locale: Locale): Boolean = resolvePackForLang(normalizeLangCode(locale)) != null

    /**
     * 以本地 Sherpa-ONNX `OfflineTts` 合成並播放語音。
     * @return true 表示找到可用語音包並已排入合成播放；false 表示本機尚未下載該語種離線語音包。
     */
    fun speak(text: String, locale: Locale): Boolean {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return false

        val langCode = normalizeLangCode(locale)
        val pack = resolvePackForLang(langCode) ?: return false

        stop()
        stopRequested.set(false)
        _isSpeaking.value = true

        ttsExecutor.execute {
            try {
                if (stopRequested.get()) return@execute
                val loaded = ensureLoadedLocked(pack.first, pack.second) ?: run {
                    Log.e(TAG, "Failed to initialize Sherpa OfflineTts for ${pack.first}")
                    return@execute
                }
                if (stopRequested.get()) return@execute

                // 中文離線模型詞表以簡體為主，合成前自動將台灣繁中轉為簡體確保發音零缺字
                val synthText = if (langCode == "zh") {
                    ChineseConverter.toSimplified(cleaned)
                } else {
                    cleaned
                }

                val audio = when (loaded.kind) {
                    PackKind.SUPERTONIC3 -> {
                        val genCfg = GenerationConfig(
                            speed = 1.0f,
                            sid = 0,
                            numSteps = 5,
                            extra = mapOf("lang" to langCode)
                        )
                        loaded.tts.generateWithConfig(text = synthText, config = genCfg)
                    }
                    PackKind.VITS_ZH -> loaded.tts.generate(text = synthText, sid = 0, speed = 1.0f)
                    PackKind.VITS_KO -> loaded.tts.generate(text = synthText, sid = 0, speed = 1.0f)
                }

                if (stopRequested.get() || audio.samples.isEmpty() || audio.sampleRate <= 0) {
                    return@execute
                }

                playFloatPcm(audio.samples, audio.sampleRate)
            } catch (e: Throwable) {
                Log.e(TAG, "Sherpa OfflineTts playback error (lang=$langCode)", e)
            } finally {
                _isSpeaking.value = false
            }
        }
        return true
    }

    fun stop() {
        stopRequested.set(true)
        val track = activeAudioTrack
        activeAudioTrack = null
        if (track != null) {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
                track.stop()
                track.release()
            }
        }
        _isSpeaking.value = false
    }

    /** 模型刪除或重下載後呼叫，清除已載入快取以便下次重讀新檔案 */
    fun invalidateCache() {
        stop()
        ttsExecutor.execute {
            synchronized(lock) {
                activePack?.let { runCatching { it.tts.release() } }
                activePack = null
            }
        }
    }

    fun release() {
        stop()
        ttsExecutor.execute {
            synchronized(lock) {
                activePack?.let { runCatching { it.tts.release() } }
                activePack = null
            }
        }
        ttsExecutor.shutdown()
    }

    private fun resolvePackForLang(langCode: String): Pair<PackKind, File>? {
        val supertonicDir = File(appContext.filesDir, SUBDIR_SUPERTONIC3)
        val zhDir = File(appContext.filesDir, SUBDIR_ZH_VITS)
        val koDir = File(appContext.filesDir, SUBDIR_KO_VITS)

        return when (langCode) {
            "zh" -> when {
                isVitsDirReady(zhDir) -> PackKind.VITS_ZH to zhDir
                isSupertonicDirReady(supertonicDir) -> PackKind.SUPERTONIC3 to supertonicDir
                else -> null
            }
            "ko" -> when {
                isVitsDirReady(koDir) -> PackKind.VITS_KO to koDir
                isSupertonicDirReady(supertonicDir) -> PackKind.SUPERTONIC3 to supertonicDir
                else -> null
            }
            "ja", "en" -> when {
                isSupertonicDirReady(supertonicDir) -> PackKind.SUPERTONIC3 to supertonicDir
                else -> null
            }
            else -> null
        }
    }

    private fun isSupertonicDirReady(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles().orEmpty()
        val hasJson = files.any { it.name == "tts.json" && it.length() > 0L }
        val hasVocoder = files.any { it.name.startsWith("vocoder") && it.name.endsWith(".onnx") && it.length() > 0L }
        return hasJson && hasVocoder
    }

    private fun isVitsDirReady(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles().orEmpty()
        val hasOnnx = files.any { it.isFile && it.name.endsWith(".onnx") && it.length() > 0L }
        val hasTokens = files.any { it.isFile && it.name == "tokens.txt" && it.length() > 0L }
        return hasOnnx && hasTokens
    }

    private fun ensureLoadedLocked(kind: PackKind, dir: File): ActiveTtsPack? {
        synchronized(lock) {
            val current = activePack
            if (current != null && current.kind == kind && current.dirPath == dir.absolutePath) {
                return current
            }
            current?.let { runCatching { it.tts.release() } }
            activePack = null

            val config = buildConfigForPack(kind, dir) ?: return null
            Log.i(TAG, "Initializing Sherpa OfflineTts ($kind) from ${dir.absolutePath}")
            val tts = OfflineTts(assetManager = null, config = config)
            val created = ActiveTtsPack(kind = kind, dirPath = dir.absolutePath, tts = tts)
            activePack = created
            return created
        }
    }

    private fun buildConfigForPack(kind: PackKind, dir: File): OfflineTtsConfig? {
        val files = dir.listFiles().orEmpty()
        fun findByPrefix(prefix: String, suffix: String): String =
            files.firstOrNull { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(suffix) }
                ?.absolutePath
                .orEmpty()

        val modelConfig = when (kind) {
            PackKind.SUPERTONIC3 -> {
                val durationPredictor = findByPrefix("duration_predictor", ".onnx")
                val textEncoder = findByPrefix("text_encoder", ".onnx")
                val vectorEstimator = findByPrefix("vector_estimator", ".onnx")
                val vocoder = findByPrefix("vocoder", ".onnx")
                val ttsJson = File(dir, "tts.json").takeIf { it.isFile }?.absolutePath.orEmpty()
                val unicodeIndexer = File(dir, "unicode_indexer.bin").takeIf { it.isFile }?.absolutePath.orEmpty()
                val voiceStyle = File(dir, "voice.bin").takeIf { it.isFile }?.absolutePath.orEmpty()
                if (durationPredictor.isEmpty() || textEncoder.isEmpty() || vectorEstimator.isEmpty() ||
                    vocoder.isEmpty() || ttsJson.isEmpty() || unicodeIndexer.isEmpty()
                ) {
                    return null
                }
                OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = durationPredictor,
                        textEncoder = textEncoder,
                        vectorEstimator = vectorEstimator,
                        vocoder = vocoder,
                        ttsJson = ttsJson,
                        unicodeIndexer = unicodeIndexer,
                        voiceStyle = voiceStyle
                    ),
                    numThreads = TTS_THREADS,
                    debug = false,
                    provider = "cpu"
                )
            }

            PackKind.VITS_ZH, PackKind.VITS_KO -> {
                val onnx = files.firstOrNull { it.isFile && it.name.endsWith(".onnx") }?.absolutePath.orEmpty()
                val tokens = File(dir, "tokens.txt").takeIf { it.isFile }?.absolutePath.orEmpty()
                val lexicon = File(dir, "lexicon.txt").takeIf { it.isFile }?.absolutePath.orEmpty()
                val dataDir = File(dir, "espeak-ng-data").takeIf { it.isDirectory }?.absolutePath.orEmpty()
                val dictDir = File(dir, "dict").takeIf { it.isDirectory }?.absolutePath.orEmpty()
                if (onnx.isEmpty() || tokens.isEmpty()) return null
                OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = onnx,
                        lexicon = lexicon,
                        tokens = tokens,
                        dataDir = dataDir,
                        dictDir = dictDir
                    ),
                    numThreads = TTS_THREADS,
                    debug = false,
                    provider = "cpu"
                )
            }
        }

        val ruleFsts = files
            .filter { it.isFile && it.name.endsWith(".fst") }
            .sortedBy { it.name }
            .joinToString(",") { it.absolutePath }

        return OfflineTtsConfig(
            model = modelConfig,
            ruleFsts = ruleFsts
        )
    }

    private fun playFloatPcm(samples: FloatArray, sampleRate: Int) {
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(sampleRate / 4 * 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeAudioTrack = track
        try {
            track.play()
            val chunkSize = 2048
            var offset = 0
            while (offset < samples.size && !stopRequested.get()) {
                val count = minOf(chunkSize, samples.size - offset)
                val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                offset += written
            }
            if (!stopRequested.get()) {
                // 等待緩衝尾音播放完畢
                val tailMs = ((minBufBytes / 4) * 1000L / sampleRate).coerceIn(80L, 350L)
                Thread.sleep(tailMs)
            }
        } finally {
            if (activeAudioTrack === track) {
                activeAudioTrack = null
            }
            runCatching {
                track.stop()
                track.release()
            }
        }
    }
}
