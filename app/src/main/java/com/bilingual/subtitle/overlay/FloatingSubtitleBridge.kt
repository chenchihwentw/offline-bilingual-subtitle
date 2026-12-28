package com.bilingual.subtitle.overlay

import android.media.projection.MediaProjection
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 懸浮字幕單句項目（用於滾動式多句歷史字幕列，不會因下一句開始講話而覆蓋舊譯文）
 */
data class FloatingSubtitleItem(
    val id: Long,
    val sourceText: String,
    val translatedText: String,
    val isRecordOnly: Boolean,
    val isTranslating: Boolean
)

/**
 * 懸浮字幕條顯示快照（保留最近多句已定稿字幕＋最底部即時草稿，供背景 ScrollView 連續顯示）
 */
data class FloatingSubtitleSnapshot(
    val modeLabel: String = "",
    val items: List<FloatingSubtitleItem> = emptyList(),
    val currentDraftText: String = "",
    val isSpeechDetected: Boolean = false,
    val isRecordOnly: Boolean = false,
    val freeRemainingSeconds: Int? = null,
    val freeLimitReached: Boolean = false
)

sealed interface OverlayServiceEvent {
    data class MediaProjectionReady(val projection: MediaProjection) : OverlayServiceEvent
    data class ProjectionFailed(val message: String) : OverlayServiceEvent
    data object StopRequested : OverlayServiceEvent
}

/**
 * 進程內橋接器：連接 `SubtitleViewModel`（辨識與翻譯管線）與 `MediaProjectionOverlayService`（前台服務＋懸浮字幕視窗）。
 */
object FloatingSubtitleBridge {
    private val _snapshot = MutableStateFlow(FloatingSubtitleSnapshot())
    val snapshot: StateFlow<FloatingSubtitleSnapshot> = _snapshot.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _localeVersion = MutableStateFlow(0)
    val localeVersion: StateFlow<Int> = _localeVersion.asStateFlow()

    private val _events = MutableSharedFlow<OverlayServiceEvent>(
        replay = 0,
        extraBufferCapacity = 8
    )
    val events: SharedFlow<OverlayServiceEvent> = _events.asSharedFlow()

    fun updateSnapshot(snapshot: FloatingSubtitleSnapshot) {
        _snapshot.value = snapshot
    }

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    fun emitEvent(event: OverlayServiceEvent) {
        _events.tryEmit(event)
    }

    fun notifyLocaleChanged() {
        _localeVersion.value += 1
    }

    fun resetSnapshot() {
        _snapshot.value = FloatingSubtitleSnapshot()
    }
}
