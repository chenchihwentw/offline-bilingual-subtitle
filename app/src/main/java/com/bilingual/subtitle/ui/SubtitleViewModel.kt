package com.bilingual.subtitle.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bilingual.subtitle.asr.AsrFinalResult
import com.bilingual.subtitle.asr.AsrModelPaths
import com.bilingual.subtitle.asr.AssetExtractor
import com.bilingual.subtitle.asr.SherpaAsrEngine
import com.bilingual.subtitle.audio.ActiveAudioSource
import com.bilingual.subtitle.audio.AudioCaptureManager
import com.bilingual.subtitle.audio.AudioMeterState
import com.bilingual.subtitle.llm.LlamaConfig
import com.bilingual.subtitle.llm.LlamaTranslator
import com.bilingual.subtitle.model.AsrBackend
import com.bilingual.subtitle.model.ContextPair
import com.bilingual.subtitle.model.MicSensitivity
import com.bilingual.subtitle.model.ResolvedAsrConfig
import com.bilingual.subtitle.model.SourceLanguageOption
import com.bilingual.subtitle.model.SpokenLanguage
import com.bilingual.subtitle.model.SubtitleEntry
import com.bilingual.subtitle.model.SubtitleFontSize
import com.bilingual.subtitle.model.TargetLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

sealed interface EngineLoadState {
    data object Idle : EngineLoadState
    data class Loading(val message: String, val progress: Float? = null) : EngineLoadState
    data class Ready(val detail: String) : EngineLoadState
    data class MissingModel(val message: String) : EngineLoadState
    data class Error(val message: String) : EngineLoadState
}

enum class ExportContentOption(val label: String) {
    BILINGUAL("雙語完整"),
    SOURCE_ONLY("僅原文（純記錄）"),
    TRANSLATION_ONLY("僅譯文")
}

data class SubtitleUiState(
    val sourceLanguage: SourceLanguageOption = SourceLanguageOption.EN_PRO,
    val targetLanguage: TargetLanguage = TargetLanguage.ZH_TW,
    val lastTranslationTarget: TargetLanguage = TargetLanguage.ZH_TW,
    val isBidirectional: Boolean = false,
    val micSensitivity: MicSensitivity = MicSensitivity.HIGH,
    val fontSize: SubtitleFontSize = SubtitleFontSize.COMPACT,
    val hasMoonshineModel: Boolean = false,
    val hasSenseVoiceModel: Boolean = false,
    val asrState: EngineLoadState = EngineLoadState.Idle,
    val llmState: EngineLoadState = EngineLoadState.Idle,
    val availableLlmModels: List<File> = emptyList(),
    val activeLlmModelName: String? = null,
    val isListening: Boolean = false,
    val activeAudioSource: ActiveAudioSource? = null,
    val isSpeechDetected: Boolean = false,
    val pendingTranslationCount: Int = 0,
    /** 目前正在講話中的即時原文草稿（淺灰色斜體） */
    val currentDraftText: String = "",
    /** 已定稿的字幕／純記錄列表 */
    val entries: List<SubtitleEntry> = emptyList(),
    val errorBanner: String? = null
) {
    val canStartListening: Boolean
        get() = asrState is EngineLoadState.Ready

    val hasTranscript: Boolean
        get() = entries.isNotEmpty()

    val isRecordOnly: Boolean
        get() = targetLanguage.isRecordOnly

    val effectiveBidirectional: Boolean
        get() = isBidirectional && !isRecordOnly && hasSenseVoiceModel

    val modeSummary: String
        get() = when {
            isRecordOnly -> "${sourceLanguage.shortLabel} · 純記錄（不翻譯）"
            effectiveBidirectional -> "${sourceLanguage.shortLabel} ↔ ${targetLanguage.shortCode}（雙向互譯）"
            else -> "${sourceLanguage.shortLabel} → ${targetLanguage.shortCode}"
        }

    fun isSourceAvailable(option: SourceLanguageOption): Boolean = when (option.backend) {
        AsrBackend.MOONSHINE_EN -> hasMoonshineModel
        AsrBackend.SENSE_VOICE -> hasSenseVoiceModel
    }
}

private data class TranslationRequest(
    val entryId: Long,
    val sourceText: String,
    val sourceLanguage: SpokenLanguage,
    val targetLanguage: TargetLanguage,
    val isRetry: Boolean = false
)

class SubtitleViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "SubtitleViewModel"
        private const val AUDIO_CHANNEL_CAPACITY = 96
        private const val COPY_BUFFER_SIZE = 128 * 1024
        private const val STREAM_UI_THROTTLE_MS = 80L
        private const val PREFS_NAME = "subtitle_prefs"
        private const val KEY_SOURCE_LANG = "source_language"
        private const val KEY_TARGET_LANG = "target_language"
        private const val KEY_LAST_TARGET_LANG = "last_target_language"
        private const val KEY_BIDIRECTIONAL = "is_bidirectional"
        private const val KEY_MIC_SENSITIVITY = "mic_sensitivity"
        private const val KEY_FONT_SIZE = "font_size"
    }

    private val appContext = application.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val audioCaptureManager = AudioCaptureManager()
    private val asrEngine = SherpaAsrEngine().apply {
        if (SherpaAsrEngine.DEBUG_DUMP_SEGMENTS) {
            debugDumpDir = File(appContext.filesDir, SherpaAsrEngine.DEBUG_DUMP_DIR_NAME)
        }
    }
    private val llamaTranslator = LlamaTranslator()

    private val entryIdGenerator = AtomicLong(1L)
    private val pendingTranslations = AtomicInteger(0)
    private val translationQueue = Channel<TranslationRequest>(Channel.UNLIMITED)

    /** 獨立音量串流（每 64ms 更新一次），避免觸發整個字幕列表重組 */
    private val _audioMeter = MutableStateFlow(AudioMeterState())
    val audioMeter: StateFlow<AudioMeterState> = _audioMeter.asStateFlow()

    /** 僅在 LLMThread 存取的近期已翻譯雙語語境（固定保留前 1~2 句，支援雙向多語對話連貫） */
    private val recentContextHistory = ArrayDeque<ContextPair>()

    /** 自動雙向模式下，記憶對方最近使用的外語（預設英文），讓使用者說母語時能自動翻回對方語言 */
    @Volatile
    private var lastForeignTarget: TargetLanguage = TargetLanguage.EN

    private val _uiState = MutableStateFlow(
        SubtitleUiState(
            sourceLanguage = loadSavedSourceLanguage(),
            targetLanguage = loadSavedTargetLanguage(),
            lastTranslationTarget = loadSavedLastTranslationTarget(),
            isBidirectional = prefs.getBoolean(KEY_BIDIRECTIONAL, false),
            micSensitivity = loadSavedMicSensitivity(),
            fontSize = loadSavedFontSize()
        )
    )
    val uiState: StateFlow<SubtitleUiState> = _uiState.asStateFlow()

    private var cachedAsrPaths: AsrModelPaths? = null
    private var activeAsrConfig: ResolvedAsrConfig? = null

    private var audioProducerJob: Job? = null
    private var asrConsumerJob: Job? = null
    private var llmWorkerJob: Job? = null
    private var asrSwitchJob: Job? = null

    init {
        startLlmWorker()
        initializeEngines()
    }

    /**
     * 啟動初始化：
     * 1. 解壓 `assets/asr/`（Silero VAD + Moonshine-Medium-EN + SenseVoice-Small）至 `filesDir/asr/`
     * 2. 載入目前設定對應的 ASR 引擎
     * 3. 同步於獨立 LLMThread 掃描並載入本地 GGUF 翻譯模型
     */
    fun initializeEngines() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    asrState = EngineLoadState.Loading("正在檢查並解壓 ASR 語音模型…"),
                    errorBanner = null
                )
            }

            val extractResult = AssetExtractor.ensureAsrModelsExtracted(appContext) { file, done, total ->
                val progress = if (total > 0) done.toFloat() / total else null
                _uiState.update {
                    it.copy(
                        asrState = EngineLoadState.Loading(
                            message = "解壓 ASR 模型 ($done/$total)：$file",
                            progress = progress
                        )
                    )
                }
            }

            extractResult.fold(
                onSuccess = { paths ->
                    cachedAsrPaths = paths
                    val savedSource = _uiState.value.sourceLanguage
                    val validSource = when {
                        savedSource.backend == AsrBackend.MOONSHINE_EN && paths.hasMoonshine -> savedSource
                        savedSource.backend == AsrBackend.SENSE_VOICE && paths.hasSenseVoice -> savedSource
                        paths.hasMoonshine -> SourceLanguageOption.EN_PRO
                        paths.hasSenseVoice -> SourceLanguageOption.AUTO
                        else -> savedSource
                    }
                    val validBidi = _uiState.value.isBidirectional && paths.hasSenseVoice
                    _uiState.update {
                        it.copy(
                            sourceLanguage = validSource,
                            isBidirectional = validBidi,
                            hasMoonshineModel = paths.hasMoonshine,
                            hasSenseVoiceModel = paths.hasSenseVoice
                        )
                    }
                    val config = resolveAsrConfig(_uiState.value)
                    loadAsrForConfig(paths, config, resumeListening = false)
                },
                onFailure = { err ->
                    Log.e(TAG, "ASR extract failed", err)
                    _uiState.update {
                        it.copy(asrState = EngineLoadState.Error("ASR 模型解壓失敗：${err.message}"))
                    }
                }
            )
        }

        viewModelScope.launch {
            scanAndLoadDefaultLlmModel()
        }
    }

    /**
     * 選擇「來源語言」（多語自動 / 英文專業 / 英文極速 / 中文 / 日文 / 韓文 / 粵語）
     */
    fun selectSourceLanguage(option: SourceLanguageOption) {
        val current = _uiState.value
        val paths = cachedAsrPaths
        if (paths == null) {
            _uiState.update { it.copy(errorBanner = "ASR 模型尚未解壓完成，請稍候再切換") }
            return
        }
        if (!current.isSourceAvailable(option)) {
            val hint = when (option.backend) {
                AsrBackend.SENSE_VOICE ->
                    "此語言需要 SenseVoice-Small 模型（assets/asr/sensevoice/model.int8.onnx 與 tokens.txt）"
                AsrBackend.MOONSHINE_EN ->
                    "找不到 Moonshine-Medium-EN 模型，請確認 assets/asr/moonshine/ 檔案完整"
            }
            _uiState.update { it.copy(errorBanner = hint) }
            return
        }

        // 若選擇與目標相同語言且非純記錄、非雙向，智慧協助避免同語種互翻（例如原本中→繁中）
        var nextTarget = current.targetLanguage
        if (!nextTarget.isRecordOnly && !current.isBidirectional &&
            option.fixedSpokenLanguage != null && nextTarget.matchesSpoken(option.fixedSpokenLanguage)
        ) {
            nextTarget = if (option.fixedSpokenLanguage == SpokenLanguage.EN) {
                TargetLanguage.ZH_TW
            } else {
                TargetLanguage.EN
            }
            saveTargetLanguage(nextTarget)
        }

        prefs.edit().putString(KEY_SOURCE_LANG, option.name).apply()
        clearRecentContextHistory()
        _uiState.update {
            it.copy(
                sourceLanguage = option,
                targetLanguage = nextTarget,
                lastTranslationTarget = if (nextTarget.isRecordOnly) it.lastTranslationTarget else nextTarget,
                errorBanner = null
            )
        }
        applyAsrConfigIfChanged(paths)
    }

    /**
     * 選擇「目標譯文」（不翻譯純記錄 / 繁中 / 簡中 / 英文 / 日文 / 韓文）
     */
    fun selectTargetLanguage(target: TargetLanguage) {
        saveTargetLanguage(target)
        clearRecentContextHistory()
        _uiState.update {
            it.copy(
                targetLanguage = target,
                lastTranslationTarget = if (target.isRecordOnly) it.lastTranslationTarget else target,
                errorBanner = null
            )
        }
        // 切換「純記錄」與「翻譯」時，若原本有開啟雙向互譯，ASR 可能需在 auto 與鎖定單語之間切換
        cachedAsrPaths?.let { applyAsrConfigIfChanged(it) }
    }

    /**
     * 一鍵切換「純記錄（不翻譯）」與「即時翻譯」
     */
    fun toggleRecordOnly() {
        val current = _uiState.value
        val next = if (current.isRecordOnly) {
            current.lastTranslationTarget.takeUnless { it.isRecordOnly } ?: TargetLanguage.ZH_TW
        } else {
            TargetLanguage.NONE
        }
        selectTargetLanguage(next)
    }

    /**
     * 開關「雙向面對面互譯」（開啟時自動以 SenseVoice auto 收聽雙方語音並雙向互譯）
     */
    fun toggleBidirectional() {
        val current = _uiState.value
        if (current.isRecordOnly) {
            _uiState.update { it.copy(errorBanner = "純記錄模式不需翻譯；請先選擇目標譯文語言再開啟雙向互譯") }
            return
        }
        val next = !current.isBidirectional
        if (next && !current.hasSenseVoiceModel) {
            _uiState.update { it.copy(errorBanner = "雙向互譯需要 SenseVoice-Small 模型") }
            return
        }
        prefs.edit().putBoolean(KEY_BIDIRECTIONAL, next).apply()
        clearRecentContextHistory()
        _uiState.update { it.copy(isBidirectional = next, errorBanner = null) }
        cachedAsrPaths?.let { applyAsrConfigIfChanged(it) }
    }

    private fun clearRecentContextHistory() {
        viewModelScope.launch(llamaTranslator.llmDispatcher) {
            recentContextHistory.clear()
        }
    }

    private fun saveTargetLanguage(target: TargetLanguage) {
        prefs.edit().apply {
            putString(KEY_TARGET_LANG, target.name)
            if (!target.isRecordOnly) {
                putString(KEY_LAST_TARGET_LANG, target.name)
            }
            apply()
        }
    }

    private fun resolveAsrConfig(state: SubtitleUiState): ResolvedAsrConfig {
        // 雙向互譯開啟且非純記錄時，必須用 SenseVoice auto 才能同時聽懂雙方語言
        if (state.effectiveBidirectional) {
            return ResolvedAsrConfig(
                backend = AsrBackend.SENSE_VOICE,
                senseVoiceLanguage = "auto",
                fixedSpokenLanguage = null,
                displayLabel = "SenseVoice-Small (雙向自動)"
            )
        }

        val src = state.sourceLanguage
        return when (src.backend) {
            AsrBackend.MOONSHINE_EN -> ResolvedAsrConfig(
                backend = AsrBackend.MOONSHINE_EN,
                senseVoiceLanguage = "",
                fixedSpokenLanguage = SpokenLanguage.EN,
                displayLabel = "Moonshine-Medium-EN"
            )
            AsrBackend.SENSE_VOICE -> ResolvedAsrConfig(
                backend = AsrBackend.SENSE_VOICE,
                senseVoiceLanguage = src.senseVoiceLanguage,
                fixedSpokenLanguage = src.fixedSpokenLanguage,
                displayLabel = "SenseVoice-Small (${src.senseVoiceLanguage})"
            )
        }
    }

    private fun applyAsrConfigIfChanged(paths: AsrModelPaths) {
        val desired = resolveAsrConfig(_uiState.value)
        if (desired == activeAsrConfig && _uiState.value.asrState is EngineLoadState.Ready) {
            return
        }
        val wasListening = _uiState.value.isListening
        asrSwitchJob?.cancel()
        asrSwitchJob = viewModelScope.launch {
            if (wasListening) {
                stopListeningAndAwait()
            }
            loadAsrForConfig(paths, desired, resumeListening = wasListening)
        }
    }

    private suspend fun loadAsrForConfig(
        paths: AsrModelPaths,
        config: ResolvedAsrConfig,
        resumeListening: Boolean
    ) {
        _uiState.update {
            it.copy(
                asrState = EngineLoadState.Loading("正在載入 ${config.displayLabel} (4 執行緒 INT8)…"),
                currentDraftText = ""
            )
        }

        asrEngine.initialize(paths, config, _uiState.value.micSensitivity).fold(
            onSuccess = {
                activeAsrConfig = config
                _uiState.update {
                    it.copy(asrState = EngineLoadState.Ready("${config.displayLabel} + Silero VAD"))
                }
                if (resumeListening) {
                    startListening()
                }
            },
            onFailure = { err ->
                Log.e(TAG, "ASR init failed for config=${config.displayLabel}", err)
                _uiState.update {
                    it.copy(asrState = EngineLoadState.Error("ASR 載入失敗：${err.message}"))
                }
            }
        )
    }

    fun scanAndLoadDefaultLlmModel() {
        viewModelScope.launch {
            val models = listLocalLlmModels()
            _uiState.update { it.copy(availableLlmModels = models) }

            val preferred = models.firstOrNull {
                it.name.equals(LlamaTranslator.DEFAULT_MODEL_FILENAME, ignoreCase = true)
            } ?: models.firstOrNull()

            if (preferred == null) {
                val llmDir = File(appContext.filesDir, LlamaTranslator.DEFAULT_MODEL_DIR)
                _uiState.update {
                    it.copy(
                        llmState = EngineLoadState.MissingModel(
                            "尚未在 ${llmDir.name}/ 找到 .gguf 模型，請點擊匯入 Qwen3-1.7B-Instruct-Q4_K_M.gguf"
                        ),
                        activeLlmModelName = null
                    )
                }
            } else {
                loadLlmModel(preferred)
            }
        }
    }

    fun setMicSensitivity(sensitivity: MicSensitivity) {
        if (_uiState.value.micSensitivity == sensitivity) return
        prefs.edit().putString(KEY_MIC_SENSITIVITY, sensitivity.name).apply()
        _uiState.update { it.copy(micSensitivity = sensitivity) }

        val vadPath = cachedAsrPaths?.sileroVadPath ?: return
        viewModelScope.launch {
            asrEngine.updateVadSensitivity(vadPath, sensitivity).onFailure { err ->
                Log.e(TAG, "Failed to update VAD sensitivity", err)
            }
        }
    }

    fun cycleMicSensitivity() {
        setMicSensitivity(_uiState.value.micSensitivity.next())
    }

    fun setFontSize(size: SubtitleFontSize) {
        if (_uiState.value.fontSize == size) return
        prefs.edit().putString(KEY_FONT_SIZE, size.name).apply()
        _uiState.update { it.copy(fontSize = size) }
    }

    fun cycleFontSize() {
        setFontSize(_uiState.value.fontSize.next())
    }

    /**
     * 手動重新翻譯指定字幕卡片（也支援把「純記錄」卡片單獨補翻為目前目標語言）
     */
    fun retryTranslation(entryId: Long) {
        val state = _uiState.value
        val entry = state.entries.firstOrNull { it.id == entryId } ?: return
        if (entry.isTranslating) return

        val effectiveTarget = if (entry.targetLanguage.isRecordOnly) {
            state.lastTranslationTarget.takeUnless { it.isRecordOnly } ?: TargetLanguage.ZH_TW
        } else {
            entry.targetLanguage
        }

        if (!llamaTranslator.isModelLoaded) {
            if (state.llmState is EngineLoadState.Loading) {
                updateEntryTranslation(
                    entryId = entryId,
                    translatedText = "",
                    isTranslating = true,
                    translationFailed = false,
                    newTargetLanguage = effectiveTarget
                )
            } else {
                _uiState.update { it.copy(errorBanner = "尚未載入本地 .gguf 翻譯模型，請先匯入後再翻譯") }
            }
            return
        }

        updateEntryTranslation(
            entryId = entryId,
            translatedText = "",
            isTranslating = true,
            translationFailed = false,
            newTargetLanguage = effectiveTarget
        )
        enqueueTranslationRequest(
            TranslationRequest(
                entryId = entry.id,
                sourceText = entry.sourceText,
                sourceLanguage = entry.sourceLanguage,
                targetLanguage = effectiveTarget,
                isRetry = true
            )
        )
    }

    fun loadLlmModel(modelFile: File) {
        viewModelScope.launch {
            llamaTranslator.cancelCurrentTranslation()
            _uiState.update {
                it.copy(
                    llmState = EngineLoadState.Loading("正在載入 ${modelFile.name} (4 執行緒 CPU)…"),
                    errorBanner = null
                )
            }

            val result = llamaTranslator.loadModel(modelFile, LlamaConfig(threads = 4))
            result.fold(
                onSuccess = {
                    val models = listLocalLlmModels()
                    _uiState.update {
                        it.copy(
                            availableLlmModels = models,
                            activeLlmModelName = modelFile.name,
                            llmState = EngineLoadState.Ready(modelFile.name)
                        )
                    }
                    enqueueUntranslatedEntries()
                },
                onFailure = { err ->
                    Log.e(TAG, "LLM load failed", err)
                    _uiState.update {
                        it.copy(
                            llmState = EngineLoadState.Error("LLM 載入失敗：${err.message}"),
                            activeLlmModelName = null
                        )
                    }
                }
            )
        }
    }

    fun importLlmModelFromUri(uri: Uri) {
        viewModelScope.launch {
            val llmDir = File(appContext.filesDir, LlamaTranslator.DEFAULT_MODEL_DIR).apply { mkdirs() }
            val (displayName, totalBytes) = withContext(Dispatchers.IO) { queryUriMetadata(uri) }
            val safeName = displayName.takeIf { it.endsWith(".gguf", ignoreCase = true) }
                ?: if (displayName.isNotBlank()) "$displayName.gguf" else LlamaTranslator.DEFAULT_MODEL_FILENAME

            val destFile = File(llmDir, safeName)
            val tempFile = File(llmDir, "$safeName.importing")

            _uiState.update {
                it.copy(
                    llmState = EngineLoadState.Loading("正在匯入 $safeName…", progress = 0f),
                    errorBanner = null
                )
            }

            val copyResult = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buf = ByteArray(COPY_BUFFER_SIZE)
                            var copied = 0L
                            var lastReportedPercent = -1
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                copied += read
                                if (totalBytes > 0L) {
                                    val percent = ((copied * 100) / totalBytes).toInt().coerceIn(0, 100)
                                    if (percent != lastReportedPercent) {
                                        lastReportedPercent = percent
                                        _uiState.update {
                                            it.copy(
                                                llmState = EngineLoadState.Loading(
                                                    message = "匯入模型中 ($percent%)：$safeName",
                                                    progress = percent / 100f
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            output.flush()
                        }
                    } ?: error("無法開啟選取的檔案")

                    if (destFile.exists()) destFile.delete()
                    check(tempFile.renameTo(destFile)) { "無法儲存匯入的模型檔案" }
                    destFile
                }.onFailure {
                    tempFile.delete()
                }
            }

            copyResult.fold(
                onSuccess = { savedFile -> loadLlmModel(savedFile) },
                onFailure = { err ->
                    Log.e(TAG, "Import GGUF failed", err)
                    _uiState.update {
                        it.copy(llmState = EngineLoadState.Error("模型匯入失敗：${err.message}"))
                    }
                }
            )
        }
    }

    fun startListening() {
        if (_uiState.value.isListening) return
        if (!asrEngine.isInitialized) {
            _uiState.update { it.copy(errorBanner = "ASR 引擎尚未準備完成，請稍候") }
            return
        }

        asrEngine.resetSession()
        _uiState.update {
            it.copy(
                isListening = true,
                currentDraftText = "",
                errorBanner = null
            )
        }

        val audioChannel = Channel<FloatArray>(AUDIO_CHANNEL_CAPACITY)

        audioProducerJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                audioCaptureManager.captureAudioFlow(
                    getSensitivity = { _uiState.value.micSensitivity },
                    onAudioSourceSelected = { source ->
                        _uiState.update { it.copy(activeAudioSource = source) }
                    },
                    onMeterUpdated = { meter ->
                        _audioMeter.value = meter
                    }
                ).collect { chunk ->
                    audioChannel.trySend(chunk)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Audio capture error", e)
                _audioMeter.value = AudioMeterState()
                _uiState.update {
                    it.copy(
                        isListening = false,
                        isSpeechDetected = false,
                        errorBanner = "錄音錯誤：${e.message}"
                    )
                }
            } finally {
                audioChannel.close()
            }
        }

        asrConsumerJob = viewModelScope.launch(Dispatchers.IO) {
            val batch = ArrayList<FloatArray>(16)
            try {
                for (firstChunk in audioChannel) {
                    batch.clear()
                    batch.add(firstChunk)
                    while (true) {
                        val next = audioChannel.tryReceive().getOrNull() ?: break
                        batch.add(next)
                    }

                    asrEngine.processAudioChunks(
                        chunks = batch,
                        onSpeechStateChanged = { speaking ->
                            if (_uiState.value.isSpeechDetected != speaking) {
                                _uiState.update { it.copy(isSpeechDetected = speaking) }
                            }
                        },
                        onDraftUpdated = { draft ->
                            _uiState.update { it.copy(currentDraftText = draft) }
                        },
                        onSentenceFinalized = { finalResult ->
                            handleFinalizedSentence(finalResult)
                        }
                    )
                }

                asrEngine.flushRemaining(
                    onDraftCleared = {
                        _uiState.update { it.copy(currentDraftText = "") }
                    },
                    onSentenceFinalized = { finalResult ->
                        handleFinalizedSentence(finalResult)
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "ASR processing error", e)
                _uiState.update {
                    it.copy(errorBanner = "語音辨識發生錯誤：${e.message}")
                }
            } finally {
                _audioMeter.value = AudioMeterState()
                _uiState.update {
                    it.copy(
                        isListening = false,
                        isSpeechDetected = false,
                        currentDraftText = ""
                    )
                }
            }
        }
    }

    fun stopListening() {
        if (!_uiState.value.isListening && audioProducerJob == null) return
        audioProducerJob?.cancel()
        audioProducerJob = null
        _uiState.update { it.copy(isListening = false) }
    }

    private suspend fun stopListeningAndAwait() {
        audioProducerJob?.cancel()
        audioProducerJob = null
        asrConsumerJob?.join()
        asrConsumerJob = null
        _uiState.update { it.copy(isListening = false, currentDraftText = "") }
    }

    fun clearSubtitles() {
        llamaTranslator.cancelCurrentTranslation()
        while (translationQueue.tryReceive().isSuccess) {
            // 排空尚未開始的翻譯請求
        }
        pendingTranslations.set(0)
        viewModelScope.launch(llamaTranslator.llmDispatcher) {
            recentContextHistory.clear()
        }
        asrEngine.resetSession()
        _uiState.update {
            it.copy(
                currentDraftText = "",
                entries = emptyList(),
                pendingTranslationCount = 0,
                errorBanner = null
            )
        }
    }

    fun dismissErrorBanner() {
        _uiState.update { it.copy(errorBanner = null) }
    }

    /**
     * 格式化單筆卡片文字（供單句一鍵複製）
     */
    fun formatSingleEntry(entry: SubtitleEntry): String {
        return if (entry.isRecordOnly || entry.translatedText.isBlank()) {
            entry.sourceText
        } else {
            "${entry.sourceText}\n${entry.translatedText}"
        }
    }

    /**
     * 格式化逐字稿（支援全部或「已選卡片」、支援雙語／僅原文／僅譯文與是否含時間戳）
     */
    fun buildFormattedTranscript(
        selectedIds: Set<Long>? = null,
        contentOption: ExportContentOption = ExportContentOption.BILINGUAL,
        includeTimestamps: Boolean = true
    ): String {
        val sourceList = _uiState.value.entries.let { list ->
            if (selectedIds == null) list else list.filter { it.id in selectedIds }
        }
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        return buildString {
            var writtenCount = 0
            sourceList.forEach { entry ->
                val block = when (contentOption) {
                    ExportContentOption.SOURCE_ONLY -> {
                        if (includeTimestamps) {
                            "[${formatter.format(Date(entry.timestampMs))}] (${entry.sourceLanguage.shortCode}) ${entry.sourceText}"
                        } else {
                            entry.sourceText
                        }
                    }
                    ExportContentOption.TRANSLATION_ONLY -> {
                        val trans = entry.translatedText.trim()
                        if (trans.isEmpty()) {
                            ""
                        } else if (includeTimestamps) {
                            "[${formatter.format(Date(entry.timestampMs))}] (${entry.targetLanguage.shortCode}) $trans"
                        } else {
                            trans
                        }
                    }
                    ExportContentOption.BILINGUAL -> {
                        buildString {
                            if (includeTimestamps) {
                                append("[").append(formatter.format(Date(entry.timestampMs)))
                                    .append("] (").append(entry.directionBadge).append(")\n")
                            }
                            if (entry.isRecordOnly) {
                                append(entry.sourceText)
                            } else {
                                append(entry.sourceLanguage.shortCode).append(": ").append(entry.sourceText)
                                if (entry.translatedText.isNotBlank()) {
                                    append("\n").append(entry.targetLanguage.shortCode).append(": ").append(entry.translatedText)
                                }
                            }
                        }
                    }
                }

                if (block.isNotBlank()) {
                    if (writtenCount > 0) {
                        append(if (contentOption == ExportContentOption.BILINGUAL) "\n\n" else "\n")
                    }
                    append(block)
                    writtenCount++
                }
            }
        }
    }

    private fun resolveTargetForSentence(spoken: SpokenLanguage): TargetLanguage {
        val state = _uiState.value
        val configuredTarget = state.targetLanguage
        if (configuredTarget.isRecordOnly) {
            return TargetLanguage.NONE
        }

        if (state.effectiveBidirectional) {
            return if (configuredTarget.matchesSpoken(spoken)) {
                // 使用者說的是目標語言（例如目標設為繁中，現在說中文）→ 自動翻給對方語言
                val pairedOther = state.sourceLanguage.toTargetLanguageOrNull()
                if (pairedOther != null && !pairedOther.matchesSpoken(spoken)) {
                    pairedOther
                } else {
                    lastForeignTarget.takeUnless { it.matchesSpoken(spoken) } ?: TargetLanguage.EN
                }
            } else {
                // 對方說的外語 → 翻成目標語言，並記住對方語種供下輪自動互譯
                val spokenAsTarget = spoken.toTargetLanguage()
                if (!spokenAsTarget.matchesSpoken(spoken) || !configuredTarget.matchesSpoken(spoken)) {
                    if (spoken != SpokenLanguage.YUE || !configuredTarget.matchesSpoken(SpokenLanguage.ZH)) {
                        lastForeignTarget = spokenAsTarget
                    }
                }
                configuredTarget
            }
        }

        // 單向模式：同語種不重複送 LLM 浪費算力（例如 EN→EN、JA→JA、KO→KO、ZH→簡中；保留 中→繁中 與 粵→繁／簡中）
        if (configuredTarget.matchesSpoken(spoken)) {
            val allowScriptConversion = state.sourceLanguage == SourceLanguageOption.ZH &&
                spoken == SpokenLanguage.ZH &&
                configuredTarget == TargetLanguage.ZH_TW
            if (!allowScriptConversion) {
                return TargetLanguage.NONE
            }
        }

        return configuredTarget
    }

    private fun handleFinalizedSentence(result: AsrFinalResult) {
        val cleaned = result.text.trim()
        if (cleaned.isEmpty()) return

        val id = entryIdGenerator.getAndIncrement()
        val sentenceTarget = resolveTargetForSentence(result.spokenLanguage)
        val shouldTranslate = !sentenceTarget.isRecordOnly
        val isLlmLoaded = llamaTranslator.isModelLoaded
        val isLlmLoading = _uiState.value.llmState is EngineLoadState.Loading

        val newEntry = SubtitleEntry(
            id = id,
            sourceText = cleaned,
            translatedText = "",
            sourceLanguage = result.spokenLanguage,
            targetLanguage = sentenceTarget,
            isFinalized = true,
            isTranslating = shouldTranslate && (isLlmLoaded || isLlmLoading),
            translationFailed = false
        )

        _uiState.update { state ->
            state.copy(
                currentDraftText = "",
                entries = state.entries + newEntry
            )
        }

        if (shouldTranslate && isLlmLoaded) {
            enqueueTranslationRequest(
                TranslationRequest(
                    entryId = id,
                    sourceText = cleaned,
                    sourceLanguage = result.spokenLanguage,
                    targetLanguage = sentenceTarget
                )
            )
        }
    }

    private fun enqueueTranslationRequest(req: TranslationRequest) {
        if (translationQueue.trySend(req).isSuccess) {
            val count = pendingTranslations.incrementAndGet()
            _uiState.update { it.copy(pendingTranslationCount = count) }
        }
    }

    private fun enqueueUntranslatedEntries() {
        val pending = _uiState.value.entries.filter { !it.isRecordOnly && it.translatedText.isBlank() }
        for (entry in pending) {
            updateEntryTranslation(
                entryId = entry.id,
                translatedText = "",
                isTranslating = true,
                translationFailed = false
            )
            enqueueTranslationRequest(
                TranslationRequest(
                    entryId = entry.id,
                    sourceText = entry.sourceText,
                    sourceLanguage = entry.sourceLanguage,
                    targetLanguage = entry.targetLanguage
                )
            )
        }
    }

    private fun startLlmWorker() {
        llmWorkerJob = viewModelScope.launch(llamaTranslator.llmDispatcher) {
            for (req in translationQueue) {
                try {
                    if (req.targetLanguage.isRecordOnly) {
                        updateEntryTranslation(
                            entryId = req.entryId,
                            translatedText = "",
                            isTranslating = false,
                            translationFailed = false
                        )
                        continue
                    }

                    if (!llamaTranslator.isModelLoaded) {
                        updateEntryTranslation(
                            entryId = req.entryId,
                            translatedText = "",
                            isTranslating = false,
                            translationFailed = false
                        )
                        continue
                    }

                    val currentEntries = _uiState.value.entries
                    val entryIdx = currentEntries.indexOfLast { it.id == req.entryId }
                    if (entryIdx < 0) {
                        continue
                    }

                    val backlogCount = pendingTranslations.get()
                    val isBacklogged = !req.isRetry && backlogCount >= 2

                    // 積壓 >= 2 句時略過前文對照以最大化追趕速度；平常保留最近 1 句維持語境連貫
                    val historySnapshot = when {
                        isBacklogged -> emptyList()
                        req.isRetry -> currentEntries.subList(0, entryIdx)
                            .filter {
                                !it.isRecordOnly &&
                                    it.sourceText.isNotBlank() &&
                                    it.translatedText.isNotBlank() &&
                                    it.targetLanguage == req.targetLanguage
                            }
                            .takeLast(LlamaTranslator.MAX_CONTEXT_PAIRS)
                            .map {
                                ContextPair(
                                    sourceText = it.sourceText,
                                    translatedText = it.translatedText,
                                    sourceLanguage = it.sourceLanguage,
                                    targetLanguage = it.targetLanguage
                                )
                            }
                        else -> recentContextHistory.toList()
                    }

                    var lastStreamUiUpdateMs = 0L
                    val result = llamaTranslator.translateStreaming(
                        sourceText = req.sourceText,
                        sourceLanguage = req.sourceLanguage,
                        targetLanguage = req.targetLanguage,
                        recentHistory = historySnapshot,
                        temperatureOverride = if (req.isRetry) 0.25f else null,
                        allowLeakRetry = !isBacklogged
                    ) { _, accumulated ->
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastStreamUiUpdateMs >= STREAM_UI_THROTTLE_MS) {
                            lastStreamUiUpdateMs = now
                            updateEntryTranslation(
                                entryId = req.entryId,
                                translatedText = accumulated,
                                isTranslating = true,
                                translationFailed = false
                            )
                        }
                    }

                    result.fold(
                        onSuccess = { finalTranslation ->
                            val isEmptyOutput = finalTranslation.isBlank()
                            updateEntryTranslation(
                                entryId = req.entryId,
                                translatedText = finalTranslation,
                                isTranslating = false,
                                translationFailed = isEmptyOutput
                            )
                            if (!isEmptyOutput && !req.isRetry) {
                                recentContextHistory.addLast(
                                    ContextPair(
                                        sourceText = req.sourceText,
                                        translatedText = finalTranslation,
                                        sourceLanguage = req.sourceLanguage,
                                        targetLanguage = req.targetLanguage
                                    )
                                )
                                while (recentContextHistory.size > LlamaTranslator.MAX_CONTEXT_PAIRS) {
                                    recentContextHistory.removeFirst()
                                }
                            }
                        },
                        onFailure = { err ->
                            if (err is CancellationException) {
                                val existing = _uiState.value.entries
                                    .firstOrNull { it.id == req.entryId }?.translatedText.orEmpty()
                                updateEntryTranslation(
                                    entryId = req.entryId,
                                    translatedText = existing,
                                    isTranslating = false,
                                    translationFailed = existing.isBlank()
                                )
                            } else {
                                Log.e(TAG, "Translation failed for entry=${req.entryId}", err)
                                updateEntryTranslation(
                                    entryId = req.entryId,
                                    translatedText = "",
                                    isTranslating = false,
                                    translationFailed = true
                                )
                            }
                        }
                    )
                } finally {
                    val remaining = pendingTranslations.updateAndGet { (it - 1).coerceAtLeast(0) }
                    _uiState.update { it.copy(pendingTranslationCount = remaining) }
                }
            }
        }
    }

    private fun updateEntryTranslation(
        entryId: Long,
        translatedText: String,
        isTranslating: Boolean,
        translationFailed: Boolean = false,
        newTargetLanguage: TargetLanguage? = null
    ) {
        _uiState.update { state ->
            val idx = state.entries.indexOfLast { it.id == entryId }
            if (idx < 0) return@update state
            val updated = state.entries.toMutableList()
            val cur = updated[idx]
            updated[idx] = cur.copy(
                translatedText = translatedText,
                targetLanguage = newTargetLanguage ?: cur.targetLanguage,
                isTranslating = isTranslating,
                translationFailed = translationFailed
            )
            state.copy(entries = updated)
        }
    }

    private fun loadSavedSourceLanguage(): SourceLanguageOption {
        val raw = prefs.getString(KEY_SOURCE_LANG, null) ?: return SourceLanguageOption.EN_PRO
        return runCatching { SourceLanguageOption.valueOf(raw) }.getOrDefault(SourceLanguageOption.EN_PRO)
    }

    private fun loadSavedTargetLanguage(): TargetLanguage {
        val raw = prefs.getString(KEY_TARGET_LANG, null) ?: return TargetLanguage.ZH_TW
        return runCatching { TargetLanguage.valueOf(raw) }.getOrDefault(TargetLanguage.ZH_TW)
    }

    private fun loadSavedLastTranslationTarget(): TargetLanguage {
        val raw = prefs.getString(KEY_LAST_TARGET_LANG, null) ?: return TargetLanguage.ZH_TW
        val parsed = runCatching { TargetLanguage.valueOf(raw) }.getOrDefault(TargetLanguage.ZH_TW)
        return if (parsed.isRecordOnly) TargetLanguage.ZH_TW else parsed
    }

    private fun loadSavedMicSensitivity(): MicSensitivity {
        val raw = prefs.getString(KEY_MIC_SENSITIVITY, null) ?: return MicSensitivity.HIGH
        return runCatching { MicSensitivity.valueOf(raw) }.getOrDefault(MicSensitivity.HIGH)
    }

    private fun loadSavedFontSize(): SubtitleFontSize {
        val raw = prefs.getString(KEY_FONT_SIZE, null) ?: return SubtitleFontSize.COMPACT
        return runCatching { SubtitleFontSize.valueOf(raw) }.getOrDefault(SubtitleFontSize.COMPACT)
    }

    private fun listLocalLlmModels(): List<File> {
        val llmDir = File(appContext.filesDir, LlamaTranslator.DEFAULT_MODEL_DIR)
        if (!llmDir.exists()) return emptyList()
        return llmDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 0L }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            ?: emptyList()
    }

    private fun queryUriMetadata(uri: Uri): Pair<String, Long> {
        var name = ""
        var size = -1L
        appContext.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    override fun onCleared() {
        super.onCleared()
        asrSwitchJob?.cancel()
        audioProducerJob?.cancel()
        asrConsumerJob?.cancel()
        llmWorkerJob?.cancel()
        translationQueue.close()
        asrEngine.close()
        llamaTranslator.close()
    }
}
