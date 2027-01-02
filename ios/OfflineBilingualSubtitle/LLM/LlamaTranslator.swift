import Foundation

/// 支援的三套實測最佳化本地翻譯模型家族（與 Android 版 100% 同步）：
/// - `hyMt2`：Hy-MT2-1.8B（`hymt_v4_concise_stream`，原生 `<｜hy_User｜>` 模板，無 system prompt，防半句腦補）
/// - `qwen35`：Qwen3.5-0.8B（`qwen35_v3_stream`，英文串流指令 + 1完句1碎片 2-shot + `<think>\n\n</think>\n\n`）
/// - `qwen3Small`：Qwen3-0.6B 與其他 Qwen3 GGUF（`qwen06_v4_1shot_clean`，零洩漏中性 1-shot + `<text>` 邊界 + `/no_think`）
enum LlmModelFamily: String, Equatable {
    case hyMt2
    case qwen35
    case qwen3Small

    static func fromFileName(_ fileName: String) -> LlmModelFamily {
        let lower = fileName.lowercased()
        if lower.contains("hy-mt") || lower.contains("hymt") || lower.contains("hunyuan") {
            return .hyMt2
        }
        if lower.contains("qwen3.5") || lower.contains("qwen35") || lower.contains("qwen3_5") {
            return .qwen35
        }
        return .qwen3Small
    }

    func recommendedConfig() -> LlamaConfig {
        let profile = DeviceMemoryProfile.current
        switch self {
        case .hyMt2:
            return LlamaConfig(
                contextSize: profile.contextSize,
                batchSize: profile.batchSize,
                threads: profile.cpuThreads,
                gpuLayers: profile.gpuLayers,
                maxTokens: 160,
                temperature: 0.0,
                topP: 0.6,
                topK: 20,
                repeatPenalty: 1.05
            )
        case .qwen35:
            return LlamaConfig(
                contextSize: profile.contextSize,
                batchSize: profile.batchSize,
                threads: profile.cpuThreads,
                gpuLayers: profile.gpuLayers,
                maxTokens: 160,
                temperature: 0.0,
                topP: 0.8,
                topK: 20,
                repeatPenalty: 1.05
            )
        case .qwen3Small:
            return LlamaConfig(
                contextSize: profile.contextSize,
                batchSize: profile.batchSize,
                threads: profile.cpuThreads,
                gpuLayers: profile.gpuLayers,
                maxTokens: 160,
                temperature: 0.0,
                topP: 0.8,
                topK: 20,
                repeatPenalty: 1.06
            )
        }
    }
}

struct LlamaConfig {
    let contextSize: Int32
    let batchSize: Int32
    let threads: Int32
    let gpuLayers: Int32
    let maxTokens: Int32
    let temperature: Float
    let topP: Float
    let topK: Int32
    let repeatPenalty: Float

    static func adaptiveDefault() -> LlamaConfig {
        LlmModelFamily.qwen35.recommendedConfig()
    }
}

/// 第二階段本地 LLM 翻譯引擎（llama.cpp + Apple Metal GPU 加速）
/// 所有模型載入與推論嚴格在獨立序列佇列 `LLMThread` 循序執行，避免搶佔 ASR 執行緒。
/// 支援 Hy-MT2-1.8B / Qwen3.5-0.8B / Qwen3-0.6B 三套家族自動切換 Prompt、5×5 全語種口譯與殘留語言自動重試。
final class LlamaTranslator {

    static let maxContextPairs = 1

    private static let hyBos = "<\u{FF5C}hy_begin\u{2581}of\u{2581}sentence\u{FF5C}>"
    private static let hyUser = "<\u{FF5C}hy_User\u{FF5C}>"
    private static let hyAssistant = "<\u{FF5C}hy_Assistant\u{FF5C}>"

    private let llmQueue = DispatchQueue(label: "com.chenchihwentw.airtrans.LLMThread", qos: .default)
    private let bridge = LlamaBridge()
    private var activeConfig: LlamaConfig = .adaptiveDefault()
    private var activeFamily: LlmModelFamily = .qwen35
    private var isQwen3Model: Bool = true
    private var loadedWithCpuOnly: Bool = false

    var isModelLoaded: Bool {
        bridge.isLoaded
    }

    var isCpuOnlyMode: Bool {
        loadedWithCpuOnly
    }

    // MARK: - 5×5 Prompt 組裝（三家族最佳化）

    private struct LangPairKey: Hashable {
        let src: SpokenLanguage
        let tgt: TargetLanguage
    }

    private static func targetDescEn(_ target: TargetLanguage) -> String {
        switch target {
        case .zhTw: return "natural spoken Taiwanese Traditional Chinese (繁體中文)"
        case .zhCn: return "natural spoken Simplified Chinese (简体中文)"
        case .en: return "natural conversational English"
        case .ja: return "natural polite spoken Japanese (です/ます)"
        case .ko: return "natural polite spoken Korean (해요체)"
        case .none: return ""
        }
    }

    private static func hymtTargetNameZh(_ target: TargetLanguage) -> String {
        switch target {
        case .zhTw: return "繁体中文"
        case .zhCn: return "简体中文"
        case .en: return "英语"
        case .ja: return "日语"
        case .ko: return "韩语"
        case .none: return ""
        }
    }

    private static func hymtTargetNameEn(_ target: TargetLanguage) -> String {
        switch target {
        case .zhTw: return "Traditional Chinese"
        case .zhCn: return "Simplified Chinese"
        case .en: return "English"
        case .ja: return "Japanese"
        case .ko: return "Korean"
        case .none: return ""
        }
    }

    private static func isZhPairForHyMt(_ src: SpokenLanguage, _ tgt: TargetLanguage) -> Bool {
        src == .zh || src == .yue || tgt == .zhTw || tgt == .zhCn
    }

    /// 僅保留「相同目標語言」的最後一句前文，避免雙向互譯方向切換時污染小模型輸出語種
    private static func lastSameTargetContext(
        _ recentHistory: [ContextPair],
        targetLanguage: TargetLanguage
    ) -> ContextPair? {
        recentHistory.last {
            !$0.sourceText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            !$0.translatedText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            $0.targetLanguage == targetLanguage
        }
    }

    private static let qwen35StreamFewShot: [LangPairKey: [(String, String)]] = [
        LangPairKey(src: .en, tgt: .zhTw): [
            ("Could you open the window a little bit?", "你可以把窗戶打開一點嗎？"),
            ("Well, I think tomorrow we might", "嗯，我想明天我們可能會…")
        ],
        LangPairKey(src: .ja, tgt: .zhTw): [
            ("すみません、お水をいただけますか？", "不好意思，可以給我一杯水嗎？"),
            ("あの、来週の予定なんですけど", "那個，關於下週的行程…")
        ],
        LangPairKey(src: .ko, tgt: .zhTw): [
            ("오늘 날씨가 정말 좋네요.", "今天天氣真的很好呢。"),
            ("잠깐만요, 혹시 여기", "等一下，請問這裡…")
        ],
        LangPairKey(src: .yue, tgt: .zhTw): [
            ("唔該幫我攞杯水過嚟。", "麻煩幫我拿一杯水過來。"),
            ("佢頭先話聽日應該會", "他剛剛說明天應該會…")
        ],
        LangPairKey(src: .en, tgt: .zhCn): [
            ("Could you open the window a little bit?", "你可以把窗户打开一点吗？"),
            ("Well, I think tomorrow we might", "嗯，我想明天我们可能会…")
        ],
        LangPairKey(src: .ja, tgt: .zhCn): [
            ("すみません、お水をいただけますか？", "不好意思，可以给我一杯水吗？"),
            ("あの、来週の予定なんですけど", "那个，关于下周的安排…")
        ],
        LangPairKey(src: .ko, tgt: .zhCn): [
            ("오늘 날씨가 정말 좋네요.", "今天天气真的很好呢。"),
            ("잠깐만요, 혹시 여기", "等一下，请问这里…")
        ],
        LangPairKey(src: .yue, tgt: .zhCn): [
            ("唔該幫我攞杯水過嚟。", "麻烦帮我拿一杯水过来。"),
            ("佢頭先話聽日應該會", "他刚才说明天应该会…")
        ],
        LangPairKey(src: .zh, tgt: .en): [
            ("這家餐廳的牛肉麵很好吃。", "The beef noodles at this restaurant are delicious."),
            ("我覺得我們等一下可能要先", "I think we might need to first...")
        ],
        LangPairKey(src: .ja, tgt: .en): [
            ("すみません、お水をいただけますか？", "Excuse me, could I have some water?"),
            ("あの、来週の予定なんですけど", "Um, about next week's schedule...")
        ],
        LangPairKey(src: .ko, tgt: .en): [
            ("오늘 날씨가 정말 좋네요.", "The weather is really nice today."),
            ("잠깐만요, 혹시 여기", "Hold on, by any chance here...")
        ],
        LangPairKey(src: .zh, tgt: .ja): [
            ("這家餐廳的拉麵很好吃。", "このレストランのラーメンはとても美味しいです。"),
            ("如果待會還有時間的話我們就", "もし後で時間があったら、私たちは…")
        ],
        LangPairKey(src: .en, tgt: .ja): [
            ("Could you open the window please?", "窓を開けていただけますか？"),
            ("Well, I think tomorrow we might", "えっと、明日はたぶん…")
        ],
        LangPairKey(src: .ko, tgt: .ja): [
            ("오늘 날씨가 정말 좋네요.", "今日は本当にいい天気ですね。"),
            ("잠깐만요, 혹시 여기", "ちょっと待ってください、ここは…")
        ],
        LangPairKey(src: .zh, tgt: .ko): [
            ("這家店的咖啡很好喝。", "이 가게 커피가 정말 맛있어요."),
            ("如果待會方便的話可以幫我", "이따가 괜찮으시면 저 좀...")
        ],
        LangPairKey(src: .en, tgt: .ko): [
            ("Could you open the window please?", "창문 좀 열어 주시겠어요?"),
            ("Well, I think tomorrow we might", "음, 내일은 아마...")
        ],
        LangPairKey(src: .ja, tgt: .ko): [
            ("すみません、お水をいただけますか？", "저기요, 물 좀 주시겠어요?"),
            ("あの、来週の予定なんですけど", "저기, 다음 주 일정인데요...")
        ]
    ]

    private static let qwen06NeutralOneShot: [LangPairKey: (String, String)] = [
        LangPairKey(src: .en, tgt: .zhTw): ("Thank you so much.", "非常謝謝你。"),
        LangPairKey(src: .ja, tgt: .zhTw): ("ありがとうございます。", "非常謝謝您。"),
        LangPairKey(src: .ko, tgt: .zhTw): ("정말 감사합니다.", "非常謝謝您。"),
        LangPairKey(src: .yue, tgt: .zhTw): ("唔該晒你呀。", "非常謝謝你呀。"),
        LangPairKey(src: .en, tgt: .zhCn): ("Thank you so much.", "非常谢谢你。"),
        LangPairKey(src: .ja, tgt: .zhCn): ("ありがとうございます。", "非常谢谢您。"),
        LangPairKey(src: .ko, tgt: .zhCn): ("정말 감사합니다.", "非常谢谢您。"),
        LangPairKey(src: .yue, tgt: .zhCn): ("唔該晒你呀。", "非常谢谢你呀。"),
        LangPairKey(src: .zh, tgt: .en): ("謝謝你的幫忙。", "Thank you for your help."),
        LangPairKey(src: .ja, tgt: .en): ("ありがとうございます。", "Thank you very much."),
        LangPairKey(src: .ko, tgt: .en): ("정말 감사합니다.", "Thank you very much."),
        LangPairKey(src: .yue, tgt: .en): ("唔該晒你呀。", "Thank you so much."),
        LangPairKey(src: .zh, tgt: .ja): ("謝謝你的幫忙。", "手伝ってくれてありがとうございます。"),
        LangPairKey(src: .en, tgt: .ja): ("Thank you very much.", "ありがとうございます。"),
        LangPairKey(src: .ko, tgt: .ja): ("정말 감사합니다.", "本当にありがとうございます。"),
        LangPairKey(src: .zh, tgt: .ko): ("謝謝你的幫忙。", "도와주셔서 감사합니다。".replacingOccurrences(of: "。", with: ".")),
        LangPairKey(src: .en, tgt: .ko): ("Thank you very much.", "정말 감사합니다."),
        LangPairKey(src: .ja, tgt: .ko): ("ありがとうございます。", "정말 감사합니다.")
    ]

    private static func buildHyMt2Prompt(
        sourceText: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        recentHistory: [ContextPair],
        strictRetry: Bool
    ) -> String {
        let cleaned = sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        let prev = lastSameTargetContext(recentHistory, targetLanguage: targetLanguage)

        let userContent: String
        if isZhPairForHyMt(sourceLanguage, targetLanguage) {
            let tgt = hymtTargetNameZh(targetLanguage)
            let tgtLabel = targetLanguage == .zhTw ? "\(tgt)（台湾用语）" : tgt
            let strictExtra = strictRetry ? "严禁留白或照抄原文，" : ""
            if let prev {
                userContent = "【背景信息】\(prev.sourceText.trimmingCharacters(in: .whitespacesAndNewlines)) -> \(prev.translatedText.trimmingCharacters(in: .whitespacesAndNewlines))\n" +
                    "参考背景将以下文本翻译为\(tgtLabel)，不要翻译上文，若原文未说完则只译已有部分、严禁补全或续写，\(strictExtra)只需要输出翻译后的结果，不要额外解释：\n\n\(cleaned)"
            } else {
                userContent = "将以下文本翻译为\(tgtLabel)，若原文未说完则只译已有部分、严禁补全或续写，\(strictExtra)注意只需要输出翻译后的结果，不要额外解释：\n\n\(cleaned)"
            }
        } else {
            let tgt = hymtTargetNameEn(targetLanguage)
            let strictExtra = strictRetry ? " Never leave empty or copy the source." : ""
            let ctx = prev.map {
                "[Context (do not translate)] \($0.sourceText.trimmingCharacters(in: .whitespacesAndNewlines)) -> \($0.translatedText.trimmingCharacters(in: .whitespacesAndNewlines))\n"
            } ?? ""
            userContent = "\(ctx)Translate the following text into \(tgt). " +
                "If incomplete, translate only the given words without finishing it.\(strictExtra) " +
                "Output only the translated result without explanation:\n\n\(cleaned)"
        }
        return "\(hyBos)\(hyUser)\(userContent)\(hyAssistant)"
    }

    private static func buildQwen35Prompt(
        sourceText: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        recentHistory: [ContextPair],
        strictRetry: Bool
    ) -> String {
        let cleaned = sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        let srcEn = sourceLanguage.promptNameEn
        let tgtEn = targetDescEn(targetLanguage)
        let extra = strictRetry ? " STRICT: Output ONLY pure \(tgtEn)." : ""
        let systemPrompt =
            "You are a real-time speech subtitle translator (\(srcEn) -> \(tgtEn)). " +
            "The input comes from live ASR and may lack punctuation or cut off mid-sentence. " +
            "Translate ONLY what is spoken into \(tgtEn). " +
            "NEVER complete unfinished sentences, NEVER reply to the speaker, NEVER add filler greetings, " +
            "and NEVER re-translate previous context. Output ONLY the translated subtitle.\(extra)"

        var out = "<|im_start|>system\n\(systemPrompt)<|im_end|>\n"
        if let examples = qwen35StreamFewShot[LangPairKey(src: sourceLanguage, tgt: targetLanguage)] {
            for (exSrc, exTgt) in examples {
                out += "<|im_start|>user\nSpeech (\(srcEn)): \(exSrc)<|im_end|>\n"
                out += "<|im_start|>assistant\n\(exTgt)<|im_end|>\n"
            }
        }

        out += "<|im_start|>user\n"
        if let prev = lastSameTargetContext(recentHistory, targetLanguage: targetLanguage) {
            out += "Previous subtitle (context only, DO NOT re-translate): " +
                "\(prev.sourceText.trimmingCharacters(in: .whitespacesAndNewlines)) => " +
                "\(prev.translatedText.trimmingCharacters(in: .whitespacesAndNewlines))\n"
        }
        out += "Speech (\(srcEn)): \(cleaned)<|im_end|>\n"
        out += "<|im_start|>assistant\n<think>\n\n</think>\n\n"
        return out
    }

    private static func buildQwen3SmallPrompt(
        sourceText: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        recentHistory: [ContextPair],
        prefillEmptyThink: Bool,
        strictRetry: Bool
    ) -> String {
        let cleaned = sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        let srcEn = sourceLanguage.promptNameEn
        let tgtEn = targetDescEn(targetLanguage)
        let extra = strictRetry ? " Output ONLY pure \(tgtEn)." : ""
        let systemPrompt =
            "You are a live speech translator (\(srcEn) -> \(tgtEn)). " +
            "Translate ONLY the text inside <text> into \(tgtEn). " +
            "If the speech cuts off mid-sentence, translate only the spoken words without finishing or replying. " +
            "Output ONLY the translation with no notes or prefixes.\(extra)"

        var out = "<|im_start|>system\n\(systemPrompt)<|im_end|>\n"
        if let (exSrc, exTgt) = qwen06NeutralOneShot[LangPairKey(src: sourceLanguage, tgt: targetLanguage)] {
            out += "<|im_start|>user\n<text>\(exSrc)</text>"
            if prefillEmptyThink { out += "\n/no_think" }
            out += "<|im_end|>\n<|im_start|>assistant\n"
            if prefillEmptyThink { out += "<think>\n\n</think>\n\n" }
            out += "\(exTgt)<|im_end|>\n"
        }

        out += "<|im_start|>user\n"
        if let prev = lastSameTargetContext(recentHistory, targetLanguage: targetLanguage) {
            out += "Context (do NOT repeat): " +
                "\(prev.sourceText.trimmingCharacters(in: .whitespacesAndNewlines)) -> " +
                "\(prev.translatedText.trimmingCharacters(in: .whitespacesAndNewlines))\n"
        }
        out += "<text>\(cleaned)</text>"
        if prefillEmptyThink { out += "\n/no_think" }
        out += "<|im_end|>\n<|im_start|>assistant\n"
        if prefillEmptyThink { out += "<think>\n\n</think>\n\n" }
        return out
    }

    static func buildTranslationPrompt(
        sourceText: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        recentHistory: [ContextPair] = [],
        modelFamily: LlmModelFamily = .qwen35,
        prefillEmptyThink: Bool = true,
        strictRetry: Bool = false
    ) -> String {
        guard !targetLanguage.isRecordOnly else { return "" }
        switch modelFamily {
        case .hyMt2:
            return buildHyMt2Prompt(
                sourceText: sourceText,
                sourceLanguage: sourceLanguage,
                targetLanguage: targetLanguage,
                recentHistory: recentHistory,
                strictRetry: strictRetry
            )
        case .qwen35:
            return buildQwen35Prompt(
                sourceText: sourceText,
                sourceLanguage: sourceLanguage,
                targetLanguage: targetLanguage,
                recentHistory: recentHistory,
                strictRetry: strictRetry
            )
        case .qwen3Small:
            return buildQwen3SmallPrompt(
                sourceText: sourceText,
                sourceLanguage: sourceLanguage,
                targetLanguage: targetLanguage,
                recentHistory: recentHistory,
                prefillEmptyThink: prefillEmptyThink,
                strictRetry: strictRetry
            )
        }
    }

    /// 檢查 5×5 語種翻譯結果是否發生「空譯文／殘留不屬於目標語言的假名諺文／原文照抄」異常
    static func hasScriptLeakage(
        output: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        sourceText: String
    ) -> Bool {
        let trimmed = output.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return true }

        var kana = 0
        var hangul = 0
        var cjk = 0
        var latin = 0
        for scalar in trimmed.unicodeScalars {
            let v = scalar.value
            if (0x3040...0x309F).contains(v) || (0x30A0...0x30FF).contains(v) || (0xFF66...0xFF9F).contains(v) {
                kana += 1
            } else if (0xAC00...0xD7AF).contains(v) || (0x1100...0x11FF).contains(v) || (0x3130...0x318F).contains(v) {
                hangul += 1
            } else if (0x4E00...0x9FFF).contains(v) || (0x3400...0x4DBF).contains(v) {
                cjk += 1
            } else if (0x41...0x5A).contains(v) || (0x61...0x7A).contains(v) {
                latin += 1
            }
        }

        switch targetLanguage {
        case .zhTw, .zhCn:
            if kana > 0 || hangul > 0 { return true }
            if cjk == 0 && latin >= 4 { return true }
        case .en:
            let nonLatin = kana + hangul + cjk
            if nonLatin > 0 && (latin == 0 || nonLatin * 4 >= latin) { return true }
        case .ja:
            if hangul > 0 { return true }
            if sourceLanguage == .zh && kana == 0 && trimmed == sourceText.trimmingCharacters(in: .whitespacesAndNewlines) {
                return true
            }
            if kana == 0 && cjk > 0 && trimmed.count >= 4 { return true }
            if sourceLanguage == .en && kana == 0 && cjk == 0 && latin > 0 { return true }
        case .ko:
            if kana > 0 || hangul == 0 { return true }
        case .none:
            return false
        }

        let cleanedSource = sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        if !targetLanguage.matchesSpoken(sourceLanguage) &&
            cleanedSource.count >= 4 &&
            trimmed.caseInsensitiveCompare(cleanedSource) == .orderedSame {
            return true
        }
        return false
    }

    private static let metaPrefixes = [
        "翻譯：", "翻譯:", "翻译：", "翻译:", "譯文：", "譯文:", "译文：", "译文:",
        "中文：", "中文:", "繁體中文：", "繁體中文:", "简体中文：", "简体中文:",
        "英文：", "英文:", "日文：", "日文:", "韓文：", "韓文:", "韩语：", "韩语:",
        "Translation:", "translation:", "Translated:", "Output:", "Result:"
    ]

    static func cleanFinalTranslation(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let xmlTags = ["<text>", "</text>", "<source>", "</source>", "<translation>", "</translation>", "<output>", "</output>"]
        for tag in xmlTags where s.contains(tag) {
            s = s.replacingOccurrences(of: tag, with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        }
        for prefix in metaPrefixes where s.hasPrefix(prefix) {
            s = String(s.dropFirst(prefix.count)).trimmingCharacters(in: .whitespacesAndNewlines)
            break
        }
        let pairs: [(Character, Character)] = [("\"", "\""), ("「", "」"), ("『", "』"), ("“", "”")]
        for (open, close) in pairs {
            if s.count >= 2, s.first == open, s.last == close {
                let inner = String(s.dropFirst().dropLast()).trimmingCharacters(in: .whitespacesAndNewlines)
                if !inner.contains(close) {
                    s = inner
                }
            }
        }
        return s
    }

    // MARK: - 載入與推論

    func loadModel(at url: URL, config: LlamaConfig? = nil, forceCPU: Bool = false) async throws {
        let family = LlmModelFamily.fromFileName(url.lastPathComponent)
        let baseConfig = config ?? family.recommendedConfig()
        let effectiveGpuLayers: Int32 = forceCPU ? 0 : baseConfig.gpuLayers
        let resolvedConfig = LlamaConfig(
            contextSize: baseConfig.contextSize,
            batchSize: baseConfig.batchSize,
            threads: baseConfig.threads,
            gpuLayers: effectiveGpuLayers,
            maxTokens: baseConfig.maxTokens,
            temperature: baseConfig.temperature,
            topP: baseConfig.topP,
            topK: baseConfig.topK,
            repeatPenalty: baseConfig.repeatPenalty
        )
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            llmQueue.async {
                do {
                    try self.bridge.loadModel(
                        atPath: url.path,
                        contextSize: resolvedConfig.contextSize,
                        batchSize: resolvedConfig.batchSize,
                        threads: resolvedConfig.threads,
                        nGpuLayers: resolvedConfig.gpuLayers
                    )
                    self.activeConfig = resolvedConfig
                    self.activeFamily = family
                    self.isQwen3Model = url.lastPathComponent.localizedCaseInsensitiveContains("qwen3")
                    self.loadedWithCpuOnly = (effectiveGpuLayers == 0)
                    continuation.resume()
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    func translateStreaming(
        sourceText: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        recentHistory: [ContextPair],
        temperatureOverride: Float? = nil,
        allowLeakRetry: Bool = true,
        onToken: @escaping (_ delta: String, _ accumulated: String) -> Void
    ) async throws -> String {
        if targetLanguage.isRecordOnly { return "" }
        let cleaned = sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.isEmpty { return "" }

        return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<String, Error>) in
            llmQueue.async {
                guard self.bridge.isLoaded else {
                    continuation.resume(throwing: NSError(
                        domain: "LlamaTranslator",
                        code: -1,
                        userInfo: [NSLocalizedDescriptionKey: "LLM 模型尚未載入"]
                    ))
                    return
                }

                let cfg = self.activeConfig
                let family = self.activeFamily
                let initialTemp = temperatureOverride ?? cfg.temperature
                let dynamicMaxTokens = min(cfg.maxTokens, max(48, Int32(cleaned.count * 3)))
                let firstPrompt = Self.buildTranslationPrompt(
                    sourceText: cleaned,
                    sourceLanguage: sourceLanguage,
                    targetLanguage: targetLanguage,
                    recentHistory: recentHistory,
                    modelFamily: family,
                    prefillEmptyThink: self.isQwen3Model,
                    strictRetry: false
                )

                var (status, rawOutput) = self.runSingleInference(
                    prompt: firstPrompt,
                    cfg: cfg,
                    maxTokens: dynamicMaxTokens,
                    temperature: initialTemp,
                    onToken: onToken
                )
                var output = Self.cleanFinalTranslation(rawOutput)

                let shouldRetry = status == .OK && (
                    output.isEmpty || (allowLeakRetry && Self.hasScriptLeakage(
                        output: output,
                        sourceLanguage: sourceLanguage,
                        targetLanguage: targetLanguage,
                        sourceText: cleaned
                    ))
                )
                if shouldRetry {
                    NSLog("[LlamaTranslator] Empty or script-leaked (%@->%@, family=%@); auto-retrying",
                          sourceLanguage.rawValue, targetLanguage.rawValue, family.rawValue)
                    let retryPrompt = Self.buildTranslationPrompt(
                        sourceText: cleaned,
                        sourceLanguage: sourceLanguage,
                        targetLanguage: targetLanguage,
                        recentHistory: [],
                        modelFamily: family,
                        prefillEmptyThink: self.isQwen3Model,
                        strictRetry: true
                    )
                    let retryTemp: Float = initialTemp <= 0.05 ? 0.25 : min(0.55, initialTemp + 0.15)
                    let retryRes = self.runSingleInference(
                        prompt: retryPrompt,
                        cfg: cfg,
                        maxTokens: dynamicMaxTokens,
                        temperature: retryTemp,
                        onToken: onToken
                    )
                    status = retryRes.0
                    let retryCleaned = Self.cleanFinalTranslation(retryRes.1)
                    if !retryCleaned.isEmpty || output.isEmpty {
                        output = retryCleaned
                    }
                }

                switch status {
                case .OK:
                    continuation.resume(returning: output)
                case .cancelled:
                    continuation.resume(throwing: CancellationError())
                default:
                    continuation.resume(throwing: NSError(
                        domain: "LlamaTranslator",
                        code: Int(status.rawValue),
                        userInfo: [NSLocalizedDescriptionKey: "llama.cpp 翻譯推論失敗 (code=\(status.rawValue))"]
                    ))
                }
            }
        }
    }

    private func runSingleInference(
        prompt: String,
        cfg: LlamaConfig,
        maxTokens: Int32,
        temperature: Float,
        onToken: @escaping (_ delta: String, _ accumulated: String) -> Void
    ) -> (LlamaStreamStatus, String) {
        var accumulated = ""
        var lastEmitTime: TimeInterval = 0
        let filter = ThinkBlockStreamFilter { cleanDelta in
            if !cleanDelta.isEmpty {
                accumulated += cleanDelta
                let now = ProcessInfo.processInfo.systemUptime
                if now - lastEmitTime >= 0.08 {
                    lastEmitTime = now
                    onToken(cleanDelta, accumulated)
                }
            }
        }
        let status = bridge.generateStream(
            withPrompt: prompt,
            maxTokens: maxTokens,
            temperature: temperature,
            topP: cfg.topP,
            topK: cfg.topK,
            repeatPenalty: cfg.repeatPenalty
        ) { piece in
            filter.push(piece)
        }
        filter.flush()
        return (status, accumulated.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    func cancelCurrentTranslation() {
        bridge.cancelCurrentGeneration()
    }

    func releaseModel() {
        bridge.cancelCurrentGeneration()
        llmQueue.async {
            self.bridge.releaseModel()
        }
    }
}

/// 零延遲過濾器：濾除 Qwen3 量化模型偶發的開頭 `<think>\n\n</think>\n\n` 與前置空行
final class ThinkBlockStreamFilter {
    private enum State {
        case checkingPrefix
        case insideThink
        case passthrough
    }

    private static let openTag = "<think>"
    private static let closeTag = "</think>"

    private var state: State = .checkingPrefix
    private var pending = ""
    private let onEmit: (String) -> Void

    init(onEmit: @escaping (String) -> Void) {
        self.onEmit = onEmit
    }

    func push(_ chunk: String) {
        guard !chunk.isEmpty else { return }
        switch state {
        case .passthrough:
            onEmit(chunk)
        case .checkingPrefix:
            handleCheckingPrefix(chunk)
        case .insideThink:
            handleInsideThink(chunk)
        }
    }

    func flush() {
        if state == .checkingPrefix && !pending.isEmpty {
            let trimmed = trimLeadingWhitespace(pending)
            pending = ""
            state = .passthrough
            if !trimmed.isEmpty {
                onEmit(trimmed)
            }
        }
    }

    private func handleCheckingPrefix(_ chunk: String) {
        pending += chunk
        let trimmed = trimLeadingWhitespace(pending)
        if trimmed.isEmpty {
            pending = ""
            return
        }
        pending = trimmed

        if trimmed.hasPrefix(Self.openTag) {
            let afterOpen = String(trimmed.dropFirst(Self.openTag.count))
            pending = ""
            state = .insideThink
            if !afterOpen.isEmpty {
                handleInsideThink(afterOpen)
            }
        } else if Self.openTag.hasPrefix(trimmed) {
            // 等待收齊 "<think>"
        } else {
            let out = pending
            pending = ""
            state = .passthrough
            onEmit(out)
        }
    }

    private func handleInsideThink(_ chunk: String) {
        pending += chunk
        if let range = pending.range(of: Self.closeTag) {
            let afterClose = trimLeadingWhitespace(String(pending[range.upperBound...]))
            pending = ""
            state = .passthrough
            if !afterClose.isEmpty {
                onEmit(afterClose)
            }
        }
    }

    private func trimLeadingWhitespace(_ str: String) -> String {
        var idx = str.startIndex
        while idx < str.endIndex && (str[idx] == "\r" || str[idx] == "\n" || str[idx] == " ") {
            idx = str.index(after: idx)
        }
        return String(str[idx...])
    }
}
