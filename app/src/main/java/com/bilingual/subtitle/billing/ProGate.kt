package com.bilingual.subtitle.billing

import android.content.Context
import com.bilingual.subtitle.config.AppConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 統一權限控管（全功能開放 + 免費版每日累計 10 分鐘上限）：
 * - 免費版：開放全部核心與進階功能（含 Hy-MT2 / Qwen3.5 大模型、手機內錄懸浮字幕、SRT / TXT 匯出、全屏朗讀與原文編輯），
 *   僅限制每日累計收音／內錄總時長 10 分鐘（600 秒），當地時間跨日 00:00 自動重置。
 * - Pro 一次買斷：永久解除每日時長上限。
 */
object ProGate {

    const val FREE_DAILY_LIMIT_SECONDS: Int = AppConfig.FREE_DAILY_LIMIT_SECONDS
    private const val PREFS_NAME = "pro_daily_quota_prefs"
    private const val KEY_DATE = "quota_date"
    private const val KEY_USED_SECONDS = "quota_used_seconds"

    /** 全功能開放：SRT / TXT 字幕檔匯出對免費版與 Pro 均開放 */
    fun canExportSubtitleFile(isPro: Boolean): Boolean = true

    /** 全功能開放：所有本機與雲端 GGUF 翻譯模型對免費版與 Pro 均開放 */
    fun canUseLlmModel(modelFile: File, isPro: Boolean): Boolean = true

    fun isProOnlyModelName(fileName: String, sizeBytes: Long = 0L): Boolean = false

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun getDailyUsedSeconds(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        val savedDate = prefs.getString(KEY_DATE, null)
        if (savedDate != today) {
            prefs.edit().putString(KEY_DATE, today).putInt(KEY_USED_SECONDS, 0).apply()
            return 0
        }
        return prefs.getInt(KEY_USED_SECONDS, 0).coerceAtLeast(0)
    }

    /** 累加當日已使用秒數，並回傳累加後的當日總秒數 */
    fun recordUsageSeconds(context: Context, deltaSeconds: Int = 1): Int {
        if (deltaSeconds <= 0) return getDailyUsedSeconds(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        val current = if (prefs.getString(KEY_DATE, null) == today) {
            prefs.getInt(KEY_USED_SECONDS, 0).coerceAtLeast(0)
        } else {
            0
        }
        val next = (current + deltaSeconds).coerceAtMost(FREE_DAILY_LIMIT_SECONDS * 24)
        prefs.edit().putString(KEY_DATE, today).putInt(KEY_USED_SECONDS, next).apply()
        return next
    }

    fun resetDailyUsage(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_DATE, todayKey()).putInt(KEY_USED_SECONDS, 0).apply()
    }

    fun hasReachedDailyFreeLimit(usedSeconds: Int, isPro: Boolean): Boolean {
        if (isPro) return false
        return usedSeconds >= FREE_DAILY_LIMIT_SECONDS
    }

    fun remainingDailyFreeSeconds(usedSeconds: Int, isPro: Boolean): Int? {
        if (isPro) return null
        return (FREE_DAILY_LIMIT_SECONDS - usedSeconds).coerceAtLeast(0)
    }
}
