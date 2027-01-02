import Foundation

enum ModelCategory: String, Codable {
    case asr
    case llm
    case tts
    case unknown

    init(from decoder: Decoder) throws {
        let raw = (try? decoder.singleValueContainer().decode(String.self))?.lowercased() ?? ""
        self = ModelCategory(rawValue: raw) ?? .unknown
    }
}

struct RemoteModelFile: Codable, Hashable, Identifiable {
    let relativePath: String
    let sizeBytes: Int64
    let url: String
    let fallbackUrl: String?
    let sha256: String?

    var id: String { relativePath }
}

struct RemoteModelDescriptor: Codable, Hashable, Identifiable {
    let id: String
    let name: String
    let category: ModelCategory
    let summary: String
    let sizeBytes: Int64
    let requiresPro: Bool
    let installSubdir: String
    let archiveType: String?
    let targetFileName: String?
    let url: String?
    let fallbackUrl: String?
    let sha256: String?
    let files: [RemoteModelFile]?
    let minRamGb: Int?

    var effectiveMinRamGb: Int {
        if let minRamGb, minRamGb > 0 { return minRamGb }
        guard category == .llm else { return 0 }
        if sizeBytes >= 800_000_000 { return 12 }
        if sizeBytes >= 460_000_000 { return 8 }
        return 6
    }
}

struct RemoteModelsManifest: Codable {
    let version: Int?
    let models: [RemoteModelDescriptor]
}

enum ModelCatalogDefaults {
    static let fallbackCatalog: [RemoteModelDescriptor] = [
        RemoteModelDescriptor(
            id: "sensevoice-small-int8",
            name: "SenseVoice-Small (INT8)",
            category: .asr,
            summary: "中 / 英 / 日 / 韓 / 粵五語高速辨識與雙向互譯核心",
            sizeBytes: 239_600_000,
            requiresPro: false,
            installSubdir: "asr/sensevoice",
            archiveType: "files",
            targetFileName: nil,
            url: nil,
            fallbackUrl: nil,
            sha256: nil,
            files: [
                RemoteModelFile(
                    relativePath: "model.int8.onnx",
                    sizeBytes: 239_200_000,
                    url: "https://r2.example.com/models/asr/sensevoice/model.int8.onnx",
                    fallbackUrl: "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
                    sha256: nil
                ),
                RemoteModelFile(
                    relativePath: "tokens.txt",
                    sizeBytes: 315_000,
                    url: "https://r2.example.com/models/asr/sensevoice/tokens.txt",
                    fallbackUrl: "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
                    sha256: nil
                )
            ],
            minRamGb: nil
        ),
        RemoteModelDescriptor(
            id: "qwen3-0.6b-q4km",
            name: "Qwen3-0.6B-Q4_K_M.gguf",
            category: .llm,
            summary: "超輕量極速離線翻譯模型（6GB RAM 適用，體積最小）",
            sizeBytes: 397_000_000,
            requiresPro: false,
            installSubdir: "llm",
            archiveType: "raw",
            targetFileName: "Qwen3-0.6B-Q4_K_M.gguf",
            url: "https://r2.example.com/models/llm/Qwen3-0.6B-Q4_K_M.gguf",
            fallbackUrl: "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
            sha256: nil,
            files: nil,
            minRamGb: 6
        ),
        RemoteModelDescriptor(
            id: "qwen35-0.8b-q4km",
            name: "Qwen3.5-0.8B-Q4_K_M.gguf",
            category: .llm,
            summary: "空間與五語平衡推薦模型（8GB RAM 適用，串流斷句更穩）",
            sizeBytes: 532_500_000,
            requiresPro: false,
            installSubdir: "llm",
            archiveType: "raw",
            targetFileName: "Qwen3.5-0.8B-Q4_K_M.gguf",
            url: "https://r2.example.com/models/llm/Qwen3.5-0.8B-Q4_K_M.gguf",
            fallbackUrl: "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf",
            sha256: nil,
            files: nil,
            minRamGb: 8
        ),
        RemoteModelDescriptor(
            id: "hymt2-1.8b-q3km",
            name: "Hy-MT2-1.8B-Q3_K_M.gguf",
            category: .llm,
            summary: "1GB 內專業五語翻譯天花板（建議 12GB+ RAM，品質最高）",
            sizeBytes: 951_000_000,
            requiresPro: false,
            installSubdir: "llm",
            archiveType: "raw",
            targetFileName: "Hy-MT2-1.8B-Q3_K_M.gguf",
            url: "https://r2.example.com/models/llm/Hy-MT2-1.8B-Q3_K_M.gguf",
            fallbackUrl: "https://huggingface.co/unsloth/Hy-MT2-1.8B-GGUF/resolve/main/Hy-MT2-1.8B-Q3_K_M.gguf",
            sha256: nil,
            files: nil,
            minRamGb: 12
        )
    ]
}
