import Foundation
import os

/// 實際辨識出的語音語種（對應 SenseVoice-Small 原生 5 語種 + Moonshine 英文）
enum SpokenLanguage: String, Codable, Hashable, CaseIterable {
    case en
    case zh
    case ja
    case ko
    case yue

    var promptName: String {
        switch self {
        case .en: return "英文"
        case .zh: return "中文"
        case .ja: return "日文"
        case .ko: return "韓文"
        case .yue: return "粵語"
        }
    }

    var promptNameCn: String {
        switch self {
        case .en: return "英语"
        case .zh: return "中文"
        case .ja: return "日语"
        case .ko: return "韩语"
        case .yue: return "粤语"
        }
    }

    var promptNameEn: String {
        switch self {
        case .en: return "English"
        case .zh: return "Chinese"
        case .ja: return "Japanese"
        case .ko: return "Korean"
        case .yue: return "Cantonese"
        }
    }

    func shortCode(_ s: Strings) -> String {
        switch self {
        case .en: return s.codeEn
        case .zh: return s.codeZh
        case .ja: return s.codeJa
        case .ko: return s.codeKo
        case .yue: return s.codeYue
        }
    }

    func toTargetLanguage(chineseScript: ChineseScript = .hant) -> TargetLanguage {
        switch self {
        case .en: return .en
        case .zh, .yue: return chineseScript == .hans ? .zhCn : .zhTw
        case .ja: return .ja
        case .ko: return .ko
        }
    }
}

enum AsrBackend: String, Hashable {
    case moonshineEn
    case senseVoice
}

/// 頂部「聽的語言」選項（決定第一階段 ASR 引擎與語種鎖定）
enum SourceLanguageOption: String, CaseIterable, Identifiable, Hashable {
    case auto
    case enPro
    case enFast
    case zh
    case ja
    case ko
    case yue

    var id: String { rawValue }

    var backend: AsrBackend {
        switch self {
        case .enPro: return .moonshineEn
        case .auto, .enFast, .zh, .ja, .ko, .yue: return .senseVoice
        }
    }

    var senseVoiceLanguage: String {
        switch self {
        case .enPro: return ""
        case .auto: return "auto"
        case .enFast: return "en"
        case .zh: return "zh"
        case .ja: return "ja"
        case .ko: return "ko"
        case .yue: return "yue"
        }
    }

    var fixedSpokenLanguage: SpokenLanguage? {
        switch self {
        case .auto: return nil
        case .enPro, .enFast: return .en
        case .zh: return .zh
        case .ja: return .ja
        case .ko: return .ko
        case .yue: return .yue
        }
    }

    func shortLabel(_ s: Strings) -> String {
        switch self {
        case .auto: return s.sourceAuto
        case .enPro: return s.sourceEnPro
        case .enFast: return s.sourceEnFast
        case .zh: return s.chinese
        case .ja: return s.japanese
        case .ko: return s.korean
        case .yue: return s.cantonese
        }
    }

    func toTargetLanguageOrNull(chineseScript: ChineseScript = .hant) -> TargetLanguage? {
        fixedSpokenLanguage?.toTargetLanguage(chineseScript: chineseScript)
    }
}

/// 頂部「翻譯目標」選項（含「不翻譯 / 純記錄」模式）
enum TargetLanguage: String, CaseIterable, Identifiable, Hashable {
    case none
    case zhTw
    case zhCn
    case en
    case ja
    case ko

    var id: String { rawValue }

    var isRecordOnly: Bool { self == .none }

    var promptLabel: String {
        switch self {
        case .none: return ""
        case .zhTw: return "繁體中文"
        case .zhCn: return "简体中文"
        case .en: return "英文"
        case .ja: return "日文"
        case .ko: return "韓文"
        }
    }

    /// 辨識出的原文是否與目標語言相同（粵語轉書面中文視為不同語種可翻譯）
    func matchesSpoken(_ spoken: SpokenLanguage) -> Bool {
        switch self {
        case .zhTw, .zhCn: return spoken == .zh
        case .en: return spoken == .en
        case .ja: return spoken == .ja
        case .ko: return spoken == .ko
        case .none: return false
        }
    }

    func shortLabel(_ s: Strings) -> String {
        switch self {
        case .none: return s.targetRecordOnlyFull
        case .zhTw: return s.targetZhTw
        case .zhCn: return s.targetZhCn
        case .en: return s.english
        case .ja: return s.japanese
        case .ko: return s.korean
        }
    }

    func shortCode(_ s: Strings) -> String {
        switch self {
        case .none: return s.targetRecordOnlyShort
        case .zhTw: return s.codeZhTw
        case .zhCn: return s.codeZhCn
        case .en: return s.codeEn
        case .ja: return s.codeJa
        case .ko: return s.codeKo
        }
    }
}

/// 實際送往 ASR 的解析組態（開啟雙向互譯時自動以 SenseVoice auto 收聽雙方語音）
struct ResolvedAsrConfig: Equatable {
    let backend: AsrBackend
    let senseVoiceLanguage: String
    let fixedSpokenLanguage: SpokenLanguage?

    static func resolve(
        source: SourceLanguageOption,
        isBidirectional: Bool,
        isRecordOnly: Bool,
        hasMoonshine: Bool,
        hasSenseVoice: Bool
    ) -> ResolvedAsrConfig? {
        guard hasMoonshine || hasSenseVoice else { return nil }

        if isBidirectional && !isRecordOnly && hasSenseVoice {
            return ResolvedAsrConfig(backend: .senseVoice, senseVoiceLanguage: "auto", fixedSpokenLanguage: nil)
        }

        switch source.backend {
        case .moonshineEn:
            if hasMoonshine {
                return ResolvedAsrConfig(backend: .moonshineEn, senseVoiceLanguage: "", fixedSpokenLanguage: .en)
            }
            return hasSenseVoice
                ? ResolvedAsrConfig(backend: .senseVoice, senseVoiceLanguage: "en", fixedSpokenLanguage: .en)
                : nil
        case .senseVoice:
            if hasSenseVoice {
                return ResolvedAsrConfig(
                    backend: .senseVoice,
                    senseVoiceLanguage: source.senseVoiceLanguage,
                    fixedSpokenLanguage: source.fixedSpokenLanguage
                )
            }
            return hasMoonshine
                ? ResolvedAsrConfig(backend: .moonshineEn, senseVoiceLanguage: "", fixedSpokenLanguage: .en)
                : nil
        }
    }
}

/// 收音靈敏度設定（同時調整麥克風軟體增益與 Silero VAD 觸發門檻）
enum MicSensitivity: String, CaseIterable, Identifiable, Hashable {
    case normal
    case high
    case ultra

    var id: String { rawValue }

    /// `.measurement` 關閉系統 AGC 後的軟體增益（搭配 tanh 軟限幅不破音）
    var gain: Float {
        switch self {
        case .normal: return 2.2
        case .high: return 3.8
        case .ultra: return 6.0
        }
    }

    var vadThreshold: Float {
        switch self {
        case .normal: return 0.24
        case .high: return 0.15
        case .ultra: return 0.10
        }
    }

    var minSpeechDuration: Float {
        switch self {
        case .normal: return 0.18
        case .high: return 0.14
        case .ultra: return 0.12
        }
    }

    var next: MicSensitivity {
        switch self {
        case .normal: return .high
        case .high: return .ultra
        case .ultra: return .normal
        }
    }

    func label(_ s: Strings) -> String {
        switch self {
        case .normal: return s.sensitivityNormal
        case .high: return s.sensitivityHigh
        case .ultra: return s.sensitivityUltra
        }
    }
}

enum AudioInputMode: String, CaseIterable, Identifiable, Hashable {
    case microphone
    case internalAudio

    var id: String { rawValue }
}

enum ExportContentOption: String, CaseIterable, Identifiable {
    case bilingual
    case sourceOnly
    case translationOnly

    var id: String { rawValue }

    func label(_ s: Strings) -> String {
        switch self {
        case .bilingual: return s.exportBilingual
        case .sourceOnly: return s.exportSourceOnly
        case .translationOnly: return s.exportTranslationOnly
        }
    }
}

struct ContextPair: Hashable {
    let sourceText: String
    let translatedText: String
    let sourceLanguage: SpokenLanguage
    let targetLanguage: TargetLanguage
}

/// 一句字幕／純記錄。`*Raw` 是辨識／翻譯的原始輸出；`source`、`translation` 是依用字設定轉好簡繁、直接顯示的文字
struct SubtitleEntry: Identifiable, Equatable {
    let id: Int64
    var sourceRaw: String
    var translationRaw: String = ""
    var source: String
    var translation: String = ""
    let sourceLanguage: SpokenLanguage
    var targetLanguage: TargetLanguage
    var isTranslating: Bool = false
    var translationFailed: Bool = false
    var failure: AppFailure? = nil
    let timestamp: Date = Date()

    var isRecordOnly: Bool {
        targetLanguage.isRecordOnly
    }

    func directionBadge(_ s: Strings) -> String {
        if isRecordOnly {
            return sourceLanguage.shortCode(s)
        }
        return "\(sourceLanguage.shortCode(s)) → \(targetLanguage.shortCode(s))"
    }
}

struct AudioMeterState: Equatable {
    var level: Float = 0
    var db: Float = -60
    var isDeadSilent: Bool = false
}

/// 依 iPhone 記憶體自動調整 llama.cpp 參數，並擋下會超出 App 記憶體上限的模型：
/// - 實體 RAM 8GB 以上（iPhone 15 Pro 及更新）：旗艦模式，完整 2048 context 與 512 batch
/// - 8GB 以下（iPhone 15 / 14 系列及更早）：省記憶體模式，縮減 KV Cache 防 OOM，維持 Metal GPU 全速
/// - iOS 對單一前景 App 另有記憶體上限（遠低於實體 RAM），超過會被系統直接關閉（看起來像閃退），
///   因此啟動時以 os_proc_available_memory() 量測實際可用記憶體，作為 GGUF 能否載入的依據。
struct DeviceMemoryProfile {
    let physicalRamGB: Double
    /// 啟動時 iOS 允許本 App 再使用的記憶體（bytes）；0 表示無法取得（例如模擬器），此時不做限制
    let appMemoryBudgetBytes: Int64
    let isCompactMemoryDevice: Bool
    let contextSize: Int32
    let batchSize: Int32
    let cpuThreads: Int32
    let gpuLayers: Int32

    /// 預留給 ASR（ONNX Runtime 模型與緩衝）與介面的記憶體
    static let asrAndUiReserveBytes: Int64 = 600 * 1024 * 1024
    /// Metal 計算緩衝等 llama.cpp 執行期配置（粗估）
    static let llmRuntimeOverheadBytes: Int64 = 300 * 1024 * 1024
    /// 每個 context token 的 KV Cache（粗估；Qwen3-0.6B / 1.7B 為 28 層 × 8 KV heads × 128 維 × K/V × FP16 ≈ 112KB）
    static let kvCacheBytesPerToken: Int64 = 128 * 1024

    static let current = DeviceMemoryProfile(
        physicalMemoryBytes: ProcessInfo.processInfo.physicalMemory,
        appMemoryBudgetBytes: Int64(os_proc_available_memory())
    )

    init(physicalMemoryBytes: UInt64, appMemoryBudgetBytes: Int64) {
        let gb = Double(physicalMemoryBytes) / (1024.0 * 1024.0 * 1024.0)
        // 實體 RAM 回報值會略低於標稱容量：以 7GB 為界，避免 8GB 機型被誤判為省記憶體模式
        let isCompact = gb < 7.0
        self.physicalRamGB = gb
        self.appMemoryBudgetBytes = max(0, appMemoryBudgetBytes)
        self.isCompactMemoryDevice = isCompact
        self.contextSize = isCompact ? 1024 : 2048
        self.batchSize = isCompact ? 256 : 512
        self.cpuThreads = 4
        self.gpuLayers = 99
    }

    /// 估算載入 GGUF 後連同 ASR 預留所需的記憶體：權重（約等於檔案大小）+ KV Cache + 執行期緩衝 + ASR／介面預留
    func requiredBytesForLlm(modelFileBytes: Int64) -> Int64 {
        modelFileBytes
            + Int64(contextSize) * Self.kvCacheBytesPerToken
            + Self.llmRuntimeOverheadBytes
            + Self.asrAndUiReserveBytes
    }

    /// 該 GGUF 是否放得進本 App 的記憶體上限；量不到上限時一律允許
    func canLoadLlm(modelFileBytes: Int64) -> Bool {
        guard appMemoryBudgetBytes > 0 else { return true }
        return requiredBytesForLlm(modelFileBytes: modelFileBytes) <= appMemoryBudgetBytes
    }

    static func gbText(_ bytes: Int64) -> String {
        String(format: "%.1f GB", Double(bytes) / (1024.0 * 1024.0 * 1024.0))
    }
}
