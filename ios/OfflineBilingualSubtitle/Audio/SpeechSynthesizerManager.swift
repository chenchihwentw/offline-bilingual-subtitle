import AVFoundation
import Foundation

/// iOS 系統內建離線五語 TTS（AVSpeechSynthesizer，0 MB 額外體積）：
/// - 自動偵測 `AVSpeechSynthesisVoice.speechVoices()`，優先選用用戶已下載的 `.premium` 或 `.enhanced` 高音質人聲
/// - 支援繁中（zh-TW）、簡中（zh-CN）、粵語（zh-HK）、日語（ja-JP）、韓語（ko-KR）、英語（en-US / en-GB）
@MainActor
final class SpeechSynthesizerManager: NSObject, ObservableObject {
    static let shared = SpeechSynthesizerManager()

    @Published private(set) var isSpeaking: Bool = false

    private let synthesizer = AVSpeechSynthesizer()

    private override init() {
        super.init()
        synthesizer.delegate = self
    }

    static func languageCode(for target: TargetLanguage) -> String {
        switch target {
        case .zhTw: return "zh-TW"
        case .zhCn: return "zh-CN"
        case .en: return "en-US"
        case .ja: return "ja-JP"
        case .ko: return "ko-KR"
        case .none: return "en-US"
        }
    }

    static func languageCode(for spoken: SpokenLanguage) -> String {
        switch spoken {
        case .en: return "en-US"
        case .zh: return "zh-TW"
        case .yue: return "zh-HK"
        case .ja: return "ja-JP"
        case .ko: return "ko-KR"
        }
    }

    /// 優先選擇 `.premium` → `.enhanced` → 預設語音，確保發音最自然
    static func preferredVoice(for languageCode: String) -> AVSpeechSynthesisVoice? {
        let allVoices = AVSpeechSynthesisVoice.speechVoices()
        let exactMatches = allVoices.filter {
            $0.language.caseInsensitiveCompare(languageCode) == .orderedSame
        }
        let candidates: [AVSpeechSynthesisVoice]
        if !exactMatches.isEmpty {
            candidates = exactMatches
        } else if languageCode.lowercased().hasPrefix("en") {
            candidates = allVoices.filter { $0.language.lowercased().hasPrefix("en") }
        } else {
            let prefix = String(languageCode.prefix(2)).lowercased()
            candidates = allVoices.filter { $0.language.lowercased().hasPrefix(prefix) }
        }

        if let best = candidates.max(by: { voiceQualityRank($0) < voiceQualityRank($1) }) {
            return best
        }
        return AVSpeechSynthesisVoice(language: languageCode)
    }

    private static func voiceQualityRank(_ voice: AVSpeechSynthesisVoice) -> Int {
        if #available(iOS 16.0, *) {
            if voice.quality == .premium { return 3 }
        }
        if voice.quality == .enhanced { return 2 }
        return 1
    }

    func speak(text: String, languageCode: String) {
        let cleaned = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { return }

        if synthesizer.isSpeaking {
            synthesizer.stopSpeaking(at: .immediate)
        }

        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try? session.setActive(true, options: [])

        let utterance = AVSpeechUtterance(string: cleaned)
        utterance.voice = Self.preferredVoice(for: languageCode)
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate * 0.96
        utterance.pitchMultiplier = 1.0
        isSpeaking = true
        synthesizer.speak(utterance)
    }

    func stop() {
        if synthesizer.isSpeaking || isSpeaking {
            synthesizer.stopSpeaking(at: .immediate)
        }
        isSpeaking = false
    }
}

extension SpeechSynthesizerManager: AVSpeechSynthesizerDelegate {
    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didStart utterance: AVSpeechUtterance) {
        Task { @MainActor [weak self] in
            self?.isSpeaking = true
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        Task { @MainActor [weak self] in
            self?.isSpeaking = false
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        Task { @MainActor [weak self] in
            self?.isSpeaking = false
        }
    }
}
