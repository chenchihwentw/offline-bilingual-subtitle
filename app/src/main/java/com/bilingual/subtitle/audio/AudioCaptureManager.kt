package com.bilingual.subtitle.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.bilingual.subtitle.model.MicSensitivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 音訊來源模式：外部麥克風（現場對話） vs 手機內部聲音（看影片／聽 Podcast，自動開啟懸浮字幕）
 */
enum class AudioInputMode {
    MICROPHONE,
    INTERNAL_AUDIO
}

/**
 * 實際成功啟用的音源類型（供 UI 顯示目前收音狀態）
 */
enum class ActiveAudioSource(val label: String) {
    UNPROCESSED("UNPROCESSED"),
    VOICE_RECOGNITION("VOICE_RECOGNITION"),
    MIC("MIC"),
    INTERNAL_AUDIO("INTERNAL")
}

/**
 * 即時收音能量指標（供 UI 音量條與靜音異常偵測使用）
 */
data class AudioMeterState(
    /** 正規化音量 0.0f..1.0f（對應約 -60dB .. -6dB） */
    val level: Float = 0f,
    /** 當前 dBFS 估值 */
    val db: Float = -60f,
    /** true 表示連續收到全 0 數位靜音（常見於模擬器未開啟主機麥克風或 HAL 異常） */
    val isDeadSilent: Boolean = false
)

/**
 * 音訊採集管理器：
 * - 固定採樣率 16000 Hz、單聲道 (CHANNEL_IN_MONO)、PCM 16-bit (ENCODING_PCM_16BIT)
 * - 優先嘗試 UNPROCESSED -> 降級 VOICE_RECOGNITION -> 降級 MIC
 * - 內建執行期「全零靜音自動降級」：若 UNPROCESSED 雖初始化成功卻連續約 0.8 秒輸出全 0，
 *   自動釋放並切換至 VOICE_RECOGNITION / MIC（解決部分華為 HarmonyOS 與 Android 模擬器 HAL 靜音問題）
 */
class AudioCaptureManager {

    companion object {
        private const val TAG = "AudioCaptureManager"
        const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT

        /** 每次讀取 64ms（1024 samples = 2 個 Silero VAD 512-sample 視窗） */
        private const val CHUNK_SAMPLES = 1024
        private const val PCM16_SCALE = 1.0f / 32768.0f

        /** 連續 12 個 chunk（約 0.77 秒）全為 0 視為音源靜音失效，觸發降級 */
        private const val ZERO_CHUNKS_FOR_FALLBACK = 12

        /** 即使全部音源皆降級後仍連續 24 個 chunk（約 1.5 秒）全為 0，通知 UI 顯示麥克風無訊號警告 */
        private const val ZERO_CHUNKS_FOR_DEAD_ALERT = 24

        /** 軟限幅起始點（約 -3.7 dBFS），以下完全線性，小音量保留完整增益、大音量平滑壓縮不破音 */
        private const val SOFT_LIMIT_KNEE = 0.65f

        private val SOURCE_CANDIDATES = listOf(
            MediaRecorder.AudioSource.UNPROCESSED to ActiveAudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION to ActiveAudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC to ActiveAudioSource.MIC
        )
    }

    /**
     * 啟動即時錄音串流，持續發送正規化後的 FloatArray [-1.0f, 1.0f]
     */
    @SuppressLint("MissingPermission")
    fun captureAudioFlow(
        getSensitivity: () -> MicSensitivity = { MicSensitivity.HIGH },
        onAudioSourceSelected: (ActiveAudioSource) -> Unit = {},
        onMeterUpdated: (AudioMeterState) -> Unit = {}
    ): Flow<FloatArray> = flow {
        val minBufBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        check(minBufBytes != AudioRecord.ERROR && minBufBytes != AudioRecord.ERROR_BAD_VALUE) {
            "裝置不支援 16kHz MONO PCM_16BIT 錄音格式"
        }

        val bufferSizeBytes = max(minBufBytes * 4, SAMPLE_RATE * 2 / 2)
        val shortBuffer = ShortArray(CHUNK_SAMPLES)

        var candidateIndex = 0
        var activeRecorder: AudioRecord? = null
        var activeSource: ActiveAudioSource? = null

        try {
            while (currentCoroutineContext().isActive) {
                val (recorder, source, usedIndex) = createRecorderFromIndex(candidateIndex, bufferSizeBytes)
                activeRecorder = recorder
                activeSource = source
                candidateIndex = usedIndex
                onAudioSourceSelected(source)
                Log.i(TAG, "AudioRecord started with source=${source.name}, bufferBytes=$bufferSizeBytes")

                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "AudioRecord 無法進入錄音狀態 (${source.name})"
                }

                var consecutiveZeroChunks = 0
                var hasEverSeenNonZero = false
                var shouldFallbackToNextSource = false
                var chunkCounter = 0

                while (currentCoroutineContext().isActive) {
                    val readCount = recorder.read(
                        shortBuffer,
                        0,
                        shortBuffer.size,
                        AudioRecord.READ_BLOCKING
                    )

                    if (readCount == 0) continue
                    if (readCount < 0) {
                        Log.w(TAG, "AudioRecord.read returned error code: $readCount")
                        break
                    }

                    // 依目前靈敏度給予線性增益（華為 UNPROCESSED 原始電平偏低，預設 4.5x / +13dB），
                    // 大音量以 tanh 軟限幅平滑壓縮，小音量維持線性以提升 Silero VAD 與 ASR 捕捉能力
                    val sensitivity = getSensitivity()
                    val gain = if (source == ActiveAudioSource.UNPROCESSED) {
                        sensitivity.unprocessedGain
                    } else {
                        sensitivity.processedGain
                    }
                    val floatChunk = FloatArray(readCount)
                    var sumSqEffective = 0.0
                    var rawPeak = 0f
                    for (i in 0 until readCount) {
                        val raw = shortBuffer[i] * PCM16_SCALE
                        val boosted = if (gain == 1.0f) raw else softLimit(raw * gain)
                        floatChunk[i] = boosted
                        sumSqEffective += boosted * boosted
                        val a = abs(raw)
                        if (a > rawPeak) rawPeak = a
                    }

                    val rms = sqrt(sumSqEffective / readCount).toFloat()
                    val db = if (rms > 1e-6f) (20.0 * log10(rms.toDouble())).toFloat() else -60f
                    val normalizedLevel = ((db + 60f) / 54f).coerceIn(0f, 1f)

                    if (rawPeak > 1e-5f) {
                        hasEverSeenNonZero = true
                        consecutiveZeroChunks = 0
                    } else {
                        consecutiveZeroChunks++
                    }

                    chunkCounter++
                    if (chunkCounter % 32 == 0) {
                        Log.d(
                            TAG,
                            "Mic[${source.name}/${sensitivity.name}] rms=${"%.5f".format(rms)} rawPeak=${"%.5f".format(rawPeak)} db=${"%.1f".format(db)} zeroChunks=$consecutiveZeroChunks"
                        )
                    }

                    // 若尚未收到任何有效音訊，且連續 ~0.77 秒皆為全 0，自動嘗試下一個音源（UNPROCESSED -> VOICE_RECOGNITION -> MIC）
                    if (!hasEverSeenNonZero &&
                        consecutiveZeroChunks >= ZERO_CHUNKS_FOR_FALLBACK &&
                        candidateIndex + 1 < SOURCE_CANDIDATES.size
                    ) {
                        Log.w(
                            TAG,
                            "AudioSource ${source.name} returned pure zeros for $consecutiveZeroChunks chunks; falling back to next source"
                        )
                        shouldFallbackToNextSource = true
                        break
                    }

                    val isDeadSilent = !hasEverSeenNonZero && consecutiveZeroChunks >= ZERO_CHUNKS_FOR_DEAD_ALERT
                    onMeterUpdated(
                        AudioMeterState(
                            level = normalizedLevel,
                            db = db,
                            isDeadSilent = isDeadSilent
                        )
                    )

                    emit(floatChunk)
                }

                releaseRecorder(recorder)
                activeRecorder = null

                if (shouldFallbackToNextSource) {
                    candidateIndex++
                } else {
                    break
                }
            }
        } finally {
            activeRecorder?.let { releaseRecorder(it) }
            onMeterUpdated(AudioMeterState())
            Log.i(TAG, "AudioRecord session ended (lastSource=${activeSource?.name})")
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Android 10+ (API 29+) 手機內部音訊即時擷取（AudioPlaybackCapture）：
     * - 直接抓取系統媒體音訊（YouTube、瀏覽器影片、Podcast、線上課程、遊戲等），不經麥克風且戴耳機也可用
     * - 數位內錄訊號本身電平充足，使用 1.15x 輕微正規化＋tanh 軟限幅，避免過載失真
     * - 受 DRM 保護（如 Netflix / Disney+ / Spotify）或系統通話 App 會依 Android 規範回傳靜音
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    fun captureInternalAudioFlow(
        mediaProjection: MediaProjection,
        onAudioSourceSelected: (ActiveAudioSource) -> Unit = {},
        onMeterUpdated: (AudioMeterState) -> Unit = {}
    ): Flow<FloatArray> = flow {
        val minBufBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        check(minBufBytes != AudioRecord.ERROR && minBufBytes != AudioRecord.ERROR_BAD_VALUE) {
            "裝置不支援 16kHz MONO PCM_16BIT 內部音訊擷取"
        }

        val bufferSizeBytes = max(minBufBytes * 4, SAMPLE_RATE * 2 / 2)
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AUDIO_FORMAT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .build()

        val recorder = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSizeBytes)
            .setAudioPlaybackCaptureConfig(captureConfig)
            .build()

        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            "無法初始化手機內部音訊擷取（AudioPlaybackCapture）"
        }

        val shortBuffer = ShortArray(CHUNK_SAMPLES)
        onAudioSourceSelected(ActiveAudioSource.INTERNAL_AUDIO)

        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "無法啟動手機內部音訊擷取"
            }
            Log.i(TAG, "Internal audio capture started (16kHz MONO, bufferBytes=$bufferSizeBytes)")

            var chunkCounter = 0
            while (currentCoroutineContext().isActive) {
                val readCount = recorder.read(
                    shortBuffer,
                    0,
                    shortBuffer.size,
                    AudioRecord.READ_BLOCKING
                )
                if (readCount == 0) continue
                if (readCount < 0) {
                    Log.w(TAG, "Internal AudioRecord.read returned error code: $readCount")
                    break
                }

                val floatChunk = FloatArray(readCount)
                var sumSq = 0.0
                for (i in 0 until readCount) {
                    val raw = shortBuffer[i] * PCM16_SCALE
                    val sample = softLimit(raw * 1.15f)
                    floatChunk[i] = sample
                    sumSq += sample * sample
                }

                val rms = sqrt(sumSq / readCount).toFloat()
                val db = if (rms > 1e-6f) (20.0 * log10(rms.toDouble())).toFloat() else -60f
                val normalizedLevel = ((db + 60f) / 54f).coerceIn(0f, 1f)

                chunkCounter++
                if (chunkCounter % 48 == 0) {
                    Log.d(TAG, "InternalAudio rms=${"%.5f".format(rms)} db=${"%.1f".format(db)}")
                }

                onMeterUpdated(
                    AudioMeterState(
                        level = normalizedLevel,
                        db = db,
                        isDeadSilent = false
                    )
                )
                emit(floatChunk)
            }
        } finally {
            releaseRecorder(recorder)
            onMeterUpdated(AudioMeterState())
            Log.i(TAG, "Internal audio capture session ended")
        }
    }.flowOn(Dispatchers.IO)

    /**
     * 軟限幅：|x| <= SOFT_LIMIT_KNEE 時完全線性（增益不變），超過後以 tanh 平滑壓縮，
     * 輸出永遠落在 (-1, 1) 之內，且在 knee 處連續、斜率為 1。
     */
    private fun softLimit(x: Float): Float {
        val a = abs(x)
        if (a <= SOFT_LIMIT_KNEE) return x
        val headroom = 1.0f - SOFT_LIMIT_KNEE
        val compressed = SOFT_LIMIT_KNEE + headroom * tanh((a - SOFT_LIMIT_KNEE) / headroom)
        return if (x < 0f) -compressed else compressed
    }

    private fun releaseRecorder(recorder: AudioRecord) {
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Error stopping AudioRecord", e)
        }
        recorder.release()
        Log.i(TAG, "AudioRecord released")
    }

    @SuppressLint("MissingPermission")
    private fun createRecorderFromIndex(
        startIndex: Int,
        bufferSizeBytes: Int
    ): Triple<AudioRecord, ActiveAudioSource, Int> {
        var lastError: Throwable? = null
        for (idx in startIndex until SOURCE_CANDIDATES.size) {
            val (sourceId, sourceEnum) = SOURCE_CANDIDATES[idx]
            var candidate: AudioRecord? = null
            try {
                candidate = AudioRecord(
                    sourceId,
                    SAMPLE_RATE,
                    CHANNEL_CONFIG,
                    AUDIO_FORMAT,
                    bufferSizeBytes
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return Triple(candidate, sourceEnum, idx)
                }
                Log.w(TAG, "AudioSource ${sourceEnum.name} failed to initialize, trying fallback...")
                candidate.release()
            } catch (e: Throwable) {
                Log.w(TAG, "AudioSource ${sourceEnum.name} threw exception, trying fallback...", e)
                lastError = e
                candidate?.release()
            }
        }

        throw IllegalStateException("無法初始化麥克風（UNPROCESSED / VOICE_RECOGNITION / MIC 皆失敗）", lastError)
    }
}
