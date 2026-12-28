import SwiftUI
import UIKit

/// 字幕首頁：上方選來源語言／雙向互譯／目標譯文與純記錄，中間是字幕區（支援選取複製與多選匯出），下方是麥克風與字級、逐字稿
struct BilingualSubtitleView: View {
    @ObservedObject var viewModel: SubtitleViewModel
    @EnvironmentObject private var settings: AppSettings
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    @State private var showSettings = false
    @State private var showImporter = false
    @State private var showClearConfirm = false
    @State private var showExportSheet = false
    @State private var showPaywall = false
    @State private var paywallHint: String?
    @State private var fullScreenEntry: SubtitleEntry?
    @State private var editingEntry: SubtitleEntry?
    @State private var followLatest = true
    @State private var isSelectionMode = false
    @State private var selectedIds: Set<Int64> = []

    private var s: Strings { settings.strings }
    private var isLandscape: Bool { verticalSizeClass == .compact }

    var body: some View {
        ZStack(alignment: .bottom) {
            Theme.background.ignoresSafeArea()

            // 隱藏式畫中畫（PiP）圖層承載視圖（尺寸非零、極低不透明度，確保系統允許啟動畫中畫）
            PiPDisplayHostView(displayLayer: viewModel.pipController.displayLayer) {
                viewModel.pushPiPSnapshot()
            }
            .frame(width: 3, height: 1)
            .allowsHitTesting(false)

            if isLandscape {
                landscapeLayout
            } else {
                portraitLayout
            }

            if let toast = viewModel.toast {
                ToastView(text: toastText(toast))
                    .padding(.bottom, isLandscape ? 16 : 132)
                    .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.2), value: viewModel.toast)
        .foregroundColor(Theme.textPrimary)
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .chineseTypesetting(settings.uiLanguage.locale)
        .onChange(of: viewModel.toast) { toast in
            if let toast { UIAccessibility.post(notification: .announcement, argument: toastText(toast)) }
        }
        .onChange(of: viewModel.isListening) { listening in
            if listening { editingEntry = nil }
        }
        .onChange(of: viewModel.entries.count) { count in
            if count == 0 {
                isSelectionMode = false
                selectedIds.removeAll()
            } else if !selectedIds.isEmpty {
                let valid = Set(viewModel.entries.map(\.id))
                selectedIds = selectedIds.intersection(valid)
            }
        }
        .sheet(isPresented: $showSettings) {
            SettingsView(viewModel: viewModel)
                .environmentObject(settings)
                .environment(\.locale, settings.uiLanguage.locale)
        }
        .sheet(isPresented: $showExportSheet) {
            ExportOptionsSheet(
                viewModel: viewModel,
                isSelectionMode: isSelectionMode,
                selectedIds: selectedIds,
                s: s,
                onEnterSelectionMode: {
                    showExportSheet = false
                    isSelectionMode = true
                    if selectedIds.isEmpty {
                        selectedIds = Set(viewModel.entries.map(\.id))
                    }
                },
                onRequestPaywall: { hint in
                    showExportSheet = false
                    viewModel.store.clearStatusMessage()
                    paywallHint = hint
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                        showPaywall = true
                    }
                }
            )
            .environment(\.locale, settings.uiLanguage.locale)
        }
        .sheet(isPresented: $showPaywall) {
            PaywallView(
                store: viewModel.store,
                triggerHint: paywallHint,
                onDebugResetDailyQuota: {
                    #if DEBUG
                    viewModel.resetDebugDailyQuota()
                    #endif
                }
            )
            .environment(\.locale, settings.uiLanguage.locale)
        }
        .sheet(item: $editingEntry) { entry in
            EditSubtitleSourceSheet(
                entry: entry,
                directionBadge: entry.directionBadge(s),
                canRetranslate: viewModel.isTranslationAvailable && !entry.isRecordOnly,
                onSave: { newText, retranslate in
                    viewModel.updateEntrySourceText(
                        entryId: entry.id,
                        newSourceText: newText,
                        retranslate: retranslate
                    )
                }
            )
            .environment(\.locale, settings.uiLanguage.locale)
        }
        .fullScreenCover(item: $fullScreenEntry) { entry in
            FullScreenTranslationView(
                entry: entry,
                directionBadge: entry.directionBadge(s),
                tts: viewModel.tts,
                onSpeak: { viewModel.speakEntry(entry) }
            )
            .environment(\.locale, settings.uiLanguage.locale)
        }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.data, .item], allowsMultipleSelection: false) { result in
            if case .success(let urls) = result, let url = urls.first {
                viewModel.importLlmModel(from: url)
            }
        }
        .confirmationDialog(s.clearConfirmTitle, isPresented: $showClearConfirm, titleVisibility: .visible) {
            Button(s.clearCaptions, role: .destructive) {
                viewModel.clearSubtitles()
                followLatest = true
            }
            Button(s.cancel, role: .cancel) {}
        } message: {
            Text(s.clearConfirmMessage)
        }
    }

    // MARK: - 版面

    private var portraitLayout: some View {
        VStack(spacing: 0) {
            if isSelectionMode {
                selectionTopBar
            } else {
                HStack(spacing: 10) {
                    Text(s.appTitle)
                        .font(.title3.weight(.bold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                        .accessibilityAddTraits(.isHeader)
                    OfflineBadge(text: s.offlineBadge)
                    Spacer(minLength: 8)
                    settingsButton
                }
                .padding(.leading, 20)
                .padding(.trailing, 8)
                .padding(.top, 4)
            }

            LanguageSelectorCard(viewModel: viewModel, s: s)
                .padding(.horizontal, 16)
                .padding(.top, 6)

            AudioInputModeBar(
                selected: settings.audioInputMode,
                isBroadcastConnected: viewModel.isBroadcastConnected,
                s: s,
                onSelect: { mode in
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    viewModel.setAudioInputMode(mode)
                }
            )
            .padding(.horizontal, 16)
            .padding(.top, 6)

            bannerStack
                .padding(.horizontal, 16)

            captionArea(showIllustration: true)

            StatusRow(viewModel: viewModel, s: s)
                .padding(.horizontal, 20)
                .frame(minHeight: 28)

            if settings.audioInputMode == .internalAudio {
                InternalAudioPiPControls(
                    viewModel: viewModel,
                    pipController: viewModel.pipController,
                    s: s,
                    onRequestPaywall: {
                        viewModel.store.clearStatusMessage()
                        paywallHint = String(
                            localized: "paywall.free_limit_detail",
                            defaultValue: "免費版全功能開放、每日享 10 分鐘額度；升級 Pro 一次買斷永久不限時長。"
                        )
                        showPaywall = true
                    },
                    leadingControl: AnyView(sizeButton),
                    trailingControl: AnyView(transcriptButton)
                )
                .padding(.horizontal, 16)
                .padding(.top, 6)
                .padding(.bottom, 10)
            } else {
                HStack(spacing: 0) {
                    sizeButton
                    Spacer(minLength: 12)
                    micButton(diameter: 80)
                    Spacer(minLength: 12)
                    transcriptButton
                }
                .padding(.horizontal, 28)
                .padding(.top, 8)
                .padding(.bottom, 10)
            }
        }
    }

    private var landscapeLayout: some View {
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                if isSelectionMode {
                    selectionTopBar
                }
                LanguageSelectorCard(viewModel: viewModel, s: s)
                    .frame(maxWidth: 520)
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                AudioInputModeBar(
                    selected: settings.audioInputMode,
                    isBroadcastConnected: viewModel.isBroadcastConnected,
                    s: s,
                    onSelect: { mode in
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        viewModel.setAudioInputMode(mode)
                    }
                )
                .frame(maxWidth: 520)
                .padding(.horizontal, 16)
                .padding(.top, 4)
                bannerStack
                    .padding(.horizontal, 16)
                captionArea(showIllustration: false)
                StatusRow(viewModel: viewModel, s: s)
                    .padding(.horizontal, 20)
                    .frame(minHeight: 28)
                    .padding(.bottom, 4)
            }

            VStack(spacing: 0) {
                settingsButton
                    .padding(.top, 4)
                Spacer(minLength: 8)
                if settings.audioInputMode == .internalAudio {
                    LandscapePiPButtons(
                        viewModel: viewModel,
                        pipController: viewModel.pipController,
                        s: s,
                        onRequestPaywall: {
                            viewModel.store.clearStatusMessage()
                            paywallHint = String(
                                localized: "paywall.free_limit_detail",
                                defaultValue: "免費版全功能開放、每日享 10 分鐘額度；升級 Pro 一次買斷永久不限時長。"
                            )
                            showPaywall = true
                        }
                    )
                } else {
                    micButton(diameter: 72)
                }
                Spacer(minLength: 8)
                VStack(spacing: 12) {
                    sizeButton
                    transcriptButton
                }
                .padding(.bottom, 8)
            }
            .frame(width: 96)
        }
    }

    private var selectionTopBar: some View {
        let allSelected = selectedIds.count == viewModel.entries.count && !viewModel.entries.isEmpty
        return HStack(spacing: 10) {
            Button {
                isSelectionMode = false
                selectedIds.removeAll()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(Theme.textPrimary)
                    .frame(width: 34, height: 34)
            }
            Text(s.selectedProgress(selectedIds.count, viewModel.entries.count))
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
            Spacer(minLength: 4)
            Button(allSelected ? s.deselectAll : s.selectAll) {
                if allSelected {
                    selectedIds.removeAll()
                } else {
                    selectedIds = Set(viewModel.entries.map(\.id))
                }
            }
            .font(.footnote.weight(.semibold))
            .foregroundColor(Theme.accent)

            Button {
                viewModel.copyTranscriptToClipboard(selectedIds: selectedIds)
            } label: {
                Image(systemName: "doc.on.doc")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(selectedIds.isEmpty ? Theme.textSecondary : Theme.textPrimary)
                    .frame(width: 34, height: 34)
            }
            .disabled(selectedIds.isEmpty)

            Button {
                showExportSheet = true
            } label: {
                Image(systemName: "square.and.arrow.up")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(selectedIds.isEmpty ? Theme.textSecondary : Theme.accent)
                    .frame(width: 34, height: 34)
            }
            .disabled(selectedIds.isEmpty)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .background(Theme.card)
    }

    // MARK: - 按鈕

    private var settingsButton: some View {
        Button {
            showSettings = true
        } label: {
            Image(systemName: "slider.horizontal.3")
                .font(.system(size: 20, weight: .semibold))
                .foregroundColor(Theme.icon)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(s.settings)
        .accessibilityIdentifier("settingsButton")
    }

    private var sizeName: String {
        switch settings.captionSize {
        case .small: return s.sizeSmall
        case .medium: return s.sizeMedium
        case .large: return s.sizeLarge
        }
    }

    private var sizeButton: some View {
        Button {
            settings.captionSize = settings.captionSize.next
        } label: {
            VStack(spacing: 1) {
                Text(verbatim: "Aa")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(Theme.icon)
                Text(sizeName)
                    .font(.system(size: 11))
                    .foregroundColor(Theme.textSecondary)
            }
            .squareControl()
        }
        .accessibilityLabel(s.captionSizeLabel(sizeName))
        .accessibilityIdentifier("captionSizeButton")
    }

    private func micButton(diameter: CGFloat) -> some View {
        MicButton(
            isListening: viewModel.isListening,
            isEnabled: viewModel.isListening || viewModel.canStartListening,
            isRecordOnly: viewModel.isRecordOnly,
            label: viewModel.isListening ? s.micStop : s.micStart,
            diameter: diameter
        ) {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            if !viewModel.isListening && !viewModel.hasDailyFreeQuotaRemaining() {
                viewModel.store.clearStatusMessage()
                paywallHint = String(
                    localized: "paywall.free_limit_detail",
                    defaultValue: "免費版全功能開放、每日享 10 分鐘額度；升級 Pro 一次買斷永久不限時長。"
                )
                showPaywall = true
            } else {
                viewModel.toggleListening()
            }
        }
    }

    private var transcriptButton: some View {
        Menu {
            Button {
                viewModel.copyTranscriptToClipboard()
            } label: {
                Label(s.copyAll, systemImage: "doc.on.doc")
            }
            Button {
                isSelectionMode = true
                selectedIds = Set(viewModel.entries.map(\.id))
            } label: {
                Label(s.selectCaptions, systemImage: "checklist")
            }
            Button {
                showExportSheet = true
            } label: {
                Label(s.exportOptions, systemImage: "slider.horizontal.3")
            }
            Button {
                ShareSheet.present(text: viewModel.transcriptText())
            } label: {
                Label(s.share, systemImage: "square.and.arrow.up")
            }
            Divider()
            Button(role: .destructive) {
                showClearConfirm = true
            } label: {
                Label(s.clearCaptions, systemImage: "trash")
            }
        } label: {
            VStack(spacing: 2) {
                Image(systemName: "doc.text")
                    .font(.system(size: 19, weight: .semibold))
                    .foregroundColor(Theme.icon)
                Text(s.transcript)
                    .font(.system(size: 11))
                    .foregroundColor(Theme.textSecondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .squareControl()
        }
        .disabled(!viewModel.hasTranscript)
        .opacity(viewModel.hasTranscript ? 1 : 0.4)
        .accessibilityLabel(s.transcript)
        .accessibilityIdentifier("transcriptMenu")
    }

    // MARK: - 提示橫幅

    @ViewBuilder
    private var bannerStack: some View {
        let banners = currentBanners
        if !banners.isEmpty {
            VStack(spacing: 8) {
                ForEach(banners) { banner in
                    BannerView(banner: banner, dismissLabel: s.dismiss)
                }
            }
            .padding(.top, 10)
        }
    }

    private func filesPath(_ folder: String) -> String {
        s.filesPath(appName, folder)
    }

    private var memoryBudgetText: String {
        DeviceMemoryProfile.gbText(viewModel.memoryProfile.appMemoryBudgetBytes)
    }

    private var currentBanners: [Banner] {
        var list: [Banner] = []
        let rescan = { viewModel.rescanModels() }
        let importModel = { showImporter = true }

        if viewModel.freeLimitReached {
            var limitBanner = Banner(
                id: "free-limit",
                kind: .warning,
                title: String(
                    localized: "paywall.free_limit_title",
                    defaultValue: "本次免費體驗已達上限（5 分鐘）"
                ),
                detail: String(
                    localized: "paywall.free_limit_detail",
                    defaultValue: "點擊下方麥克風即可重新開始，或升級 Pro 一次買斷享不限時長。"
                ),
                actionTitle: String(localized: "paywall.upgrade_pro", defaultValue: "升級 Pro"),
                action: {
                    viewModel.store.clearStatusMessage()
                    paywallHint = String(
                        localized: "paywall.free_limit_detail",
                        defaultValue: "升級 Pro 一次買斷，永久解除單次 5 分鐘錄音限制。"
                    )
                    showPaywall = true
                }
            )
            limitBanner.dismiss = { viewModel.dismissFreeLimitNotice() }
            list.append(limitBanner)
        }

        switch viewModel.asrStatus {
        case .loading:
            list.append(Banner(id: "asr", kind: .progress, title: s.loadingSpeechModel))
        case .missingVad:
            list.append(Banner(id: "asr", kind: .warning, title: s.speechModelMissing,
                               detail: s.speechModelMissingVad(filesPath("asr")), actionTitle: s.rescan, action: rescan))
        case .missingEngine:
            list.append(Banner(id: "asr", kind: .warning, title: s.speechModelMissing,
                               detail: s.speechModelMissingEngine(filesPath("asr")), actionTitle: s.rescan, action: rescan))
        case .failed(let failure):
            list.append(Banner(id: "asr", kind: .error, title: s.speechModelFailed,
                               detail: failure.message(s), actionTitle: s.retry, action: rescan))
        case .idle, .ready:
            break
        }

        if let importing = viewModel.importingModelName {
            list.append(Banner(id: "import", kind: .progress, title: s.importingModel, trailing: importing))
        }
        // 純記錄模式不強制提示缺少翻譯模型
        if !viewModel.isRecordOnly {
            switch viewModel.llmStatus {
            case .loading(let model):
                list.append(Banner(id: "llm", kind: .progress, title: s.loadingTranslationModel,
                                   detail: s.loadingTranslationDetail, trailing: model))
            case .missing:
                list.append(Banner(id: "llm", kind: .warning, title: s.translationModelMissing,
                                   detail: s.translationModelMissingDetail, actionTitle: s.importModel, action: importModel))
            case .allTooLarge(let count):
                list.append(Banner(id: "llm", kind: .warning, title: s.translationModelMissing,
                                   detail: s.translationModelsTooLarge(count, memoryBudgetText),
                                   actionTitle: s.importModel, action: importModel))
            case .notEnoughMemory(let model, let need):
                list.append(Banner(id: "llm", kind: .warning, title: s.translationModelMissing,
                                   detail: s.notEnoughMemory(model, DeviceMemoryProfile.gbText(need), memoryBudgetText),
                                   actionTitle: s.importModel, action: importModel))
            case .failed(let failure):
                list.append(Banner(id: "llm", kind: .error, title: s.translationModelFailed,
                                   detail: failure.message(s), actionTitle: s.importModel, action: importModel))
            case .idle, .ready:
                break
            }
        }

        if let notice = viewModel.notice {
            var banner = Banner(id: "notice", kind: .error, title: noticeText(notice))
            banner.dismiss = { viewModel.notice = nil }
            if notice == .micDenied || notice == .micNeeded {
                banner.actionTitle = s.openSettings
                banner.action = {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                }
            }
            list.append(banner)
        }
        return list
    }

    private var appName: String {
        let info = Bundle.main.localizedInfoDictionary ?? Bundle.main.infoDictionary ?? [:]
        return (info["CFBundleDisplayName"] as? String) ?? s.appTitle
    }

    private func noticeText(_ notice: Notice) -> String {
        switch notice {
        case .micDenied: return s.micDenied(appName)
        case .micNeeded: return s.micNeeded(appName)
        case .speechNotReady: return s.speechNotReady
        case .recordOnlyNeedsTarget: return s.recordOnlyNeedsTarget
        case .noLlmForRetry: return s.noLlmForRetry
        case .cannotStartListening(let failure): return s.cannotStartListening(failure.message(s))
        case .cannotResumeListening(let failure): return s.cannotResumeListening(failure.message(s))
        case .notEnoughMemory(let model, let need):
            return s.notEnoughMemory(model, DeviceMemoryProfile.gbText(need), memoryBudgetText)
        case .importFailed(let failure): return s.importFailed(failure.message(s))
        }
    }

    private func toastText(_ toast: Toast) -> String {
        switch toast {
        case .copiedTranscript: return s.copiedTranscript
        case .copiedSentence: return s.copiedSentence
        case .importedAndLoaded(let name): return s.importedAndLoaded(name)
        }
    }

    // MARK: - 字幕區

    private func captionArea(showIllustration: Bool) -> some View {
        GeometryReader { geo in
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: 12) {
                        if viewModel.entries.isEmpty && viewModel.draftText.isEmpty {
                            EmptyCaptionsView(
                                title: viewModel.isListening ? s.emptyListeningTitle : s.emptyTitle,
                                lines: viewModel.isRecordOnly ? [s.recordOnlyHint, s.emptyLine2] : [s.emptyLine1, s.emptyLine2],
                                showIllustration: showIllustration
                            )
                            .frame(maxWidth: .infinity)
                            .frame(minHeight: max(0, geo.size.height - 24))
                        }
                        ForEach(viewModel.entries) { entry in
                            let isSelected = selectedIds.contains(entry.id)
                            CaptionRow(
                                entry: entry,
                                isNewest: entry.id == viewModel.entries.last?.id,
                                showDirectionBadge: viewModel.effectiveBidirectional ||
                                    settings.sourceLanguage == .auto ||
                                    entry.isRecordOnly,
                                size: settings.captionSize,
                                script: settings.chineseScript,
                                llmReady: viewModel.isLlmReady,
                                translationAvailable: viewModel.isTranslationAvailable,
                                isSelectionMode: isSelectionMode,
                                isSelected: isSelected,
                                canEdit: !viewModel.isListening,
                                s: s,
                                onToggleSelect: {
                                    if isSelected { selectedIds.remove(entry.id) }
                                    else { selectedIds.insert(entry.id) }
                                },
                                onOpenFullScreen: {
                                    fullScreenEntry = entry
                                },
                                onEditSource: {
                                    editingEntry = entry
                                },
                                onCopy: { viewModel.copySingleEntry(entry) },
                                onRetry: { viewModel.retryTranslation(entryId: entry.id) }
                            )
                            .id(entry.id)
                        }
                        if !viewModel.draftText.isEmpty {
                            DraftRow(text: viewModel.draftText, badge: s.draftBadge,
                                     size: settings.captionSize, script: settings.chineseScript)
                                .id("draft")
                        }
                        Color.clear
                            .frame(height: 1)
                            .id("bottom")
                            .onAppear { followLatest = true }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .frame(minHeight: geo.size.height, alignment: .bottom)
                }
                .simultaneousGesture(
                    DragGesture(minimumDistance: 10).onChanged { value in
                        if value.translation.height > 12 { followLatest = false }
                    }
                )
                .onChange(of: viewModel.entries.count) { _ in scrollToLatest(proxy, animated: true) }
                .onChange(of: viewModel.entries.last?.translation) { _ in scrollToLatest(proxy, animated: false) }
                .onChange(of: viewModel.draftText) { _ in scrollToLatest(proxy, animated: false) }
                .onChange(of: settings.captionSize) { _ in scrollToLatest(proxy, animated: false) }
                .overlay(alignment: .bottomTrailing) {
                    if !followLatest && viewModel.hasTranscript {
                        Button {
                            followLatest = true
                            withAnimation(.easeOut(duration: 0.25)) { proxy.scrollTo("bottom", anchor: .bottom) }
                        } label: {
                            Label(s.jumpToLatest, systemImage: "arrow.down")
                                .font(.footnote.weight(.bold))
                                .foregroundColor(Theme.onAccent)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 9)
                                .background(Capsule().fill(Theme.accent))
                        }
                        .padding(.trailing, 16)
                        .padding(.bottom, 10)
                        .accessibilityIdentifier("jumpToLatest")
                    }
                }
            }
        }
    }

    private func scrollToLatest(_ proxy: ScrollViewProxy, animated: Bool) {
        guard followLatest, !isSelectionMode else { return }
        if animated {
            withAnimation(.easeOut(duration: 0.15)) { proxy.scrollTo("bottom", anchor: .bottom) }
        } else {
            proxy.scrollTo("bottom", anchor: .bottom)
        }
    }
}

// MARK: - 頂部多語雙選列（來源語言 →/↔ 目標譯文 + 純記錄開關）

private func targetAccentColor(_ target: TargetLanguage) -> Color {
    switch target {
    case .zhTw, .zhCn: return Theme.accent
    case .en: return Color(hex: 0x86EFAC)
    case .ja: return Color(hex: 0xF9A8D4)
    case .ko: return Color(hex: 0xFCD34D)
    case .none: return Theme.okText
    }
}

private struct LanguageSelectorCard: View {
    @ObservedObject var viewModel: SubtitleViewModel
    let s: Strings

    var body: some View {
        let source = viewModel.settings.sourceLanguage
        let target = viewModel.settings.targetLanguage
        let bidiActive = viewModel.effectiveBidirectional

        HStack(spacing: 6) {
            // 來源語言選單
            Menu {
                ForEach(SourceLanguageOption.allCases) { option in
                    let available = viewModel.isSourceAvailable(option)
                    Button {
                        viewModel.selectSourceLanguage(option)
                    } label: {
                        if option == source {
                            Label(option.shortLabel(s), systemImage: "checkmark")
                        } else {
                            Text(option.shortLabel(s))
                            if !available {
                                Text(option.backend == .moonshineEn ? s.needsMoonshine : s.needsSenseVoice)
                            }
                        }
                    }
                    .disabled(!available)
                }
            } label: {
                column(caption: s.captionFrom, value: source.shortLabel(s), color: Theme.textPrimary)
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
            }
            .accessibilityIdentifier("directionFrom")

            // 單向（→） / 雙向面對面互譯（↔）開關
            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                viewModel.toggleBidirectional()
            } label: {
                VStack(spacing: 2) {
                    Image(systemName: bidiActive ? "arrow.left.arrow.right" : "arrow.right")
                        .font(.system(size: 14, weight: .bold))
                    if bidiActive {
                        Text(s.bidirectionalBadge)
                            .font(.system(size: 10, weight: .bold))
                            .lineLimit(1)
                    }
                }
                .foregroundColor(viewModel.isRecordOnly ? Theme.textTertiary : (bidiActive ? Theme.accent : Theme.textSecondary))
                .frame(width: 48, height: 42)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(bidiActive ? Theme.accent.opacity(0.18) : Theme.control)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(bidiActive ? Theme.accent : Theme.controlBorder, lineWidth: 1)
                )
            }
            .disabled(!viewModel.hasSenseVoiceModel && !viewModel.isRecordOnly)
            .accessibilityLabel(s.bidirectionalToggle)
            .accessibilityIdentifier("swapButton")

            // 目標譯文選單（含不翻譯純記錄）
            Menu {
                ForEach(TargetLanguage.allCases) { option in
                    Button {
                        viewModel.selectTargetLanguage(option)
                    } label: {
                        if option == target {
                            Label(option.shortLabel(s), systemImage: "checkmark")
                        } else {
                            Text(option.shortLabel(s))
                        }
                    }
                }
            } label: {
                column(caption: s.captionTo, value: target.shortCode(s), color: targetAccentColor(target))
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
            }
            .accessibilityIdentifier("directionTo")

            // 一鍵純記錄開關
            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                viewModel.toggleRecordOnly()
            } label: {
                Text(s.recordOnlyShort)
                    .font(.caption.weight(.bold))
                    .foregroundColor(viewModel.isRecordOnly ? Theme.okText : Theme.textSecondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
                    .padding(.horizontal, 9)
                    .frame(height: 42)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(viewModel.isRecordOnly ? Theme.okBackground : Theme.control)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(viewModel.isRecordOnly ? Theme.okDot : Theme.controlBorder, lineWidth: 1)
                    )
            }
            .accessibilityIdentifier("recordOnlyButton")
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .frame(minHeight: 58)
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Theme.card))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Theme.cardBorder, lineWidth: 1))
    }

    private func column(caption: String, value: String, color: Color) -> some View {
        VStack(spacing: 1) {
            Text(caption)
                .font(.caption2)
                .foregroundColor(Theme.textTertiary)
            HStack(spacing: 2) {
                Text(value)
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(color)
                    .lineLimit(1)
                    .minimumScaleFactor(0.72)
                Image(systemName: "chevron.down")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundColor(Theme.textTertiary)
            }
        }
        .padding(.vertical, 4)
        .padding(.horizontal, 4)
    }
}

// MARK: - 字幕列（支援全選取複製、單句複製、重新翻譯小按鈕、純記錄精簡卡片與多選模式）

private struct CaptionRow: View {
    let entry: SubtitleEntry
    let isNewest: Bool
    let showDirectionBadge: Bool
    let size: CaptionSize
    let script: ChineseScript
    let llmReady: Bool
    let translationAvailable: Bool
    let isSelectionMode: Bool
    let isSelected: Bool
    let canEdit: Bool
    let s: Strings
    let onToggleSelect: () -> Void
    let onOpenFullScreen: () -> Void
    let onEditSource: () -> Void
    let onCopy: () -> Void
    let onRetry: () -> Void

    private var accentColor: Color {
        targetAccentColor(entry.targetLanguage)
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            if isSelectionMode {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 20))
                    .foregroundColor(isSelected ? Theme.accent : Theme.textSecondary)
                    .padding(.top, 2)
            }

            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    if showDirectionBadge {
                        Text(entry.directionBadge(s))
                            .font(.caption2.weight(.bold))
                            .foregroundColor(accentColor)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 1.5)
                            .background(Capsule().fill(accentColor.opacity(0.14)))
                    }
                    Spacer(minLength: 4)
                    if !isSelectionMode {
                        if entry.isRecordOnly && llmReady && !entry.isTranslating {
                            Button(action: onRetry) {
                                Image(systemName: "globe")
                                    .font(.system(size: 13))
                                    .foregroundColor(Theme.textSecondary)
                                    .frame(width: 24, height: 24)
                            }
                            .accessibilityLabel(s.translateSentence)
                        }
                        if canEdit {
                            Button(action: onEditSource) {
                                Image(systemName: "pencil")
                                    .font(.system(size: 12))
                                    .foregroundColor(Theme.textSecondary)
                                    .frame(width: 24, height: 24)
                            }
                            .accessibilityLabel(Text("edit.source_title"))
                        }
                        Button(action: onOpenFullScreen) {
                            Image(systemName: "arrow.up.left.and.arrow.down.right")
                                .font(.system(size: 12))
                                .foregroundColor(Theme.textSecondary)
                                .frame(width: 24, height: 24)
                        }
                        .accessibilityLabel(Text("fullscreen.open"))
                        Button(action: onCopy) {
                            Image(systemName: "doc.on.doc")
                                .font(.system(size: 12))
                                .foregroundColor(Theme.textSecondary)
                                .frame(width: 24, height: 24)
                        }
                        .accessibilityLabel(s.copySentence)
                    }
                }

                if isSelectionMode {
                    sourceText
                } else {
                    sourceText.textSelection(.enabled)
                }

                if !entry.isRecordOnly || !entry.translation.isEmpty || entry.isTranslating {
                    translation
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(isSelectionMode && isSelected ? Theme.accent.opacity(0.12) : Theme.card)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(isSelectionMode && isSelected ? Theme.accent : Theme.cardBorder.opacity(0.6), lineWidth: 1)
        )
        .contentShape(Rectangle())
        .onTapGesture {
            if isSelectionMode {
                onToggleSelect()
            } else {
                onOpenFullScreen()
            }
        }
        .chineseTypesetting(script.locale)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("captionRow")
    }

    private var sourceText: some View {
        Text(entry.source)
            .font(.system(size: size.sourcePointSize))
            .foregroundColor(entry.isRecordOnly ? Theme.captionNewest : Theme.captionSource)
            .lineSpacing(2)
            .fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder
    private var translation: some View {
        let font = Font.system(size: size.translationPointSize, weight: .medium)
        if !entry.translation.isEmpty {
            if entry.isTranslating {
                StreamingText(text: entry.translation, font: font, color: isNewest ? accentColor : accentColor.opacity(0.82))
            } else {
                HStack(alignment: .bottom, spacing: 6) {
                    let textView = Text(entry.translation)
                        .font(font)
                        .foregroundColor(isNewest ? accentColor : accentColor.opacity(0.82))
                        .lineSpacing(3)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if isSelectionMode {
                        textView
                    } else {
                        textView.textSelection(.enabled)
                    }
                    if !isSelectionMode && llmReady {
                        Button(action: onRetry) {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 13))
                                .foregroundColor(Theme.textSecondary)
                                .frame(width: 24, height: 24)
                        }
                        .accessibilityLabel(s.retranslate)
                    }
                }
            }
        } else if entry.isTranslating {
            Text(s.translating)
                .font(.system(size: max(12, size.sourcePointSize - 1)))
                .foregroundColor(Theme.textSecondary)
        } else if let failure = entry.failure {
            HStack(spacing: 8) {
                Text(s.translationFailed(failure.message(s)))
                    .font(.footnote)
                    .foregroundColor(Theme.warning)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if !isSelectionMode && llmReady {
                    retryPillButton
                }
            }
        } else if llmReady {
            HStack(spacing: 8) {
                Text(s.noTranslationOutput)
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if !isSelectionMode {
                    retryPillButton
                }
            }
        } else if !translationAvailable {
            Text(s.noTranslationModel)
                .font(.footnote)
                .foregroundColor(Theme.textSecondary)
        }
    }

    private var retryPillButton: some View {
        Button(action: onRetry) {
            Label(s.retranslate, systemImage: "arrow.clockwise")
                .font(.caption.weight(.bold))
                .foregroundColor(accentColor)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(Capsule().fill(accentColor.opacity(0.16)))
        }
    }
}

/// 選擇複製與匯出設定面板（支援 TXT / SRT 檔案匯出與 Pro 權限控管）
private struct ExportOptionsSheet: View {
    @ObservedObject var viewModel: SubtitleViewModel
    let isSelectionMode: Bool
    let selectedIds: Set<Int64>
    let s: Strings
    let onEnterSelectionMode: () -> Void
    let onRequestPaywall: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var useSelectedOnly: Bool
    @State private var contentOption: ExportContentOption
    @State private var includeTimestamps = true
    @State private var fileFormat: ExportFileFormat = .srt

    init(
        viewModel: SubtitleViewModel,
        isSelectionMode: Bool,
        selectedIds: Set<Int64>,
        s: Strings,
        onEnterSelectionMode: @escaping () -> Void,
        onRequestPaywall: @escaping (String) -> Void
    ) {
        self.viewModel = viewModel
        self.isSelectionMode = isSelectionMode
        self.selectedIds = selectedIds
        self.s = s
        self.onEnterSelectionMode = onEnterSelectionMode
        self.onRequestPaywall = onRequestPaywall
        _useSelectedOnly = State(initialValue: isSelectionMode && !selectedIds.isEmpty)
        _contentOption = State(initialValue: viewModel.isRecordOnly ? .sourceOnly : .bilingual)
    }

    var body: some View {
        let canExportFile = ProGate.canExportSubtitleFile(isPro: viewModel.store.isPro)
        NavigationStack {
            List {
                Section(s.exportScopeHeader) {
                    Button {
                        useSelectedOnly = false
                    } label: {
                        HStack {
                            Text(s.exportAllCount(viewModel.entries.count))
                                .foregroundColor(Theme.textPrimary)
                            Spacer()
                            if !useSelectedOnly {
                                Image(systemName: "checkmark").foregroundColor(Theme.accent)
                            }
                        }
                    }
                    .listRowBackground(Theme.card)

                    if isSelectionMode && !selectedIds.isEmpty {
                        Button {
                            useSelectedOnly = true
                        } label: {
                            HStack {
                                Text(s.exportSelectedCount(selectedIds.count))
                                    .foregroundColor(Theme.textPrimary)
                                Spacer()
                                if useSelectedOnly {
                                    Image(systemName: "checkmark").foregroundColor(Theme.accent)
                                }
                            }
                        }
                        .listRowBackground(Theme.card)
                    } else {
                        Button(s.selectCaptions) {
                            onEnterSelectionMode()
                        }
                        .foregroundColor(Theme.accent)
                        .listRowBackground(Theme.card)
                    }
                }

                Section(s.exportContentHeader) {
                    ForEach(ExportContentOption.allCases) { opt in
                        Button {
                            contentOption = opt
                        } label: {
                            HStack {
                                Text(opt.label(s))
                                    .foregroundColor(Theme.textPrimary)
                                Spacer()
                                if contentOption == opt {
                                    Image(systemName: "checkmark").foregroundColor(Theme.accent)
                                }
                            }
                        }
                        .listRowBackground(Theme.card)
                    }
                    Picker("export.format", selection: $fileFormat) {
                        Text(verbatim: ".SRT").tag(ExportFileFormat.srt)
                        Text(verbatim: ".TXT").tag(ExportFileFormat.txt)
                    }
                    .pickerStyle(.segmented)
                    .listRowBackground(Theme.card)

                    if fileFormat == .txt {
                        Toggle(s.exportIncludeTimestamps, isOn: $includeTimestamps)
                            .listRowBackground(Theme.card)
                    }
                }

                Section {
                    Button {
                        let ids: Set<Int64>? = useSelectedOnly ? selectedIds : nil
                        viewModel.copyTranscriptToClipboard(
                            selectedIds: ids,
                            contentOption: contentOption,
                            includeTimestamps: includeTimestamps
                        )
                        dismiss()
                    } label: {
                        Label(s.copyAction, systemImage: "doc.on.doc")
                            .frame(maxWidth: .infinity, alignment: .center)
                    }
                    .listRowBackground(Theme.card)

                    Button {
                        if !canExportFile {
                            onRequestPaywall(String(
                                localized: "paywall.trigger_export",
                                defaultValue: "匯出 SRT / TXT 字幕檔為 Pro 專屬功能，一次買斷永久解鎖。"
                            ))
                            return
                        }
                        let ids: Set<Int64>? = useSelectedOnly ? selectedIds : nil
                        let fileURL = viewModel.createExportFileURL(
                            selectedIds: ids,
                            contentOption: contentOption,
                            includeTimestamps: includeTimestamps,
                            format: fileFormat
                        )
                        dismiss()
                        if let fileURL {
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                                ShareSheet.present(items: [fileURL])
                            }
                        }
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: canExportFile ? "square.and.arrow.up" : "lock.fill")
                            Text(canExportFile ? "\(s.exportShareAction) (.\(fileFormat.fileExtension.uppercased()))" : "\(s.exportShareAction) (PRO)")
                                .font(.body.weight(.semibold))
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        .foregroundColor(canExportFile ? Theme.accent : Theme.warning)
                        .frame(maxWidth: .infinity, alignment: .center)
                    }
                    .listRowBackground(Theme.card)
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .background(Theme.background.ignoresSafeArea())
            .navigationTitle(s.exportDialogTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(s.cancel) { dismiss() }
                }
            }
            .toolbarBackground(Theme.background, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
        }
        .tint(Theme.accent)
        .preferredColorScheme(.dark)
    }
}

/// 串流中的譯文，結尾有閃爍游標（開啟「減少動態效果」時不閃）
private struct StreamingText: View {
    let text: String
    let font: Font
    let color: Color
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { context in
            let caretOn = reduceMotion || Int(context.date.timeIntervalSinceReferenceDate * 2) % 2 == 0
            (Text(text).foregroundColor(color) + Text(verbatim: " ▍").foregroundColor(caretOn ? Theme.accent : .clear))
                .font(font)
                .lineSpacing(3)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

private struct DraftRow: View {
    let text: String
    let badge: String
    let size: CaptionSize
    let script: ChineseScript

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(badge)
                .font(.caption2.weight(.bold))
                .foregroundColor(Theme.onAccent)
                .padding(.horizontal, 6)
                .padding(.vertical, 1)
                .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(Theme.accent))
            Text(text)
                .font(.system(size: size.sourcePointSize))
                .foregroundColor(Theme.draft)
                .lineSpacing(2)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.card.opacity(0.6)))
        .chineseTypesetting(script.locale)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("draftRow")
    }
}

private struct EmptyCaptionsView: View {
    let title: String
    let lines: [String]
    let showIllustration: Bool

    var body: some View {
        VStack(spacing: 16) {
            if showIllustration {
                BubblesIllustration()
                    .frame(width: 96, height: 80)
                    .accessibilityHidden(true)
            }
            Text(title)
                .font(.title2.weight(.bold))
                .multilineTextAlignment(.center)
            Text(lines.joined(separator: "\n"))
                .font(.subheadline)
                .foregroundColor(Theme.textSecondary)
                .multilineTextAlignment(.center)
                .lineSpacing(5)
        }
        .padding(.horizontal, 12)
        .accessibilityElement(children: .combine)
    }
}

/// 兩個對話泡泡（原文白、譯文青），與互動原型相同
private struct BubblesIllustration: View {
    var body: some View {
        Canvas { context, _ in
            func rounded(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat) -> Path {
                Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: r)
            }
            func triangle(_ a: CGPoint, _ b: CGPoint, _ c: CGPoint) -> Path {
                var path = Path()
                path.move(to: a)
                path.addLine(to: b)
                path.addLine(to: c)
                path.closeSubpath()
                return path
            }
            let light = Color(hex: 0xE8EEF7)
            context.fill(rounded(6, 6, 56, 40, 12), with: .color(light))
            context.fill(triangle(CGPoint(x: 18, y: 44), CGPoint(x: 16, y: 58), CGPoint(x: 30, y: 46)), with: .color(light))
            context.fill(rounded(34, 26, 56, 40, 12), with: .color(Theme.accent))
            context.fill(triangle(CGPoint(x: 78, y: 64), CGPoint(x: 80, y: 76), CGPoint(x: 68, y: 66)), with: .color(Theme.accent))
            let lineDark = Color(hex: 0x1C2538)
            context.fill(rounded(16, 18, 30, 5, 2.5), with: .color(lineDark))
            context.fill(rounded(16, 28, 20, 5, 2.5), with: .color(lineDark))
            context.fill(rounded(44, 38, 34, 5, 2.5), with: .color(Theme.background))
            context.fill(rounded(44, 48, 24, 5, 2.5), with: .color(Theme.background))
        }
    }
}

// MARK: - 狀態列

private struct StatusRow: View {
    @ObservedObject var viewModel: SubtitleViewModel
    let s: Strings

    private var status: (text: String, dot: Color) {
        if viewModel.settings.audioInputMode == .internalAudio {
            if viewModel.isBroadcastConnected {
                return (s.pipStatusConnected, Theme.okDot)
            }
            if viewModel.isInternalAudioActive {
                return (s.pipStatusWaiting, Theme.warning)
            }
        }
        if viewModel.isListening {
            if viewModel.isAudioInterrupted { return (s.statusInterrupted, Theme.warning) }
            if viewModel.isMicSilent { return (s.statusNoInput, Theme.warning) }
            let srcName = viewModel.settings.sourceLanguage.shortLabel(s)
            if viewModel.isRecordOnly {
                return (s.statusListeningRecordOnly(srcName), Theme.okDot)
            }
            let tgtName = viewModel.settings.targetLanguage.shortCode(s)
            if viewModel.effectiveBidirectional {
                return (s.statusListeningBidirectional(srcName, tgtName), Theme.accent)
            }
            if viewModel.settings.sourceLanguage == .auto {
                return (s.statusListeningAuto, Theme.accent)
            }
            return (s.statusListening(srcName, tgtName), Theme.accent)
        }
        switch viewModel.asrStatus {
        case .ready: return (viewModel.hasTranscript ? s.statusPaused : s.statusReady, Theme.idleDot)
        case .idle, .loading: return (s.statusLoading, Theme.idleDot)
        case .missingVad, .missingEngine: return (s.statusNeedsModel, Theme.warning)
        case .failed: return (s.speechModelFailed, Theme.warning)
        }
    }

    var body: some View {
        let status = status
        HStack(spacing: 8) {
            Circle()
                .fill(status.dot)
                .frame(width: 8, height: 8)
            Text(status.text)
                .font(.footnote)
                .foregroundColor(Theme.textMuted)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .accessibilityIdentifier("statusText")
            if !viewModel.isRecordOnly && viewModel.pendingTranslationCount > 1 {
                Text(s.statusPendingTranslations(viewModel.pendingTranslationCount))
                    .font(.caption2.weight(.semibold))
                    .foregroundColor(Theme.warning)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(Theme.warning.opacity(0.14)))
                    .lineLimit(1)
                    .fixedSize()
            }
            if viewModel.isListening, let rem = viewModel.freeSessionRemainingSeconds {
                let mins = rem / 60
                let secs = rem % 60
                Text(String(format: "%02d:%02d", mins, secs))
                    .font(.caption2.monospacedDigit().weight(.bold))
                    .foregroundColor(rem <= 30 ? Color(hex: 0xFCA5A5) : Theme.warning)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(rem <= 30 ? Color(hex: 0x451A1A) : Theme.warning.opacity(0.16)))
                    .fixedSize()
            }
            Spacer(minLength: 6)
            Button {
                viewModel.settings.micSensitivity = viewModel.settings.micSensitivity.next
            } label: {
                Text(viewModel.settings.micSensitivity.label(s))
                    .font(.caption2.weight(.semibold))
                    .foregroundColor(Theme.accent)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2.5)
                    .background(Capsule().fill(Theme.control))
            }
            .buttonStyle(.plain)
            LevelBars(level: viewModel.level, isActive: viewModel.isListening && !viewModel.isAudioInterrupted)
        }
    }
}

/// 五格音量條（只有它跟著每 64ms 的音量更新重畫）
private struct LevelBars: View {
    @ObservedObject var level: AudioLevelMonitor
    let isActive: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let weights: [CGFloat] = [0.55, 0.85, 1.0, 0.8, 0.6]

    var body: some View {
        HStack(spacing: 3) {
            ForEach(0..<5, id: \.self) { index in
                Capsule()
                    .fill(isActive ? Theme.accent : Theme.meterIdle)
                    .frame(width: 4, height: isActive ? 4 + CGFloat(level.meter.level) * 20 * Self.weights[index] : 4)
            }
        }
        .frame(height: 24)
        .animation(reduceMotion ? nil : .linear(duration: 0.08), value: level.meter.level)
        .accessibilityHidden(true)
    }
}

// MARK: - 共用元件

private struct OfflineBadge: View {
    let text: String

    var body: some View {
        HStack(spacing: 6) {
            Circle()
                .fill(Theme.okDot)
                .frame(width: 6, height: 6)
            Text(text)
                .font(.caption.weight(.medium))
                .lineLimit(1)
        }
        .foregroundColor(Theme.okText)
        .padding(.horizontal, 10)
        .padding(.vertical, 3)
        .background(Capsule().fill(Theme.okBackground))
        .fixedSize()
    }
}

private struct MicButton: View {
    let isListening: Bool
    let isEnabled: Bool
    let isRecordOnly: Bool
    let label: String
    let diameter: CGFloat
    let action: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var activeColor: Color {
        isRecordOnly ? Theme.okDot : Theme.accent
    }

    var body: some View {
        Button(action: action) {
            ZStack {
                if isListening && !reduceMotion {
                    PulseRing(color: activeColor)
                }
                Circle()
                    .fill(isListening ? activeColor : Theme.card)
                Circle()
                    .stroke(activeColor, lineWidth: 2)
                Image(systemName: isListening ? "pause.fill" : "mic.fill")
                    .font(.system(size: diameter * 0.36, weight: .semibold))
                    .foregroundColor(isListening ? Theme.onAccent : activeColor)
            }
            .frame(width: diameter, height: diameter)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(!isEnabled)
        .opacity(isEnabled ? 1 : 0.4)
        .accessibilityLabel(label)
        .accessibilityIdentifier("micButton")
    }
}

private struct PulseRing: View {
    let color: Color
    @State private var expanded = false

    var body: some View {
        Circle()
            .stroke(color, lineWidth: 2)
            .scaleEffect(expanded ? 1.3 : 1)
            .opacity(expanded ? 0 : 0.6)
            .onAppear {
                withAnimation(.easeOut(duration: 1.6).repeatForever(autoreverses: false)) {
                    expanded = true
                }
            }
            .accessibilityHidden(true)
    }
}

private struct ToastView: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.footnote.weight(.semibold))
            .foregroundColor(Theme.textPrimary)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(Capsule().fill(Color(hex: 0x1E293B)))
            .overlay(Capsule().stroke(Theme.controlBorder, lineWidth: 1))
            .shadow(color: .black.opacity(0.35), radius: 10, y: 4)
            .padding(.horizontal, 24)
            .accessibilityIdentifier("toast")
    }
}

struct Banner: Identifiable {
    enum Kind {
        case progress
        case warning
        case error
    }

    let id: String
    let kind: Kind
    let title: String
    var detail: String? = nil
    var trailing: String? = nil
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil
    var dismiss: (() -> Void)? = nil
}

struct BannerView: View {
    let banner: Banner
    let dismissLabel: String

    private var style: Theme.BannerStyle {
        switch banner.kind {
        case .progress: return Theme.infoBanner
        case .warning: return Theme.warningBanner
        case .error: return Theme.errorBanner
        }
    }

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            icon
                .frame(width: 22, height: 22)
            VStack(alignment: .leading, spacing: 3) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(banner.title)
                        .font(.subheadline.weight(banner.detail == nil && banner.kind == .error ? .regular : .bold))
                        .foregroundColor(banner.detail == nil && banner.kind == .error ? style.text : style.title)
                        .fixedSize(horizontal: false, vertical: true)
                    if let trailing = banner.trailing {
                        Spacer(minLength: 4)
                        Text(trailing)
                            .font(.caption)
                            .foregroundColor(style.text)
                            .lineLimit(1)
                            .truncationMode(.middle)
                    }
                }
                if let detail = banner.detail {
                    Text(detail)
                        .font(.footnote)
                        .foregroundColor(style.text)
                        .lineSpacing(2)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let actionTitle = banner.actionTitle, let action = banner.action {
                    Button(actionTitle, action: action)
                        .font(.footnote.weight(.bold))
                        .foregroundColor(style.title)
                        .padding(.horizontal, 12)
                        .frame(minHeight: 30)
                        .background(Capsule().fill(style.title.opacity(0.16)))
                        .padding(.top, 6)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let dismiss = banner.dismiss {
                Button(action: dismiss) {
                    Image(systemName: "xmark")
                        .font(.footnote.weight(.bold))
                        .foregroundColor(style.text)
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel(dismissLabel)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(style.background))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(style.border, lineWidth: 1))
        .accessibilityElement(children: .contain)
    }

    @ViewBuilder
    private var icon: some View {
        switch banner.kind {
        case .progress:
            ProgressView()
                .tint(style.title)
        case .warning:
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundColor(style.title)
        case .error:
            Image(systemName: "exclamationmark.circle.fill")
                .foregroundColor(style.title)
        }
    }
}

private extension View {
    func squareControl() -> some View {
        padding(.horizontal, 4)
            .frame(width: 56, height: 56)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Theme.card))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Theme.cardBorder, lineWidth: 1))
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

/// 停止收音後的原文編輯面板：修正 ASR 誤聽字詞並選擇是否立即重新翻譯（與 Android 版同步）
private struct EditSubtitleSourceSheet: View {
    let entry: SubtitleEntry
    let directionBadge: String
    let canRetranslate: Bool
    let onSave: (_ newText: String, _ retranslate: Bool) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var draftText: String

    init(
        entry: SubtitleEntry,
        directionBadge: String,
        canRetranslate: Bool,
        onSave: @escaping (_ newText: String, _ retranslate: Bool) -> Void
    ) {
        self.entry = entry
        self.directionBadge = directionBadge
        self.canRetranslate = canRetranslate
        self.onSave = onSave
        _draftText = State(initialValue: entry.source)
    }

    private var isValid: Bool {
        !draftText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("edit.source_hint")
                        .font(.footnote)
                        .foregroundColor(Theme.textSecondary)
                    Spacer()
                    Text(directionBadge)
                        .font(.caption.weight(.semibold))
                        .foregroundColor(Theme.accent)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(Theme.accent.opacity(0.16)))
                }

                TextEditor(text: $draftText)
                    .font(.body)
                    .foregroundColor(Theme.textPrimary)
                    .scrollContentBackground(.hidden)
                    .padding(10)
                    .frame(minHeight: 120)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.card))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.cardBorder, lineWidth: 1))

                HStack(spacing: 12) {
                    Button {
                        onSave(draftText, false)
                        dismiss()
                    } label: {
                        Text("edit.save_only")
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.control))
                    }
                    .disabled(!isValid)

                    if canRetranslate {
                        Button {
                            onSave(draftText, true)
                            dismiss()
                        } label: {
                            Text("edit.save_retranslate")
                                .font(.subheadline.weight(.bold))
                                .foregroundColor(Theme.onAccent)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.accent))
                        }
                        .disabled(!isValid)
                    }
                }

                Spacer()
            }
            .padding(16)
            .background(Theme.background.ignoresSafeArea())
            .navigationTitle(Text("edit.source_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        dismiss()
                    } label: {
                        Text("common.close")
                    }
                }
            }
            .toolbarBackground(Theme.background, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
        }
        .preferredColorScheme(.dark)
        .tint(Theme.accent)
    }
}

// MARK: - 收音來源切換（外部麥克風 / 手機聲音畫中畫）與 ReplayKit + PiP 控制列

private struct AudioInputModeBar: View {
    let selected: AudioInputMode
    let isBroadcastConnected: Bool
    let s: Strings
    let onSelect: (AudioInputMode) -> Void

    var body: some View {
        HStack(spacing: 6) {
            modeChip(
                mode: .microphone,
                icon: "mic.fill",
                title: s.audioModeMic,
                showConnectedDot: false
            )
            modeChip(
                mode: .internalAudio,
                icon: "pip.enter",
                title: s.audioModeInternal,
                showConnectedDot: isBroadcastConnected
            )
        }
        .padding(4)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.card))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.cardBorder, lineWidth: 1))
    }

    private func modeChip(mode: AudioInputMode, icon: String, title: String, showConnectedDot: Bool) -> some View {
        let isSelected = (selected == mode)
        return Button {
            onSelect(mode)
        } label: {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 12, weight: .semibold))
                Text(title)
                    .font(.caption.weight(.bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
                if showConnectedDot {
                    Circle()
                        .fill(Theme.okDot)
                        .frame(width: 6, height: 6)
                }
            }
            .foregroundColor(isSelected ? Theme.accent : Theme.textSecondary)
            .frame(maxWidth: .infinity)
            .frame(height: 30)
            .background(
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .fill(isSelected ? Theme.accent.opacity(0.18) : Color.clear)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .stroke(isSelected ? Theme.accent.opacity(0.7) : Color.clear, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

private struct InternalAudioPiPControls: View {
    @ObservedObject var viewModel: SubtitleViewModel
    @ObservedObject var pipController: PiPSubtitleController
    let s: Strings
    let onRequestPaywall: () -> Void
    let leadingControl: AnyView
    let trailingControl: AnyView

    var body: some View {
        VStack(spacing: 8) {
            // 步驟 1：系統螢幕廣播啟動／停止按鈕（由原生 RPSystemBroadcastPickerView 直接接收點擊）
            ZStack {
                HStack(spacing: 8) {
                    Image(systemName: viewModel.isBroadcastConnected ? "waveform.circle.fill" : "record.circle")
                        .font(.system(size: 17, weight: .bold))
                    Text(viewModel.isBroadcastConnected ? s.pipBroadcastConnected : s.pipStartBroadcast)
                        .font(.subheadline.weight(.bold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.78)
                }
                .foregroundColor(viewModel.isBroadcastConnected ? Theme.okText : Theme.onAccent)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .background(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .fill(viewModel.isBroadcastConnected ? Theme.okBackground : Theme.accent)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .stroke(viewModel.isBroadcastConnected ? Theme.okDot : Color.clear, lineWidth: 1.2)
                )

                SystemBroadcastPickerOverlay(preferredExtensionBundleId: viewModel.broadcastExtensionBundleId)
                    .frame(maxWidth: .infinity)
                    .frame(height: 44)
            }
            .frame(height: 44)

            // 步驟 2：開啟／關閉畫中畫浮窗 + 雙語／僅譯即時切換
            HStack(spacing: 8) {
                Button {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    if !pipController.isPiPActive && !viewModel.hasDailyFreeQuotaRemaining() {
                        onRequestPaywall()
                    } else {
                        viewModel.togglePiPOverlay()
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: pipController.isPiPActive ? "pip.exit" : "pip.enter")
                            .font(.system(size: 14, weight: .bold))
                        Text(pipController.isPiPActive ? s.pipCloseWindow : s.pipOpenWindow)
                            .font(.footnote.weight(.bold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                    }
                    .foregroundColor(pipController.isPiPActive ? Theme.warning : Theme.textPrimary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 40)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(pipController.isPiPActive ? Theme.warning.opacity(0.16) : Theme.control)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(pipController.isPiPActive ? Theme.warning : Theme.controlBorder, lineWidth: 1)
                    )
                }
                .disabled(!pipController.isPiPSupported)

                if !viewModel.isRecordOnly {
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        viewModel.togglePiPTranslationOnly()
                    } label: {
                        Text(viewModel.settings.pipTranslationOnly ? s.pipTransOnlyBadge : s.pipBilingualBadge)
                            .font(.footnote.weight(.bold))
                            .foregroundColor(Theme.accent)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                            .padding(.horizontal, 14)
                            .frame(height: 40)
                            .background(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(Theme.accent.opacity(0.16))
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .stroke(Theme.accent.opacity(0.6), lineWidth: 1)
                            )
                    }
                }
            }

            HStack(spacing: 10) {
                leadingControl
                Text(s.pipHint)
                    .font(.caption2)
                    .foregroundColor(Theme.textSecondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(3)
                    .frame(maxWidth: .infinity)
                trailingControl
            }
        }
    }
}

private struct LandscapePiPButtons: View {
    @ObservedObject var viewModel: SubtitleViewModel
    @ObservedObject var pipController: PiPSubtitleController
    let s: Strings
    let onRequestPaywall: () -> Void

    var body: some View {
        VStack(spacing: 10) {
            ZStack {
                VStack(spacing: 2) {
                    Image(systemName: viewModel.isBroadcastConnected ? "waveform.circle.fill" : "record.circle")
                        .font(.system(size: 22, weight: .bold))
                    Text(viewModel.isBroadcastConnected ? "ON" : "REC")
                        .font(.system(size: 10, weight: .bold))
                }
                .foregroundColor(viewModel.isBroadcastConnected ? Theme.okText : Theme.onAccent)
                .frame(width: 62, height: 52)
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(viewModel.isBroadcastConnected ? Theme.okBackground : Theme.accent)
                )

                SystemBroadcastPickerOverlay(preferredExtensionBundleId: viewModel.broadcastExtensionBundleId)
                    .frame(width: 62, height: 52)
            }
            .frame(width: 62, height: 52)

            Button {
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                if !pipController.isPiPActive && !viewModel.hasDailyFreeQuotaRemaining() {
                    onRequestPaywall()
                } else {
                    viewModel.togglePiPOverlay()
                }
            } label: {
                VStack(spacing: 2) {
                    Image(systemName: pipController.isPiPActive ? "pip.exit" : "pip.enter")
                        .font(.system(size: 16, weight: .bold))
                    Text("PiP")
                        .font(.system(size: 10, weight: .bold))
                }
                .foregroundColor(pipController.isPiPActive ? Theme.warning : Theme.accent)
                .frame(width: 62, height: 46)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(Theme.control)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(pipController.isPiPActive ? Theme.warning : Theme.controlBorder, lineWidth: 1)
                )
            }
            .disabled(!pipController.isPiPSupported)
        }
    }
}

/// 系統分享面板（在按下時才產生逐字稿，避免每次畫面更新都重算）
enum ShareSheet {
    @MainActor
    static func present(text: String) {
        present(items: [text])
    }

    @MainActor
    static func present(items: [Any]) {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        guard let window = scenes.flatMap(\.windows).first(where: \.isKeyWindow),
              var top = window.rootViewController else { return }
        while let presented = top.presentedViewController { top = presented }
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        controller.popoverPresentationController?.sourceView = top.view
        controller.popoverPresentationController?.sourceRect = CGRect(
            x: top.view.bounds.midX, y: top.view.bounds.maxY - 80, width: 0, height: 0
        )
        top.present(controller, animated: true)
    }
}
