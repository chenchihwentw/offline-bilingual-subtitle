import Foundation

/// 統一權限控管（全功能開放 + 免費版每日累計 10 分鐘上限）：
/// - 免費版：開放全部核心與進階功能（含 Hy-MT2 / Qwen3.5 大模型、SRT / TXT 匯出、全屏朗讀與原文編輯），
///   僅限制每日累計收音總時長 10 分鐘（600 秒），當地時間跨日 00:00 自動重置。
/// - Pro 一次買斷：永久解除每日時長上限。
enum ProGate {
    static let freeDailyLimitSeconds = AppConfig.freeDailyLimitSeconds

    private enum Key {
        static let date = "pro_daily_quota_date"
        static let usedSeconds = "pro_daily_quota_used_seconds"
    }

    private static let dayFormatter: DateFormatter = {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyy-MM-dd"
        return df
    }()

    /// 全功能開放：SRT / TXT 字幕檔匯出對免費版與 Pro 均開放
    static func canExportSubtitleFile(isPro: Bool) -> Bool {
        true
    }

    /// 全功能開放：所有本機與雲端 GGUF 翻譯模型對免費版與 Pro 均開放
    static func canUseLlmModel(url: URL, fileSizeBytes: Int64, isPro: Bool) -> Bool {
        true
    }

    static func isProOnlyModelName(_ fileName: String, sizeBytes: Int64 = 0) -> Bool {
        false
    }

    static func todayKey(now: Date = Date()) -> String {
        dayFormatter.string(from: now)
    }

    static func getDailyUsedSeconds(defaults: UserDefaults = .standard, now: Date = Date()) -> Int {
        let today = todayKey(now: now)
        if defaults.string(forKey: Key.date) != today {
            defaults.set(today, forKey: Key.date)
            defaults.set(0, forKey: Key.usedSeconds)
            return 0
        }
        return max(0, defaults.integer(forKey: Key.usedSeconds))
    }

    @discardableResult
    static func recordUsageSeconds(
        _ deltaSeconds: Int = 1,
        defaults: UserDefaults = .standard,
        now: Date = Date()
    ) -> Int {
        guard deltaSeconds > 0 else { return getDailyUsedSeconds(defaults: defaults, now: now) }
        let today = todayKey(now: now)
        let current = defaults.string(forKey: Key.date) == today
            ? max(0, defaults.integer(forKey: Key.usedSeconds))
            : 0
        let next = min(freeDailyLimitSeconds * 24, current + deltaSeconds)
        defaults.set(today, forKey: Key.date)
        defaults.set(next, forKey: Key.usedSeconds)
        return next
    }

    static func resetDailyUsage(defaults: UserDefaults = .standard, now: Date = Date()) {
        defaults.set(todayKey(now: now), forKey: Key.date)
        defaults.set(0, forKey: Key.usedSeconds)
    }

    static func hasReachedDailyFreeLimit(usedSeconds: Int, isPro: Bool) -> Bool {
        if isPro { return false }
        return usedSeconds >= freeDailyLimitSeconds
    }

    static func remainingDailyFreeSeconds(usedSeconds: Int, isPro: Bool) -> Int? {
        if isPro { return nil }
        return max(0, freeDailyLimitSeconds - usedSeconds)
    }
}
