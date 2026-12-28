import SwiftUI

/// 設定 → 關於／開源授權聲明頁（上架合規必備）
struct LicensesView: View {
    private struct Credit: Identifiable {
        let id: String
        let name: String
        let license: String
        let role: String
    }

    private let credits: [Credit] = [
        Credit(id: "llama", name: "llama.cpp", license: "MIT License", role: "On-device GGUF LLM inference engine"),
        Credit(id: "sherpa", name: "sherpa-onnx", license: "Apache License 2.0", role: "On-device speech recognition & Silero VAD runtime"),
        Credit(id: "ort", name: "ONNX Runtime", license: "MIT License", role: "Cross-platform ONNX model inference backend"),
        Credit(id: "opencc", name: "OpenCC", license: "Apache License 2.0", role: "Chinese Traditional / Simplified lexical conversion"),
        Credit(id: "qwen", name: "Qwen3 / Qwen2.5", license: "Apache License 2.0", role: "Multilingual translation language models"),
        Credit(id: "sensevoice", name: "SenseVoice", license: "MIT License", role: "Multilingual ASR model (ZH / EN / JA / KO / YUE)"),
        Credit(id: "moonshine", name: "Moonshine", license: "MIT License", role: "High-accuracy on-device English ASR model")
    ]

    private var appVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "1.1.0"
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Text("licenses.privacy_summary \(appVersion)")
                        .font(.footnote)
                        .foregroundColor(Theme.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                    HStack(spacing: 14) {
                        Link(destination: AppConfig.privacyPolicyURL) {
                            Text("paywall.privacy_policy")
                                .font(.footnote.weight(.medium))
                                .foregroundColor(Theme.accent)
                        }
                        Link(destination: AppConfig.termsOfUseURL) {
                            Text("paywall.terms_of_use")
                                .font(.footnote.weight(.medium))
                                .foregroundColor(Theme.accent)
                        }
                    }
                    .padding(.top, 2)
                }
                .padding(.vertical, 4)
                .listRowBackground(Theme.card)
            }

            Section {
                ForEach(credits) { credit in
                    VStack(alignment: .leading, spacing: 3) {
                        HStack {
                            Text(credit.name)
                                .font(.subheadline.weight(.semibold))
                                .foregroundColor(Theme.textPrimary)
                            Spacer()
                            Text(credit.license)
                                .font(.caption2.weight(.medium))
                                .foregroundColor(Theme.accent)
                        }
                        Text(credit.role)
                            .font(.caption)
                            .foregroundColor(Theme.textSecondary)
                    }
                    .padding(.vertical, 2)
                    .listRowBackground(Theme.card)
                }
            } header: {
                Text("licenses.section_open_source")
                    .textCase(nil)
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle(Text("licenses.title"))
        .navigationBarTitleDisplayMode(.inline)
    }
}
