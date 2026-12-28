package com.bilingual.subtitle.llm

import android.content.Context
import android.os.Process
import android.util.Log
import com.bilingual.subtitle.model.ContextPair
import com.bilingual.subtitle.model.SpokenLanguage
import com.bilingual.subtitle.model.TargetLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 支援的三套實測最佳化本地翻譯模型家族：
 * - [HY_MT2]：Hy-MT2-1.8B（Q3_K_M ~907MB / Q4_K_M ~1.08GB），使用 `hymt_v4_concise_stream` + OpenCC S2T
 * - [QWEN3_5]：Qwen3.5-0.8B（Q4_K_M ~508MB），使用 `qwen35_v3_stream` + OpenCC S2T
 * - [QWEN3_0_6B]：Qwen3-0.6B（Q4_K_M ~397MB，亦作為其他 Qwen3 相容 GGUF 備援），使用 `qwen06_v4_1shot_clean` + OpenCC S2T
 */
enum class LlmModelFamily {
    HY_MT2,
    QWEN3_5,
    QWEN3_0_6B;

    fun recommendedConfig(threads: Int = 4): LlamaConfig = when (this) {
        HY_MT2 -> LlamaConfig(
            contextSize = 1024,
            threads = threads,
            maxTokens = 160,
            temperature = 0.0f,
            topP = 0.6f,
            topK = 20,
            repeatPenalty = 1.05f
        )
        QWEN3_5 -> LlamaConfig(
            contextSize = 1024,
            threads = threads,
            maxTokens = 160,
            temperature = 0.0f,
            topP = 0.8f,
            topK = 20,
            repeatPenalty = 1.05f
        )
        QWEN3_0_6B -> LlamaConfig(
            contextSize = 1024,
            threads = threads,
            maxTokens = 160,
            temperature = 0.0f,
            topP = 0.8f,
            topK = 20,
            repeatPenalty = 1.06f
        )
    }

    companion object {
        fun fromFileName(fileName: String): LlmModelFamily {
            val lower = fileName.lowercase()
            return when {
                lower.contains("hy-mt") || lower.contains("hymt") || lower.contains("hunyuan") -> HY_MT2
                lower.contains("qwen3.5") || lower.contains("qwen35") || lower.contains("qwen3_5") -> QWEN3_5
                else -> QWEN3_0_6B
            }
        }
    }
}

/**
 * 本地 LLM 翻譯參數設定（預設針對手機 4 大核心推論最佳化）
 */
data class LlamaConfig(
    /** Context window 大小；單句口譯 + 示範 + 上下文約 220~450 tokens，1024 兼顧速度與記憶體 */
    val contextSize: Int = 1024,
    /** 推論執行緒數：鎖定 4 執行緒跑在大核心，避免大小核調度抖動 */
    val threads: Int = 4,
    /** 單句口譯翻譯最大輸出 Token 數 */
    val maxTokens: Int = 160,
    /** 0.0f 使用 Greedy 解碼，速度最快且串流口譯結果最穩定 */
    val temperature: Float = 0.0f,
    val topP: Float = 0.8f,
    val topK: Int = 20,
    val repeatPenalty: Float = 1.05f
)

/**
 * 串流翻譯回調事件
 */
data class TranslationStreamUpdate(
    val delta: String,
    val accumulated: String
)

/**
 * 第二階段：本地上下文感知多語串流翻譯引擎（llama.cpp JNI 橋接）
 *
 * 設計重點：
 * 1. 建立獨立單執行緒調度器（LLMThread），不與第一階段 ASR 爭搶 CPU 核心。
 * 2. 依載入的 GGUF 檔名自動切換最佳化 Prompt 模板與採樣參數：
 *    - `Hy-MT2-1.8B`：`hymt_v4_concise_stream`（原生 `<｜hy_User｜>` 模板，無 system prompt，防半句腦補）
 *    - `Qwen3.5-0.8B`：`qwen35_v3_stream`（英文串流指令 + 1完句1碎片 2-shot + `<think>\n\n</think>\n\n`）
 *    - `Qwen3-0.6B`：`qwen06_v4_1shot_clean`（英文指令 + 零洩漏中性 1-shot + `<text>` 邊界 + `/no_think`）
 * 3. 前文語境僅注入「相同目標語言」的上一句，根除雙向互譯時重翻或語言漂移問題。
 * 4. 目標為台灣繁體中文（`ZH_TW`）時，自動套用零延遲 OpenCC `s2tw` 簡轉繁後處理。
 */
class LlamaTranslator : Closeable {

    companion object {
        private const val TAG = "LlamaTranslator"

        /** 預設推薦模型檔名（依序支援 Hy-MT2-1.8B / Qwen3.5-0.8B / Qwen3-0.6B） */
        const val DEFAULT_MODEL_DIR = "llm"
        const val DEFAULT_MODEL_FILENAME = "Qwen3.5-0.8B-Q4_K_M.gguf"

        /** 最多注入前幾句已翻譯雙語對照作為上下文語境（僅保留相同目標語的最近 1 句） */
        const val MAX_CONTEXT_PAIRS = 1

        private const val STATUS_OK = 0
        private const val STATUS_CANCELLED = 1

        // Hy-MT2 官方 Jinja 模板特殊控制符（全形 ｜ U+FF5C 與 ▁ U+2581）
        private const val HY_BOS = "<\uFF5Chy_begin\u2581of\u2581sentence\uFF5C>"
        private const val HY_USER = "<\uFF5Chy_User\uFF5C>"
        private const val HY_ASSISTANT = "<\uFF5Chy_Assistant\uFF5C>"

        private val META_PREFIX_REGEX = Regex(
            "^(翻譯|翻译|譯文|译文|中文|繁體中文|简体中文|英文|日文|韓文|韩语|Translation|Translated|Output|Result)\\s*[:：]\\s*",
            RegexOption.IGNORE_CASE
        )

        private fun targetDescEn(target: TargetLanguage): String = when (target) {
            TargetLanguage.ZH_TW -> "natural spoken Taiwanese Traditional Chinese (繁體中文)"
            TargetLanguage.ZH_CN -> "natural spoken Simplified Chinese (简体中文)"
            TargetLanguage.EN -> "natural conversational English"
            TargetLanguage.JA -> "natural polite spoken Japanese (です/ます)"
            TargetLanguage.KO -> "natural polite spoken Korean (해요체)"
            TargetLanguage.NONE -> ""
        }

        private fun hymtTargetNameZh(target: TargetLanguage): String = when (target) {
            TargetLanguage.ZH_TW -> "繁体中文"
            TargetLanguage.ZH_CN -> "简体中文"
            TargetLanguage.EN -> "英语"
            TargetLanguage.JA -> "日语"
            TargetLanguage.KO -> "韩语"
            TargetLanguage.NONE -> ""
        }

        private fun hymtTargetNameEn(target: TargetLanguage): String = when (target) {
            TargetLanguage.ZH_TW -> "Traditional Chinese"
            TargetLanguage.ZH_CN -> "Simplified Chinese"
            TargetLanguage.EN -> "English"
            TargetLanguage.JA -> "Japanese"
            TargetLanguage.KO -> "Korean"
            TargetLanguage.NONE -> ""
        }

        private fun isZhPairForHyMt(src: SpokenLanguage, tgt: TargetLanguage): Boolean =
            src == SpokenLanguage.ZH ||
                src == SpokenLanguage.YUE ||
                tgt == TargetLanguage.ZH_TW ||
                tgt == TargetLanguage.ZH_CN

        /** 僅保留「相同目標語言」的最後一句前文，避免雙向互譯方向切換時污染小模型輸出語種 */
        private fun lastSameTargetContext(
            recentHistory: List<ContextPair>,
            targetLanguage: TargetLanguage
        ): ContextPair? = recentHistory.lastOrNull {
            it.sourceText.isNotBlank() &&
                it.translatedText.isNotBlank() &&
                it.targetLanguage == targetLanguage
        }

        // Qwen3.5-0.8B 串流 2-shot（1 句完整句 + 1 句未完碎片，防止腦補與亂加寒暄前綴）
        private val QWEN35_STREAM_FEWSHOT: Map<Pair<SpokenLanguage, TargetLanguage>, List<Pair<String, String>>> = mapOf(
            (SpokenLanguage.EN to TargetLanguage.ZH_TW) to listOf(
                "Could you open the window a little bit?" to "你可以把窗戶打開一點嗎？",
                "Well, I think tomorrow we might" to "嗯，我想明天我們可能會…"
            ),
            (SpokenLanguage.JA to TargetLanguage.ZH_TW) to listOf(
                "すみません、お水をいただけますか？" to "不好意思，可以給我一杯水嗎？",
                "あの、来週の予定なんですけど" to "那個，關於下週的行程…"
            ),
            (SpokenLanguage.KO to TargetLanguage.ZH_TW) to listOf(
                "오늘 날씨가 정말 좋네요." to "今天天氣真的很好呢。",
                "잠깐만요, 혹시 여기" to "等一下，請問這裡…"
            ),
            (SpokenLanguage.YUE to TargetLanguage.ZH_TW) to listOf(
                "唔該幫我攞杯水過嚟。" to "麻煩幫我拿一杯水過來。",
                "佢頭先話聽日應該會" to "他剛剛說明天應該會…"
            ),
            (SpokenLanguage.EN to TargetLanguage.ZH_CN) to listOf(
                "Could you open the window a little bit?" to "你可以把窗户打开一点吗？",
                "Well, I think tomorrow we might" to "嗯，我想明天我们可能会…"
            ),
            (SpokenLanguage.JA to TargetLanguage.ZH_CN) to listOf(
                "すみません、お水をいただけますか？" to "不好意思，可以给我一杯水吗？",
                "あの、来週の予定なんですけど" to "那个，关于下周的安排…"
            ),
            (SpokenLanguage.KO to TargetLanguage.ZH_CN) to listOf(
                "오늘 날씨가 정말 좋네요." to "今天天气真的很好呢。",
                "잠깐만요, 혹시 여기" to "等一下，请问这里…"
            ),
            (SpokenLanguage.YUE to TargetLanguage.ZH_CN) to listOf(
                "唔該幫我攞杯水過嚟。" to "麻烦帮我拿一杯水过来。",
                "佢頭先話聽日應該會" to "他刚才说明天应该会…"
            ),
            (SpokenLanguage.ZH to TargetLanguage.EN) to listOf(
                "這家餐廳的牛肉麵很好吃。" to "The beef noodles at this restaurant are delicious.",
                "我覺得我們等一下可能要先" to "I think we might need to first..."
            ),
            (SpokenLanguage.JA to TargetLanguage.EN) to listOf(
                "すみません、お水をいただけますか？" to "Excuse me, could I have some water?",
                "あの、来週の予定なんですけど" to "Um, about next week's schedule..."
            ),
            (SpokenLanguage.KO to TargetLanguage.EN) to listOf(
                "오늘 날씨가 정말 좋네요." to "The weather is really nice today.",
                "잠깐만요, 혹시 여기" to "Hold on, by any chance here..."
            ),
            (SpokenLanguage.ZH to TargetLanguage.JA) to listOf(
                "這家餐廳的拉麵很好吃。" to "このレストランのラーメンはとても美味しいです。",
                "如果待會還有時間的話我們就" to "もし後で時間があったら、私たちは…"
            ),
            (SpokenLanguage.EN to TargetLanguage.JA) to listOf(
                "Could you open the window please?" to "窓を開けていただけますか？",
                "Well, I think tomorrow we might" to "えっと、明日はたぶん…"
            ),
            (SpokenLanguage.KO to TargetLanguage.JA) to listOf(
                "오늘 날씨가 정말 좋네요." to "今日は本当にいい天気ですね。",
                "잠깐만요, 혹시 여기" to "ちょっと待ってください、ここは…"
            ),
            (SpokenLanguage.ZH to TargetLanguage.KO) to listOf(
                "這家店的咖啡很好喝。" to "이 가게 커피가 정말 맛있어요.",
                "如果待會方便的話可以幫我" to "이따가 괜찮으시면 저 좀..."
            ),
            (SpokenLanguage.EN to TargetLanguage.KO) to listOf(
                "Could you open the window please?" to "창문 좀 열어 주시겠어요?",
                "Well, I think tomorrow we might" to "음, 내일은 아마..."
            ),
            (SpokenLanguage.JA to TargetLanguage.KO) to listOf(
                "すみません、お水をいただけますか？" to "저기요, 물 좀 주시겠어요?",
                "あの、来週の予定なんですけど" to "저기, 다음 주 일정인데요..."
            )
        )

        // Qwen3-0.6B 零洩漏中性 1-shot（純格式示範，不含時間/天氣/助動詞等易被小模型帶進譯文的詞彙）
        private val QWEN06_NEUTRAL_1SHOT: Map<Pair<SpokenLanguage, TargetLanguage>, Pair<String, String>> = mapOf(
            (SpokenLanguage.EN to TargetLanguage.ZH_TW) to ("Thank you so much." to "非常謝謝你。"),
            (SpokenLanguage.JA to TargetLanguage.ZH_TW) to ("ありがとうございます。" to "非常謝謝您。"),
            (SpokenLanguage.KO to TargetLanguage.ZH_TW) to ("정말 감사합니다." to "非常謝謝您。"),
            (SpokenLanguage.YUE to TargetLanguage.ZH_TW) to ("唔該晒你呀。" to "非常謝謝你呀。"),
            (SpokenLanguage.EN to TargetLanguage.ZH_CN) to ("Thank you so much." to "非常谢谢你。"),
            (SpokenLanguage.JA to TargetLanguage.ZH_CN) to ("ありがとうございます。" to "非常谢谢您。"),
            (SpokenLanguage.KO to TargetLanguage.ZH_CN) to ("정말 감사합니다." to "非常谢谢您。"),
            (SpokenLanguage.YUE to TargetLanguage.ZH_CN) to ("唔該晒你呀。" to "非常谢谢你呀。"),
            (SpokenLanguage.ZH to TargetLanguage.EN) to ("謝謝你的幫忙。" to "Thank you for your help."),
            (SpokenLanguage.JA to TargetLanguage.EN) to ("ありがとうございます。" to "Thank you very much."),
            (SpokenLanguage.KO to TargetLanguage.EN) to ("정말 감사합니다." to "Thank you very much."),
            (SpokenLanguage.YUE to TargetLanguage.EN) to ("唔該晒你呀。" to "Thank you so much."),
            (SpokenLanguage.ZH to TargetLanguage.JA) to ("謝謝你的幫忙。" to "手伝ってくれてありがとうございます。"),
            (SpokenLanguage.EN to TargetLanguage.JA) to ("Thank you very much." to "ありがとうございます。"),
            (SpokenLanguage.KO to TargetLanguage.JA) to ("정말 감사합니다." to "本当にありがとうございます。"),
            (SpokenLanguage.ZH to TargetLanguage.KO) to ("謝謝你的幫忙。" to "도와주셔서 감사합니다."),
            (SpokenLanguage.EN to TargetLanguage.KO) to ("Thank you very much." to "정말 감사합니다."),
            (SpokenLanguage.JA to TargetLanguage.KO) to ("ありがとうございます。" to "정말 감사합니다.")
        )

        /**
         * 1. Hy-MT2-1.8B 專屬 Prompt (`hymt_v4_concise_stream`)
         * 無 system prompt，使用官方 `<｜hy_begin▁of▁sentence｜><｜hy_User｜>...<｜hy_Assistant｜>`。
         */
        private fun buildHyMt2Prompt(
            sourceText: String,
            sourceLanguage: SpokenLanguage,
            targetLanguage: TargetLanguage,
            recentHistory: List<ContextPair>,
            strictRetry: Boolean
        ): String {
            val cleaned = sourceText.trim()
            val prev = lastSameTargetContext(recentHistory, targetLanguage)

            val userContent = if (isZhPairForHyMt(sourceLanguage, targetLanguage)) {
                val tgt = hymtTargetNameZh(targetLanguage)
                val tgtLabel = if (targetLanguage == TargetLanguage.ZH_TW) "${tgt}（台湾用语）" else tgt
                val strictExtra = if (strictRetry) "严禁留白或照抄原文，" else ""
                if (prev != null) {
                    "【背景信息】${prev.sourceText.trim()} -> ${prev.translatedText.trim()}\n" +
                        "参考背景将以下文本翻译为${tgtLabel}，不要翻译上文，若原文未说完则只译已有部分、严禁补全或续写，${strictExtra}只需要输出翻译后的结果，不要额外解释：\n\n" +
                        cleaned
                } else {
                    "将以下文本翻译为${tgtLabel}，若原文未说完则只译已有部分、严禁补全或续写，${strictExtra}注意只需要输出翻译后的结果，不要额外解释：\n\n" +
                        cleaned
                }
            } else {
                val tgt = hymtTargetNameEn(targetLanguage)
                val strictExtra = if (strictRetry) " Never leave empty or copy the source." else ""
                val ctx = if (prev != null) {
                    "[Context (do not translate)] ${prev.sourceText.trim()} -> ${prev.translatedText.trim()}\n"
                } else {
                    ""
                }
                "${ctx}Translate the following text into $tgt. " +
                    "If incomplete, translate only the given words without finishing it.$strictExtra " +
                    "Output only the translated result without explanation:\n\n$cleaned"
            }

            return "$HY_BOS$HY_USER$userContent$HY_ASSISTANT"
        }

        /**
         * 2. Qwen3.5-0.8B 專屬 Prompt (`qwen35_v3_stream`)
         * 英文串流防腦補指令 + 1 完句 1 碎片 2-shot + `Speech ({src}):` 前綴 + 結尾 `<think>\n\n</think>\n\n`。
         */
        private fun buildQwen35Prompt(
            sourceText: String,
            sourceLanguage: SpokenLanguage,
            targetLanguage: TargetLanguage,
            recentHistory: List<ContextPair>,
            strictRetry: Boolean
        ): String {
            val cleaned = sourceText.trim()
            val srcEn = sourceLanguage.promptNameEn
            val tgtEn = targetDescEn(targetLanguage)
            val extra = if (strictRetry) " STRICT: Output ONLY pure $tgtEn." else ""
            val systemPrompt =
                "You are a real-time speech subtitle translator ($srcEn -> $tgtEn). " +
                    "The input comes from live ASR and may lack punctuation or cut off mid-sentence. " +
                    "Translate ONLY what is spoken into $tgtEn. " +
                    "NEVER complete unfinished sentences, NEVER reply to the speaker, NEVER add filler greetings, " +
                    "and NEVER re-translate previous context. Output ONLY the translated subtitle.$extra"

            val sb = StringBuilder(512)
            sb.append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")

            val examples = QWEN35_STREAM_FEWSHOT[sourceLanguage to targetLanguage].orEmpty()
            for ((exSrc, exTgt) in examples) {
                sb.append("<|im_start|>user\nSpeech (").append(srcEn).append("): ").append(exSrc).append("<|im_end|>\n")
                sb.append("<|im_start|>assistant\n").append(exTgt).append("<|im_end|>\n")
            }

            val prev = lastSameTargetContext(recentHistory, targetLanguage)
            sb.append("<|im_start|>user\n")
            if (prev != null) {
                sb.append("Previous subtitle (context only, DO NOT re-translate): ")
                    .append(prev.sourceText.trim())
                    .append(" => ")
                    .append(prev.translatedText.trim())
                    .append("\n")
            }
            sb.append("Speech (").append(srcEn).append("): ").append(cleaned).append("<|im_end|>\n")
            sb.append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
            return sb.toString()
        }

        /**
         * 3. Qwen3-0.6B 專屬 Prompt (`qwen06_v4_1shot_clean`)
         * 英文精簡指令 + 零洩漏中性 1-shot + `<text>...</text>` 邊界 + `/no_think` + `<think>\n\n</think>\n\n`。
         */
        private fun buildQwen3SmallPrompt(
            sourceText: String,
            sourceLanguage: SpokenLanguage,
            targetLanguage: TargetLanguage,
            recentHistory: List<ContextPair>,
            prefillEmptyThink: Boolean,
            strictRetry: Boolean
        ): String {
            val cleaned = sourceText.trim()
            val srcEn = sourceLanguage.promptNameEn
            val tgtEn = targetDescEn(targetLanguage)
            val extra = if (strictRetry) " Output ONLY pure $tgtEn." else ""
            val systemPrompt =
                "You are a live speech translator ($srcEn -> $tgtEn). " +
                    "Translate ONLY the text inside <text> into $tgtEn. " +
                    "If the speech cuts off mid-sentence, translate only the spoken words without finishing or replying. " +
                    "Output ONLY the translation with no notes or prefixes.$extra"

            val sb = StringBuilder(420)
            sb.append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")

            val example = QWEN06_NEUTRAL_1SHOT[sourceLanguage to targetLanguage]
            if (example != null) {
                val (exSrc, exTgt) = example
                sb.append("<|im_start|>user\n<text>").append(exSrc).append("</text>")
                if (prefillEmptyThink) sb.append("\n/no_think")
                sb.append("<|im_end|>\n")
                sb.append("<|im_start|>assistant\n")
                if (prefillEmptyThink) sb.append("<think>\n\n</think>\n\n")
                sb.append(exTgt).append("<|im_end|>\n")
            }

            val prev = lastSameTargetContext(recentHistory, targetLanguage)
            sb.append("<|im_start|>user\n")
            if (prev != null) {
                sb.append("Context (do NOT repeat): ")
                    .append(prev.sourceText.trim())
                    .append(" -> ")
                    .append(prev.translatedText.trim())
                    .append("\n")
            }
            sb.append("<text>").append(cleaned).append("</text>")
            if (prefillEmptyThink) sb.append("\n/no_think")
            sb.append("<|im_end|>\n")
            sb.append("<|im_start|>assistant\n")
            if (prefillEmptyThink) sb.append("<think>\n\n</think>\n\n")
            return sb.toString()
        }

        /**
         * 依模型家族組裝對應的最佳化串流翻譯 Prompt。
         */
        fun buildTranslationPrompt(
            sourceText: String,
            sourceLanguage: SpokenLanguage = SpokenLanguage.EN,
            targetLanguage: TargetLanguage = TargetLanguage.ZH_TW,
            recentHistory: List<ContextPair> = emptyList(),
            modelFamily: LlmModelFamily = LlmModelFamily.QWEN3_5,
            prefillEmptyThink: Boolean = true,
            strictRetry: Boolean = false
        ): String {
            if (targetLanguage == TargetLanguage.NONE) return ""
            return when (modelFamily) {
                LlmModelFamily.HY_MT2 -> buildHyMt2Prompt(
                    sourceText = sourceText,
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                    recentHistory = recentHistory,
                    strictRetry = strictRetry
                )
                LlmModelFamily.QWEN3_5 -> buildQwen35Prompt(
                    sourceText = sourceText,
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                    recentHistory = recentHistory,
                    strictRetry = strictRetry
                )
                LlmModelFamily.QWEN3_0_6B -> buildQwen3SmallPrompt(
                    sourceText = sourceText,
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                    recentHistory = recentHistory,
                    prefillEmptyThink = prefillEmptyThink,
                    strictRetry = strictRetry
                )
            }
        }

        /**
         * 檢查 5×5 語種翻譯結果是否發生「未譯出／殘留原文文字系統／跑偏他語」異常，供自動重試攔截。
         */
        internal fun hasScriptLeakage(
            output: String,
            sourceLanguage: SpokenLanguage,
            targetLanguage: TargetLanguage,
            sourceText: String
        ): Boolean {
            val trimmed = output.trim()
            if (trimmed.isEmpty()) return true

            var kana = 0
            var hangul = 0
            var cjk = 0
            var latin = 0
            for (ch in trimmed) {
                when {
                    ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\uFF66'..'\uFF9F' -> kana++
                    ch in '\uAC00'..'\uD7AF' || ch in '\u1100'..'\u11FF' || ch in '\u3130'..'\u318F' -> hangul++
                    ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF' -> cjk++
                    ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                }
            }

            when (targetLanguage) {
                TargetLanguage.ZH_TW, TargetLanguage.ZH_CN -> {
                    if (kana > 0 || hangul > 0) return true
                    if (cjk == 0 && latin >= 4) return true
                }
                TargetLanguage.EN -> {
                    val nonLatin = kana + hangul + cjk
                    if (nonLatin > 0 && (latin == 0 || nonLatin * 4 >= latin)) return true
                }
                TargetLanguage.JA -> {
                    if (hangul > 0) return true
                    if (sourceLanguage == SpokenLanguage.ZH && kana == 0 && trimmed == sourceText.trim()) return true
                    if (kana == 0 && cjk > 0 && trimmed.length >= 4) return true
                    if (sourceLanguage == SpokenLanguage.EN && kana == 0 && cjk == 0 && latin > 0) return true
                }
                TargetLanguage.KO -> {
                    if (kana > 0) return true
                    if (hangul == 0) return true
                }
                TargetLanguage.NONE -> return false
            }

            val isSameScriptPair = targetLanguage.matchesSpoken(sourceLanguage)
            if (!isSameScriptPair &&
                sourceText.trim().length >= 4 &&
                trimmed.equals(sourceText.trim(), ignoreCase = true)
            ) {
                return true
            }

            return false
        }

        /**
         * 清理殘留 XML 邊界標籤、多餘前綴（如「翻譯：」）與成對外層引號，
         * 並依目標語種套用零延遲 OpenCC 簡繁標準化（ZH_TW -> s2tw）。
         */
        internal fun cleanFinalTranslation(
            raw: String,
            targetLanguage: TargetLanguage = TargetLanguage.ZH_TW
        ): String {
            var s = raw.trim()
            val tags = listOf(
                "<text>", "</text>",
                "<source>", "</source>",
                "<translation>", "</translation>",
                "<output>", "</output>"
            )
            for (tag in tags) {
                if (s.contains(tag)) {
                    s = s.replace(tag, "").trim()
                }
            }

            s = META_PREFIX_REGEX.replaceFirst(s, "").trim()

            val quotePairs = listOf('"' to '"', '「' to '」', '『' to '』', '“' to '”')
            for ((open, close) in quotePairs) {
                if (s.length >= 2 && s.first() == open && s.last() == close) {
                    val inner = s.substring(1, s.length - 1).trim()
                    if (inner.indexOf(close) == -1) {
                        s = inner
                    }
                }
            }

            return when (targetLanguage) {
                TargetLanguage.ZH_TW -> ChineseConverter.toTraditionalTaiwan(s)
                TargetLanguage.ZH_CN -> ChineseConverter.toSimplified(s)
                else -> s
            }
        }

        @Volatile
        private var nativeLibLoaded = false

        private fun ensureNativeLoaded() {
            if (nativeLibLoaded) return
            synchronized(this) {
                if (!nativeLibLoaded) {
                    System.loadLibrary("llama_jni")
                    nativeLibLoaded = true
                }
            }
        }

        /**
         * 取得預設 GGUF 模型於 App 內部儲存空間的實體路徑：`context.filesDir/llm/<filename>`
         */
        fun getDefaultModelFile(
            context: Context,
            fileName: String = DEFAULT_MODEL_FILENAME
        ): File = File(File(context.filesDir, DEFAULT_MODEL_DIR), fileName)
    }

    /**
     * 供 C++ JNI 反射呼叫的 Token 回調介面（請保留於 ProGuard 規則中）
     */
    fun interface NativeTokenCallback {
        fun onTokenBytes(utf8Bytes: ByteArray)
    }

    private val llmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            // 略微調降 LLM 執行緒排程優先權，確保收音中 ASR 永遠優先拿到大核
            runCatching { Process.setThreadPriority(4) }
            runnable.run()
        }, "LLMThread").apply {
            isDaemon = false
        }
    }

    /** 獨立單執行緒 LLM 佇列調度器 */
    val llmDispatcher: CoroutineDispatcher = llmExecutor.asCoroutineDispatcher()

    private val nativeHandle = AtomicLong(0L)

    @Volatile
    private var activeConfig: LlamaConfig = LlamaConfig()

    @Volatile
    private var activeModelFamily: LlmModelFamily = LlmModelFamily.QWEN3_5

    @Volatile
    private var isQwen3ThinkModel: Boolean = true

    val isModelLoaded: Boolean
        get() = nativeHandle.get() != 0L

    val currentModelFamily: LlmModelFamily
        get() = activeModelFamily

    /**
     * 於 LLMThread 載入本地 GGUF 模型，並自動套用對應模型家族的最佳化參數與 Prompt 模板。
     */
    suspend fun loadModel(
        modelFile: File,
        config: LlamaConfig? = null
    ): Result<Unit> = withContext(llmDispatcher) {
        runCatching {
            require(modelFile.exists() && modelFile.isFile) {
                "找不到 LLM 模型檔案：${modelFile.absolutePath}"
            }

            val family = LlmModelFamily.fromFileName(modelFile.name)
            val resolvedConfig = config ?: family.recommendedConfig(threads = 4)

            ensureNativeLoaded()

            // 若先前已載入其他模型，先釋放舊資源
            val existing = nativeHandle.getAndSet(0L)
            if (existing != 0L) {
                nativeReleaseModel(existing)
            }

            Log.i(TAG, "Loading GGUF model from ${modelFile.absolutePath} (family=$family)")
            val ptr = nativeLoadModel(
                modelPath = modelFile.absolutePath,
                nCtx = resolvedConfig.contextSize,
                nThreads = resolvedConfig.threads
            )
            check(ptr != 0L) {
                "llama.cpp 載入模型失敗：${modelFile.name}"
            }

            activeConfig = resolvedConfig
            activeModelFamily = family
            isQwen3ThinkModel = family == LlmModelFamily.QWEN3_0_6B &&
                modelFile.name.contains("qwen3", ignoreCase = true)
            nativeHandle.set(ptr)
            Log.i(
                TAG,
                "GGUF model loaded successfully (family=$family, threads=${resolvedConfig.threads}, " +
                    "ctx=${resolvedConfig.contextSize}, topP=${resolvedConfig.topP}, repeatPenalty=${resolvedConfig.repeatPenalty})"
            )
            Unit
        }
    }

    /**
     * 串流翻譯單句已定稿語音（於 LLMThread 循序排隊執行，逐字透過 onToken 回調浮現）
     */
    suspend fun translateStreaming(
        sourceText: String,
        sourceLanguage: SpokenLanguage = SpokenLanguage.EN,
        targetLanguage: TargetLanguage = TargetLanguage.ZH_TW,
        recentHistory: List<ContextPair> = emptyList(),
        temperatureOverride: Float? = null,
        allowLeakRetry: Boolean = true,
        onToken: (delta: String, accumulated: String) -> Unit
    ): Result<String> = withContext(llmDispatcher) {
        if (targetLanguage.isRecordOnly) {
            return@withContext Result.success("")
        }
        val handle = nativeHandle.get()
        if (handle == 0L) {
            return@withContext Result.failure(IllegalStateException("LLM 模型尚未載入"))
        }

        val cleanedInput = sourceText.trim()
        if (cleanedInput.isEmpty()) {
            return@withContext Result.success("")
        }

        val cfg = activeConfig
        val family = activeModelFamily
        val initialTemp = temperatureOverride ?: cfg.temperature
        // 依原文長度動態限制最大生成 token 數，避免短句偶發跑飛拖慢翻譯佇列
        val dynamicMaxTokens = (cleanedInput.length * 3).coerceIn(48, cfg.maxTokens)

        val streamCallback: (String, String) -> Unit = { delta, rawAcc ->
            val displayAcc = if (targetLanguage == TargetLanguage.ZH_TW) {
                ChineseConverter.toTraditionalTaiwan(
                    rawAcc.replace("<text>", "").replace("</text>", "")
                )
            } else {
                rawAcc.replace("<text>", "").replace("</text>", "")
            }
            onToken(delta, displayAcc)
        }

        val firstPrompt = buildTranslationPrompt(
            sourceText = cleanedInput,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            recentHistory = recentHistory,
            modelFamily = family,
            prefillEmptyThink = isQwen3ThinkModel,
            strictRetry = false
        )

        var (status, rawOutput) = runSingleInference(
            handle = handle,
            prompt = firstPrompt,
            cfg = cfg,
            maxTokens = dynamicMaxTokens,
            temperature = initialTemp,
            onToken = streamCallback
        )
        var output = cleanFinalTranslation(rawOutput, targetLanguage)

        // 若模型正常結束卻吐出空字串或偵測到語種洩漏／原文照抄，自動清空前文升溫重試一次
        val shouldRetry = status == STATUS_OK && (
            output.isEmpty() ||
                (allowLeakRetry && hasScriptLeakage(output, sourceLanguage, targetLanguage, cleanedInput))
            )
        if (shouldRetry) {
            Log.w(
                TAG,
                "Translation empty or script-leaked (family=$family, $sourceLanguage->$targetLanguage) " +
                    "for \"$cleanedInput\" -> \"$output\"; auto-retrying"
            )
            val retryPrompt = buildTranslationPrompt(
                sourceText = cleanedInput,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                recentHistory = emptyList(),
                modelFamily = family,
                prefillEmptyThink = isQwen3ThinkModel,
                strictRetry = true
            )
            val retryTemp = if (initialTemp <= 0.05f) 0.25f else (initialTemp + 0.15f).coerceAtMost(0.55f)
            val retryResult = runSingleInference(
                handle = handle,
                prompt = retryPrompt,
                cfg = cfg,
                maxTokens = dynamicMaxTokens,
                temperature = retryTemp,
                onToken = streamCallback
            )
            status = retryResult.first
            val retryCleaned = cleanFinalTranslation(retryResult.second, targetLanguage)
            if (retryCleaned.isNotEmpty() || output.isEmpty()) {
                output = retryCleaned
            }
        }

        when (status) {
            STATUS_OK -> Result.success(output)
            STATUS_CANCELLED -> Result.failure(CancellationException("翻譯已中斷"))
            else -> Result.failure(RuntimeException("llama.cpp 翻譯推論失敗 (errorCode=$status)"))
        }
    }

    private fun runSingleInference(
        handle: Long,
        prompt: String,
        cfg: LlamaConfig,
        maxTokens: Int,
        temperature: Float,
        onToken: (delta: String, accumulated: String) -> Unit
    ): Pair<Int, String> {
        val accumulated = StringBuilder()
        val startTimeMs = System.currentTimeMillis()
        var firstTokenMs = -1L

        val filter = ThinkBlockStreamFilter { cleanDelta ->
            if (cleanDelta.isNotEmpty()) {
                if (firstTokenMs < 0L) {
                    firstTokenMs = System.currentTimeMillis() - startTimeMs
                }
                accumulated.append(cleanDelta)
                onToken(cleanDelta, accumulated.toString())
            }
        }

        val callback = NativeTokenCallback { utf8Bytes ->
            val piece = String(utf8Bytes, Charsets.UTF_8)
            filter.push(piece)
        }

        val status = nativeGenerateStream(
            handlePtr = handle,
            prompt = prompt,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = cfg.topP,
            topK = cfg.topK,
            repeatPenalty = cfg.repeatPenalty,
            callback = callback
        )

        filter.flush()
        val totalMs = System.currentTimeMillis() - startTimeMs
        val finalText = accumulated.toString().trim()
        Log.i(
            TAG,
            "Translation done family=$activeModelFamily status=$status temp=$temperature " +
                "ttft=${firstTokenMs}ms total=${totalMs}ms chars=${finalText.length}"
        )
        return status to finalText
    }

    /**
     * 以 Kotlin Flow 形式串流取得翻譯進度
     */
    fun translateAsFlow(
        sourceText: String,
        sourceLanguage: SpokenLanguage = SpokenLanguage.EN,
        targetLanguage: TargetLanguage = TargetLanguage.ZH_TW,
        recentHistory: List<ContextPair> = emptyList()
    ): Flow<TranslationStreamUpdate> = callbackFlow {
        val job = launch(llmDispatcher) {
            val result = translateStreaming(
                sourceText = sourceText,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                recentHistory = recentHistory
            ) { delta, accumulated ->
                trySend(TranslationStreamUpdate(delta = delta, accumulated = accumulated))
            }
            result.fold(
                onSuccess = { close() },
                onFailure = { error -> close(error) }
            )
        }

        awaitClose {
            if (job.isActive) {
                cancelCurrentTranslation()
                job.cancel()
            }
        }
    }

    fun cancelCurrentTranslation() {
        val handle = nativeHandle.get()
        if (handle != 0L) {
            nativeCancelGeneration(handle)
        }
    }

    suspend fun unloadModel() = withContext(llmDispatcher) {
        val handle = nativeHandle.getAndSet(0L)
        if (handle != 0L) {
            nativeReleaseModel(handle)
        }
    }

    override fun close() {
        cancelCurrentTranslation()
        val handle = nativeHandle.getAndSet(0L)
        if (handle != 0L) {
            llmExecutor.execute {
                nativeReleaseModel(handle)
            }
        }
        llmExecutor.shutdown()
    }

    // =========================================================================
    // JNI Native Methods (實作於 app/src/main/cpp/llama_jni.cpp)
    // =========================================================================

    private external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int
    ): Long

    private external fun nativeGenerateStream(
        handlePtr: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        callback: NativeTokenCallback
    ): Int

    private external fun nativeCancelGeneration(handlePtr: Long)

    private external fun nativeReleaseModel(handlePtr: Long)
}

/**
 * 零延遲串流過濾器：過濾 Qwen3 / Qwen3.5 可能輸出的 `<think>...</think>` 標籤，並修剪首字前多餘換行。
 */
internal class ThinkBlockStreamFilter(
    private val onEmit: (String) -> Unit
) {
    private enum class State {
        CHECKING_PREFIX,
        INSIDE_THINK,
        PASSTHROUGH
    }

    private companion object {
        const val OPEN_TAG = "<think>"
        const val CLOSE_TAG = "</think>"
    }

    private var state = State.CHECKING_PREFIX
    private val pending = StringBuilder()

    fun push(chunk: String) {
        if (chunk.isEmpty()) return

        when (state) {
            State.PASSTHROUGH -> onEmit(chunk)
            State.CHECKING_PREFIX -> handleCheckingPrefix(chunk)
            State.INSIDE_THINK -> handleInsideThink(chunk)
        }
    }

    fun flush() {
        if (state == State.CHECKING_PREFIX && pending.isNotEmpty()) {
            val remaining = pending.toString().trimStart('\r', '\n', ' ')
            pending.clear()
            state = State.PASSTHROUGH
            if (remaining.isNotEmpty()) {
                onEmit(remaining)
            }
        }
    }

    private fun handleCheckingPrefix(chunk: String) {
        pending.append(chunk)
        val trimmed = pending.toString().trimStart('\r', '\n', ' ')
        if (trimmed.isEmpty()) {
            pending.clear()
            return
        }

        pending.clear()
        pending.append(trimmed)

        when {
            trimmed.startsWith(OPEN_TAG) -> {
                val afterOpen = trimmed.removePrefix(OPEN_TAG)
                pending.clear()
                state = State.INSIDE_THINK
                if (afterOpen.isNotEmpty()) {
                    handleInsideThink(afterOpen)
                }
            }
            OPEN_TAG.startsWith(trimmed) -> {
                // 尚未收齊 "<think>"，等待下一個 token
            }
            else -> {
                val out = pending.toString()
                pending.clear()
                state = State.PASSTHROUGH
                onEmit(out)
            }
        }
    }

    private fun handleInsideThink(chunk: String) {
        pending.append(chunk)
        val closeIdx = pending.indexOf(CLOSE_TAG)
        if (closeIdx >= 0) {
            val afterClose = pending.substring(closeIdx + CLOSE_TAG.length)
                .trimStart('\r', '\n', ' ')
            pending.clear()
            state = State.PASSTHROUGH
            if (afterClose.isNotEmpty()) {
                onEmit(afterClose)
            }
        }
    }
}
