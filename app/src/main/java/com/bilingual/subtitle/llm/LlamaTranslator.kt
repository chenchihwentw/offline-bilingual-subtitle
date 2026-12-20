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
 * 本地 LLM 翻譯參數設定（預設針對 HUAWEI Pura 70 Ultra / Kirin 9010 與 Qwen3-1.7B 最佳化）
 */
data class LlamaConfig(
    /** Context window 大小；單句口譯 + 前 1~2 句上下文約 180~350 tokens，1024 兼顧速度與記憶體 */
    val contextSize: Int = 1024,
    /** 推論執行緒數：鎖定 4 執行緒跑在 Kirin 9010 大核心，避免大小核調度抖動 */
    val threads: Int = 4,
    /** 單句口譯翻譯最大輸出 Token 數（單句通常 15~80 tokens），保留餘量避免截斷或思考標籤耗盡 */
    val maxTokens: Int = 192,
    /** 0.0f 使用 Greedy 解碼，速度最快且口譯結果最穩定 */
    val temperature: Float = 0.0f,
    val topP: Float = 0.8f,
    val topK: Int = 20,
    val repeatPenalty: Float = 1.08f
)

/**
 * 串流翻譯回調事件
 */
data class TranslationStreamUpdate(
    val delta: String,
    val accumulated: String
)

/**
 * 第二階段：本地上下文感知繁體中文翻譯引擎（llama.cpp JNI 橋接）
 *
 * 設計重點：
 * 1. 建立獨立單執行緒調度器（LLMThread），確保所有模型載入與推論嚴格循序執行，
 *    不與第一階段 ASR（Dispatchers.IO）爭搶 CPU 核心。
 * 2. 內建 ChatML 上下文 Prompt 組裝（注入前 1~2 句雙語對照 + `/no_think` 關閉思考延遲）。
 * 3. C++ 層以完整 UTF-8 ByteArray 回調，並於 Kotlin 端過濾 Qwen3 可能輸出的空 `<think></think>` 標籤。
 */
class LlamaTranslator : Closeable {

    companion object {
        private const val TAG = "LlamaTranslator"

        /** 預設模型檔名（保留替換為 Qwen2.5-3B-Q4_K_M.gguf 的彈性） */
        const val DEFAULT_MODEL_DIR = "llm"
        const val DEFAULT_MODEL_FILENAME = "Qwen3-1.7B-Instruct-Q4_K_M.gguf"

        /** 最多注入前幾句已翻譯雙語對照作為上下文語境（保留 1 句兼顧語境連貫與最低 prefill 延遲） */
        const val MAX_CONTEXT_PAIRS = 1

        private const val STATUS_OK = 0
        private const val STATUS_CANCELLED = 1

        private fun targetLabelForPrompt(target: TargetLanguage, useSimplified: Boolean, useEnglish: Boolean): String =
            when {
                useEnglish -> when (target) {
                    TargetLanguage.ZH_TW -> "Traditional Chinese"
                    TargetLanguage.ZH_CN -> "Simplified Chinese"
                    TargetLanguage.EN -> "English"
                    TargetLanguage.JA -> "Japanese"
                    TargetLanguage.KO -> "Korean"
                    TargetLanguage.NONE -> ""
                }
                useSimplified -> when (target) {
                    TargetLanguage.ZH_TW -> "繁体中文"
                    TargetLanguage.ZH_CN -> "简体中文"
                    TargetLanguage.EN -> "英语"
                    TargetLanguage.JA -> "日语"
                    TargetLanguage.KO -> "韩语"
                    TargetLanguage.NONE -> ""
                }
                else -> target.promptLabel
            }

        private fun buildSystemPrompt(
            sourceLanguage: SpokenLanguage,
            targetLanguage: TargetLanguage,
            strictRetry: Boolean = false
        ): String {
            return when (targetLanguage) {
                TargetLanguage.ZH_TW -> {
                    val src = sourceLanguage.promptName
                    val langRule = when (sourceLanguage) {
                        SpokenLanguage.JA ->
                            "務必將所有日文假名、片假名外來語、日文漢字慣用語與語氣詞（如はい、大丈夫、なるほど等）完整譯成台灣日常繁體中文，絕不可殘留任何日文假名或原文。"
                        SpokenLanguage.KO ->
                            "務必將所有韓文、外來語與語氣詞完整譯成台灣日常繁體中文，絕不可殘留任何韓文字母或羅馬拼音。"
                        SpokenLanguage.YUE ->
                            "務必將粵語口語詞彙（如佢、喺、唔、冇、嘅等）完整轉譯成自然標準的書面繁體中文，不可保留粵語方言字。"
                        SpokenLanguage.EN ->
                            "請以自然口語化的台灣繁體中文表達，不要生硬直譯。"
                        SpokenLanguage.ZH ->
                            "請直接轉換為台灣常用繁體中文與慣用語。"
                    }
                    val retryEmphasis = if (strictRetry) {
                        "特別注意：絕對不可留白、不可照抄原文、不可夾雜任何日文假名或外文字母。"
                    } else {
                        ""
                    }
                    "你是專業即時口譯員。請將${src}口語直接翻譯成自然流暢的台灣繁體中文。" +
                        langRule +
                        "即使原文很短或不完整，也要翻出對應意思。" +
                        "只輸出純繁體中文譯文，不要加任何解釋、括號註解、引號或原文。" +
                        retryEmphasis
                }

                TargetLanguage.ZH_CN -> {
                    val src = sourceLanguage.promptNameCn
                    val langRule = when (sourceLanguage) {
                        SpokenLanguage.JA ->
                            "务必将所有日文假名、片假名外来语、日文汉字惯用语和语气词（如はい、大丈夫、なるほど等）完整译成自然地道的简体中文，绝不可残留任何日文假名或原文。"
                        SpokenLanguage.KO ->
                            "务必将所有韩文、外来语和语气词完整译成自然地道的简体中文，绝不可残留任何韩文字母或罗马拼音。"
                        SpokenLanguage.YUE ->
                            "务必将粤语口语词汇（如佢、喺、唔、冇、嘅等）完整转译成自然标准的书面简体中文，不可保留粤语方言字。"
                        SpokenLanguage.EN ->
                            "请用自然口语化的简体中文表达，不要生硬直译。"
                        SpokenLanguage.ZH ->
                            "请直接整理为自然流畅的简体中文。"
                    }
                    val retryEmphasis = if (strictRetry) {
                        "特别注意：绝对不可留白、不可照抄原文、不可夹杂任何日文假名或外文字母。"
                    } else {
                        ""
                    }
                    "你是专业即时口译员。请将${src}口语直接翻译成自然流畅的简体中文。" +
                        langRule +
                        "即使原文很短或不完整，也要翻出对应意思。" +
                        "只输出纯简体中文译文，不要加任何解释、括号注解、引号或原文。" +
                        retryEmphasis
                }

                TargetLanguage.EN -> {
                    val src = sourceLanguage.promptNameEn
                    val retryEmphasis = if (strictRetry) {
                        " IMPORTANT: Output MUST be pure English only; never leave empty or include any non-English script."
                    } else {
                        ""
                    }
                    "You are a real-time spoken interpreter. Translate the $src speech directly into natural, idiomatic conversational English. " +
                        "Translate even short fragments or interjections naturally. " +
                        "Output ONLY the English translation with no explanations, notes, quotes, romanization, or original text.$retryEmphasis"
                }

                TargetLanguage.JA -> {
                    val src = sourceLanguage.promptName
                    val retryEmphasis = if (strictRetry) {
                        "特別注意：必須輸出自然純日文，絕不可照抄中文／韓文／英文原文或留白。"
                    } else {
                        ""
                    }
                    "你是專業即時口譯員。請將${src}口語直接翻譯成自然道地的日文口語（適當使用丁寧語です／ます）。" +
                        "即使原文很短或不完整，也要翻出對應日文表達。" +
                        "只輸出純日文翻譯結果，絕不可夾雜中文、韓文、括號注音、羅馬拼音、引號或任何解釋。" +
                        retryEmphasis
                }

                TargetLanguage.KO -> {
                    val src = sourceLanguage.promptName
                    val retryEmphasis = if (strictRetry) {
                        "特別注意：必須輸出純韓文（諺文），絕不可夾雜中文、日文假名或留白。"
                    } else {
                        ""
                    }
                    "你是專業即時口譯員。請將${src}口語直接翻譯成自然禮貌的韓文口語（해요체）。" +
                        "即使原文很短或不完整，也要翻出對應韓文表達。" +
                        "只輸出純韓文翻譯結果，絕不可夾雜中文、日文假名、漢字括號、羅馬拼音、引號或任何解釋。" +
                        retryEmphasis
                }

                TargetLanguage.NONE -> ""
            }
        }

        /**
         * 檢查 5×5 語種翻譯結果是否發生「未譯出／殘留原文文字系統」異常，供自動重試攔截：
         * - 目標為中文（繁／簡）時不應出現日文假名或韓文諺文
         * - 目標為英文時不應出現大比例非拉丁中日韓文
         * - 目標為日文時不應出現韓文諺文，且中→日不應完全照抄無假名原文
         * - 目標為韓文時不應出現日文假名，且應包含韓文諺文
         * - 跨語種翻譯不應整句與原文完全相同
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
                }
                TargetLanguage.EN -> {
                    val nonLatin = kana + hangul + cjk
                    if (nonLatin > 0 && (latin == 0 || nonLatin * 4 >= latin)) return true
                }
                TargetLanguage.JA -> {
                    if (hangul > 0) return true
                    if (sourceLanguage == SpokenLanguage.ZH && kana == 0 && trimmed == sourceText.trim()) return true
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

        private fun cleanFinalTranslation(raw: String): String {
            var s = raw.trim()
            val quotePairs = listOf('"' to '"', '「' to '」', '『' to '』', '“' to '”')
            for ((open, close) in quotePairs) {
                if (s.length >= 2 && s.first() == open && s.last() == close) {
                    val inner = s.substring(1, s.length - 1).trim()
                    if (inner.indexOf(close) == -1) {
                        s = inner
                    }
                }
            }
            return s
        }

        init {
            System.loadLibrary("llama_jni")
        }

        /**
         * 取得預設 GGUF 模型於 App 內部儲存空間的實體路徑：`context.filesDir/llm/<filename>`
         */
        fun getDefaultModelFile(
            context: Context,
            fileName: String = DEFAULT_MODEL_FILENAME
        ): File = File(File(context.filesDir, DEFAULT_MODEL_DIR), fileName)

        /**
         * 依翻譯方向組裝含前文語境的 ChatML Prompt（支援前 1~2 句雙語對照與雙向對話上下文）。
         *
         * 關鍵優化（Qwen3 零思考延遲）：
         * 僅在 system 放 `/no_think` 時 Qwen3 仍常進入 `<think>` 消耗上百個隱藏 token 導致卡頓；
         * 依照 Qwen3 官方非思考模板，在 user 結尾附 `/no_think` 並於 `<|im_start|>assistant\n` 後
         * 直接預填 `<think>\n\n</think>\n\n`，強制第 1 個生成 token 就是繁中/英文譯文！
         */
        fun buildTranslationPrompt(
            sourceText: String,
            sourceLanguage: SpokenLanguage = SpokenLanguage.EN,
            targetLanguage: TargetLanguage = TargetLanguage.ZH_TW,
            recentHistory: List<ContextPair> = emptyList(),
            prefillEmptyThink: Boolean = true,
            strictRetry: Boolean = false
        ): String {
            val cleanedCurrent = sourceText.trim()
            val validHistory = recentHistory
                .filter { it.sourceText.isNotBlank() && it.translatedText.isNotBlank() }
                .takeLast(MAX_CONTEXT_PAIRS)

            val isSimplified = targetLanguage == TargetLanguage.ZH_CN
            val isEnglish = targetLanguage == TargetLanguage.EN
            val systemPrompt = buildSystemPrompt(sourceLanguage, targetLanguage, strictRetry)

            fun srcLabel(lang: SpokenLanguage): String = when {
                isEnglish -> lang.promptNameEn
                isSimplified -> lang.promptNameCn
                else -> lang.promptName
            }

            val tgtLabel = targetLabelForPrompt(targetLanguage, isSimplified, isEnglish)

            val userContent = buildString {
                if (validHistory.isNotEmpty()) {
                    append(
                        when {
                            isEnglish -> "Context:\n"
                            isSimplified -> "前文参考：\n"
                            else -> "前文參考：\n"
                        }
                    )
                    validHistory.forEachIndexed { index, pair ->
                        if (index > 0) append("\n")
                        val pairSrc = srcLabel(pair.sourceLanguage)
                        val pairTgt = targetLabelForPrompt(pair.targetLanguage, isSimplified, isEnglish)
                        if (isEnglish) {
                            append(pairSrc).append(": ").append(pair.sourceText.trim()).append("\n")
                            append(pairTgt).append(": ").append(pair.translatedText.trim())
                        } else {
                            append(pairSrc).append("：").append(pair.sourceText.trim()).append("\n")
                            append(pairTgt).append("：").append(pair.translatedText.trim())
                        }
                    }
                    append("\n\n")
                }

                val currentSrc = srcLabel(sourceLanguage)
                when {
                    isEnglish -> append("Translate the following $currentSrc into natural English:\n")
                    isSimplified -> append("请将以下${currentSrc}翻译成${tgtLabel}：\n")
                    else -> append("請將以下${currentSrc}翻譯成${tgtLabel}：\n")
                }
                append(cleanedCurrent)
                if (prefillEmptyThink) {
                    // 獨立換行分隔 /no_think，避免緊貼無空格分隔的日文／韓文／中文句尾造成分詞干擾
                    append("\n/no_think")
                }
            }

            return buildString {
                append("<|im_start|>system\n")
                append(systemPrompt)
                append("<|im_end|>\n")
                append("<|im_start|>user\n")
                append(userContent)
                append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
                if (prefillEmptyThink) {
                    append("<think>\n\n</think>\n\n")
                }
            }
        }
    }

    /**
     * 供 C++ JNI 反射呼叫的 Token 回調介面（請保留於 ProGuard 規則中）
     */
    fun interface NativeTokenCallback {
        fun onTokenBytes(utf8Bytes: ByteArray)
    }

    private val llmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            // 略微調降 LLM 執行緒排程優先權，確保收音中 ASR 永遠優先拿到大核，停止收音或閒置時 LLM 仍可跑滿 100% 算力
            runCatching { Process.setThreadPriority(4) }
            runnable.run()
        }, "LLMThread").apply {
            isDaemon = false
        }
    }

    /** 獨立單執行緒 LLM 佇列調度器（等效於 newSingleThreadContext("LLMThread") 且可安全釋放） */
    val llmDispatcher: CoroutineDispatcher = llmExecutor.asCoroutineDispatcher()

    private val nativeHandle = AtomicLong(0L)

    @Volatile
    private var activeConfig: LlamaConfig = LlamaConfig()

    @Volatile
    private var isQwen3Model: Boolean = true

    val isModelLoaded: Boolean
        get() = nativeHandle.get() != 0L

    /**
     * 於 LLMThread 載入本地 GGUF 模型
     */
    suspend fun loadModel(
        modelFile: File,
        config: LlamaConfig = LlamaConfig()
    ): Result<Unit> = withContext(llmDispatcher) {
        runCatching {
            require(modelFile.exists() && modelFile.isFile) {
                "找不到 LLM 模型檔案：${modelFile.absolutePath}"
            }

            // 若先前已載入其他模型（例如從 Qwen3-1.7B 切換至 Qwen2.5-3B），先釋放舊資源
            val existing = nativeHandle.getAndSet(0L)
            if (existing != 0L) {
                nativeReleaseModel(existing)
            }

            Log.i(TAG, "Loading GGUF model from ${modelFile.absolutePath}")
            val ptr = nativeLoadModel(
                modelPath = modelFile.absolutePath,
                nCtx = config.contextSize,
                nThreads = config.threads
            )
            check(ptr != 0L) {
                "llama.cpp 載入模型失敗：${modelFile.name}"
            }

            activeConfig = config
            isQwen3Model = modelFile.name.contains("qwen3", ignoreCase = true)
            nativeHandle.set(ptr)
            Log.i(TAG, "GGUF model loaded successfully (threads=${config.threads}, ctx=${config.contextSize}, qwen3=$isQwen3Model)")
            Unit
        }
    }

    /**
     * 串流翻譯單句已定稿語音（於 LLMThread 循序排隊執行，逐字透過 onToken 回調浮現）
     *
     * @param sourceText 已定稿的原文句子（英文或中文）
     * @param direction 翻譯方向（EN → 繁中 或 中 → EN）
     * @param recentHistory 前 1~2 句已翻譯完成的雙語對照
     * @param onToken 每產出完整 UTF-8 字元片段時即時觸發
     * @return 完整清理後的翻譯結果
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
        val initialTemp = temperatureOverride ?: cfg.temperature
        // 依原文長度動態限制最大生成 token 數，避免短句偶發跑飛拖慢整個翻譯佇列
        val dynamicMaxTokens = (cleanedInput.length * 3).coerceIn(48, cfg.maxTokens)
        val firstPrompt = buildTranslationPrompt(
            sourceText = cleanedInput,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            recentHistory = recentHistory,
            prefillEmptyThink = isQwen3Model,
            strictRetry = false
        )

        var (status, rawOutput) = runSingleInference(
            handle = handle,
            prompt = firstPrompt,
            cfg = cfg,
            maxTokens = dynamicMaxTokens,
            temperature = initialTemp,
            onToken = onToken
        )
        var output = cleanFinalTranslation(rawOutput)

        // 若模型正常結束卻吐出空字串（或佇列無積壓時偵測到殘留假名／諺文／原文照抄），自動清空前文重試一次
        val shouldRetry = status == STATUS_OK && (
            output.isEmpty() ||
                (allowLeakRetry && hasScriptLeakage(output, sourceLanguage, targetLanguage, cleanedInput))
            )
        if (shouldRetry) {
            Log.w(
                TAG,
                "Translation empty or script-leaked ($sourceLanguage->$targetLanguage) for \"$cleanedInput\" -> \"$output\"; auto-retrying"
            )
            val retryPrompt = buildTranslationPrompt(
                sourceText = cleanedInput,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                recentHistory = emptyList(),
                prefillEmptyThink = isQwen3Model,
                strictRetry = true
            )
            val retryTemp = if (initialTemp <= 0.05f) 0.25f else (initialTemp + 0.15f).coerceAtMost(0.55f)
            val retryResult = runSingleInference(
                handle = handle,
                prompt = retryPrompt,
                cfg = cfg,
                maxTokens = dynamicMaxTokens,
                temperature = retryTemp,
                onToken = onToken
            )
            status = retryResult.first
            val retryCleaned = cleanFinalTranslation(retryResult.second)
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
        Log.i(TAG, "Translation done status=$status temp=$temperature ttft=${firstTokenMs}ms total=${totalMs}ms chars=${finalText.length}")
        return status to finalText
    }

    /**
     * 以 Kotlin Flow 形式串流取得翻譯進度，方便 ViewModel / Compose 直接 collect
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

    /**
     * 非阻塞中斷目前正在進行的翻譯推論（可從任意執行緒安全呼叫）
     */
    fun cancelCurrentTranslation() {
        val handle = nativeHandle.get()
        if (handle != 0L) {
            nativeCancelGeneration(handle)
        }
    }

    /**
     * 卸載模型但保留執行緒池（適用於切換模型，例如升級至 Qwen2.5-3B-Q4_K_M）
     */
    suspend fun unloadModel() = withContext(llmDispatcher) {
        val handle = nativeHandle.getAndSet(0L)
        if (handle != 0L) {
            nativeReleaseModel(handle)
        }
    }

    /**
     * 釋放原生模型記憶體與單執行緒調度器（App 銷毀時呼叫）
     */
    override fun close() {
        cancelCurrentTranslation()
        val handle = nativeHandle.getAndSet(0L)
        if (handle != 0L) {
            // 排入單執行緒尾端確保推論完全退出後再釋放，避免懸垂指標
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
 * 零延遲串流過濾器：
 * Qwen3 即使加上 `/no_think`，部分量化模型開頭仍可能輸出空的 `<think>\n\n</think>\n\n`。
 * 本過濾器僅在偵測到開頭可能為 `<think>` 時短暫緩衝，其餘情況立即直通輸出，並自動修剪首字前的多餘換行。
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
                // 尚未收齊 "<think>"（最多緩衝 6 個字元），等待下一個 token
            }
            else -> {
                // 非思考標籤，立即切換為零延遲直通模式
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
