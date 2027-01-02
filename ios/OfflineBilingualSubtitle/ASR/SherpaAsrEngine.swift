import Foundation

struct AsrFinalResult {
    let text: String
    let spokenLanguage: SpokenLanguage
}

/// 第一階段 ASR 引擎（Sherpa-ONNX Silero VAD + 雙模型切換 Moonshine-Medium-EN / SenseVoice-Small）
/// 執行於獨立高優先權序列佇列，每 0.2 秒刷新即時草稿、0.55 秒無聲停頓定稿輸出，
/// 支援中／英／日／韓／粵 5 語種辨識與自動偵測，並內建防閃爍與防蒸發保護。
final class SherpaAsrEngine {

    /// 除錯開關（預設關閉）：設為 true 後，每個定稿片段（含 pad）會存成 WAV 至 Documents/asr_debug/，
    /// 可在「檔案」App 取出檢查是否掐頭或句首重複。
    static let debugDumpSegments = false
    private static let debugDumpMaxFiles = 200

    private static let sampleRate: Int32 = 16000
    private static let draftIntervalMoonshineSec: TimeInterval = 0.45
    private static let draftIntervalMoonshineLongSec: TimeInterval = 0.70
    private static let draftIntervalSenseVoiceSec: TimeInterval = 0.30
    private static let draftIntervalSenseVoiceLongSec: TimeInterval = 0.50
    private static let longSpeechSamples = 16000 * 5
    private static let asrCpuThreads: Int32 = 2
    private static let minDraftSamples = Int(16000 * 0.35)
    private static let minDecodeSamples = Int(16000 * 0.15)
    /// 草稿用前導緩衝 0.35 秒（每塊音訊都寫入，永遠是最新音訊，不會過期）。
    /// 註：定稿不再補前導 —— Silero VAD 段落本身已往前包含句首音訊，再補會造成句首重複。
    private static let preRollCapacity = Int(16000 * 0.35)
    private static let padSilenceSamples = Int(16000 * 0.12)
    private static let maxDraftSamples = 16000 * 16
    /// 若 VAD 進入說話狀態後轉回靜音超過 0.95 秒卻仍未吐出 segment，主動補定稿避免草稿蒸發
    private static let staleSpeechFinalizeSamples = Int(16000 * 0.95)

    private let asrQueue = DispatchQueue(label: "com.chenchihwentw.airtrans.asr", qos: .userInitiated)
    private let bridge = SherpaBridge()

    private var currentConfig = ResolvedAsrConfig(
        backend: .moonshineEn,
        senseVoiceLanguage: "",
        fixedSpokenLanguage: .en
    )
    private var preRollBuffer: [Float] = []
    private var activeSpeechBuffer: [Float] = []
    /// 本句觸發時的前導長度（僅供 log）
    private var preRollSizeAtStart = 0
    private var debugDumpCounter = 0

    private var inSpeech = false
    private var silenceAfterSpeechSamples = 0
    private var lastDraftDecodeTime: TimeInterval = 0
    private var lastDraftSampleCount = 0
    private var lastDraftText = ""
    private var consecutiveShortDraftCount = 0

    private var pendingChunksLock = NSLock()
    private var pendingChunks: [[Float]] = []
    private var drainScheduled = false

    private(set) var isInitialized = false

    func initialize(
        bundle: AsrModelBundle,
        config: ResolvedAsrConfig,
        sensitivity: MicSensitivity = .high
    ) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            asrQueue.async {
                do {
                    guard let vadURL = bundle.sileroVad else {
                        throw NSError(
                            domain: "SherpaAsrEngine",
                            code: -1,
                            userInfo: [NSLocalizedDescriptionKey: "找不到 asr/silero_vad.onnx，請將模型放進「檔案」App 的 asr/ 資料夾"]
                        )
                    }

                    try self.bridge.configureVad(
                        withModelPath: vadURL.path,
                        threshold: sensitivity.vadThreshold,
                        minSilenceDuration: 0.55,
                        minSpeechDuration: sensitivity.minSpeechDuration,
                        maxSpeechDuration: 15.0
                    )

                    let threads = Self.asrCpuThreads
                    switch config.backend {
                    case .moonshineEn:
                        guard let ms = bundle.moonshine else {
                            throw NSError(
                                domain: "SherpaAsrEngine",
                                code: -2,
                                userInfo: [NSLocalizedDescriptionKey: "找不到 asr/moonshine/ 模型檔案"]
                            )
                        }
                        try self.bridge.configureMoonshine(
                            withPreprocessor: ms.preprocessor.path,
                            encoder: ms.encoder.path,
                            uncachedDecoder: ms.uncachedDecoder.path,
                            cachedDecoder: ms.cachedDecoder.path,
                            tokens: ms.tokens.path,
                            threads: threads
                        )

                    case .senseVoice:
                        guard let sv = bundle.senseVoice else {
                            throw NSError(
                                domain: "SherpaAsrEngine",
                                code: -3,
                                userInfo: [NSLocalizedDescriptionKey: "找不到 asr/sensevoice/ (model.int8.onnx 與 tokens.txt)"]
                            )
                        }
                        try self.bridge.configureSenseVoice(
                            withModel: sv.model.path,
                            tokens: sv.tokens.path,
                            language: config.senseVoiceLanguage,
                            threads: threads
                        )
                    }

                    self.currentConfig = config
                    self.resetStateInternal()
                    self.isInitialized = true
                    continuation.resume()
                } catch {
                    self.isInitialized = false
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    /// 僅重建輕量級 Silero VAD 以套用新的收音靈敏度（不重載大型辨識模型）
    func updateVadSensitivity(vadURL: URL, sensitivity: MicSensitivity) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            asrQueue.async {
                do {
                    try self.bridge.configureVad(
                        withModelPath: vadURL.path,
                        threshold: sensitivity.vadThreshold,
                        minSilenceDuration: 0.55,
                        minSpeechDuration: sensitivity.minSpeechDuration,
                        maxSpeechDuration: 15.0
                    )
                    self.resetStateInternal()
                    continuation.resume()
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    /// 供 AVAudioEngine 即時回調呼叫（非阻塞排入批次緩衝，避免阻塞錄音執行緒）
    func enqueueAudioChunk(
        _ chunk: [Float],
        onSpeechStateChanged: @escaping (Bool) -> Void,
        onDraftUpdated: @escaping (String) -> Void,
        onSentenceFinalized: @escaping (AsrFinalResult) -> Void
    ) {
        pendingChunksLock.lock()
        pendingChunks.append(chunk)
        let shouldSchedule = !drainScheduled
        if shouldSchedule {
            drainScheduled = true
        }
        pendingChunksLock.unlock()

        if shouldSchedule {
            asrQueue.async { [weak self] in
                self?.drainAndProcess(
                    onSpeechStateChanged: onSpeechStateChanged,
                    onDraftUpdated: onDraftUpdated,
                    onSentenceFinalized: onSentenceFinalized
                )
            }
        }
    }

    func flushRemaining(
        onDraftCleared: @escaping () -> Void,
        onSentenceFinalized: @escaping (AsrFinalResult) -> Void
    ) async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            asrQueue.async {
                self.bridge.vadFlush()
                var emittedFinal = false

                while !self.bridge.vadIsEmpty() {
                    guard let segData = self.bridge.vadPopSegmentFloatData() else { continue }
                    let padded = self.padSilence(Self.floats(from: segData))
                    NSLog("[SherpaAsrEngine] VAD flush segment: segment=%ld activeBuffer=%ld",
                          padded.count - Self.padSilenceSamples * 2, self.activeSpeechBuffer.count)
                    self.dumpSegmentIfEnabled(padded, tag: "flush")
                    let decoded = self.resolveFinalResult(segDecoded: self.decodeSamples(padded))
                    self.lastDraftText = ""
                    if let decoded {
                        emittedFinal = true
                        onSentenceFinalized(decoded)
                    }
                }

                if !emittedFinal && self.activeSpeechBuffer.count >= Self.minDraftSamples {
                    if let decoded = self.decodeSamples(self.padSilence(self.activeSpeechBuffer)) ?? self.draftFallback() {
                        onSentenceFinalized(decoded)
                    }
                }

                self.bridge.vadReset()
                self.resetStateInternal()
                onDraftCleared()
                continuation.resume()
            }
        }
    }

    func resetSession() {
        pendingChunksLock.lock()
        pendingChunks.removeAll()
        pendingChunksLock.unlock()

        asrQueue.async {
            self.bridge.vadReset()
            self.resetStateInternal()
        }
    }

    func releaseAll() {
        asrQueue.async {
            self.isInitialized = false
            self.bridge.releaseAll()
            self.resetStateInternal()
        }
    }

    private func drainAndProcess(
        onSpeechStateChanged: @escaping (Bool) -> Void,
        onDraftUpdated: @escaping (String) -> Void,
        onSentenceFinalized: @escaping (AsrFinalResult) -> Void
    ) {
        while true {
            pendingChunksLock.lock()
            let batch = pendingChunks
            pendingChunks.removeAll(keepingCapacity: true)
            if batch.isEmpty {
                drainScheduled = false
                pendingChunksLock.unlock()
                return
            }
            pendingChunksLock.unlock()

            processBatch(
                batch,
                onSpeechStateChanged: onSpeechStateChanged,
                onDraftUpdated: onDraftUpdated,
                onSentenceFinalized: onSentenceFinalized
            )
        }
    }

    private func processBatch(
        _ chunks: [[Float]],
        onSpeechStateChanged: @escaping (Bool) -> Void,
        onDraftUpdated: @escaping (String) -> Void,
        onSentenceFinalized: @escaping (AsrFinalResult) -> Void
    ) {
        guard isInitialized else { return }

        let now = ProcessInfo.processInfo.systemUptime
        var latestSpeechDetected = inSpeech
        var emittedFinal = false

        for chunk in chunks where !chunk.isEmpty {
            chunk.withUnsafeBufferPointer { ptr in
                if let base = ptr.baseAddress {
                    bridge.vadAcceptWaveform(base, count: Int32(chunk.count))
                }
            }
            let speechDetected = bridge.vadIsSpeechDetected()
            latestSpeechDetected = speechDetected

            if speechDetected {
                silenceAfterSpeechSamples = 0
            } else if inSpeech {
                silenceAfterSpeechSamples += chunk.count
            }

            if speechDetected && !inSpeech {
                inSpeech = true
                silenceAfterSpeechSamples = 0
                consecutiveShortDraftCount = 0
                activeSpeechBuffer.removeAll(keepingCapacity: true)
                // 前導僅用於草稿顯示（定稿用 Silero 段落本身，已含句首）
                preRollSizeAtStart = preRollBuffer.count
                if !preRollBuffer.isEmpty {
                    activeSpeechBuffer.append(contentsOf: preRollBuffer)
                }
            }
            if inSpeech && activeSpeechBuffer.count + chunk.count <= Self.maxDraftSamples {
                activeSpeechBuffer.append(contentsOf: chunk)
            }
            // 每塊都寫入前導環形緩衝（不論是否在說話），確保下次觸發時前導永遠是最新音訊
            appendPreRoll(chunk)

            while !bridge.vadIsEmpty() {
                if let segData = bridge.vadPopSegmentFloatData() {
                    let segSamples = Self.floats(from: segData)
                    let padded = padSilence(segSamples)
                    NSLog("[SherpaAsrEngine] VAD segment: segment=%ld preRollAtStart=%ld activeBuffer=%ld",
                          segSamples.count, preRollSizeAtStart, activeSpeechBuffer.count)
                    dumpSegmentIfEnabled(padded, tag: "seg")

                    let segDecoded = decodeSamples(padded)
                    let decoded = resolveFinalResult(segDecoded: segDecoded)
                    clearDraftStateInternal()
                    latestSpeechDetected = bridge.vadIsSpeechDetected()
                    emittedFinal = true

                    if let decoded {
                        onSentenceFinalized(decoded)
                    } else {
                        onDraftUpdated("")
                    }
                }
            }

            // 防蒸發：若 VAD 退出說話狀態超過 0.95 秒仍未吐出 segment，主動將已累積語音／草稿補定稿
            if inSpeech && !speechDetected && silenceAfterSpeechSamples >= Self.staleSpeechFinalizeSamples {
                let recovered = resolveFinalResult(segDecoded: nil)
                clearDraftStateInternal()
                emittedFinal = true
                if let recovered {
                    onSentenceFinalized(recovered)
                } else {
                    onDraftUpdated("")
                }
            }
        }

        onSpeechStateChanged(latestSpeechDetected)

        if emittedFinal { return }

        // 動態節流刷新即時草稿（降低持續收音時的 CPU 負載與發熱，同時保留防驟縮閃爍保護）
        let draftInterval: TimeInterval
        switch currentConfig.backend {
        case .moonshineEn:
            draftInterval = activeSpeechBuffer.count >= Self.longSpeechSamples
                ? Self.draftIntervalMoonshineLongSec
                : Self.draftIntervalMoonshineSec
        case .senseVoice:
            draftInterval = activeSpeechBuffer.count >= Self.longSpeechSamples
                ? Self.draftIntervalSenseVoiceLongSec
                : Self.draftIntervalSenseVoiceSec
        }
        if inSpeech &&
            activeSpeechBuffer.count >= Self.minDraftSamples &&
            activeSpeechBuffer.count > lastDraftSampleCount &&
            (now - lastDraftDecodeTime) >= draftInterval {
            let decoded = decodeSamples(padSilence(activeSpeechBuffer))
            lastDraftDecodeTime = ProcessInfo.processInfo.systemUptime
            lastDraftSampleCount = activeSpeechBuffer.count

            let draft = decoded?.text ?? ""
            if !draft.isEmpty && draft != lastDraftText {
                let isSuddenShrink = lastDraftText.count >= 12 &&
                    draft.count < Int(Double(lastDraftText.count) * 0.45)
                if isSuddenShrink && consecutiveShortDraftCount < 1 {
                    consecutiveShortDraftCount += 1
                } else {
                    consecutiveShortDraftCount = 0
                    lastDraftText = draft
                    onDraftUpdated(draft)
                }
            }
        }
    }

    private static func floats(from data: Data) -> [Float] {
        let count = data.count / MemoryLayout<Float>.size
        guard count > 0 else { return [] }
        return data.withUnsafeBytes { rawBuf -> [Float] in
            Array(rawBuf.bindMemory(to: Float.self).prefix(count))
        }
    }

    /// 定稿防蒸發／防截斷：
    /// - 若 VAD 段落解碼為空，嘗試以完整 activeSpeechBuffer 重解，再不行則沿用畫面上的最後草稿。
    /// - 若 VAD 段落因音量偏小被切短，導致定稿遠短於已顯示草稿，補解 activeSpeechBuffer 取較完整句。
    private func resolveFinalResult(segDecoded: AsrFinalResult?) -> AsrFinalResult? {
        guard let segDecoded else {
            let fromBuf: AsrFinalResult? = activeSpeechBuffer.count >= Self.minDecodeSamples
                ? decodeSamples(padSilence(activeSpeechBuffer))
                : nil
            return fromBuf ?? draftFallback()
        }

        if lastDraftText.count >= 12 &&
            segDecoded.text.count < Int(Double(lastDraftText.count) * 0.45) {
            let fromBuf: AsrFinalResult? = activeSpeechBuffer.count >= Self.minDecodeSamples
                ? decodeSamples(padSilence(activeSpeechBuffer))
                : nil
            let candidates = [segDecoded, fromBuf, draftFallback()].compactMap { $0 }
            if let best = candidates.max(by: { $0.text.count < $1.text.count }) {
                return best
            }
        }
        return segDecoded
    }

    /// 防蒸發：定稿重新解碼結果為空時，若畫面上已有草稿文字，直接以草稿作為定稿
    private func draftFallback() -> AsrFinalResult? {
        let draft = lastDraftText
        guard !draft.isEmpty else { return nil }
        NSLog("[SherpaAsrEngine] Final decode empty; keeping last draft as final: %@", draft)
        return AsrFinalResult(
            text: draft,
            spokenLanguage: Self.detectSpokenLanguage(config: currentConfig, text: draft, detectedLang: "")
        )
    }

    /// 除錯用：將定稿片段（16kHz mono float）存成 16-bit PCM WAV 至 Documents/asr_debug/
    private func dumpSegmentIfEnabled(_ samples: [Float], tag: String) {
        guard Self.debugDumpSegments, debugDumpCounter < Self.debugDumpMaxFiles else { return }
        let fm = FileManager.default
        let dir = fm.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("asr_debug", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)

        let formatter = DateFormatter()
        formatter.dateFormat = "HHmmss_SSS"
        formatter.locale = Locale(identifier: "en_US_POSIX")
        let url = dir.appendingPathComponent("\(formatter.string(from: Date()))_\(tag)_\(debugDumpCounter).wav")
        debugDumpCounter += 1

        var data = Data()
        func appendLE<T: FixedWidthInteger>(_ v: T) {
            withUnsafeBytes(of: v.littleEndian) { data.append(contentsOf: $0) }
        }
        let rate = UInt32(Self.sampleRate)
        let dataBytes = UInt32(samples.count * 2)
        data.append(contentsOf: Array("RIFF".utf8)); appendLE(UInt32(36) + dataBytes)
        data.append(contentsOf: Array("WAVE".utf8))
        data.append(contentsOf: Array("fmt ".utf8)); appendLE(UInt32(16))
        appendLE(UInt16(1)); appendLE(UInt16(1))
        appendLE(rate); appendLE(rate * 2)
        appendLE(UInt16(2)); appendLE(UInt16(16))
        data.append(contentsOf: Array("data".utf8)); appendLE(dataBytes)
        data.reserveCapacity(data.count + samples.count * 2)
        for s in samples {
            appendLE(Int16(max(-1, min(1, s)) * 32767))
        }
        do {
            try data.write(to: url)
        } catch {
            NSLog("[SherpaAsrEngine] Failed to dump debug WAV: %@", error.localizedDescription)
        }
    }

    private func decodeSamples(_ samples: [Float]) -> AsrFinalResult? {
        guard samples.count >= Self.minDecodeSamples else { return nil }
        return samples.withUnsafeBufferPointer { ptr -> AsrFinalResult? in
            guard let base = ptr.baseAddress else { return nil }
            return decodePointer(base, count: samples.count)
        }
    }

    private func decodePointer(_ ptr: UnsafePointer<Float>, count: Int) -> AsrFinalResult? {
        guard let res = bridge.decodeFloatSamples(ptr, count: Int32(count), sampleRate: Self.sampleRate) else {
            return nil
        }
        let cleaned = Self.cleanTranscript(res.text)
        guard !cleaned.isEmpty else { return nil }
        let spoken = Self.detectSpokenLanguage(config: currentConfig, text: cleaned, detectedLang: res.lang)
        return AsrFinalResult(text: cleaned, spokenLanguage: spoken)
    }

    /// 判斷單句實際說出的語種（支援中／英／日／韓／粵）：
    /// - 鎖定單語模式直接沿用指定語種
    /// - 多語自動／雙向模式結合文字特徵（諺文→韓、假名→日、漢字→中、拉丁→英）與 SenseVoice lang 標籤
    static func detectSpokenLanguage(
        config: ResolvedAsrConfig,
        text: String,
        detectedLang: String
    ) -> SpokenLanguage {
        if let fixed = config.fixedSpokenLanguage {
            return fixed
        }

        var kanaCount = 0
        var hangulCount = 0
        var cjkCount = 0
        var latinCount = 0
        for scalar in text.unicodeScalars {
            let v = scalar.value
            if (0x3040...0x309F).contains(v) || (0x30A0...0x30FF).contains(v) || (0xFF66...0xFF9F).contains(v) {
                kanaCount += 1
            } else if (0xAC00...0xD7AF).contains(v) || (0x1100...0x11FF).contains(v) || (0x3130...0x318F).contains(v) {
                hangulCount += 1
            } else if (0x4E00...0x9FFF).contains(v) || (0x3400...0x4DBF).contains(v) {
                cjkCount += 1
            } else if (0x41...0x5A).contains(v) || (0x61...0x7A).contains(v) {
                latinCount += 1
            }
        }

        let normLang = detectedLang.lowercased()
        if hangulCount >= 1 { return .ko }
        if kanaCount >= 1 { return .ja }
        if normLang.contains("ko") { return .ko }
        // 短純漢字日語（如「了解」「大丈夫」「本当」）保留 SenseVoice 的 <|ja|> 判定；
        // 長達 6 個以上漢字卻完全無假名時，避免把純中文誤判為日文
        if normLang.contains("ja") && cjkCount < 6 { return .ja }
        if normLang.contains("yue") { return .yue }
        if cjkCount >= 2 || (cjkCount >= 1 && cjkCount * 2 >= latinCount) { return .zh }
        if normLang.contains("ja") { return .ja }
        if latinCount > 0 { return .en }
        if normLang.contains("zh") { return .zh }
        return .en
    }

    static func cleanTranscript(_ raw: String) -> String {
        let withoutTags = raw.replacingOccurrences(of: "<\\|[^|]+\\|>", with: " ", options: .regularExpression)
        let cleaned = withoutTags
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        // 過濾純標點／符號雜訊（例如 Moonshine 偶爾對靜音輸出 "."），避免蓋掉有效英文字幕
        return cleaned.contains(where: { $0.isLetter || $0.isNumber }) ? cleaned : ""
    }

    private func appendPreRoll(_ chunk: [Float]) {
        preRollBuffer.append(contentsOf: chunk)
        if preRollBuffer.count > Self.preRollCapacity {
            preRollBuffer.removeFirst(preRollBuffer.count - Self.preRollCapacity)
        }
    }

    private func clearDraftStateInternal() {
        inSpeech = false
        silenceAfterSpeechSamples = 0
        lastDraftSampleCount = 0
        lastDraftText = ""
        consecutiveShortDraftCount = 0
        preRollSizeAtStart = 0
        activeSpeechBuffer.removeAll(keepingCapacity: true)
    }

    private func padSilence(_ samples: [Float]) -> [Float] {
        let pad = [Float](repeating: 0, count: Self.padSilenceSamples)
        var out: [Float] = []
        out.reserveCapacity(Self.padSilenceSamples * 2 + samples.count)
        out.append(contentsOf: pad)
        out.append(contentsOf: samples)
        out.append(contentsOf: pad)
        return out
    }

    private func resetStateInternal() {
        clearDraftStateInternal()
        lastDraftDecodeTime = 0
        preRollBuffer.removeAll(keepingCapacity: true)
    }
}
