package com.bilingual.subtitle.llm

import com.bilingual.subtitle.billing.ProGate
import com.bilingual.subtitle.model.ContextPair
import com.bilingual.subtitle.model.ModelCatalogParser
import com.bilingual.subtitle.model.RemoteModelCategory
import com.bilingual.subtitle.model.SpokenLanguage
import com.bilingual.subtitle.model.TargetLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaTranslatorPromptTest {

    @Test
    fun modelFamilyDetectionAndConfigs() {
        assertEquals(LlmModelFamily.HY_MT2, LlmModelFamily.fromFileName("Hy-MT2-1.8B-Q3_K_M.gguf"))
        assertEquals(LlmModelFamily.HY_MT2, LlmModelFamily.fromFileName("Hy-MT2-1.8B-Q4_K_M.gguf"))
        assertEquals(LlmModelFamily.QWEN3_5, LlmModelFamily.fromFileName("Qwen3.5-0.8B-Q4_K_M.gguf"))
        assertEquals(LlmModelFamily.QWEN3_0_6B, LlmModelFamily.fromFileName("Qwen3-0.6B-Q4_K_M.gguf"))

        assertEquals(0.6f, LlmModelFamily.HY_MT2.recommendedConfig().topP)
        assertEquals(1.05f, LlmModelFamily.QWEN3_5.recommendedConfig().repeatPenalty)
        assertEquals(1.06f, LlmModelFamily.QWEN3_0_6B.recommendedConfig().repeatPenalty)
    }

    @Test
    fun proGateMatchesThreeModelTiers() {
        assertFalse(ProGate.isProOnlyModelName("Qwen3-0.6B-Q4_K_M.gguf", 397_000_000L))
        assertFalse(ProGate.isProOnlyModelName("Qwen3.5-0.8B-Q4_K_M.gguf", 532_500_000L))
        assertTrue(ProGate.isProOnlyModelName("Hy-MT2-1.8B-Q3_K_M.gguf", 951_000_000L))
    }

    @Test
    fun fallbackCatalogContainsExactThreeLlms() {
        val llmIds = ModelCatalogParser.fallbackCatalog
            .filter { it.category == RemoteModelCategory.LLM }
            .map { it.id }
        assertEquals(listOf("qwen3-0.6b-q4km", "qwen35-0.8b-q4km", "hymt2-1.8b-q3km"), llmIds)

        val ttsItems = ModelCatalogParser.fallbackCatalog
            .filter { it.category == RemoteModelCategory.TTS }
        assertEquals(
            listOf("tts-supertonic3-multilang", "tts-zh-aishell3", "tts-ko-mimic3"),
            ttsItems.map { it.id }
        )
        assertTrue(ttsItems.all { !it.requiresPro })
    }

    @Test
    fun hymt2PromptUsesNativeTemplateAndFiltersCrossDirectionHistory() {
        val mismatchedHistory = listOf(
            ContextPair(
                sourceText = "Can we push the meeting back thirty minutes",
                translatedText = "我們可以把會議延後三十分鐘嗎",
                sourceLanguage = SpokenLanguage.EN,
                targetLanguage = TargetLanguage.ZH_TW
            )
        )
        val prompt = LlamaTranslator.buildTranslationPrompt(
            sourceText = "可以啊那我們改成四點半開始",
            sourceLanguage = SpokenLanguage.ZH,
            targetLanguage = TargetLanguage.EN,
            recentHistory = mismatchedHistory,
            modelFamily = LlmModelFamily.HY_MT2
        )
        assertTrue(prompt.startsWith("<\uFF5Chy_begin\u2581of\u2581sentence\uFF5C><\uFF5Chy_User\uFF5C>"))
        assertTrue(prompt.endsWith("<\uFF5Chy_Assistant\uFF5C>"))
        assertFalse(prompt.contains("<|im_start|>"))
        assertFalse(prompt.contains("/no_think"))
        assertFalse(prompt.contains("背景信息")) // 異目標語前文必須被過濾掉
        assertTrue(prompt.contains("严禁补全或续写"))

        val sameTargetHistory = listOf(
            ContextPair(
                sourceText = "不好意思我想請問一下",
                translatedText = "すみません、ちょっと伺いたいのですが",
                sourceLanguage = SpokenLanguage.ZH,
                targetLanguage = TargetLanguage.JA
            )
        )
        val contPrompt = LlamaTranslator.buildTranslationPrompt(
            sourceText = "這附近的藥妝店開到幾點",
            sourceLanguage = SpokenLanguage.ZH,
            targetLanguage = TargetLanguage.JA,
            recentHistory = sameTargetHistory,
            modelFamily = LlmModelFamily.HY_MT2
        )
        assertTrue(contPrompt.contains("【背景信息】"))
        assertTrue(contPrompt.contains("不要翻译上文"))
    }

    @Test
    fun qwen35PromptUsesV3Stream2ShotAndDisablesThinkingWithoutNoThinkTag() {
        val prompt = LlamaTranslator.buildTranslationPrompt(
            sourceText = "Um, I was thinking maybe we could",
            sourceLanguage = SpokenLanguage.EN,
            targetLanguage = TargetLanguage.ZH_TW,
            modelFamily = LlmModelFamily.QWEN3_5
        )
        assertTrue(prompt.contains("<|im_start|>system\n"))
        assertTrue(prompt.contains("Speech (English): Could you open the window a little bit?"))
        assertTrue(prompt.contains("Speech (English): Well, I think tomorrow we might"))
        assertTrue(prompt.contains("Speech (English): Um, I was thinking maybe we could"))
        assertFalse(prompt.contains("/no_think"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))
    }

    @Test
    fun qwen06PromptUsesV4Clean1ShotAndTextBoundary() {
        val prompt = LlamaTranslator.buildTranslationPrompt(
            sourceText = "괜찮아요, 천천히 하세요.",
            sourceLanguage = SpokenLanguage.KO,
            targetLanguage = TargetLanguage.ZH_TW,
            modelFamily = LlmModelFamily.QWEN3_0_6B,
            prefillEmptyThink = true
        )
        assertTrue(prompt.contains("<text>정말 감사합니다.</text>"))
        assertTrue(prompt.contains("<text>괜찮아요, 천천히 하세요.</text>\n/no_think"))
        assertFalse(prompt.contains("오늘 날씨가")) // 確認不包含舊版會洩漏的天氣例句
        assertTrue(prompt.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))
    }

    @Test
    fun cleanFinalTranslationStripsTagsAndConvertsS2T() {
        val cleaned = LlamaTranslator.cleanFinalTranslation(
            raw = "翻譯：「<text>请问这附近哪里有地铁站过议妆</text>」",
            targetLanguage = TargetLanguage.ZH_TW
        )
        assertEquals("請問這附近哪裡有地鐵站過議妝", cleaned)
    }

    @Test
    fun scriptLeakageStrictChecks() {
        assertTrue(
            LlamaTranslator.hasScriptLeakage(
                output = "Where is the station?",
                sourceLanguage = SpokenLanguage.EN,
                targetLanguage = TargetLanguage.ZH_TW,
                sourceText = "Where is the station?"
            )
        )
        assertTrue(
            LlamaTranslator.hasScriptLeakage(
                output = "便利商店刷卡",
                sourceLanguage = SpokenLanguage.ZH,
                targetLanguage = TargetLanguage.JA,
                sourceText = "便利商店可以刷卡嗎"
            )
        )
        assertFalse(
            LlamaTranslator.hasScriptLeakage(
                output = "不好意思，這個可以用 PayPay 嗎？",
                sourceLanguage = SpokenLanguage.JA,
                targetLanguage = TargetLanguage.ZH_TW,
                sourceText = "すみません、これPayPay使えますか"
            )
        )
    }
}
