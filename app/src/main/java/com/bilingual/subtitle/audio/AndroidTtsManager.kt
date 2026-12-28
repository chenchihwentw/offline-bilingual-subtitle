package com.bilingual.subtitle.audio

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.bilingual.subtitle.model.SpokenLanguage
import com.bilingual.subtitle.model.TargetLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

sealed interface TtsSpeakResult {
    data object Speaking : TtsSpeakResult
    data class MissingVoiceData(val locale: Locale, val languageLabel: String) : TtsSpeakResult
    data class Error(val message: String) : TtsSpeakResult
}

/**
 * 雙層離線 TTS 朗讀管理器（系統 TTS 優先 + Sherpa-ONNX 本地離線 TTS 自動降級）：
 *
 * 1. 先嘗試 Android 系統內建 TTS（0 MB 額外體積、零載入延遲）。
 * 2. 若裝置缺少該語言系統語音包（例如華為／陸版裝置缺日／韓語，或日／韓裝置缺中文語音），
 *    自動無縫改用已下載的 [SherpaTtsEngine]（Supertonic-3 多語 / 中文 VITS / 韓文 VITS）離線合成播放！
 * 3. 若兩者皆尚未安裝，回傳 [TtsSpeakResult.MissingVoiceData]，由 UI 引導一鍵前往模型管理頁下載離線語音包。
 */
class AndroidTtsManager(context: Context) {

    companion object {
        private const val TAG = "AndroidTtsManager"

        fun localeForTarget(target: TargetLanguage): Locale = when (target) {
            TargetLanguage.ZH_TW -> Locale.forLanguageTag("zh-TW")
            TargetLanguage.ZH_CN -> Locale.forLanguageTag("zh-CN")
            TargetLanguage.EN -> Locale.US
            TargetLanguage.JA -> Locale.JAPAN
            TargetLanguage.KO -> Locale.KOREA
            TargetLanguage.NONE -> Locale.US
        }

        fun localeForSpoken(spoken: SpokenLanguage): Locale = when (spoken) {
            SpokenLanguage.EN -> Locale.US
            SpokenLanguage.ZH -> Locale.forLanguageTag("zh-TW")
            SpokenLanguage.YUE -> Locale.forLanguageTag("zh-HK")
            SpokenLanguage.JA -> Locale.JAPAN
            SpokenLanguage.KO -> Locale.KOREA
        }

        /** 優先開啟系統 TTS 資料安裝頁；若無處理器（如部分 HarmonyOS）可改用 [createOpenTtsSettingsIntent] */
        fun createInstallTtsDataIntent(): Intent =
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        fun createOpenTtsSettingsIntent(): Intent =
            Intent("com.android.settings.TTS_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }

    private val appContext = context.applicationContext
    private val sherpaTts = SherpaTtsEngine(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var tts: TextToSpeech? = null

    @Volatile
    private var isSystemReady = false

    private val _systemSpeaking = MutableStateFlow(false)
    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    init {
        scope.launch {
            combine(_systemSpeaking, sherpaTts.isSpeaking) { sys, local -> sys || local }
                .collect { _isSpeaking.value = it }
        }

        tts = TextToSpeech(appContext) { status ->
            isSystemReady = status == TextToSpeech.SUCCESS
            if (isSystemReady) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _systemSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _systemSpeaking.value = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _systemSpeaking.value = false
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _systemSpeaking.value = false
                    }
                })
            } else {
                Log.w(TAG, "System TextToSpeech init failed with status=$status; will use Sherpa OfflineTts if installed")
            }
        }
    }

    fun speak(text: String, locale: Locale, languageLabel: String): TtsSpeakResult {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return TtsSpeakResult.Error("No text to speak")

        stop()

        // 1. 優先嘗試系統內建離線 TTS（0 MB 體積）
        val engine = tts
        if (engine != null && isSystemReady) {
            val availability = engine.isLanguageAvailable(locale)
            val systemHasVoice = availability != TextToSpeech.LANG_MISSING_DATA &&
                availability != TextToSpeech.LANG_NOT_SUPPORTED
            if (systemHasVoice) {
                val setResult = engine.setLanguage(locale)
                if (setResult != TextToSpeech.LANG_MISSING_DATA &&
                    setResult != TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.setSpeechRate(0.96f)
                    val utteranceId = UUID.randomUUID().toString()
                    val code = engine.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                    if (code == TextToSpeech.SUCCESS) {
                        _systemSpeaking.value = true
                        return TtsSpeakResult.Speaking
                    }
                }
            }
        }

        // 2. 系統缺少該語種（例如缺日／韓／中文）→ 自動無縫降級至本地 Sherpa-ONNX OfflineTts
        if (sherpaTts.speak(cleaned, locale)) {
            Log.i(TAG, "Speaking via local Sherpa OfflineTts for locale=${locale.toLanguageTag()}")
            return TtsSpeakResult.Speaking
        }

        // 3. 兩者皆未安裝：通知 UI 引導下載離線語音包或前往系統設定
        return TtsSpeakResult.MissingVoiceData(locale = locale, languageLabel = languageLabel)
    }

    fun refreshOfflinePacks() {
        sherpaTts.invalidateCache()
    }

    fun stop() {
        runCatching { tts?.stop() }
        _systemSpeaking.value = false
        sherpaTts.stop()
    }

    fun release() {
        stop()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isSystemReady = false
        sherpaTts.release()
        scope.cancel()
    }
}
