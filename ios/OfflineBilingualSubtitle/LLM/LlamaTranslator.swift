import Foundation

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
        let profile = DeviceMemoryProfile.current
        return LlamaConfig(
            contextSize: profile.contextSize,
            batchSize: profile.batchSize,
            threads: profile.cpuThreads,
            gpuLayers: profile.gpuLayers,
            maxTokens: 192,
            temperature: 0.0,
            topP: 0.8,
            topK: 20,
            repeatPenalty: 1.08
        )
    }
}

/// 第二階段本地 LLM 翻譯引擎（llama.cpp + Apple Metal GPU 加速）
/// 所有模型載入與推論嚴格在獨立序列佇列 `LLMThread` 循序執行，避免搶佔 ASR 執行緒。
/// 支援中／英／日／韓／粵 5×5 全語種口譯與「空譯文／殘留原文假名諺文」自動重試。
final class LlamaTranslator {

    static let maxContextPairs = 1

    private let llmQueue = DispatchQueue(label: "com.bilingual.subtitle.LLMThread", qos: .default)
    private let bridge = LlamaBridge()
    private var activeConfig: LlamaConfig = .adaptiveDefault()
    private var isQwen3Model: Bool = true

    var isModelLoaded: Bool {
        bridge.isLoaded
    }

    // MARK: - 5×5 Prompt 組裝

    private static func targetLabelForPrompt(
        _ target: TargetLanguage,
        useSimplified: Bool,
        useEnglish: Bool
    ) -> String {
        if useEnglish {
            switch target {
            case .zhTw: return "Traditional Chinese"
            case .zhCn: return "Simplified Chinese"
            case .en: return "English"
            case .ja: return "Japanese"
            case .ko: return "Korean"
            case .none: return ""
            }
        }
        if useSimplified {
            switch target {
            case .zhTw: return "繁体中文"
            case .zhCn: return "简体中文"
            case .en: return "英语"
            case .ja: return "日语"
            case .ko: return "韩语"
            case .none: return ""
            }
        }
        return target.promptLabel
    }

    private static func buildSystemPrompt(
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        strictRetry: Bool = false
    ) -> String {
        switch targetLanguage {
        case .zhTw:
            let src = sourceLanguage.promptName
            let langRule: String
            switch sourceLanguage {
            case .ja:
                langRule = "務必將所有日文假名、片假名外來語、日文漢字慣用語與語氣詞（如はい、大丈夫、なるほど等）完整譯成台灣日常繁體中文，絕不可殘留任何日文假名或原文。"
            case .ko:
                langRule = "務必將所有韓文、外來語與語氣詞完整譯成台灣日常繁體中文，絕不可殘留任何韓文字母或羅馬拼音。"
            case .yue:
                langRule = "務必將粵語口語詞彙（如佢、喺、唔、冇、嘅等）完整轉譯成自然標準的書面繁體中文，不可保留粵語方言字。"
            case .en:
                langRule = "請以自然口語化的台灣繁體中文表達，不要生硬直譯。"
            case .zh:
                langRule = "請直接轉換為台灣常用繁體中文與慣用語。"
            }
            let retryEmphasis = strictRetry ? "特別注意：絕對不可留白、不可照抄原文、不可夾雜任何日文假名或外文字母。" : ""
            return "你是專業即時口譯員。請將\(src)口語直接翻譯成自然流暢的台灣繁體中文。\(langRule)即使原文很短或不完整，也要翻出對應意思。只輸出純繁體中文譯文，不要加任何解釋、括號註解、引號或原文。\(retryEmphasis)"

        case .zhCn:
            let src = sourceLanguage.promptNameCn
            let langRule: String
            switch sourceLanguage {
            case .ja:
                langRule = "务必将所有日文假名、片假名外来语、日文汉字惯用语和语气词（如はい、大丈夫、なるほど等）完整译成自然地道的简体中文，绝不可残留任何日文假名或原文。"
            case .ko:
                langRule = "务必将所有韩文、外来语和语气词完整译成自然地道的简体中文，绝不可残留任何韩文字母或罗马拼音。"
            case .yue:
                langRule = "务必将粤语口语词汇（如佢、喺、唔、冇、嘅等）完整转译成自然标准的书面简体中文，不可保留粤语方言字。"
            case .en:
                langRule = "请用自然口语化的简体中文表达，不要生硬直译。"
            case .zh:
                langRule = "请直接整理为自然流畅的简体中文。"
            }
            let retryEmphasis = strictRetry ? "特别注意：绝对不可留白、不可照抄原文、不可夹杂任何日文假名或外文字母。" : ""
            return "你是专业即时口译员。请将\(src)口语直接翻译成自然流畅的简体中文。\(langRule)即使原文很短或不完整，也要翻出对应意思。只输出纯简体中文译文，不要加任何解释、括号注解、引号或原文。\(retryEmphasis)"

        case .en:
            let src = sourceLanguage.promptNameEn
            let retryEmphasis = strictRetry
                ? " IMPORTANT: Output MUST be pure English only; never leave empty or include any non-English script."
                : ""
            return "You are a real-time spoken interpreter. Translate the \(src) speech directly into natural, idiomatic conversational English. Translate even short fragments or interjections naturally. Output ONLY the English translation with no explanations, notes, quotes, romanization, or original text.\(retryEmphasis)"

        case .ja:
            let src = sourceLanguage.promptName
            let retryEmphasis = strictRetry ? "特別注意：必須輸出自然純日文，絕不可照抄中文／韓文／英文原文或留白。" : ""
            return "你是專業即時口譯員。請將\(src)口語直接翻譯成自然道地的日文口語（適當使用丁寧語です／ます）。即使原文很短或不完整，也要翻出對應日文表達。只輸出純日文翻譯結果，絕不可夾雜中文、韓文、括號注音、羅馬拼音、引號或任何解釋。\(retryEmphasis)"

        case .ko:
            let src = sourceLanguage.promptName
            let retryEmphasis = strictRetry ? "特別注意：必須輸出純韓文（諺文），絕不可夾雜中文、日文假名或留白。" : ""
            return "你是專業即時口譯員。請將\(src)口語直接翻譯成自然禮貌的韓文口語（해요체）。即使原文很短或不完整，也要翻出對應韓文表達。只輸出純韓文翻譯結果，絕不可夾雜中文、日文假名、漢字括號、羅馬拼音、引號或任何解釋。\(retryEmphasis)"

        case .none:
            return ""
        }
    }

    static func buildTranslationPrompt(
        sourceText: String,
        sourceLanguage: SpokenLanguage,
        targetLanguage: TargetLanguage,
        recentHistory: [ContextPair] = [],
        prefillEmptyThink: Bool = true,
        strictRetry: Bool = false
    ) -> String {
        let cleanedCurrent = sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        let validHistory = recentHistory
            .filter {
                !$0.sourceText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
                !$0.translatedText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
            .suffix(maxContextPairs)

        let isSimplified = targetLanguage == .zhCn
        let isEnglish = targetLanguage == .en
        let systemPrompt = buildSystemPrompt(
            sourceLanguage: sourceLanguage,
            targetLanguage: targetLanguage,
            strictRetry: strictRetry
        )

        func srcLabel(_ lang: SpokenLanguage) -> String {
            if isEnglish { return lang.promptNameEn }
            if isSimplified { return lang.promptNameCn }
            return lang.promptName
        }

        let tgtLabel = targetLabelForPrompt(targetLanguage, useSimplified: isSimplified, useEnglish: isEnglish)

        var userContent = ""
        if !validHistory.isEmpty {
            if isEnglish {
                userContent += "Context:\n"
            } else if isSimplified {
                userContent += "前文参考：\n"
            } else {
                userContent += "前文參考：\n"
            }
            for (index, pair) in validHistory.enumerated() {
                if index > 0 { userContent += "\n" }
                let source = pair.sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
                let translated = pair.translatedText.trimmingCharacters(in: .whitespacesAndNewlines)
                let pairSrc = srcLabel(pair.sourceLanguage)
                let pairTgt = targetLabelForPrompt(pair.targetLanguage, useSimplified: isSimplified, useEnglish: isEnglish)
                if isEnglish {
                    userContent += "\(pairSrc): \(source)\n\(pairTgt): \(translated)"
                } else {
                    userContent += "\(pairSrc)：\(source)\n\(pairTgt)：\(translated)"
                }
            }
            userContent += "\n\n"
        }

        let currentSrc = srcLabel(sourceLanguage)
        if isEnglish {
            userContent += "Translate the following \(currentSrc) into natural English:\n\(cleanedCurrent)"
        } else if isSimplified {
            userContent += "请将以下\(currentSrc)翻译成\(tgtLabel)：\n\(cleanedCurrent)"
        } else {
            userContent += "請將以下\(currentSrc)翻譯成\(tgtLabel)：\n\(cleanedCurrent)"
        }
        if prefillEmptyThink {
            // 獨立換行分隔 /no_think，避免緊貼無空格分隔的日文／韓文／中文句尾造成分詞干擾
            userContent += "\n/no_think"
        }

        let assistantPrefix = prefillEmptyThink ? "<think>\n\n</think>\n\n" : ""
        return "<|im_start|>system\n\(systemPrompt)<|im_end|>\n" +
            "<|im_start|>user\n\(userContent)<|im_end|>\n" +
            "<|im_start|>assistant\n\(assistantPrefix)"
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
        case .en:
            let nonLatin = kana + hangul + cjk
            if nonLatin > 0 && (latin == 0 || nonLatin * 4 >= latin) { return true }
        case .ja:
            if hangul > 0 { return true }
            if sourceLanguage == .zh && kana == 0 && trimmed == sourceText.trimmingCharacters(in: .whitespacesAndNewlines) {
                return true
            }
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

    static func cleanFinalTranslation(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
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

    func loadModel(at url: URL, config: LlamaConfig = .adaptiveDefault()) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            llmQueue.async {
                do {
                    try self.bridge.loadModel(
                        atPath: url.path,
                        contextSize: config.contextSize,
                        batchSize: config.batchSize,
                        threads: config.threads,
                        nGpuLayers: config.gpuLayers
                    )
                    self.activeConfig = config
                    self.isQwen3Model = url.lastPathComponent.localizedCaseInsensitiveContains("qwen3")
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
                let initialTemp = temperatureOverride ?? cfg.temperature
                let dynamicMaxTokens = min(cfg.maxTokens, max(48, Int32(cleaned.count * 3)))
                let firstPrompt = Self.buildTranslationPrompt(
                    sourceText: cleaned,
                    sourceLanguage: sourceLanguage,
                    targetLanguage: targetLanguage,
                    recentHistory: recentHistory,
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
                    NSLog("[LlamaTranslator] Empty or script-leaked (%@->%@); auto-retrying",
                          sourceLanguage.rawValue, targetLanguage.rawValue)
                    let retryPrompt = Self.buildTranslationPrompt(
                        sourceText: cleaned,
                        sourceLanguage: sourceLanguage,
                        targetLanguage: targetLanguage,
                        recentHistory: [],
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
