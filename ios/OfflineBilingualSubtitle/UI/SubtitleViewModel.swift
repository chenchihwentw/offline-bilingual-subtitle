import AVFoundation
import Combine
import Foundation
import SwiftUI
import UIKit

/// 語音辨識狀態（只存狀態，文字在顯示時依 App 語言產生，切換語言後立即跟著變）
enum AsrStatus: Equatable {
    case idle
    case loading
    case ready
    case missingVad
    case missingEngine
    case failed(AppFailure)
}

/// 翻譯模型狀態
enum LlmStatus: Equatable {
    case idle
    case loading(model: String)
    case ready(model: String)
    case missing
    case allTooLarge(count: Int)
    case notEnoughMemory(model: String, needBytes: Int64)
    case failed(AppFailure)
}

enum ExportFileFormat: String, CaseIterable, Identifiable {
    case txt
    case srt

    var id: String { rawValue }
    var fileExtension: String { rawValue }
}

/// 可關閉的提示
enum Notice: Equatable {
    case micDenied
    case micNeeded
    case speechNotReady
    case recordOnlyNeedsTarget
    case noLlmForRetry
    case cannotStartListening(AppFailure)
    case cannotResumeListening(AppFailure)
    case notEnoughMemory(model: String, needBytes: Int64)
    case importFailed(AppFailure)
}

enum Toast: Equatable {
    case copiedTranscript
    case copiedSentence
    case importedAndLoaded(String)
}

/// 收音音量（每 64ms 更新一次）。獨立成一個物件，只有音量條會跟著重畫，整個字幕頁不必每 64ms 重算
@MainActor
final class AudioLevelMonitor: ObservableObject {
    @Published var meter = AudioMeterState()
}

private final class AtomicSensitivity {
    private let lock = NSLock()
    private var storage: MicSensitivity

    init(_ initial: MicSensitivity) {
        storage = initial
    }

    var value: MicSensitivity {
        get {
            lock.lock()
            defer { lock.unlock() }
            return storage
        }
        set {
            lock.lock()
            storage = newValue
            lock.unlock()
        }
    }
}

private struct TranslationJob {
    let entryId: Int64
    let sourceLanguage: SpokenLanguage
    let targetLanguage: TargetLanguage
    let isRetry: Bool
}

@MainActor
final class SubtitleViewModel: ObservableObject {
    let settings: AppSettings
    let memoryProfile = DeviceMemoryProfile.current
    let level = AudioLevelMonitor()
    let store = StoreManager.shared
    let downloadManager = ModelDownloadManager.shared
    let tts = SpeechSynthesizerManager.shared
    let pipController = PiPSubtitleController()

    @Published private(set) var activeAsrConfig: ResolvedAsrConfig?
    @Published private(set) var hasVadModel = false
    @Published private(set) var hasMoonshineModel = false
    @Published private(set) var hasSenseVoiceModel = false

    @Published private(set) var asrStatus: AsrStatus = .idle
    @Published private(set) var llmStatus: LlmStatus = .idle
    @Published private(set) var availableLlmModels: [URL] = []
    @Published private(set) var activeLlmModelName: String?
    @Published private(set) var importingModelName: String?

    @Published private(set) var isListening = false
    /// 是否正在手機內部音訊（ReplayKit + PiP 畫中畫）模式運行中
    @Published private(set) var isInternalAudioActive = false
    /// BroadcastUploadExtension 是否已連上本機 127.0.0.1 正在串流系統音訊
    @Published private(set) var isBroadcastConnected = false
    /// 收音被系統中斷（來電、Siri、鬧鐘），中斷結束後自動恢復
    @Published private(set) var isAudioInterrupted = false
    /// 麥克風一直收到全靜音（例如被其他 App 佔用）
    @Published private(set) var isMicSilent = false
    /// 免費版單次收音剩餘秒數（Pro 或未收音時為 nil）
    @Published private(set) var freeSessionRemainingSeconds: Int?
    /// 免費版單次收音是否剛觸發 5 分鐘上限並自動暫停
    @Published private(set) var freeLimitReached = false

    /// 即時草稿（中文已轉成設定的簡繁）
    @Published private(set) var draftText = ""
    @Published private(set) var entries: [SubtitleEntry] = []
    @Published private(set) var pendingTranslationCount = 0
    @Published var notice: Notice?
    @Published private(set) var toast: Toast?

    private let storage = ModelStorageManager.shared
    private let converter = ChineseConverter.shared
    private let audioInput: AudioInput
    private let broadcastReceiver = BroadcastAudioReceiver()
    /// Debug 版用音檔代替麥克風（自動化測試），不需要麥克風權限
    private let usesTestAudio: Bool
    private let asrEngine = SherpaAsrEngine()
    private let llamaTranslator = LlamaTranslator()

    private var cachedBundle: AsrModelBundle?
    private var activeLlmModelURL: URL?
    private var nextEntryId: Int64 = 1
    private var draftRaw = ""
    /// 目前畫面上的中文用字；設定改了之後，詞庫載好才換過去
    private var appliedScript: ChineseScript
    private var appliedSensitivity: MicSensitivity
    private let sensitivityBox: AtomicSensitivity
    private var lastSourceLanguage: SourceLanguageOption
    private var lastTargetLanguage: TargetLanguage
    private var lastBidirectional: Bool
    /// 自動雙向模式下，記憶對方最近使用的外語（預設英文）
    private var lastForeignTarget: TargetLanguage = .en

    private var settingsObserver: AnyCancellable?
    private var proObserver: AnyCancellable?
    private var asrLoadGeneration = 0
    private var llmLoadGeneration = 0
    /// 切換模式前正在收音：新模式載入後自動接著收音
    private var resumeListeningAfterLoad = false
    private var toastTask: Task<Void, Never>?
    private var freeSessionTimerTask: Task<Void, Never>?

    private var pendingJobs: [TranslationJob] = [] {
        didSet { syncPendingCount() }
    }
    private var isLlmWorkerActive = false {
        didSet { syncPendingCount() }
    }
    private var recentContextHistory: [ContextPair] = []

    private func syncPendingCount() {
        pendingTranslationCount = pendingJobs.count + (isLlmWorkerActive ? 1 : 0)
    }

    /// App 在背景：iOS 不允許背景 App 使用 Metal GPU，翻譯佇列須暫停
    private var isInBackground = false
    /// 進入背景時正在收音，回到前景後自動恢復
    private var resumeListeningOnForeground = false

    var canStartListening: Bool { asrStatus == .ready }
    var hasTranscript: Bool { !entries.isEmpty }
    var isRecordOnly: Bool { settings.targetLanguage.isRecordOnly }
    var effectiveBidirectional: Bool {
        settings.isBidirectional && !isRecordOnly && hasSenseVoiceModel
    }

    /// 翻譯模型已就緒或載入中：新的非純記錄句子會排進翻譯佇列
    var isTranslationAvailable: Bool {
        switch llmStatus {
        case .ready, .loading: return true
        default: return false
        }
    }

    var isLlmReady: Bool {
        if case .ready = llmStatus { return true }
        return false
    }

    var broadcastExtensionBundleId: String {
        "\(Bundle.main.bundleIdentifier ?? "com.bilingual.subtitle").BroadcastUpload"
    }

    var localizedModeSummary: String {
        let s = settings.strings
        let src = settings.sourceLanguage.shortLabel(s)
        if isRecordOnly {
            return "\(src) · \(s.recordOnlyShort)"
        }
        let tgt = settings.targetLanguage.shortCode(s)
        if effectiveBidirectional {
            return "\(src) ↔ \(tgt)"
        }
        return "\(src) → \(tgt)"
    }

    init(settings: AppSettings) {
        self.settings = settings
        appliedScript = settings.chineseScript
        appliedSensitivity = settings.micSensitivity
        sensitivityBox = AtomicSensitivity(settings.micSensitivity)
        lastSourceLanguage = settings.sourceLanguage
        lastTargetLanguage = settings.targetLanguage
        lastBidirectional = settings.isBidirectional

        #if DEBUG
        if let input = FileAudioInput.fromLaunchArguments() {
            audioInput = input
            usesTestAudio = true
        } else {
            audioInput = AudioCaptureManager()
            usesTestAudio = false
        }
        #else
        audioInput = AudioCaptureManager()
        usesTestAudio = false
        #endif

        converter.preload(appliedScript)
        let s = settings.strings
        storage.writeReadmeIfNeeded(
            fileName: s.readmeFileName,
            body: s.readmeBody,
            knownFileNames: [Strings.zhHant, Strings.zhHans, Strings.en, Strings.ja, Strings.ko].map(\.readmeFileName)
        )
        // objectWillChange 在值改變「之前」送出，排到下一輪主執行緒再讀，才拿得到新值
        settingsObserver = settings.objectWillChange
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.applySettings() }
        downloadManager.onModelChanged = { [weak self] in
            self?.rescanModels()
        }
        let initialUsed = ProGate.getDailyUsedSeconds()
        freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: initialUsed, isPro: store.isPro)
        freeLimitReached = ProGate.hasReachedDailyFreeLimit(usedSeconds: initialUsed, isPro: store.isPro)
        proObserver = store.$isPro
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] isPro in
                guard let self else { return }
                if isPro {
                    self.freeSessionTimerTask?.cancel()
                    self.freeSessionTimerTask = nil
                    self.freeSessionRemainingSeconds = nil
                    self.freeLimitReached = false
                } else {
                    let used = ProGate.getDailyUsedSeconds()
                    self.freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: used, isPro: false)
                    self.freeLimitReached = ProGate.hasReachedDailyFreeLimit(usedSeconds: used, isPro: false)
                }
                self.pushPiPSnapshot()
            }
        refreshAndInitializeAll()
    }

    // MARK: - 設定與多語選擇

    private func applySettings() {
        let script = settings.chineseScript
        if script != appliedScript {
            converter.preload(script) { [weak self] in
                Task { @MainActor in self?.applyScript(script) }
            }
        }

        // 語種、目標或雙向變更時清空前文上下文，避免跨語種或繁簡污染
        if settings.sourceLanguage != lastSourceLanguage ||
            settings.targetLanguage != lastTargetLanguage ||
            settings.isBidirectional != lastBidirectional {
            lastSourceLanguage = settings.sourceLanguage
            lastTargetLanguage = settings.targetLanguage
            lastBidirectional = settings.isBidirectional
            recentContextHistory.removeAll()
        }

        // 收音靈敏度變更：即時重建輕量 Silero VAD，無須重載大型辨識模型
        if settings.micSensitivity != appliedSensitivity {
            let newSensitivity = settings.micSensitivity
            appliedSensitivity = newSensitivity
            sensitivityBox.value = newSensitivity
            if let vadURL = cachedBundle?.sileroVad {
                Task {
                    try? await asrEngine.updateVadSensitivity(vadURL: vadURL, sensitivity: newSensitivity)
                }
            }
        }

        syncAsrWithSettings()
        pushPiPSnapshot()
    }

    private func applyScript(_ script: ChineseScript) {
        guard script == settings.chineseScript, script != appliedScript else { return }
        appliedScript = script
        for index in entries.indices {
            entries[index].source = displaySource(entries[index].sourceRaw, language: entries[index].sourceLanguage)
            entries[index].translation = displayTranslation(entries[index].translationRaw, target: entries[index].targetLanguage)
        }
        draftText = display(draftRaw, script: appliedScript)
        pushPiPSnapshot()
    }

    private func display(_ raw: String, script: ChineseScript) -> String {
        converter.convert(raw, to: script)
    }

    /// 僅對中文原文套用簡繁轉換，避免 OpenCC 誤改日文漢字
    private func displaySource(_ raw: String, language: SpokenLanguage) -> String {
        switch language {
        case .zh, .yue:
            return converter.convert(raw, to: appliedScript)
        case .en, .ja, .ko:
            return raw
        }
    }

    /// 譯文依明確目標語言決定繁簡（繁中固定繁體、簡中固定簡體），日／韓／英原樣保留
    private func displayTranslation(_ raw: String, target: TargetLanguage) -> String {
        switch target {
        case .zhTw:
            return converter.convert(raw, to: .hant)
        case .zhCn:
            return converter.convert(raw, to: .hans)
        case .en, .ja, .ko, .none:
            return raw
        }
    }

    func isSourceAvailable(_ option: SourceLanguageOption) -> Bool {
        switch option.backend {
        case .moonshineEn: return hasMoonshineModel
        case .senseVoice: return hasSenseVoiceModel
        }
    }

    func selectSourceLanguage(_ option: SourceLanguageOption) {
        guard isSourceAvailable(option) else { return }
        if !settings.targetLanguage.isRecordOnly && !settings.isBidirectional,
           let fixed = option.fixedSpokenLanguage,
           settings.targetLanguage.matchesSpoken(fixed) {
            let fallback: TargetLanguage = fixed == .en
                ? (appliedScript == .hans ? .zhCn : .zhTw)
                : .en
            settings.targetLanguage = fallback
        }
        settings.sourceLanguage = option
        if option == .enPro { settings.englishRecognition = .accuracy }
        else if option == .enFast { settings.englishRecognition = .speed }
    }

    func selectTargetLanguage(_ target: TargetLanguage) {
        settings.targetLanguage = target
    }

    func toggleRecordOnly() {
        if settings.targetLanguage.isRecordOnly {
            let restored = settings.lastTranslationTarget.isRecordOnly
                ? (appliedScript == .hans ? TargetLanguage.zhCn : TargetLanguage.zhTw)
                : settings.lastTranslationTarget
            settings.targetLanguage = restored
        } else {
            settings.targetLanguage = .none
        }
    }

    func toggleBidirectional() {
        if settings.targetLanguage.isRecordOnly {
            notice = .recordOnlyNeedsTarget
            return
        }
        if !settings.isBidirectional && !hasSenseVoiceModel {
            return
        }
        settings.isBidirectional.toggle()
    }

    private func syncAsrWithSettings() {
        guard let bundle = cachedBundle, bundle.hasVad,
              let desired = resolvedAsrConfig(for: bundle),
              desired != activeAsrConfig else { return }
        if isListening { resumeListeningAfterLoad = true }
        activeAsrConfig = desired
        Task {
            await stopListeningInternal()
            await loadAsr(config: desired, bundle: bundle)
        }
    }

    private func resolvedAsrConfig(for bundle: AsrModelBundle) -> ResolvedAsrConfig? {
        ResolvedAsrConfig.resolve(
            source: settings.sourceLanguage,
            isBidirectional: settings.isBidirectional,
            isRecordOnly: settings.targetLanguage.isRecordOnly,
            hasMoonshine: bundle.hasMoonshine,
            hasSenseVoice: bundle.hasSenseVoice
        )
    }

    // MARK: - 模型

    func refreshAndInitializeAll() {
        Task { await scanAndLoadAsr() }
        Task { await scanAndLoadDefaultLlm() }
    }

    /// 「重新掃描模型」：模型沒變就不重載，避免打斷收音
    func rescanModels() {
        Task {
            await scanAndLoadAsr()
            await scanAndLoadDefaultLlm()
        }
    }

    private func scanAndLoadAsr() async {
        let bundle = storage.scanAsrModels()
        let unchanged = cachedBundle.map {
            $0.hasVad == bundle.hasVad && $0.hasMoonshine == bundle.hasMoonshine && $0.hasSenseVoice == bundle.hasSenseVoice
        } ?? false
        cachedBundle = bundle
        hasVadModel = bundle.hasVad
        hasMoonshineModel = bundle.hasMoonshine
        hasSenseVoiceModel = bundle.hasSenseVoice

        guard bundle.hasVad, let config = resolvedAsrConfig(for: bundle) else {
            asrLoadGeneration += 1
            resumeListeningAfterLoad = false
            await stopListeningInternal()
            if isInternalAudioActive {
                await stopInternalAudioSession()
            }
            activeAsrConfig = nil
            asrStatus = bundle.hasVad ? .missingEngine : .missingVad
            return
        }
        if unchanged && config == activeAsrConfig && asrStatus == .ready { return }
        if isListening { resumeListeningAfterLoad = true }
        await stopListeningInternal()
        activeAsrConfig = config
        await loadAsr(config: config, bundle: bundle)
    }

    private func loadAsr(config: ResolvedAsrConfig, bundle: AsrModelBundle) async {
        asrLoadGeneration += 1
        let generation = asrLoadGeneration
        asrStatus = .loading
        setDraft("")
        do {
            try await asrEngine.initialize(bundle: bundle, config: config, sensitivity: settings.micSensitivity)
            guard generation == asrLoadGeneration else { return }
            asrStatus = .ready
            if resumeListeningAfterLoad {
                resumeListeningAfterLoad = false
                if settings.audioInputMode == .internalAudio {
                    startInternalAudioSession()
                } else {
                    startListening()
                }
            } else if settings.audioInputMode == .internalAudio && !isInternalAudioActive {
                startInternalAudioSession()
            }
        } catch {
            guard generation == asrLoadGeneration else { return }
            resumeListeningAfterLoad = false
            asrStatus = .failed(AppFailure(error))
        }
    }

    private func scanAndLoadDefaultLlm() async {
        let models = storage.scanLlmModels()
        availableLlmModels = models
        let loadable = models.filter { canLoadLlmModel($0) }

        let preferred: URL? = if memoryProfile.isCompactMemoryDevice {
            loadable.first { $0.lastPathComponent.localizedCaseInsensitiveContains("Qwen3.5-0.8B") }
                ?? loadable.first { $0.lastPathComponent.localizedCaseInsensitiveContains("0.6B") }
                ?? loadable.first { $0.lastPathComponent.localizedCaseInsensitiveContains("Q4_K_M") }
                ?? loadable.first
        } else {
            loadable.first { $0.lastPathComponent.localizedCaseInsensitiveContains("Hy-MT") }
                ?? loadable.first { $0.lastPathComponent.localizedCaseInsensitiveContains("Qwen3.5-0.8B") }
                ?? loadable.first { $0.lastPathComponent.localizedCaseInsensitiveContains("Qwen3-1.7B") }
                ?? loadable.first
        }

        if llamaTranslator.isModelLoaded, let active = activeLlmModelName,
           models.contains(where: { $0.lastPathComponent == active }) {
            llmStatus = .ready(model: active)
            return
        }

        guard let target = preferred else {
            llmLoadGeneration += 1
            activeLlmModelName = nil
            llmStatus = models.isEmpty ? .missing : .allTooLarge(count: models.count)
            stopQueuedTranslations()
            return
        }
        await loadLlmModel(at: target)
    }

    func canLoadLlmModel(_ url: URL) -> Bool {
        memoryProfile.canLoadLlm(modelFileBytes: storage.fileSize(of: url))
    }

    func isLlmLockedByPro(_ url: URL) -> Bool {
        !ProGate.canUseLlmModel(url: url, fileSizeBytes: storage.fileSize(of: url), isPro: store.isPro)
    }

    func loadLlmModel(at url: URL) async {
        let fileBytes = storage.fileSize(of: url)
        guard memoryProfile.canLoadLlm(modelFileBytes: fileBytes) else {
            let need = memoryProfile.requiredBytesForLlm(modelFileBytes: fileBytes)
            availableLlmModels = storage.scanLlmModels()
            if llamaTranslator.isModelLoaded, let active = activeLlmModelName {
                llmStatus = .ready(model: active)
                notice = .notEnoughMemory(model: url.lastPathComponent, needBytes: need)
            } else {
                llmStatus = .notEnoughMemory(model: url.lastPathComponent, needBytes: need)
                stopQueuedTranslations()
            }
            return
        }

        llmLoadGeneration += 1
        let generation = llmLoadGeneration
        llamaTranslator.cancelCurrentTranslation()
        llmStatus = .loading(model: url.lastPathComponent)
        let shouldForceCpu = settings.audioInputMode == .internalAudio
        do {
            try await llamaTranslator.loadModel(at: url, forceCPU: shouldForceCpu)
            guard generation == llmLoadGeneration else { return }
            availableLlmModels = storage.scanLlmModels()
            activeLlmModelURL = url
            activeLlmModelName = url.lastPathComponent
            llmStatus = .ready(model: url.lastPathComponent)
            queueUntranslatedEntries()
            pumpTranslationQueueIfNeeded()
        } catch {
            guard generation == llmLoadGeneration else { return }
            activeLlmModelURL = nil
            activeLlmModelName = nil
            llmStatus = .failed(AppFailure(error))
            stopQueuedTranslations()
        }
    }

    func importLlmModel(from url: URL) {
        importingModelName = url.lastPathComponent
        Task {
            do {
                let dest = try await Task.detached(priority: .userInitiated) {
                    try ModelStorageManager.shared.importLlmModel(from: url)
                }.value
                importingModelName = nil
                await loadLlmModel(at: dest)
                if activeLlmModelName == dest.lastPathComponent {
                    showToast(.importedAndLoaded(dest.lastPathComponent))
                }
            } catch {
                importingModelName = nil
                notice = .importFailed(AppFailure(error))
            }
        }
    }

    // MARK: - 收音來源切換（外部麥克風 / 手機內部聲音 + 畫中畫 PiP）

    func setAudioInputMode(_ mode: AudioInputMode) {
        guard settings.audioInputMode != mode else { return }
        let previousMode = settings.audioInputMode
        settings.audioInputMode = mode

        Task {
            if previousMode == .microphone && isListening {
                await stopListeningInternal()
            } else if previousMode == .internalAudio && isInternalAudioActive {
                await stopInternalAudioSession()
            }

            // 切換至手機內音時將 LLM 切為純 CPU 模式，避免背景翻譯呼叫 Metal GPU 被 iOS 終止；
            // 切回麥克風前景模式時自動恢復 Metal GPU 全速加速。
            if let modelURL = activeLlmModelURL, llamaTranslator.isCpuOnlyMode != (mode == .internalAudio) {
                await loadLlmModel(at: modelURL)
            }

            if mode == .internalAudio && asrStatus == .ready {
                startInternalAudioSession()
            }
            pushPiPSnapshot()
        }
    }

    func startInternalAudioSession() {
        guard !isInternalAudioActive else {
            pushPiPSnapshot()
            return
        }
        guard asrEngine.isInitialized, asrStatus == .ready else {
            resumeListeningAfterLoad = true
            return
        }

        let currentUsed = ProGate.getDailyUsedSeconds()
        if ProGate.hasReachedDailyFreeLimit(usedSeconds: currentUsed, isPro: store.isPro) {
            freeSessionRemainingSeconds = 0
            freeLimitReached = true
            pushPiPSnapshot()
            return
        }

        asrEngine.resetSession()
        tts.stop()
        notice = nil
        freeLimitReached = false
        setDraft("")

        do {
            try broadcastReceiver.start(
                onAudioChunk: { [weak self] chunk in
                    guard let self else { return }
                    self.asrEngine.enqueueAudioChunk(
                        chunk,
                        onSpeechStateChanged: { _ in },
                        onDraftUpdated: { [weak self] draft in
                            Task { @MainActor in self?.setDraft(draft) }
                        },
                        onSentenceFinalized: { [weak self] result in
                            Task { @MainActor in self?.handleFinalizedSentence(result) }
                        }
                    )
                },
                onMeterUpdated: { [weak self] meter in
                    Task { @MainActor in
                        self?.level.meter = meter
                    }
                },
                onConnectionChanged: { [weak self] connected in
                    Task { @MainActor in
                        guard let self else { return }
                        self.isBroadcastConnected = connected
                        if connected {
                            self.notice = nil
                            self.startFreeSessionTimerIfNeeded()
                        } else {
                            self.level.meter = AudioMeterState()
                            await self.flushPendingSpeech()
                        }
                        self.pushPiPSnapshot()
                    }
                }
            )
            isInternalAudioActive = true
            isListening = true
            isAudioInterrupted = false
            isMicSilent = false
            pipController.setAutoStartOnBackground(true)
            pushPiPSnapshot()
            startFreeSessionTimerIfNeeded()
        } catch {
            isInternalAudioActive = false
            isListening = false
            notice = .cannotStartListening(AppFailure(error))
        }
    }

    func stopInternalAudioSession() async {
        freeSessionTimerTask?.cancel()
        freeSessionTimerTask = nil
        let used = ProGate.getDailyUsedSeconds()
        freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: used, isPro: store.isPro)

        broadcastReceiver.stop()
        pipController.setAutoStartOnBackground(false)
        isInternalAudioActive = false
        isBroadcastConnected = false
        isListening = false
        isAudioInterrupted = false
        isMicSilent = false
        level.meter = AudioMeterState()
        await flushPendingSpeech()
        pushPiPSnapshot()
    }

    func togglePiPOverlay() {
        if !pipController.isPiPActive && !hasDailyFreeQuotaRemaining() {
            return
        }
        if !isInternalAudioActive {
            startInternalAudioSession()
        }
        pushPiPSnapshot()
        if pipController.isPiPActive {
            pipController.stopPiP()
        } else {
            pipController.startPiP()
        }
    }

    func togglePiPTranslationOnly() {
        settings.pipTranslationOnly.toggle()
        pushPiPSnapshot()
    }

    func pushPiPSnapshot() {
        let s = settings.strings
        let items = entries.suffix(6).map { entry in
            PiPSubtitleItem(
                id: entry.id,
                source: entry.source,
                translation: entry.translation,
                isRecordOnly: entry.isRecordOnly,
                isTranslating: entry.isTranslating
            )
        }
        pipController.update(snapshot: PiPSubtitleSnapshot(
            modeLabel: localizedModeSummary,
            items: items,
            draftText: draftText,
            isRecordOnly: isRecordOnly,
            isBroadcastConnected: isBroadcastConnected,
            translationOnly: settings.pipTranslationOnly,
            captionSize: settings.captionSize,
            freeRemainingSeconds: freeSessionRemainingSeconds,
            freeLimitReached: freeLimitReached,
            bilingualBadge: s.pipBilingualBadge,
            translationOnlyBadge: s.pipTransOnlyBadge,
            waitingBroadcastText: s.pipWaitingBroadcast,
            waitingAudioText: s.pipWaitingAudio,
            listeningLiveText: s.pipListeningLive,
            translatingText: s.translating,
            freeLimitBannerText: s.pipFreeLimitBanner
        ))
    }

    // MARK: - 收音

    func toggleListening() {
        if settings.audioInputMode == .internalAudio {
            if isInternalAudioActive {
                Task { await stopInternalAudioSession() }
            } else {
                startInternalAudioSession()
            }
            return
        }
        if isListening {
            Task { await stopListeningInternal() }
        } else {
            requestMicrophonePermissionAndStart()
        }
    }

    private func requestMicrophonePermissionAndStart() {
        if usesTestAudio {
            startListening()
            return
        }
        let session = AVAudioSession.sharedInstance()
        switch session.recordPermission {
        case .granted:
            startListening()
        case .undetermined:
            session.requestRecordPermission { [weak self] granted in
                Task { @MainActor in
                    if granted {
                        self?.startListening()
                    } else {
                        self?.notice = .micNeeded
                    }
                }
            }
        case .denied:
            notice = .micDenied
        @unknown default:
            break
        }
    }

    private func startListening() {
        guard !isListening else { return }
        guard asrEngine.isInitialized, asrStatus == .ready else {
            notice = .speechNotReady
            return
        }

        let currentUsed = ProGate.getDailyUsedSeconds()
        if ProGate.hasReachedDailyFreeLimit(usedSeconds: currentUsed, isPro: store.isPro) {
            freeSessionRemainingSeconds = 0
            freeLimitReached = true
            return
        }

        asrEngine.resetSession()
        tts.stop()
        notice = nil
        freeLimitReached = false
        setDraft("")

        let sensitivityBox = self.sensitivityBox
        do {
            try audioInput.startCapture(
                getSensitivity: {
                    sensitivityBox.value
                },
                onAudioChunk: { [weak self] chunk in
                    guard let self else { return }
                    self.asrEngine.enqueueAudioChunk(
                        chunk,
                        onSpeechStateChanged: { _ in },
                        onDraftUpdated: { [weak self] draft in
                            Task { @MainActor in self?.setDraft(draft) }
                        },
                        onSentenceFinalized: { [weak self] result in
                            Task { @MainActor in self?.handleFinalizedSentence(result) }
                        }
                    )
                },
                onMeterUpdated: { [weak self] meter in
                    Task { @MainActor in
                        guard let self else { return }
                        self.level.meter = meter
                        if self.isMicSilent != meter.isDeadSilent { self.isMicSilent = meter.isDeadSilent }
                    }
                },
                onEvent: { [weak self] event in
                    Task { @MainActor in self?.handleCaptureEvent(event) }
                }
            )
            isAudioInterrupted = false
            isListening = true
            UIApplication.shared.isIdleTimerDisabled = true
            startFreeSessionTimerIfNeeded()
        } catch {
            isListening = false
            UIApplication.shared.isIdleTimerDisabled = false
            notice = .cannotStartListening(AppFailure(error))
        }
    }

    func hasDailyFreeQuotaRemaining() -> Bool {
        if store.isPro { return true }
        let used = ProGate.getDailyUsedSeconds()
        let remaining = ProGate.remainingDailyFreeSeconds(usedSeconds: used, isPro: false) ?? 0
        freeSessionRemainingSeconds = remaining
        freeLimitReached = remaining <= 0
        return remaining > 0
    }

    #if DEBUG
    func resetDebugDailyQuota() {
        ProGate.resetDailyUsage()
        freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: 0, isPro: store.isPro)
        freeLimitReached = false
    }
    #endif

    private func startFreeSessionTimerIfNeeded() {
        freeSessionTimerTask?.cancel()
        freeSessionTimerTask = nil
        guard !store.isPro else {
            freeSessionRemainingSeconds = nil
            return
        }
        let initialUsed = ProGate.getDailyUsedSeconds()
        freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: initialUsed, isPro: false)
        freeSessionTimerTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled, let self, self.isListening else { break }
                // 手機內音模式下，僅於螢幕廣播已連線收音時才扣每日免費額度，等待連線不浪費時間
                if self.isInternalAudioActive && !self.isBroadcastConnected {
                    continue
                }
                if self.store.isPro {
                    self.freeSessionRemainingSeconds = nil
                    self.freeLimitReached = false
                    self.pushPiPSnapshot()
                    break
                }
                let used = ProGate.recordUsageSeconds(1)
                self.freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: used, isPro: false)
                if ProGate.hasReachedDailyFreeLimit(usedSeconds: used, isPro: false) {
                    if self.isInternalAudioActive {
                        self.broadcastReceiver.stop()
                        self.isBroadcastConnected = false
                        self.isListening = false
                        self.freeLimitReached = true
                        self.pushPiPSnapshot()
                    } else {
                        await self.stopListeningInternal()
                        self.freeLimitReached = true
                    }
                    break
                } else if self.isInternalAudioActive {
                    self.pushPiPSnapshot()
                }
            }
        }
    }

    func dismissFreeLimitNotice() {
        freeLimitReached = false
    }

    func speakEntry(_ entry: SubtitleEntry) {
        if isListening {
            Task { await stopListeningInternal() }
        }
        let useTranslation = !entry.translation.isEmpty && !entry.targetLanguage.isRecordOnly
        let text = useTranslation ? entry.translation : entry.source
        let langCode = useTranslation
            ? SpeechSynthesizerManager.languageCode(for: entry.targetLanguage)
            : SpeechSynthesizerManager.languageCode(for: entry.sourceLanguage)
        tts.speak(text: text, languageCode: langCode)
    }

    private func stopListeningInternal() async {
        // 手機內音（ReplayKit + PiP）由 stopInternalAudioSession() 管理，避免切換來源語種時意外中斷廣播連線
        if isInternalAudioActive { return }
        freeSessionTimerTask?.cancel()
        freeSessionTimerTask = nil
        let used = ProGate.getDailyUsedSeconds()
        freeSessionRemainingSeconds = ProGate.remainingDailyFreeSeconds(usedSeconds: used, isPro: store.isPro)
        guard isListening else { return }
        audioInput.stopCapture()
        isListening = false
        isAudioInterrupted = false
        isMicSilent = false
        level.meter = AudioMeterState()
        UIApplication.shared.isIdleTimerDisabled = false

        await flushPendingSpeech()
    }

    private func flushPendingSpeech() async {
        await asrEngine.flushRemaining(
            onDraftCleared: { [weak self] in
                Task { @MainActor in self?.setDraft("") }
            },
            onSentenceFinalized: { [weak self] result in
                Task { @MainActor in self?.handleFinalizedSentence(result) }
            }
        )
    }

    private func handleCaptureEvent(_ event: AudioCaptureEvent) {
        guard isListening else { return }
        switch event {
        case .interrupted:
            isAudioInterrupted = true
            level.meter = AudioMeterState()
            Task { await flushPendingSpeech() }
        case .resumed:
            isAudioInterrupted = false
        case .failed(let error):
            Task {
                await stopListeningInternal()
                notice = .cannotResumeListening(AppFailure(error))
            }
        }
    }

    func handleScenePhaseChange(_ phase: ScenePhase) {
        switch phase {
        case .background:
            // 手機內部聲音（ReplayKit + PiP）模式使用純 CPU 推論與背景音訊保活，進背景須持續辨識與翻譯
            if isInternalAudioActive {
                pushPiPSnapshot()
                return
            }
            guard !isInBackground else { return }
            isInBackground = true
            llamaTranslator.cancelCurrentTranslation()
            if isListening {
                resumeListeningOnForeground = true
                Task { await stopListeningInternal() }
            }
        case .active:
            let returningFromBackground = isInBackground
            isInBackground = false
            pumpTranslationQueueIfNeeded()
            if isInternalAudioActive {
                pushPiPSnapshot()
            } else if returningFromBackground && resumeListeningOnForeground {
                resumeListeningOnForeground = false
                requestMicrophonePermissionAndStart()
            } else if isListening {
                audioInput.recoverIfNeeded()
            }
        default:
            break
        }
    }

    // MARK: - 字幕、複製與選擇性匯出

    func clearSubtitles() {
        llamaTranslator.cancelCurrentTranslation()
        pendingJobs.removeAll()
        recentContextHistory.removeAll()
        asrEngine.resetSession()
        setDraft("")
        entries.removeAll()
        notice = nil
        pushPiPSnapshot()
    }

    func formatSingleEntry(_ entry: SubtitleEntry) -> String {
        if entry.isRecordOnly || entry.translation.isEmpty {
            return entry.source
        }
        return "\(entry.source)\n\(entry.translation)"
    }

    func copySingleEntry(_ entry: SubtitleEntry) {
        UIPasteboard.general.string = formatSingleEntry(entry)
        showToast(.copiedSentence)
    }

    /// 逐字稿文字（支援全部或已選、雙語／僅原文／僅譯文與是否含時間戳）
    func transcriptText(
        selectedIds: Set<Int64>? = nil,
        contentOption: ExportContentOption? = nil,
        includeTimestamps: Bool = true
    ) -> String {
        let s = settings.strings
        let option = contentOption ?? (isRecordOnly ? .sourceOnly : .bilingual)
        let list = selectedIds.map { ids in entries.filter { ids.contains($0.id) } } ?? entries

        var blocks: [String] = []
        blocks.reserveCapacity(list.count)
        for entry in list {
            let time = Self.timeFormatter.string(from: entry.timestamp)
            switch option {
            case .sourceOnly:
                if includeTimestamps {
                    blocks.append("[\(time)] (\(entry.sourceLanguage.shortCode(s))) \(entry.source)")
                } else {
                    blocks.append(entry.source)
                }
            case .translationOnly:
                let trans = entry.translation.trimmingCharacters(in: .whitespacesAndNewlines)
                if trans.isEmpty { continue }
                if includeTimestamps {
                    blocks.append("[\(time)] (\(entry.targetLanguage.shortCode(s))) \(trans)")
                } else {
                    blocks.append(trans)
                }
            case .bilingual:
                var lines: [String] = []
                if includeTimestamps {
                    lines.append("[\(time)] \(entry.directionBadge(s))")
                }
                if entry.isRecordOnly {
                    lines.append(entry.source)
                } else {
                    lines.append(entry.source)
                    lines.append(entry.translation.isEmpty ? s.notTranslatedYet : entry.translation)
                }
                blocks.append(lines.joined(separator: "\n"))
            }
        }
        let separator = option == .bilingual ? "\n\n" : "\n"
        return blocks.joined(separator: separator)
    }

    /// 格式化標準 SubRip (.srt) 字幕檔
    func srtTranscriptText(
        selectedIds: Set<Int64>? = nil,
        contentOption: ExportContentOption? = nil
    ) -> String {
        let option = contentOption ?? (isRecordOnly ? .sourceOnly : .bilingual)
        let list = selectedIds.map { ids in entries.filter { ids.contains($0.id) } } ?? entries
        guard let firstTimestamp = list.first?.timestamp else { return "" }

        func formatSrt(_ seconds: TimeInterval) -> String {
            let clamped = max(0, Int((seconds * 1000).rounded()))
            let h = clamped / 3_600_000
            let m = (clamped % 3_600_000) / 60_000
            let s = (clamped % 60_000) / 1_000
            let ms = clamped % 1_000
            return String(format: "%02d:%02d:%02d,%03d", h, m, s, ms)
        }

        var blocks: [String] = []
        var index = 1
        for i in list.indices {
            let entry = list[i]
            let body: String
            switch option {
            case .sourceOnly:
                body = entry.source.trimmingCharacters(in: .whitespacesAndNewlines)
            case .translationOnly:
                body = entry.translation.trimmingCharacters(in: .whitespacesAndNewlines)
            case .bilingual:
                let src = entry.source.trimmingCharacters(in: .whitespacesAndNewlines)
                let tr = entry.translation.trimmingCharacters(in: .whitespacesAndNewlines)
                body = (entry.isRecordOnly || tr.isEmpty) ? src : "\(src)\n\(tr)"
            }
            guard !body.isEmpty else { continue }

            let startSec = max(0, entry.timestamp.timeIntervalSince(firstTimestamp))
            let endSec: TimeInterval
            if i + 1 < list.count {
                let nextStart = max(startSec + 1.5, list[i + 1].timestamp.timeIntervalSince(firstTimestamp))
                endSec = max(startSec + 1.2, min(nextStart - 0.1, startSec + 5.0))
            } else {
                endSec = startSec + 4.0
            }

            blocks.append("\(index)\n\(formatSrt(startSec)) --> \(formatSrt(endSec))\n\(body)")
            index += 1
        }
        return blocks.joined(separator: "\n\n")
    }

    /// 產生可供系統分享／儲存檔案的暫存 `.srt` 或 `.txt` 檔案 URL
    func createExportFileURL(
        selectedIds: Set<Int64>? = nil,
        contentOption: ExportContentOption,
        includeTimestamps: Bool,
        format: ExportFileFormat
    ) -> URL? {
        let content: String
        switch format {
        case .txt:
            content = transcriptText(
                selectedIds: selectedIds,
                contentOption: contentOption,
                includeTimestamps: includeTimestamps
            )
        case .srt:
            content = srtTranscriptText(selectedIds: selectedIds, contentOption: contentOption)
        }
        guard !content.isEmpty else { return nil }
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyyMMdd_HHmmss"
        let prefix = contentOption == .sourceOnly ? "transcript" : "bilingual_subtitle"
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(prefix)_\(df.string(from: Date())).\(format.fileExtension)")
        do {
            try content.write(to: url, atomically: true, encoding: .utf8)
            return url
        } catch {
            return nil
        }
    }

    func copyTranscriptToClipboard(
        selectedIds: Set<Int64>? = nil,
        contentOption: ExportContentOption? = nil,
        includeTimestamps: Bool = true
    ) {
        let text = transcriptText(
            selectedIds: selectedIds,
            contentOption: contentOption,
            includeTimestamps: includeTimestamps
        )
        guard !text.isEmpty else { return }
        UIPasteboard.general.string = text
        showToast(.copiedTranscript)
    }

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    func showToast(_ toast: Toast) {
        self.toast = toast
        toastTask?.cancel()
        toastTask = Task {
            try? await Task.sleep(nanoseconds: 2_200_000_000)
            guard !Task.isCancelled else { return }
            self.toast = nil
        }
    }

    private func setDraft(_ raw: String) {
        draftRaw = raw
        // 草稿若為純日文假名或韓文不套用簡繁，含中文才轉換
        let hasKanaOrHangul = raw.unicodeScalars.contains {
            (0x3040...0x30FF).contains($0.value) || (0xAC00...0xD7AF).contains($0.value)
        }
        draftText = hasKanaOrHangul ? raw : display(raw, script: appliedScript)
        if isInternalAudioActive || pipController.isPiPActive {
            pushPiPSnapshot()
        }
    }

    // MARK: - 定稿與 5×5 語種路由

    private func resolveTargetForSentence(_ spoken: SpokenLanguage) -> TargetLanguage {
        let configuredTarget = settings.targetLanguage
        if configuredTarget.isRecordOnly {
            return .none
        }

        if effectiveBidirectional {
            if configuredTarget.matchesSpoken(spoken) {
                if let paired = settings.sourceLanguage.toTargetLanguageOrNull(chineseScript: appliedScript),
                   !paired.matchesSpoken(spoken) {
                    return paired
                }
                return lastForeignTarget.matchesSpoken(spoken) ? .en : lastForeignTarget
            } else {
                let spokenTarget = spoken.toTargetLanguage(chineseScript: appliedScript)
                if !(spoken == .yue && configuredTarget.matchesSpoken(.zh)) {
                    lastForeignTarget = spokenTarget
                }
                return configuredTarget
            }
        }

        // 單向模式：同語種不重複送 LLM（保留 中→繁中 與 粵→繁／簡中）
        if configuredTarget.matchesSpoken(spoken) {
            let allowScriptConversion = settings.sourceLanguage == .zh &&
                spoken == .zh &&
                configuredTarget == .zhTw
            if !allowScriptConversion {
                return .none
            }
        }

        return configuredTarget
    }

    private func handleFinalizedSentence(_ result: AsrFinalResult) {
        let cleaned = result.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { return }

        let id = nextEntryId
        nextEntryId += 1
        let target = resolveTargetForSentence(result.spokenLanguage)
        let shouldTranslate = !target.isRecordOnly && isTranslationAvailable

        setDraft("")
        entries.append(SubtitleEntry(
            id: id,
            sourceRaw: cleaned,
            source: displaySource(cleaned, language: result.spokenLanguage),
            sourceLanguage: result.spokenLanguage,
            targetLanguage: target,
            isTranslating: shouldTranslate
        ))
        if shouldTranslate {
            pendingJobs.append(TranslationJob(
                entryId: id,
                sourceLanguage: result.spokenLanguage,
                targetLanguage: target,
                isRetry: false
            ))
            pumpTranslationQueueIfNeeded()
        }
        if isInternalAudioActive || pipController.isPiPActive {
            pushPiPSnapshot()
        }
    }

    /// 停止收音後編輯 ASR 辨識出的原文，並可立即依修改後的原文重新翻譯（與 Android 版同步）
    @discardableResult
    func updateEntrySourceText(
        entryId: Int64,
        newSourceText: String,
        retranslate: Bool = true
    ) -> Bool {
        guard !isListening else { return false }
        let cleaned = newSourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty, let idx = entries.lastIndex(where: { $0.id == entryId }) else { return false }

        let effectiveTarget: TargetLanguage
        if entries[idx].targetLanguage.isRecordOnly && retranslate {
            effectiveTarget = settings.lastTranslationTarget.isRecordOnly ? .none : settings.lastTranslationTarget
        } else {
            effectiveTarget = entries[idx].targetLanguage
        }
        let shouldRetranslate = retranslate && !effectiveTarget.isRecordOnly && isTranslationAvailable

        entries[idx].sourceRaw = cleaned
        entries[idx].source = displaySource(cleaned, language: entries[idx].sourceLanguage)
        entries[idx].targetLanguage = effectiveTarget
        if shouldRetranslate {
            entries[idx].translationRaw = ""
            entries[idx].translation = ""
            entries[idx].failure = nil
            entries[idx].translationFailed = false
            entries[idx].isTranslating = true
        }

        if idx == entries.indices.last {
            recentContextHistory.removeAll()
        }

        if shouldRetranslate {
            pendingJobs.append(TranslationJob(
                entryId: entryId,
                sourceLanguage: entries[idx].sourceLanguage,
                targetLanguage: effectiveTarget,
                isRetry: true
            ))
            pumpTranslationQueueIfNeeded()
        }
        return true
    }

    /// 手動重新翻譯指定卡片（也支援把「純記錄」卡片單獨補翻為目標語言）
    func retryTranslation(entryId: Int64) {
        guard let idx = entries.lastIndex(where: { $0.id == entryId }) else { return }
        guard !entries[idx].isTranslating else { return }

        let effectiveTarget: TargetLanguage
        if entries[idx].targetLanguage.isRecordOnly {
            effectiveTarget = settings.lastTranslationTarget.isRecordOnly
                ? (appliedScript == .hans ? .zhCn : .zhTw)
                : settings.lastTranslationTarget
        } else {
            effectiveTarget = entries[idx].targetLanguage
        }

        guard isTranslationAvailable else {
            notice = .noLlmForRetry
            return
        }

        entries[idx].targetLanguage = effectiveTarget
        entries[idx].translationRaw = ""
        entries[idx].translation = ""
        entries[idx].failure = nil
        entries[idx].translationFailed = false
        entries[idx].isTranslating = true

        pendingJobs.append(TranslationJob(
            entryId: entryId,
            sourceLanguage: entries[idx].sourceLanguage,
            targetLanguage: effectiveTarget,
            isRetry: true
        ))
        pumpTranslationQueueIfNeeded()
    }

    // MARK: - 翻譯佇列

    private func queueUntranslatedEntries() {
        let queued = Set(pendingJobs.map(\.entryId))
        for index in entries.indices
        where !entries[index].isRecordOnly &&
            entries[index].translationRaw.isEmpty &&
            entries[index].failure == nil &&
            !queued.contains(entries[index].id) {
            entries[index].isTranslating = true
            pendingJobs.append(TranslationJob(
                entryId: entries[index].id,
                sourceLanguage: entries[index].sourceLanguage,
                targetLanguage: entries[index].targetLanguage,
                isRetry: false
            ))
        }
    }

    private func stopQueuedTranslations() {
        let queued = Set(pendingJobs.map(\.entryId))
        pendingJobs.removeAll()
        for index in entries.indices where queued.contains(entries[index].id) {
            entries[index].isTranslating = false
        }
    }

    /// 單執行緒循序翻譯：逐句送入 LlamaTranslator 序列佇列，支援 5×5 多語與單句重試
    private func pumpTranslationQueueIfNeeded() {
        guard !isLlmWorkerActive, !isInBackground, case .ready = llmStatus else { return }
        isLlmWorkerActive = true

        Task {
            while !pendingJobs.isEmpty && !isInBackground {
                guard case .ready = llmStatus, llamaTranslator.isModelLoaded else { break }
                let job = pendingJobs.removeFirst()
                if job.targetLanguage.isRecordOnly { continue }
                guard let entryIdx = entries.lastIndex(where: { $0.id == job.entryId }) else { continue }
                let entry = entries[entryIdx]

                let isBacklogged = !job.isRetry && pendingJobs.count >= 1
                let history: [ContextPair]
                if isBacklogged {
                    history = []
                } else if job.isRetry {
                    history = entries[0..<entryIdx]
                        .filter {
                            !$0.isRecordOnly &&
                            !$0.sourceRaw.isEmpty &&
                            !$0.translationRaw.isEmpty &&
                            $0.targetLanguage == job.targetLanguage
                        }
                        .suffix(LlamaTranslator.maxContextPairs)
                        .map {
                            ContextPair(
                                sourceText: $0.sourceRaw,
                                translatedText: $0.translationRaw,
                                sourceLanguage: $0.sourceLanguage,
                                targetLanguage: $0.targetLanguage
                            )
                        }
                } else {
                    history = recentContextHistory
                }

                let sourceForPrompt: String = switch job.sourceLanguage {
                case .zh, .yue:
                    converter.convert(entry.sourceRaw, to: job.targetLanguage == .zhCn ? .hans : .hant)
                case .en, .ja, .ko:
                    entry.sourceRaw
                }

                do {
                    let finalTranslation = try await llamaTranslator.translateStreaming(
                        sourceText: sourceForPrompt,
                        sourceLanguage: job.sourceLanguage,
                        targetLanguage: job.targetLanguage,
                        recentHistory: history,
                        temperatureOverride: job.isRetry ? 0.25 : nil,
                        allowLeakRetry: !isBacklogged
                    ) { _, accumulated in
                        Task { @MainActor in self.setStreamingTranslation(id: job.entryId, raw: accumulated) }
                    }
                    let isEmptyOutput = finalTranslation.isEmpty
                    finishTranslation(id: job.entryId, raw: finalTranslation, failed: isEmptyOutput)
                    if !isEmptyOutput && !job.isRetry {
                        recentContextHistory.append(ContextPair(
                            sourceText: entry.sourceRaw,
                            translatedText: finalTranslation,
                            sourceLanguage: job.sourceLanguage,
                            targetLanguage: job.targetLanguage
                        ))
                        if recentContextHistory.count > LlamaTranslator.maxContextPairs {
                            recentContextHistory.removeFirst(recentContextHistory.count - LlamaTranslator.maxContextPairs)
                        }
                    }
                } catch {
                    let interruptedByBackground = isInBackground || (!isInternalAudioActive && UIApplication.shared.applicationState == .background)
                    let interruptedByModelSwitch: Bool = if case .loading = llmStatus { true } else { false }
                    if interruptedByBackground || interruptedByModelSwitch {
                        resetTranslation(id: job.entryId)
                        pendingJobs.insert(job, at: 0)
                        break
                    }
                    if error is CancellationError {
                        finishTranslation(id: job.entryId, raw: nil, failed: false)
                    } else {
                        failTranslation(id: job.entryId, failure: AppFailure(error))
                    }
                }
            }
            isLlmWorkerActive = false
        }
    }

    private func setStreamingTranslation(id: Int64, raw: String) {
        guard let index = entries.lastIndex(where: { $0.id == id }), entries[index].isTranslating else { return }
        entries[index].translationRaw = raw
        entries[index].translation = displayTranslation(raw, target: entries[index].targetLanguage)
        if isInternalAudioActive || pipController.isPiPActive {
            pushPiPSnapshot()
        }
    }

    private func finishTranslation(id: Int64, raw: String?, failed: Bool) {
        guard let index = entries.lastIndex(where: { $0.id == id }) else { return }
        if let raw {
            entries[index].translationRaw = raw
            entries[index].translation = displayTranslation(raw, target: entries[index].targetLanguage)
        }
        entries[index].isTranslating = false
        entries[index].translationFailed = failed
        if isInternalAudioActive || pipController.isPiPActive {
            pushPiPSnapshot()
        }
    }

    private func resetTranslation(id: Int64) {
        guard let index = entries.lastIndex(where: { $0.id == id }) else { return }
        entries[index].translationRaw = ""
        entries[index].translation = ""
        entries[index].isTranslating = true
        entries[index].translationFailed = false
    }

    private func failTranslation(id: Int64, failure: AppFailure) {
        guard let index = entries.lastIndex(where: { $0.id == id }) else { return }
        entries[index].isTranslating = false
        entries[index].translationFailed = true
        entries[index].failure = failure
    }
}
