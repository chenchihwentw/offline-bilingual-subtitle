package com.bilingual.subtitle.config

/**
 * 集中管理上架設定常數（未來更換網域、R2 或正式 Bundle ID 只需修改此檔）
 */
object AppConfig {
    const val PRO_PRODUCT_ID = "com.chenchihwentw.airtrans.pro"

    /** 遠端模型清單 JSON（託管於 GitHub Pages / Cloudflare R2，無須重送審即可更新下載網址） */
    const val REMOTE_MODELS_JSON_URL =
        "https://chenchihwentw.github.io/offline-bilingual-subtitle/models.json"

    const val PRIVACY_POLICY_URL =
        "https://chenchihwentw.github.io/offline-bilingual-subtitle/privacy.html"

    const val TERMS_OF_USE_URL =
        "https://chenchihwentw.github.io/offline-bilingual-subtitle/terms.html"

    /** 免費版每日累計收音／內錄時間上限（10 分鐘 = 600 秒），全功能開放、跨日自動重置 */
    const val FREE_DAILY_LIMIT_SECONDS = 600
    const val FREE_SESSION_LIMIT_SECONDS = FREE_DAILY_LIMIT_SECONDS
}
