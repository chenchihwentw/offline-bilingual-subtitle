import Foundation
import SwiftUI

/// App 介面語言（支援繁中、簡中、英、日、韓；其他系統語言預設回退繁體中文）
enum UILanguage: String, CaseIterable, Identifiable {
    case zhHant = "zh-Hant"
    case zhHans = "zh-Hans"
    case en = "en"
    case ja = "ja"
    case ko = "ko"

    var id: String { rawValue }
    var locale: Locale { Locale(identifier: rawValue) }

    /// 語言選單裡各語言用自己的寫法（iOS／Android 慣例：切到看不懂的語言時也找得回來）
    var endonym: String {
        switch self {
        case .zhHant: return "繁體中文"
        case .zhHans: return "简体中文"
        case .en: return "English"
        case .ja: return "日本語"
        case .ko: return "한국어"
        }
    }
}

/// 介面語言設定：預設跟隨系統，也可在 App 內自選
enum UILanguagePreference: String, CaseIterable, Identifiable {
    case system
    case zhHant = "zh-Hant"
    case zhHans = "zh-Hans"
    case en
    case ja
    case ko

    var id: String { rawValue }

    var fixedLanguage: UILanguage? {
        switch self {
        case .system: return nil
        case .zhHant: return .zhHant
        case .zhHans: return .zhHans
        case .en: return .en
        case .ja: return .ja
        case .ko: return .ko
        }
    }
}

/// 中文用字：簡體或繁體（台灣標準）
enum ChineseScript: String {
    case hans
    case hant

    var locale: Locale { Locale(identifier: self == .hans ? "zh-Hans" : "zh-Hant") }
}

/// 「譯文」設定：App 產生的中文（語音辨識結果與譯文）要用簡體還是繁體
enum ChineseScriptPreference: String, CaseIterable, Identifiable {
    case auto
    case hans
    case hant

    var id: String { rawValue }
}

/// 舊版翻譯方向啟動參數（供既有 UI 測試相容映射）
enum TranslationDirectionPreference: String, CaseIterable, Identifiable {
    case zhToEn
    case enToZh
    case auto

    var id: String { rawValue }
}

/// 英文辨識方式：準確優先（Moonshine，需另外放模型）或速度優先（SenseVoice）
enum EnglishRecognitionPreference: String, CaseIterable, Identifiable {
    case accuracy
    case speed

    var id: String { rawValue }
}

/// 字幕字級（預設緊湊小字，減少直式螢幕折行）
enum CaptionSize: String, CaseIterable, Identifiable {
    case small
    case medium
    case large

    var id: String { rawValue }

    /// 譯文字級（pt）；原文固定比譯文小
    var translationPointSize: CGFloat {
        switch self {
        case .small: return 16
        case .medium: return 19
        case .large: return 23
        }
    }

    var sourcePointSize: CGFloat {
        switch self {
        case .small: return 14
        case .medium: return 16
        case .large: return 19
        }
    }

    var next: CaptionSize {
        switch self {
        case .small: return .medium
        case .medium: return .large
        case .large: return .small
        }
    }
}

/// 語言規則（純函式，方便單元測試）
enum LanguageResolver {
    /// 語言代碼 → 介面語言：繁中 / 簡中 / 英文 / 日文 / 韓文，其餘預設回退繁體中文
    static func uiLanguage(forIdentifier identifier: String) -> UILanguage {
        let parts = identifier.lowercased().replacingOccurrences(of: "_", with: "-")
            .split(separator: "-").map(String.init)
        guard let language = parts.first else { return .zhHant }
        switch language {
        case "zh", "yue":
            if parts.contains("hant") { return .zhHant }
            if parts.contains("hans") { return .zhHans }
            if language == "yue" { return .zhHant }
            if parts.contains(where: { ["tw", "hk", "mo"].contains($0) }) { return .zhHant }
            return .zhHans
        case "en":
            return .en
        case "ja":
            return .ja
        case "ko":
            return .ko
        default:
            return .zhHant
        }
    }

    /// 跟隨系統時的介面語言：先看手機第一偏好語言，若屬 5 種支援語系則直接使用，否則參照 Bundle 本地化並回退繁中
    static func systemUILanguage(
        preferredLocalizations: [String] = Bundle.main.preferredLocalizations,
        preferredLanguages: [String] = Locale.preferredLanguages
    ) -> UILanguage {
        if let first = preferredLanguages.first {
            let parts = first.lowercased().replacingOccurrences(of: "_", with: "-")
                .split(separator: "-").map(String.init)
            if let lang = parts.first, ["zh", "yue", "en", "ja", "ko"].contains(lang) {
                return uiLanguage(forIdentifier: first)
            }
        }
        return uiLanguage(forIdentifier: preferredLocalizations.first ?? "zh-Hant")
    }

    /// 手機偏好語言清單裡第一個中文的寫法；清單裡沒有中文則為 nil
    static func systemChineseScript(preferredLanguages: [String] = Locale.preferredLanguages) -> ChineseScript? {
        for identifier in preferredLanguages {
            let parts = identifier.lowercased().replacingOccurrences(of: "_", with: "-")
                .split(separator: "-").map(String.init)
            guard let lang = parts.first, lang == "zh" || lang == "yue" else { continue }
            switch uiLanguage(forIdentifier: identifier) {
            case .zhHans: return .hans
            case .zhHant: return .hant
            default: continue
            }
        }
        return nil
    }

    static func uiLanguage(preference: UILanguagePreference, system: UILanguage) -> UILanguage {
        preference.fixedLanguage ?? system
    }

    /// 「譯文：自動」：中文介面跟介面；非中文介面看手機語言清單裡的中文；都沒有中文就用繁體
    static func chineseScript(
        preference: ChineseScriptPreference,
        uiLanguage: UILanguage,
        systemChinese: ChineseScript?
    ) -> ChineseScript {
        switch preference {
        case .hans: return .hans
        case .hant: return .hant
        case .auto:
            switch uiLanguage {
            case .zhHans: return .hans
            case .zhHant: return .hant
            case .en, .ja, .ko: return systemChinese ?? .hant
            }
        }
    }
}

/// 使用者設定（存在 UserDefaults）。測試可用啟動參數覆寫，例如 `-uiLanguage zh-Hans`
@MainActor
final class AppSettings: ObservableObject {
    enum Key {
        static let uiLanguage = "uiLanguage"
        static let appLanguage = "appLanguage"
        static let chineseScript = "chineseScript"
        static let direction = "translationDirection"
        static let sourceLanguage = "sourceLanguage"
        static let targetLanguage = "targetLanguage"
        static let lastTranslationTarget = "lastTranslationTarget"
        static let isBidirectional = "isBidirectional"
        static let englishRecognition = "englishRecognition"
        static let micSensitivity = "micSensitivity"
        static let captionSize = "captionSize"
        static let audioInputMode = "audioInputMode"
        static let pipTranslationOnly = "pipTranslationOnly"
    }

    private let defaults: UserDefaults
    private let systemLanguage: UILanguage
    private let systemChinese: ChineseScript?

    @Published var uiLanguagePreference: UILanguagePreference {
        didSet {
            defaults.set(uiLanguagePreference.rawValue, forKey: Key.uiLanguage)
            defaults.set(uiLanguagePreference.rawValue, forKey: Key.appLanguage)
        }
    }
    @Published var chineseScriptPreference: ChineseScriptPreference {
        didSet { defaults.set(chineseScriptPreference.rawValue, forKey: Key.chineseScript) }
    }
    @Published var sourceLanguage: SourceLanguageOption {
        didSet { defaults.set(sourceLanguage.rawValue, forKey: Key.sourceLanguage) }
    }
    @Published var targetLanguage: TargetLanguage {
        didSet {
            defaults.set(targetLanguage.rawValue, forKey: Key.targetLanguage)
            if !targetLanguage.isRecordOnly {
                lastTranslationTarget = targetLanguage
            }
        }
    }
    @Published var lastTranslationTarget: TargetLanguage {
        didSet {
            if !lastTranslationTarget.isRecordOnly {
                defaults.set(lastTranslationTarget.rawValue, forKey: Key.lastTranslationTarget)
            }
        }
    }
    @Published var isBidirectional: Bool {
        didSet { defaults.set(isBidirectional, forKey: Key.isBidirectional) }
    }
    @Published var englishRecognition: EnglishRecognitionPreference {
        didSet {
            defaults.set(englishRecognition.rawValue, forKey: Key.englishRecognition)
            if sourceLanguage == .enPro && englishRecognition == .speed {
                sourceLanguage = .enFast
            } else if sourceLanguage == .enFast && englishRecognition == .accuracy {
                sourceLanguage = .enPro
            }
        }
    }
    @Published var micSensitivity: MicSensitivity {
        didSet { defaults.set(micSensitivity.rawValue, forKey: Key.micSensitivity) }
    }
    @Published var captionSize: CaptionSize {
        didSet { defaults.set(captionSize.rawValue, forKey: Key.captionSize) }
    }
    @Published var audioInputMode: AudioInputMode {
        didSet { defaults.set(audioInputMode.rawValue, forKey: Key.audioInputMode) }
    }
    @Published var pipTranslationOnly: Bool {
        didSet { defaults.set(pipTranslationOnly, forKey: Key.pipTranslationOnly) }
    }

    init(
        defaults: UserDefaults = .standard,
        systemLanguage: UILanguage = LanguageResolver.systemUILanguage(),
        systemChinese: ChineseScript? = LanguageResolver.systemChineseScript()
    ) {
        self.defaults = defaults
        self.systemLanguage = systemLanguage
        self.systemChinese = systemChinese

        let savedLangRaw = defaults.string(forKey: Key.uiLanguage) ?? defaults.string(forKey: Key.appLanguage) ?? ""
        let uiPref = UILanguagePreference(rawValue: savedLangRaw) ?? .system
        let scriptPref = ChineseScriptPreference(rawValue: defaults.string(forKey: Key.chineseScript) ?? "") ?? .auto
        let engRec = EnglishRecognitionPreference(rawValue: defaults.string(forKey: Key.englishRecognition) ?? "") ?? .accuracy
        let resolvedUi = LanguageResolver.uiLanguage(preference: uiPref, system: systemLanguage)
        let resolvedScript = LanguageResolver.chineseScript(preference: scriptPref, uiLanguage: resolvedUi, systemChinese: systemChinese)
        let defaultZhTarget: TargetLanguage = resolvedScript == .hans ? .zhCn : .zhTw

        self.uiLanguagePreference = uiPref
        self.chineseScriptPreference = scriptPref
        self.englishRecognition = engRec
        self.micSensitivity = MicSensitivity(rawValue: defaults.string(forKey: Key.micSensitivity) ?? "") ?? .high
        self.captionSize = CaptionSize(rawValue: defaults.string(forKey: Key.captionSize) ?? "") ?? .small
        self.audioInputMode = AudioInputMode(rawValue: defaults.string(forKey: Key.audioInputMode) ?? "") ?? .microphone
        self.pipTranslationOnly = defaults.bool(forKey: Key.pipTranslationOnly)

        if let savedSource = defaults.string(forKey: Key.sourceLanguage).flatMap(SourceLanguageOption.init(rawValue:)),
           let savedTarget = defaults.string(forKey: Key.targetLanguage).flatMap(TargetLanguage.init(rawValue:)) {
            self.sourceLanguage = savedSource
            self.targetLanguage = savedTarget
            let savedLast = defaults.string(forKey: Key.lastTranslationTarget).flatMap(TargetLanguage.init(rawValue:))
            self.lastTranslationTarget = (savedLast?.isRecordOnly == false ? savedLast : nil)
                ?? (savedTarget.isRecordOnly ? defaultZhTarget : savedTarget)
            self.isBidirectional = defaults.bool(forKey: Key.isBidirectional)
        } else if let legacy = defaults.string(forKey: Key.direction).flatMap(TranslationDirectionPreference.init(rawValue:)) {
            // 相容舊版設定與 UI 測試啟動參數 `-translationDirection`
            switch legacy {
            case .zhToEn:
                self.sourceLanguage = .zh
                self.targetLanguage = .en
                self.lastTranslationTarget = .en
                self.isBidirectional = false
            case .enToZh:
                self.sourceLanguage = engRec == .accuracy ? .enPro : .enFast
                self.targetLanguage = defaultZhTarget
                self.lastTranslationTarget = defaultZhTarget
                self.isBidirectional = false
            case .auto:
                self.sourceLanguage = .auto
                self.targetLanguage = defaultZhTarget
                self.lastTranslationTarget = defaultZhTarget
                self.isBidirectional = true
            }
        } else {
            self.sourceLanguage = .auto
            self.targetLanguage = defaultZhTarget
            self.lastTranslationTarget = defaultZhTarget
            self.isBidirectional = true
        }
    }

    /// 手機系統（含單一 App 語言設定）目前對應的介面語言，供「跟隨系統」顯示
    var systemUILanguage: UILanguage { systemLanguage }

    var uiLanguage: UILanguage {
        LanguageResolver.uiLanguage(preference: uiLanguagePreference, system: systemLanguage)
    }

    var strings: Strings { Strings.for(uiLanguage) }

    var chineseScript: ChineseScript {
        LanguageResolver.chineseScript(
            preference: chineseScriptPreference,
            uiLanguage: uiLanguage,
            systemChinese: systemChinese
        )
    }
}
