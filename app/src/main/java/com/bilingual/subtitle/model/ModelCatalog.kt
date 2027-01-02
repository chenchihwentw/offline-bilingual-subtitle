package com.bilingual.subtitle.model

import org.json.JSONObject

enum class RemoteModelCategory(val key: String) {
    ASR("asr"),
    LLM("llm"),
    TTS("tts");

    companion object {
        fun fromKey(key: String): RemoteModelCategory = when {
            key.equals("asr", ignoreCase = true) -> ASR
            key.equals("tts", ignoreCase = true) -> TTS
            else -> LLM
        }
    }
}

data class RemoteModelFileItem(
    val relativePath: String,
    val url: String,
    val fallbackUrl: String?,
    val sizeBytes: Long,
    val sha256: String
)

data class RemoteModelDescriptor(
    val id: String,
    val name: String,
    val category: RemoteModelCategory,
    val installSubdir: String,
    val targetFileName: String?,
    val archiveType: String,
    val sizeBytes: Long,
    val sha256: String,
    val requiresPro: Boolean,
    val summary: String,
    val url: String,
    val fallbackUrl: String?,
    val files: List<RemoteModelFileItem> = emptyList(),
    val minRamGb: Int = 0
) {
    /** 依模型檔案或欄位自動推算建議記憶體等級（6 / 8 / 12 GB）；非 LLM 回傳 0 */
    val effectiveMinRamGb: Int
        get() {
            if (minRamGb > 0) return minRamGb
            if (category != RemoteModelCategory.LLM) return 0
            return when {
                sizeBytes >= 800_000_000L -> 12
                sizeBytes >= 460_000_000L -> 8
                else -> 6
            }
        }
}

object ModelCatalogParser {

    fun parse(jsonText: String): List<RemoteModelDescriptor> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("models") ?: return emptyList()
        val result = ArrayList<RemoteModelDescriptor>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val filesArr = obj.optJSONArray("files")
            val files = ArrayList<RemoteModelFileItem>()
            if (filesArr != null) {
                for (j in 0 until filesArr.length()) {
                    val f = filesArr.optJSONObject(j) ?: continue
                    files.add(
                        RemoteModelFileItem(
                            relativePath = f.optString("relativePath"),
                            url = f.optString("url"),
                            fallbackUrl = f.optString("fallbackUrl").takeIf { it.isNotBlank() },
                            sizeBytes = f.optLong("sizeBytes", 0L),
                            sha256 = f.optString("sha256")
                        )
                    )
                }
            }
            result.add(
                RemoteModelDescriptor(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    category = RemoteModelCategory.fromKey(obj.optString("category", "llm")),
                    installSubdir = obj.optString("installSubdir", "llm"),
                    targetFileName = obj.optString("targetFileName").takeIf { it.isNotBlank() },
                    archiveType = obj.optString("archiveType", "raw"),
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    sha256 = obj.optString("sha256"),
                    requiresPro = obj.optBoolean("requiresPro", false),
                    summary = obj.optString("summary"),
                    url = obj.optString("url"),
                    fallbackUrl = obj.optString("fallbackUrl").takeIf { it.isNotBlank() },
                    files = files,
                    minRamGb = obj.optInt("minRamGb", 0)
                )
            )
        }
        return result
    }

    /** 離線或遠端 JSON 暫時不可達時的內建備援清單（實際下載時會先試 R2 再自動切換 Hugging Face） */
    val fallbackCatalog: List<RemoteModelDescriptor> = listOf(
        RemoteModelDescriptor(
            id = "sensevoice-small-int8",
            name = "SenseVoice-Small (INT8)",
            category = RemoteModelCategory.ASR,
            installSubdir = "asr/sensevoice",
            targetFileName = null,
            archiveType = "files",
            sizeBytes = 239_600_000L,
            sha256 = "",
            requiresPro = false,
            summary = "中 / 英 / 日 / 韓 / 粵五語高速辨識",
            url = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
            fallbackUrl = null,
            files = listOf(
                RemoteModelFileItem(
                    relativePath = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
                    fallbackUrl = null,
                    sizeBytes = 239_200_000L,
                    sha256 = ""
                ),
                RemoteModelFileItem(
                    relativePath = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
                    fallbackUrl = null,
                    sizeBytes = 315_000L,
                    sha256 = ""
                )
            )
        ),
        RemoteModelDescriptor(
            id = "qwen3-0.6b-q4km",
            name = "Qwen3-0.6B-Q4_K_M.gguf",
            category = RemoteModelCategory.LLM,
            installSubdir = "llm",
            targetFileName = "Qwen3-0.6B-Q4_K_M.gguf",
            archiveType = "raw",
            sizeBytes = 397_000_000L,
            sha256 = "",
            requiresPro = false,
            summary = "超輕量極速離線翻譯模型（6GB RAM 適用，體積最小）",
            url = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
            fallbackUrl = null,
            minRamGb = 6
        ),
        RemoteModelDescriptor(
            id = "qwen35-0.8b-q4km",
            name = "Qwen3.5-0.8B-Q4_K_M.gguf",
            category = RemoteModelCategory.LLM,
            installSubdir = "llm",
            targetFileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
            archiveType = "raw",
            sizeBytes = 532_500_000L,
            sha256 = "",
            requiresPro = false,
            summary = "空間與五語平衡推薦模型（8GB RAM 適用，串流斷句更穩）",
            url = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf",
            fallbackUrl = null,
            minRamGb = 8
        ),
        RemoteModelDescriptor(
            id = "hymt2-1.8b-q3km",
            name = "Hy-MT2-1.8B-Q3_K_M.gguf",
            category = RemoteModelCategory.LLM,
            installSubdir = "llm",
            targetFileName = "Hy-MT2-1.8B-Q3_K_M.gguf",
            archiveType = "raw",
            sizeBytes = 951_000_000L,
            sha256 = "",
            requiresPro = false,
            summary = "1GB 內專業五語翻譯天花板（建議 12GB+ RAM，品質最高）",
            url = "https://huggingface.co/unsloth/Hy-MT2-1.8B-GGUF/resolve/main/Hy-MT2-1.8B-Q3_K_M.gguf",
            fallbackUrl = null,
            minRamGb = 12
        ),
        RemoteModelDescriptor(
            id = "tts-supertonic3-multilang",
            name = "Supertonic-3 Multi-Lang TTS (ZH/EN/JA/KO)",
            category = RemoteModelCategory.TTS,
            installSubdir = "tts/supertonic3",
            targetFileName = null,
            archiveType = "tar.bz2",
            sizeBytes = 128_800_000L,
            sha256 = "",
            requiresPro = false,
            summary = "離線四語語音朗讀包（中／英／日／韓一包搞定，解決系統缺日／韓／中 TTS）",
            url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
            fallbackUrl = null
        ),
        RemoteModelDescriptor(
            id = "tts-zh-aishell3",
            name = "Chinese Offline TTS (VITS)",
            category = RemoteModelCategory.TTS,
            installSubdir = "tts/zh",
            targetFileName = null,
            archiveType = "tar.bz2",
            sizeBytes = 31_600_000L,
            sha256 = "",
            requiresPro = false,
            summary = "超輕量中文離線語音包（專為日／韓／英文裝置補齊中文朗讀）",
            url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-icefall-zh-aishell3.tar.bz2",
            fallbackUrl = null
        ),
        RemoteModelDescriptor(
            id = "tts-ko-mimic3",
            name = "Korean Offline TTS (VITS)",
            category = RemoteModelCategory.TTS,
            installSubdir = "tts/ko",
            targetFileName = null,
            archiveType = "tar.bz2",
            sizeBytes = 66_800_000L,
            sha256 = "",
            requiresPro = false,
            summary = "韓文離線語音包（專為缺少系統韓文語音的裝置使用）",
            url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-mimic3-ko_KO-kss_low.tar.bz2",
            fallbackUrl = null
        )
    )
}
