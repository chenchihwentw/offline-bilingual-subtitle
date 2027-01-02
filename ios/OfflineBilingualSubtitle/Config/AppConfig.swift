import Foundation

/// 集中管理上架與遠端資源設定（所有外部 URL 集中於此方便替換）
enum AppConfig {
    static let bundleId = "com.chenchihwentw.airtrans"

    /// 一次買斷 Pro（Non-Consumable IAP）Product ID
    static let proProductId = "com.chenchihwentw.airtrans.pro"

    /// 免費版每日累計收音時間上限（10 分鐘 = 600 秒），全功能開放、跨日自動重置
    static let freeDailyLimitSeconds = 600
    static let freeSessionLimitSeconds = freeDailyLimitSeconds

    /// 遠端模型清單 JSON（GitHub Pages 靜態託管，可免送審熱更新下載連結）
    static let remoteModelsJsonURL = URL(string: "https://chenchihwentw.github.io/offline-bilingual-subtitle/models.json")!

    /// 合規靜態頁（App Store / Paywall 必填）
    static let privacyPolicyURL = URL(string: "https://chenchihwentw.github.io/offline-bilingual-subtitle/privacy.html")!
    static let termsOfUseURL = URL(string: "https://chenchihwentw.github.io/offline-bilingual-subtitle/terms.html")!
}
