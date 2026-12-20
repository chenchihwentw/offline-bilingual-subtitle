package com.bilingual.subtitle.model

/**
 * 實際辨識出的語音語種（對應 SenseVoice-Small 原生 5 語種 + Moonshine 英文）
 */
enum class SpokenLanguage(
    val shortCode: String,
    val displayName: String,
    val promptName: String,
    val promptNameCn: String,
    val promptNameEn: String
) {
    EN("EN", "英文", "英文", "英语", "English"),
    ZH("中", "中文", "中文", "中文", "Chinese"),
    JA("日", "日文", "日文", "日语", "Japanese"),
    KO("韓", "韓文", "韓文", "韩语", "Korean"),
    YUE("粵", "粵語", "粵語", "粤语", "Cantonese");

    fun toTargetLanguage(): TargetLanguage = when (this) {
        EN -> TargetLanguage.EN
        ZH, YUE -> TargetLanguage.ZH_TW
        JA -> TargetLanguage.JA
        KO -> TargetLanguage.KO
    }
}

/**
 * 底層第一階段 ASR 引擎類型
 */
enum class AsrBackend {
    MOONSHINE_EN,
    SENSE_VOICE
}

/**
 * 頂部「聽的語言」選項（決定第一階段 ASR 引擎與語種鎖定）
 */
enum class SourceLanguageOption(
    val shortLabel: String,
    val description: String,
    val backend: AsrBackend,
    val senseVoiceLanguage: String,
    val fixedSpokenLanguage: SpokenLanguage?
) {
    AUTO(
        shortLabel = "多語自動",
        description = "SenseVoice-Small 自動偵測中／英／日／韓／粵",
        backend = AsrBackend.SENSE_VOICE,
        senseVoiceLanguage = "auto",
        fixedSpokenLanguage = null
    ),
    EN_PRO(
        shortLabel = "英文 專業",
        description = "Moonshine-Medium-EN 高精度英文辨識",
        backend = AsrBackend.MOONSHINE_EN,
        senseVoiceLanguage = "",
        fixedSpokenLanguage = SpokenLanguage.EN
    ),
    EN_FAST(
        shortLabel = "英文 極速",
        description = "SenseVoice-Small 鎖定英文極速辨識",
        backend = AsrBackend.SENSE_VOICE,
        senseVoiceLanguage = "en",
        fixedSpokenLanguage = SpokenLanguage.EN
    ),
    ZH(
        shortLabel = "中文",
        description = "SenseVoice-Small 中文（含中英夾雜）",
        backend = AsrBackend.SENSE_VOICE,
        senseVoiceLanguage = "zh",
        fixedSpokenLanguage = SpokenLanguage.ZH
    ),
    JA(
        shortLabel = "日文",
        description = "SenseVoice-Small 日文辨識",
        backend = AsrBackend.SENSE_VOICE,
        senseVoiceLanguage = "ja",
        fixedSpokenLanguage = SpokenLanguage.JA
    ),
    KO(
        shortLabel = "韓文",
        description = "SenseVoice-Small 韓文辨識",
        backend = AsrBackend.SENSE_VOICE,
        senseVoiceLanguage = "ko",
        fixedSpokenLanguage = SpokenLanguage.KO
    ),
    YUE(
        shortLabel = "粵語",
        description = "SenseVoice-Small 粵語辨識",
        backend = AsrBackend.SENSE_VOICE,
        senseVoiceLanguage = "yue",
        fixedSpokenLanguage = SpokenLanguage.YUE
    );

    fun toTargetLanguageOrNull(): TargetLanguage? = fixedSpokenLanguage?.toTargetLanguage()
}

/**
 * 頂部「翻譯目標」選項（含「不翻譯 / 純記錄」模式）
 */
enum class TargetLanguage(
    val shortLabel: String,
    val shortCode: String,
    val promptTargetDesc: String,
    val promptLabel: String
) {
    NONE(
        shortLabel = "不翻譯（純記錄）",
        shortCode = "純記錄",
        promptTargetDesc = "",
        promptLabel = ""
    ),
    ZH_TW(
        shortLabel = "繁體中文",
        shortCode = "繁中",
        promptTargetDesc = "自然流暢的台灣繁體中文",
        promptLabel = "繁體中文"
    ),
    ZH_CN(
        shortLabel = "簡體中文",
        shortCode = "簡中",
        promptTargetDesc = "自然流畅的简体中文",
        promptLabel = "简体中文"
    ),
    EN(
        shortLabel = "英文",
        shortCode = "EN",
        promptTargetDesc = "自然道地的英文",
        promptLabel = "英文"
    ),
    JA(
        shortLabel = "日文",
        shortCode = "日文",
        promptTargetDesc = "自然道地的日文（使用標準日語敬語或自然口語）",
        promptLabel = "日文"
    ),
    KO(
        shortLabel = "韓文",
        shortCode = "韓文",
        promptTargetDesc = "自然道地的韓文（使用自然禮貌口語）",
        promptLabel = "韓文"
    );

    val isRecordOnly: Boolean get() = this == NONE

    /**
     * 辨識出的原文是否與目標語言相同（例如說中文、目標也是中文；粵語轉書面中文視為不同語種可翻譯）
     */
    fun matchesSpoken(spoken: SpokenLanguage): Boolean = when (this) {
        ZH_TW, ZH_CN -> spoken == SpokenLanguage.ZH
        EN -> spoken == SpokenLanguage.EN
        JA -> spoken == SpokenLanguage.JA
        KO -> spoken == SpokenLanguage.KO
        NONE -> false
    }
}

/**
 * 實際送往 ASR 的解析組態（開啟雙向互譯時自動以 SenseVoice auto 收聽雙方語音）
 */
data class ResolvedAsrConfig(
    val backend: AsrBackend,
    val senseVoiceLanguage: String,
    val fixedSpokenLanguage: SpokenLanguage?,
    val displayLabel: String
)

/**
 * 供 LLM 翻譯注入前文語境的雙語對照句（支援多語與雙向對話連貫上下文）
 */
data class ContextPair(
    val sourceText: String,
    val translatedText: String,
    val sourceLanguage: SpokenLanguage = SpokenLanguage.EN,
    val targetLanguage: TargetLanguage = TargetLanguage.ZH_TW
)

/**
 * 收音靈敏度設定（同時調整麥克風軟體增益與 Silero VAD 觸發門檻）
 */
enum class MicSensitivity(
    val shortLabel: String,
    val description: String,
    val unprocessedGain: Float,
    val processedGain: Float,
    val vadThreshold: Float,
    val minSpeechDuration: Float
) {
    NORMAL(
        shortLabel = "標準",
        description = "適合近距離說話或環境噪音較大時",
        unprocessedGain = 2.5f,
        processedGain = 1.4f,
        vadThreshold = 0.24f,
        minSpeechDuration = 0.18f
    ),
    HIGH(
        shortLabel = "高靈敏",
        description = "預設，適合一般距離與輕聲交談",
        unprocessedGain = 4.5f,
        processedGain = 2.4f,
        vadThreshold = 0.15f,
        minSpeechDuration = 0.14f
    ),
    ULTRA(
        shortLabel = "超高靈敏",
        description = "適合遠距收音、會議喇叭或極小聲說話",
        unprocessedGain = 7.0f,
        processedGain = 3.6f,
        vadThreshold = 0.10f,
        minSpeechDuration = 0.12f
    );

    fun next(): MicSensitivity = when (this) {
        NORMAL -> HIGH
        HIGH -> ULTRA
        ULTRA -> NORMAL
    }
}

/**
 * 字幕字級設定（預設緊湊小字，減少直式螢幕折行）
 */
enum class SubtitleFontSize(
    val shortLabel: String,
    val sourceSp: Float,
    val sourceLineHeightSp: Float,
    val translationSp: Float,
    val translationLineHeightSp: Float
) {
    COMPACT(
        shortLabel = "小",
        sourceSp = 14f,
        sourceLineHeightSp = 20f,
        translationSp = 16f,
        translationLineHeightSp = 23f
    ),
    MEDIUM(
        shortLabel = "中",
        sourceSp = 16f,
        sourceLineHeightSp = 22f,
        translationSp = 18f,
        translationLineHeightSp = 26f
    ),
    LARGE(
        shortLabel = "大",
        sourceSp = 19f,
        sourceLineHeightSp = 26f,
        translationSp = 21f,
        translationLineHeightSp = 30f
    );

    fun next(): SubtitleFontSize = when (this) {
        COMPACT -> MEDIUM
        MEDIUM -> LARGE
        LARGE -> COMPACT
    }
}

/**
 * 單筆字幕／逐字稿項目（支援雙語翻譯與純記錄模式）
 */
data class SubtitleEntry(
    val id: Long,
    val sourceText: String,
    val translatedText: String = "",
    val sourceLanguage: SpokenLanguage = SpokenLanguage.EN,
    val targetLanguage: TargetLanguage = TargetLanguage.ZH_TW,
    val isFinalized: Boolean = true,
    val isTranslating: Boolean = false,
    val translationFailed: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val isRecordOnly: Boolean
        get() = targetLanguage == TargetLanguage.NONE

    val directionBadge: String
        get() = if (isRecordOnly) {
            sourceLanguage.shortCode
        } else {
            "${sourceLanguage.shortCode} → ${targetLanguage.shortCode}"
        }
}
