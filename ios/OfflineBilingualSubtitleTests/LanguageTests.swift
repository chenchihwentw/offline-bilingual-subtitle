import XCTest
@testable import OfflineBilingualSubtitle

/// 語言規則：介面語言、「譯文」自動規則
final class LanguageResolverTests: XCTestCase {
    func testUILanguageFromIdentifier() {
        let cases: [(String, UILanguage)] = [
            ("zh-Hans-CN", .zhHans), ("zh-Hans", .zhHans), ("zh-CN", .zhHans), ("zh", .zhHans), ("zh-SG", .zhHans),
            ("zh-Hant-TW", .zhHant), ("zh-Hant", .zhHant), ("zh-TW", .zhHant), ("zh-HK", .zhHant), ("zh_Hant_HK", .zhHant),
            ("zh-MO", .zhHant), ("zh-Hans-HK", .zhHans), ("yue-Hant-HK", .zhHant), ("yue-Hans-CN", .zhHans), ("yue", .zhHant),
            ("en-US", .en), ("en", .en), ("ja-JP", .ja), ("ja", .ja), ("ko-KR", .ko), ("ko", .ko),
            ("fr-FR", .zhHant), ("zu", .zhHant), ("", .zhHant)
        ]
        for (identifier, expected) in cases {
            XCTAssertEqual(LanguageResolver.uiLanguage(forIdentifier: identifier), expected, identifier)
        }
    }

    func testSystemUILanguageUsesBundleMatchThenFallsBackToChinese() {
        XCTAssertEqual(LanguageResolver.systemUILanguage(preferredLocalizations: ["zh-Hans"], preferredLanguages: ["zh-Hans-CN"]), .zhHans)
        XCTAssertEqual(LanguageResolver.systemUILanguage(preferredLocalizations: ["zh-Hant"], preferredLanguages: ["zh-Hant-TW"]), .zhHant)
        XCTAssertEqual(LanguageResolver.systemUILanguage(preferredLocalizations: ["en"], preferredLanguages: ["ja-JP", "zh-Hans"]), .ja)
        XCTAssertEqual(LanguageResolver.systemUILanguage(preferredLocalizations: ["en"], preferredLanguages: ["ko-KR"]), .ko)
        // iOS 對不到粵語時退回 en，仍應顯示繁中
        XCTAssertEqual(LanguageResolver.systemUILanguage(preferredLocalizations: ["en"], preferredLanguages: ["yue-Hant-HK"]), .zhHant)
    }

    func testSystemChineseScriptIsFirstChineseInList() {
        XCTAssertEqual(LanguageResolver.systemChineseScript(preferredLanguages: ["en-US", "zh-Hant-TW", "zh-Hans"]), .hant)
        XCTAssertEqual(LanguageResolver.systemChineseScript(preferredLanguages: ["ja", "zh-Hans-CN"]), .hans)
        XCTAssertNil(LanguageResolver.systemChineseScript(preferredLanguages: ["en-US", "fr"]))
    }

    func testChineseScriptRules() {
        typealias R = LanguageResolver
        XCTAssertEqual(R.chineseScript(preference: .auto, uiLanguage: .zhHans, systemChinese: .hant), .hans)
        XCTAssertEqual(R.chineseScript(preference: .auto, uiLanguage: .zhHant, systemChinese: .hans), .hant)
        XCTAssertEqual(R.chineseScript(preference: .auto, uiLanguage: .en, systemChinese: .hant), .hant)
        XCTAssertEqual(R.chineseScript(preference: .auto, uiLanguage: .en, systemChinese: nil), .hant)
        XCTAssertEqual(R.chineseScript(preference: .auto, uiLanguage: .ja, systemChinese: nil), .hant)
        XCTAssertEqual(R.chineseScript(preference: .auto, uiLanguage: .ko, systemChinese: .hans), .hans)
        XCTAssertEqual(R.chineseScript(preference: .hant, uiLanguage: .zhHans, systemChinese: .hans), .hant)
        XCTAssertEqual(R.chineseScript(preference: .hans, uiLanguage: .zhHant, systemChinese: .hant), .hans)
    }

    @MainActor
    func testSettingsPersistAndResolve() throws {
        let suite = "LanguageTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }

        let settings = AppSettings(defaults: defaults, systemLanguage: .zhHant, systemChinese: .hant)
        XCTAssertEqual(settings.uiLanguagePreference, .system)
        XCTAssertEqual(settings.uiLanguage, .zhHant)
        XCTAssertEqual(settings.chineseScript, .hant)
        XCTAssertEqual(settings.micSensitivity, .high)
        XCTAssertEqual(settings.captionSize, .small)
        XCTAssertEqual(settings.strings.appTitle, Strings.zhHant.appTitle)

        settings.uiLanguagePreference = .en
        XCTAssertEqual(settings.strings.appTitle, Strings.en.appTitle)
        XCTAssertEqual(settings.chineseScript, .hant, "英文介面的譯文看手機語言")
        settings.chineseScriptPreference = .hans
        settings.sourceLanguage = .ja
        settings.targetLanguage = .zhCn
        settings.isBidirectional = true
        settings.micSensitivity = .ultra
        settings.captionSize = .large

        let reloaded = AppSettings(defaults: defaults, systemLanguage: .zhHant, systemChinese: .hant)
        XCTAssertEqual(reloaded.uiLanguagePreference, .en)
        XCTAssertEqual(reloaded.chineseScript, .hans)
        XCTAssertEqual(reloaded.sourceLanguage, .ja)
        XCTAssertEqual(reloaded.targetLanguage, .zhCn)
        XCTAssertTrue(reloaded.isBidirectional)
        XCTAssertEqual(reloaded.micSensitivity, .ultra)
        XCTAssertEqual(reloaded.captionSize, .large)
    }
}

/// 簡繁轉換（OpenCC 詞庫，最長詞優先）
final class ChineseConverterTests: XCTestCase {
    private let converter = ChineseConverter.shared

    func testSimplifiedToTaiwanTraditional() {
        let cases: [(String, String)] = [
            ("头发", "頭髮"), ("干净", "乾淨"), ("系统", "系統"), ("后来", "後來"), ("里面", "裡面"),
            ("皇后", "皇后"), ("公里", "公里"), ("发现", "發現"), ("理发", "理髮"), ("一只猫", "一隻貓"),
            ("我们的系统后来升级了，里面的头发样本都很干净。", "我們的系統後來升級了，裡面的頭髮樣本都很乾淨。"),
            ("下周三开会，记得带样品。", "下週三開會，記得帶樣品。")
        ]
        for (input, expected) in cases {
            XCTAssertEqual(converter.convert(input, to: .hant), expected, input)
        }
    }

    func testTraditionalToSimplified() {
        let cases: [(String, String)] = [
            ("頭髮", "头发"), ("乾淨", "干净"), ("後來", "后来"), ("裡面", "里面"),
            ("請問最近的捷運站怎麼走？", "请问最近的捷运站怎么走？"),
            ("我們下週三開會，記得帶樣品。", "我们下周三开会，记得带样品。")
        ]
        for (input, expected) in cases {
            XCTAssertEqual(converter.convert(input, to: .hans), expected, input)
        }
    }

    func testNonChineseTextIsUntouched() {
        for text in ["", "Hello, world!", "Qwen3-1.7B 1.0 GB", "😀 OK"] {
            XCTAssertEqual(converter.convert(text, to: .hant), text)
            XCTAssertEqual(converter.convert(text, to: .hans), text)
        }
        XCTAssertEqual(converter.convert("Beta 版测试", to: .hant), "Beta 版測試")
    }
}

/// 來源語言與雙向開關 → 實際 ASR 組態
final class ResolvedAsrConfigTests: XCTestCase {
    func testResolveWithAllModels() {
        XCTAssertEqual(
            ResolvedAsrConfig.resolve(source: .enPro, isBidirectional: false, isRecordOnly: false, hasMoonshine: true, hasSenseVoice: true),
            ResolvedAsrConfig(backend: .moonshineEn, senseVoiceLanguage: "", fixedSpokenLanguage: .en)
        )
        XCTAssertEqual(
            ResolvedAsrConfig.resolve(source: .ja, isBidirectional: false, isRecordOnly: false, hasMoonshine: true, hasSenseVoice: true),
            ResolvedAsrConfig(backend: .senseVoice, senseVoiceLanguage: "ja", fixedSpokenLanguage: .ja)
        )
        // 開啟雙向互譯時自動切 SenseVoice auto 收聽雙方語音
        XCTAssertEqual(
            ResolvedAsrConfig.resolve(source: .enPro, isBidirectional: true, isRecordOnly: false, hasMoonshine: true, hasSenseVoice: true),
            ResolvedAsrConfig(backend: .senseVoice, senseVoiceLanguage: "auto", fixedSpokenLanguage: nil)
        )
        // 純記錄模式下保留原本鎖定的高精度英文模型
        XCTAssertEqual(
            ResolvedAsrConfig.resolve(source: .enPro, isBidirectional: true, isRecordOnly: true, hasMoonshine: true, hasSenseVoice: true),
            ResolvedAsrConfig(backend: .moonshineEn, senseVoiceLanguage: "", fixedSpokenLanguage: .en)
        )
    }

    func testResolveFallsBackToInstalledModel() {
        XCTAssertEqual(
            ResolvedAsrConfig.resolve(source: .enPro, isBidirectional: false, isRecordOnly: false, hasMoonshine: false, hasSenseVoice: true),
            ResolvedAsrConfig(backend: .senseVoice, senseVoiceLanguage: "en", fixedSpokenLanguage: .en)
        )
        XCTAssertEqual(
            ResolvedAsrConfig.resolve(source: .ja, isBidirectional: false, isRecordOnly: false, hasMoonshine: true, hasSenseVoice: false),
            ResolvedAsrConfig(backend: .moonshineEn, senseVoiceLanguage: "", fixedSpokenLanguage: .en)
        )
        XCTAssertNil(
            ResolvedAsrConfig.resolve(source: .auto, isBidirectional: false, isRecordOnly: false, hasMoonshine: false, hasSenseVoice: false)
        )
    }

    func testDetectSpokenLanguageHybridRules() {
        let autoConfig = ResolvedAsrConfig(backend: .senseVoice, senseVoiceLanguage: "auto", fixedSpokenLanguage: nil)
        XCTAssertEqual(SherpaAsrEngine.detectSpokenLanguage(config: autoConfig, text: "おはようございます", detectedLang: ""), .ja)
        XCTAssertEqual(SherpaAsrEngine.detectSpokenLanguage(config: autoConfig, text: "안녕하세요", detectedLang: ""), .ko)
        XCTAssertEqual(SherpaAsrEngine.detectSpokenLanguage(config: autoConfig, text: "大丈夫", detectedLang: "<|ja|>"), .ja)
        XCTAssertEqual(SherpaAsrEngine.detectSpokenLanguage(config: autoConfig, text: "我們明天下午三點開會討論", detectedLang: "<|ja|>"), .zh)
        XCTAssertEqual(SherpaAsrEngine.detectSpokenLanguage(config: autoConfig, text: "Hello world", detectedLang: "<|en|>"), .en)
        XCTAssertEqual(SherpaAsrEngine.cleanTranscript("..."), "")
        XCTAssertEqual(SherpaAsrEngine.cleanTranscript("<|ja|> はい。"), "はい。")
    }
}

/// 5×5 三家族提示詞、清理與殘留文字偵測
final class PromptTests: XCTestCase {
    func testHyMt2PromptUsesOfficialTemplate() {
        let prompt = LlamaTranslator.buildTranslationPrompt(
            sourceText: "今日はいい天気ですね",
            sourceLanguage: .ja,
            targetLanguage: .zhTw,
            modelFamily: .hyMt2
        )
        XCTAssertTrue(prompt.contains("hy_User"))
        XCTAssertTrue(prompt.contains("繁体中文（台湾用语）"))
        XCTAssertTrue(prompt.contains("今日はいい天気ですね"))
    }

    func testQwen35PromptUsesStreamTwoShot() {
        let prompt = LlamaTranslator.buildTranslationPrompt(
            sourceText: "大丈夫ですか",
            sourceLanguage: .ja,
            targetLanguage: .zhTw,
            modelFamily: .qwen35
        )
        XCTAssertTrue(prompt.contains("Speech (Japanese): 大丈夫ですか"))
        XCTAssertTrue(prompt.hasSuffix("<|im_start|>assistant\n<think>\n\n</think>\n\n"))
    }

    func testQwen3SmallPromptUsesTextTagBoundary() {
        let prompt = LlamaTranslator.buildTranslationPrompt(
            sourceText: "ありがとう",
            sourceLanguage: .ja,
            targetLanguage: .en,
            modelFamily: .qwen3Small,
            prefillEmptyThink: false
        )
        XCTAssertTrue(prompt.contains("<text>ありがとう</text>"))
        XCTAssertFalse(prompt.contains("<think>"))
    }

    func testCleanFinalTranslationStripsTagsAndMetaPrefix() {
        XCTAssertEqual(LlamaTranslator.cleanFinalTranslation("<text>翻譯：你好世界</text>"), "你好世界")
        XCTAssertEqual(LlamaTranslator.cleanFinalTranslation("「好的，沒問題」"), "好的，沒問題")
    }

    func testScriptLeakageDetectionAcrossPairs() {
        XCTAssertTrue(LlamaTranslator.hasScriptLeakage(output: "好的、ありがとう", sourceLanguage: .ja, targetLanguage: .zhTw, sourceText: "はい、ありがとう"))
        XCTAssertFalse(LlamaTranslator.hasScriptLeakage(output: "好的，謝謝你", sourceLanguage: .ja, targetLanguage: .zhTw, sourceText: "はい、ありがとう"))
        XCTAssertTrue(LlamaTranslator.hasScriptLeakage(output: "안녕", sourceLanguage: .ko, targetLanguage: .zhCn, sourceText: "안녕"))
        XCTAssertTrue(LlamaTranslator.hasScriptLeakage(output: "今天天氣很好", sourceLanguage: .zh, targetLanguage: .en, sourceText: "今天天氣很好"))
        XCTAssertFalse(LlamaTranslator.hasScriptLeakage(output: "The weather is nice today.", sourceLanguage: .zh, targetLanguage: .en, sourceText: "今天天氣很好"))
        XCTAssertTrue(LlamaTranslator.hasScriptLeakage(output: "Hello", sourceLanguage: .en, targetLanguage: .ko, sourceText: "Hello"))
        XCTAssertFalse(LlamaTranslator.hasScriptLeakage(output: "안녕하세요", sourceLanguage: .en, targetLanguage: .ko, sourceText: "Hello"))
    }
}

/// Qwen3 偶發的 <think> 區塊要濾掉，正文不能被吃掉
final class ThinkBlockStreamFilterTests: XCTestCase {
    private func run(_ pieces: [String]) -> String {
        var out = ""
        let filter = ThinkBlockStreamFilter { out += $0 }
        pieces.forEach(filter.push)
        filter.flush()
        return out
    }

    func testRemovesThinkBlockSplitAcrossPieces() {
        XCTAssertEqual(run(["<th", "ink>\n", "\n</thi", "nk>\n\nHello", " world"]), "Hello world")
    }

    func testPassesPlainTextAndTrimsLeadingNewlines() {
        XCTAssertEqual(run(["\n\n", "你好", "，世界"]), "你好，世界")
        XCTAssertEqual(run(["<", "b>bold"]), "<b>bold")
    }
}

/// 介面文字：簡中裡不能混入繁體字、繁中裡不能混入簡體字、英文裡不能有中文
final class StringsTests: XCTestCase {
    private func allTexts(_ s: Strings) -> [String: String] {
        var out: [String: String] = [:]
        for child in Mirror(reflecting: s).children {
            if let label = child.label, let value = child.value as? String { out[label] = value }
        }
        let oneArgument: [String: (String) -> String] = [
            "statusListeningRecordOnly": s.statusListeningRecordOnly,
            "captionSizeLabel": s.captionSizeLabel, "translationFailed": s.translationFailed,
            "speechModelMissingVad": s.speechModelMissingVad, "speechModelMissingEngine": s.speechModelMissingEngine,
            "micDenied": s.micDenied, "micNeeded": s.micNeeded, "cannotStartListening": s.cannotStartListening,
            "cannotResumeListening": s.cannotResumeListening, "importFailed": s.importFailed,
            "importedAndLoaded": s.importedAndLoaded, "phoneIsSetTo": s.phoneIsSetTo, "scriptNow": s.scriptNow,
            "memoryInfo": s.memoryInfo, "howToAddModelsBody": s.howToAddModelsBody, "versionFooter": s.versionFooter
        ]
        for (label, format) in oneArgument { out[label] = format("X") }
        out["statusListening"] = s.statusListening("X", "Y")
        out["statusListeningBidirectional"] = s.statusListeningBidirectional("X", "Y")
        out["statusPendingTranslations"] = s.statusPendingTranslations(3)
        out["exportAllCount"] = s.exportAllCount(5)
        out["exportSelectedCount"] = s.exportSelectedCount(3)
        out["selectedProgress"] = s.selectedProgress(2, 5)
        out["filesPath"] = s.filesPath("X", "Y")
        out["translationModelsTooLarge"] = s.translationModelsTooLarge(3, "Y")
        out["notEnoughMemory"] = s.notEnoughMemory("X", "Y", "Z")
        out["errInference"] = s.errInference(3)
        out["deviceFullMode"] = s.deviceFullMode(8)
        out["deviceCompactMode"] = s.deviceCompactMode(6)
        return out
    }

    func testEveryTextIsCovered() {
        XCTAssertEqual(allTexts(.zhHans).count, Mirror(reflecting: Strings.zhHans).children.count)
    }

    func testSimplifiedChineseHasNoTraditionalCharacters() {
        for (label, text) in allTexts(.zhHans) {
            XCTAssertEqual(ChineseConverter.shared.convert(text, to: .hans), text, "zhHans.\(label)")
        }
    }

    func testTraditionalChineseHasNoSimplifiedCharacters() {
        let openCCFalsePositives: Set<String> = ["scriptManualHint"]
        for (label, text) in allTexts(.zhHant) where !openCCFalsePositives.contains(label) {
            XCTAssertEqual(ChineseConverter.shared.convert(text, to: .hant), text, "zhHant.\(label)")
        }
    }

    func testEnglishHasNoChinese() {
        for (label, text) in allTexts(.en) {
            XCTAssertFalse(text.unicodeScalars.contains { (0x3400...0x9FFF).contains($0.value) }, "en.\(label): \(text)")
        }
    }

    func testJapaneseAndKoreanAreNonEmpty() {
        for (label, text) in allTexts(.ja) {
            XCTAssertFalse(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, "ja.\(label)")
        }
        for (label, text) in allTexts(.ko) {
            XCTAssertFalse(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, "ko.\(label)")
        }
    }

    func testProGateRules() throws {
        // 全功能開放：免費版同樣可匯出與使用任意大模型
        XCTAssertTrue(ProGate.canExportSubtitleFile(isPro: false))
        XCTAssertTrue(ProGate.canExportSubtitleFile(isPro: true))
        XCTAssertFalse(ProGate.isProOnlyModelName("Qwen3-0.6B-Q4_K_M.gguf", sizeBytes: 397_000_000))
        XCTAssertFalse(ProGate.isProOnlyModelName("Hy-MT2-1.8B-Q3_K_M.gguf", sizeBytes: 951_000_000))

        // 唯一差異：免費版每日累計 10 分鐘（600 秒）上限，Pro 無限
        XCTAssertFalse(ProGate.hasReachedDailyFreeLimit(usedSeconds: 599, isPro: false))
        XCTAssertTrue(ProGate.hasReachedDailyFreeLimit(usedSeconds: 600, isPro: false))
        XCTAssertFalse(ProGate.hasReachedDailyFreeLimit(usedSeconds: 9999, isPro: true))
        XCTAssertEqual(ProGate.remainingDailyFreeSeconds(usedSeconds: 120, isPro: false), 480)
        XCTAssertNil(ProGate.remainingDailyFreeSeconds(usedSeconds: 120, isPro: true))

        // 跨日自動重置
        let suite = "ProGateTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let day1 = Date(timeIntervalSince1970: 1_700_000_000)
        let day2 = day1.addingTimeInterval(86_400)
        XCTAssertEqual(ProGate.recordUsageSeconds(180, defaults: defaults, now: day1), 180)
        XCTAssertEqual(ProGate.getDailyUsedSeconds(defaults: defaults, now: day1), 180)
        XCTAssertEqual(ProGate.getDailyUsedSeconds(defaults: defaults, now: day2), 0)
    }
}
