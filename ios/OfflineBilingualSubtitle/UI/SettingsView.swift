import SwiftUI

/// 設定：Pro 授權、語言（App 語言、譯文簡繁）、偏好與語音指引、雲端與本機離線模型、關於與開源授權
struct SettingsView: View {
    @ObservedObject var viewModel: SubtitleViewModel
    @ObservedObject private var store: StoreManager
    @EnvironmentObject private var settings: AppSettings
    @Environment(\.dismiss) private var dismiss
    @State private var showImporter = false
    @State private var showPaywall = false
    @State private var paywallTriggerHint: String?

    init(viewModel: SubtitleViewModel) {
        self.viewModel = viewModel
        _store = ObservedObject(wrappedValue: viewModel.store)
    }

    private var s: Strings { settings.strings }

    /// 預覽句是內容不是介面文字，依「譯文」的簡繁顯示
    private static let previewSample: [ChineseScript: String] = [
        .hans: "我们下周三开会，记得带样品。",
        .hant: "我們下週三開會，記得帶樣品。"
    ]

    var body: some View {
        NavigationStack {
            List {
                proSection
                languageSection
                preferencesSection
                speechModelsSection
                translationModelsSection
                helpSection
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .background(Theme.background.ignoresSafeArea())
            .navigationTitle(s.settingsTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(s.done) { dismiss() }
                        .font(.body.weight(.semibold))
                        .accessibilityIdentifier("settingsDone")
                }
            }
            .toolbarBackground(Theme.background, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
        }
        .tint(Theme.accent)
        .preferredColorScheme(.dark)
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .chineseTypesetting(settings.uiLanguage.locale)
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.data, .item], allowsMultipleSelection: false) { result in
            if case .success(let urls) = result, let url = urls.first {
                viewModel.importLlmModel(from: url)
            }
        }
        .sheet(isPresented: $showPaywall) {
            PaywallView(
                store: store,
                triggerHint: paywallTriggerHint,
                onDebugResetDailyQuota: {
                    #if DEBUG
                    viewModel.resetDebugDailyQuota()
                    #endif
                }
            )
            .environment(\.locale, settings.uiLanguage.locale)
        }
    }

    // MARK: - Pro 一次買斷授權

    private var proSection: some View {
        Section {
            Button {
                store.clearStatusMessage()
                paywallTriggerHint = nil
                showPaywall = true
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: store.isPro ? "checkmark.seal.fill" : "star.fill")
                        .font(.title3)
                        .foregroundColor(store.isPro ? Theme.okDot : Theme.warning)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(store.isPro ? "paywall.pro_active_title" : "paywall.title")
                            .font(.subheadline.weight(.bold))
                            .foregroundColor(Theme.textPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                        if store.isPro {
                            Text("settings.pro_active_desc")
                                .font(.caption)
                                .foregroundColor(Theme.textSecondary)
                        } else if let price = store.displayPrice {
                            Text("settings.pro_upgrade_desc_price \(price)")
                                .font(.caption)
                                .foregroundColor(Theme.textSecondary)
                        } else {
                            Text("settings.pro_upgrade_desc")
                                .font(.caption)
                                .foregroundColor(Theme.textSecondary)
                        }
                    }
                    Spacer(minLength: 6)
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(Theme.textTertiary)
                }
                .padding(.vertical, 4)
            }
            .listRowBackground(store.isPro ? Theme.okBackground : Theme.card)
        }
    }

    // MARK: - 語言

    private var languageValue: String {
        let name = settings.uiLanguage.endonym
        return settings.uiLanguagePreference == .system ? "\(s.followSystem) · \(name)" : name
    }

    private func scriptName(_ script: ChineseScript) -> String {
        script == .hans ? s.scriptHans : s.scriptHant
    }

    private var languageSection: some View {
        Section {
            NavigationLink {
                LanguagePickerView()
                    .environmentObject(settings)
            } label: {
                HStack(spacing: 12) {
                    Text(s.appLanguage)
                    Spacer(minLength: 8)
                    Text(languageValue)
                        .foregroundColor(Theme.textSecondary)
                        .lineLimit(1)
                }
            }
            .listRowBackground(Theme.card)
            .accessibilityIdentifier("appLanguageRow")

            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    Text(s.chineseScript)
                    Spacer(minLength: 8)
                    Text(s.scriptNow(scriptName(settings.chineseScript)))
                        .font(.footnote)
                        .foregroundColor(Theme.textSecondary)
                }
                Picker(s.chineseScript, selection: $settings.chineseScriptPreference) {
                    Text(s.scriptAuto).tag(ChineseScriptPreference.auto)
                    Text(s.scriptHans).tag(ChineseScriptPreference.hans)
                    Text(s.scriptHant).tag(ChineseScriptPreference.hant)
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .accessibilityIdentifier("scriptPicker")
                Text(settings.chineseScriptPreference == .auto ? s.scriptAutoHint : s.scriptManualHint)
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                (Text(s.preview).foregroundColor(Theme.textSecondary)
                    + Text(Self.previewSample[settings.chineseScript] ?? "").foregroundColor(Theme.textPrimary))
                    .font(.subheadline)
                    .chineseTypesetting(settings.chineseScript.locale)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Theme.inset))
                    .accessibilityIdentifier("scriptPreview")
            }
            .padding(.vertical, 6)
            .listRowBackground(Theme.card)
        } header: {
            sectionHeader(s.sectionLanguage)
        }
    }

    // MARK: - 翻譯偏好

    private var recognitionHint: String {
        switch settings.englishRecognition {
        case .accuracy: return viewModel.hasMoonshineModel ? s.accuracyHint : s.accuracyHintMissing
        case .speed: return s.speedHint
        }
    }

    private var preferencesSection: some View {
        Section {
            VStack(alignment: .leading, spacing: 10) {
                Text(s.micSensitivityTitle)
                Picker(s.micSensitivityTitle, selection: $settings.micSensitivity) {
                    Text(s.sensitivityNormal).tag(MicSensitivity.normal)
                    Text(s.sensitivityHigh).tag(MicSensitivity.high)
                    Text(s.sensitivityUltra).tag(MicSensitivity.ultra)
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                Text(s.sensitivityHint)
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.vertical, 6)
            .listRowBackground(Theme.card)

            VStack(alignment: .leading, spacing: 10) {
                Text(s.englishRecognition)
                Picker(s.englishRecognition, selection: $settings.englishRecognition) {
                    Text(s.accuracyFirst).tag(EnglishRecognitionPreference.accuracy)
                    Text(s.speedFirst).tag(EnglishRecognitionPreference.speed)
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                Text(recognitionHint)
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.vertical, 6)
            .listRowBackground(Theme.card)

            VStack(alignment: .leading, spacing: 6) {
                Label {
                    Text("settings.tts_title")
                        .font(.subheadline.weight(.semibold))
                } icon: {
                    Image(systemName: "speaker.wave.2.fill")
                        .foregroundColor(Theme.accent)
                }
                Text("settings.tts_voice_guide")
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.vertical, 4)
            .listRowBackground(Theme.card)
        } header: {
            sectionHeader(s.sectionPreferences)
        }
    }

    // MARK: - 模型

    private enum Badge {
        case ready
        case inUse
        case missing
        case tooLarge
        case proLocked
        case loading
    }

    private var speechModelsSection: some View {
        Section {
            NavigationLink {
                ModelManagerView(
                    downloadManager: viewModel.downloadManager,
                    store: store,
                    onRequestPaywall: { hint in
                        store.clearStatusMessage()
                        paywallTriggerHint = hint
                        showPaywall = true
                    }
                )
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "icloud.and.arrow.down.fill")
                        .foregroundColor(Theme.accent)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("model.manager_title")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(Theme.textPrimary)
                        Text("model.manager_subtitle")
                            .font(.caption)
                            .foregroundColor(Theme.textSecondary)
                    }
                }
                .padding(.vertical, 3)
            }
            .listRowBackground(Theme.card)

            let profile = viewModel.memoryProfile
            VStack(alignment: .leading, spacing: 4) {
                if profile.appMemoryBudgetBytes > 0 {
                    Text(s.memoryInfo(DeviceMemoryProfile.gbText(profile.appMemoryBudgetBytes)))
                        .font(.footnote)
                        .foregroundColor(Theme.textMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                let ramGB = Int(profile.physicalRamGB.rounded(.up))
                Text(profile.isCompactMemoryDevice ? s.deviceCompactMode(ramGB) : s.deviceFullMode(ramGB))
                    .font(.caption)
                    .foregroundColor(Theme.textSecondary)
            }
            .padding(.vertical, 2)
            .listRowBackground(Theme.card)

            modelRow(s.modelVad, s.modelVadSub, badge: viewModel.hasVadModel ? .ready : .missing)
            modelRow(s.modelSenseVoice, s.modelSenseVoiceSub, badge: viewModel.hasSenseVoiceModel ? .ready : .missing)
            modelRow(s.modelMoonshine, s.modelMoonshineSub, badge: viewModel.hasMoonshineModel ? .ready : .missing)
        } header: {
            sectionHeader(s.sectionModels)
        }
    }

    private var translationModelsSection: some View {
        Section {
            if viewModel.availableLlmModels.isEmpty {
                Text(s.noTranslationModelFile)
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .listRowBackground(Theme.card)
            }
            ForEach(viewModel.availableLlmModels, id: \.self) { url in
                llmRow(url)
            }
            Button {
                showImporter = true
            } label: {
                Label(s.importGguf, systemImage: "square.and.arrow.down")
            }
            .listRowBackground(Theme.card)
            .disabled(viewModel.importingModelName != nil)
            Button {
                viewModel.rescanModels()
            } label: {
                Label(s.rescanModels, systemImage: "arrow.clockwise")
            }
            .listRowBackground(Theme.card)
            .accessibilityIdentifier("rescanModels")
        } header: {
            sectionHeader(s.translationModels)
        }
    }

    private var helpSection: some View {
        Section {
            NavigationLink {
                LicensesView()
            } label: {
                Label {
                    Text("licenses.title")
                        .foregroundColor(Theme.textPrimary)
                } icon: {
                    Image(systemName: "doc.text.magnifyingglass")
                        .foregroundColor(Theme.accent)
                }
            }
            .listRowBackground(Theme.card)

            DisclosureGroup(s.howToAddModels) {
                Text(s.howToAddModelsBody(filesRoot))
                    .font(.footnote)
                    .foregroundColor(Theme.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.vertical, 4)
            }
            .listRowBackground(Theme.card)
        } footer: {
            Text(s.versionFooter(appVersion))
                .frame(maxWidth: .infinity)
                .padding(.top, 12)
                .accessibilityIdentifier("versionFooter")
        }
    }

    private var appVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? ""
    }

    private var filesRoot: String {
        let info = Bundle.main.localizedInfoDictionary ?? Bundle.main.infoDictionary ?? [:]
        return s.filesPath((info["CFBundleDisplayName"] as? String) ?? s.appTitle, "")
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.footnote.weight(.bold))
            .foregroundColor(Theme.textSecondary)
            .textCase(nil)
    }

    private func modelRow(_ name: String, _ detail: String, badge: Badge) -> some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(name)
                    .font(.subheadline.weight(.semibold))
                Text(detail)
                    .font(.caption)
                    .foregroundColor(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 8)
            badgeView(badge)
        }
        .padding(.vertical, 2)
        .listRowBackground(Theme.card)
        .accessibilityElement(children: .combine)
    }

    private func llmRow(_ url: URL) -> some View {
        let name = url.lastPathComponent
        let fits = viewModel.canLoadLlmModel(url)
        let proLocked = viewModel.isLlmLockedByPro(url)
        let badge: Badge
        switch viewModel.llmStatus {
        case .loading(let model) where model == name: badge = .loading
        default:
            if proLocked {
                badge = .proLocked
            } else if name == viewModel.activeLlmModelName {
                badge = .inUse
            } else {
                badge = fits ? .ready : .tooLarge
            }
        }
        let size = DeviceMemoryProfile.gbText(ModelStorageManager.shared.fileSize(of: url))
        return Button {
            if proLocked {
                store.clearStatusMessage()
                paywallTriggerHint = String(
                    localized: "paywall.trigger_pro_model",
                    defaultValue: "此為 Pro 專屬進階大模型，升級一次買斷即可切換使用。"
                )
                showPaywall = true
            } else {
                Task { await viewModel.loadLlmModel(at: url) }
            }
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor((fits && !proLocked) ? Theme.textPrimary : Theme.textSecondary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                    Text(size)
                        .font(.caption)
                        .foregroundColor(Theme.textSecondary)
                }
                Spacer(minLength: 8)
                badgeView(badge)
            }
            .padding(.vertical, 2)
        }
        .disabled((!fits && !proLocked) || badge == .inUse || badge == .loading)
        .listRowBackground(Theme.card)
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private func badgeView(_ badge: Badge) -> some View {
        switch badge {
        case .loading:
            ProgressView()
                .tint(Theme.accent)
        case .ready:
            StatusBadge(text: s.statusReadyBadge, foreground: Theme.okText, background: Theme.okBackground)
        case .inUse:
            StatusBadge(text: s.statusInUse, foreground: Theme.onAccent, background: Theme.accent)
        case .missing:
            StatusBadge(text: s.statusMissing, foreground: Theme.textSecondary, background: Theme.inset)
        case .tooLarge:
            StatusBadge(text: s.statusTooLarge, foreground: Theme.warning, background: Theme.warning.opacity(0.14))
        case .proLocked:
            StatusBadge(text: "PRO", foreground: Theme.warning, background: Theme.warning.opacity(0.16))
        }
    }
}

private struct StatusBadge: View {
    let text: String
    let foreground: Color
    let background: Color

    var body: some View {
        Text(text)
            .font(.caption.weight(.bold))
            .foregroundColor(foreground)
            .lineLimit(1)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Capsule().fill(background))
            .fixedSize()
    }
}

/// App 語言：跟隨系統，或固定為簡體中文、繁體中文、English（各語言用自己的寫法，切錯了也找得回來）
struct LanguagePickerView: View {
    @EnvironmentObject private var settings: AppSettings

    var body: some View {
        let s = settings.strings
        List {
            Section {
                row(.system, title: s.followSystem,
                    subtitle: s.phoneIsSetTo(settings.systemUILanguage.endonym),
                    locale: settings.uiLanguage.locale)
                row(.zhHant, title: UILanguage.zhHant.endonym, subtitle: nil, locale: UILanguage.zhHant.locale)
                row(.zhHans, title: UILanguage.zhHans.endonym, subtitle: nil, locale: UILanguage.zhHans.locale)
                row(.en, title: UILanguage.en.endonym, subtitle: nil, locale: UILanguage.en.locale)
                row(.ja, title: UILanguage.ja.endonym, subtitle: nil, locale: UILanguage.ja.locale)
                row(.ko, title: UILanguage.ko.endonym, subtitle: nil, locale: UILanguage.ko.locale)
            } footer: {
                Text(s.appLanguageFooter)
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle(s.appLanguage)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func row(_ preference: UILanguagePreference, title: String, subtitle: String?, locale: Locale) -> some View {
        let selected = settings.uiLanguagePreference == preference
        return Button {
            settings.uiLanguagePreference = preference
        } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .foregroundColor(Theme.textPrimary)
                        .chineseTypesetting(locale)
                    if let subtitle {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundColor(Theme.textSecondary)
                    }
                }
                Spacer(minLength: 8)
                if selected {
                    Image(systemName: "checkmark")
                        .font(.body.weight(.semibold))
                        .foregroundColor(Theme.accent)
                }
            }
            .contentShape(Rectangle())
        }
        .listRowBackground(Theme.card)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("language-\(preference.rawValue)")
    }
}
