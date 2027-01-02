import AVFoundation
import Foundation
import Network

/// 主 App 端手機內部音訊接收器：
/// - 僅監聽本機迴環 `127.0.0.1:41928`（不碰外網、免 App Group，免費自簽與 App Store 皆可用）
/// - 接收 `BroadcastUploadExtension` 串流過來的 16 kHz Mono Float32 PCM，計算即時音量並送進 `SherpaAsrEngine`
/// - 以極低負擔的靜音循環 `AVAudioPlayer`（搭配 `.playback` + `.mixWithOthers`）確保切至 YouTube／Safari 背景播放時主 App 不被掛起
final class BroadcastAudioReceiver {

    static let loopbackPort: UInt16 = 41928
    private static let packetMagic: UInt32 = 0x4F425331 // "OBS1"
    private static let maxSamplesPerPacket: Int = 65536
    private static let softLimitKnee: Float = 0.72

    private let networkQueue = DispatchQueue(label: "com.chenchihwentw.airtrans.broadcast.receiver", qos: .userInitiated)
    private var listener: NWListener?
    private var activeConnection: NWConnection?
    private var receiveBuffer = Data()
    private var silentKeepAlivePlayer: AVAudioPlayer?

    private var onAudioChunk: (([Float]) -> Void)?
    private var onMeterUpdated: ((AudioMeterState) -> Void)?
    private var onConnectionChanged: ((Bool) -> Void)?
    private var isListening = false
    private var isConnected = false
    private var lastMeterUpdateUptime: TimeInterval = 0

    func start(
        onAudioChunk: @escaping ([Float]) -> Void,
        onMeterUpdated: @escaping (AudioMeterState) -> Void,
        onConnectionChanged: @escaping (Bool) -> Void
    ) throws {
        stop()

        self.onAudioChunk = onAudioChunk
        self.onMeterUpdated = onMeterUpdated
        self.onConnectionChanged = onConnectionChanged

        try startSilentBackgroundSession()

        guard let port = NWEndpoint.Port(rawValue: Self.loopbackPort) else {
            throw NSError(
                domain: "BroadcastAudioReceiver",
                code: -1,
                userInfo: [NSLocalizedDescriptionKey: "無效的本機音訊連接埠"]
            )
        }

        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.noDelay = true
        let params = NWParameters(tls: nil, tcp: tcpOptions)
        params.allowLocalEndpointReuse = true
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: port)

        let newListener = try NWListener(using: params)
        newListener.stateUpdateHandler = { [weak self] state in
            if case .failed(let error) = state {
                NSLog("[BroadcastAudioReceiver] Listener failed: %@", error.localizedDescription)
                self?.notifyConnectionState(false)
            }
        }
        newListener.newConnectionHandler = { [weak self] connection in
            self?.acceptConnection(connection)
        }

        listener = newListener
        isListening = true
        newListener.start(queue: networkQueue)
    }

    func stop() {
        isListening = false
        stopSilentBackgroundSession()
        networkQueue.sync {
            self.activeConnection?.stateUpdateHandler = nil
            self.activeConnection?.cancel()
            self.activeConnection = nil
            self.listener?.stateUpdateHandler = nil
            self.listener?.newConnectionHandler = nil
            self.listener?.cancel()
            self.listener = nil
            self.receiveBuffer.removeAll(keepingCapacity: false)
        }
        notifyConnectionState(false)
        onAudioChunk = nil
        onMeterUpdated = nil
        onConnectionChanged = nil
    }

    // MARK: - 背景音訊保活（與其他 App 混音，不中斷 YouTube / 影片播放）

    private func startSilentBackgroundSession() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
        try session.setActive(true)

        let wavData = Self.makeSilentWavData(durationSeconds: 1.0, sampleRate: 8000)
        let player = try AVAudioPlayer(data: wavData)
        player.numberOfLoops = -1
        player.volume = 0.0
        player.prepareToPlay()
        player.play()
        silentKeepAlivePlayer = player
    }

    private func stopSilentBackgroundSession() {
        silentKeepAlivePlayer?.stop()
        silentKeepAlivePlayer = nil
    }

    /// 產生記憶體內 1 秒靜音 WAV（16-bit mono 8kHz），不依賴外部音檔資源
    private static func makeSilentWavData(durationSeconds: Double, sampleRate: Int) -> Data {
        let numSamples = max(1, Int(Double(sampleRate) * durationSeconds))
        let dataSize = UInt32(numSamples * 2)
        let riffSize = UInt32(36) + dataSize
        var data = Data(capacity: Int(44 + dataSize))

        func appendU32(_ v: UInt32) {
            var le = v.littleEndian
            withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
        }
        func appendU16(_ v: UInt16) {
            var le = v.littleEndian
            withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
        }

        data.append(contentsOf: [0x52, 0x49, 0x46, 0x46]) // "RIFF"
        appendU32(riffSize)
        data.append(contentsOf: [0x57, 0x41, 0x56, 0x45]) // "WAVE"
        data.append(contentsOf: [0x66, 0x6D, 0x74, 0x20]) // "fmt "
        appendU32(16) // PCM chunk size
        appendU16(1)  // PCM format
        appendU16(1)  // Mono
        appendU32(UInt32(sampleRate))
        appendU32(UInt32(sampleRate * 2))
        appendU16(2)  // Block align
        appendU16(16) // Bits per sample
        data.append(contentsOf: [0x64, 0x61, 0x74, 0x61]) // "data"
        appendU32(dataSize)
        data.append(Data(count: Int(dataSize)))
        return data
    }

    // MARK: - TCP 連線與封包拆幀

    private func acceptConnection(_ connection: NWConnection) {
        activeConnection?.stateUpdateHandler = nil
        activeConnection?.cancel()
        activeConnection = connection
        receiveBuffer.removeAll(keepingCapacity: true)

        connection.stateUpdateHandler = { [weak self, weak connection] state in
            guard let self, let connection, self.activeConnection === connection else { return }
            switch state {
            case .ready:
                self.notifyConnectionState(true)
                self.receiveNextChunk(on: connection)
            case .failed, .cancelled:
                self.activeConnection = nil
                self.receiveBuffer.removeAll(keepingCapacity: false)
                self.notifyConnectionState(false)
            default:
                break
            }
        }
        connection.start(queue: networkQueue)
    }

    private func receiveNextChunk(on connection: NWConnection) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 32768) { [weak self, weak connection] data, _, isComplete, error in
            guard let self, let connection, self.activeConnection === connection else { return }
            if let data, !data.isEmpty {
                self.receiveBuffer.append(data)
                self.drainFramesLocked()
            }
            if isComplete || error != nil {
                connection.cancel()
                if self.activeConnection === connection {
                    self.activeConnection = nil
                    self.receiveBuffer.removeAll(keepingCapacity: false)
                    self.notifyConnectionState(false)
                }
                return
            }
            self.receiveNextChunk(on: connection)
        }
    }

    private func drainFramesLocked() {
        while receiveBuffer.count >= 8 {
            let magic = readUInt32LE(from: receiveBuffer, offset: 0)
            if magic != Self.packetMagic {
                // 重新對齊封包邊界，避免異常位元造成永久錯位
                if let resyncIdx = findMagicOffset(in: receiveBuffer, startingAt: 1) {
                    receiveBuffer.removeFirst(resyncIdx)
                    continue
                } else {
                    receiveBuffer.removeAll(keepingCapacity: true)
                    return
                }
            }

            let sampleCount = Int(readUInt32LE(from: receiveBuffer, offset: 4))
            guard sampleCount > 0, sampleCount <= Self.maxSamplesPerPacket else {
                receiveBuffer.removeFirst(4)
                continue
            }

            let totalBytes = 8 + sampleCount * MemoryLayout<Float>.size
            guard receiveBuffer.count >= totalBytes else { return }

            var samples = [Float](repeating: 0, count: sampleCount)
            receiveBuffer.withUnsafeBytes { raw in
                guard let base = raw.baseAddress else { return }
                let src = base.advanced(by: 8).assumingMemoryBound(to: UInt32.self)
                for i in 0..<sampleCount {
                    let bits = UInt32(littleEndian: src[i])
                    samples[i] = Float(bitPattern: bits)
                }
            }
            receiveBuffer.removeFirst(totalBytes)
            processIncomingSamples(samples)
        }
    }

    private func processIncomingSamples(_ rawSamples: [Float]) {
        guard isListening, !rawSamples.isEmpty else { return }

        // 對系統內音套用溫和軟限幅增益（兼顧小聲影片與大音量不破音）
        let gain: Float = 1.45
        let knee = Self.softLimitKnee
        let headroom: Float = 1.0 - knee
        var processed = [Float](repeating: 0, count: rawSamples.count)
        var sumSq: Double = 0
        for i in 0..<rawSamples.count {
            let amplified = rawSamples[i] * gain
            let limited: Float
            if abs(amplified) <= knee {
                limited = amplified
            } else {
                let sign: Float = amplified >= 0 ? 1 : -1
                let excess = (abs(amplified) - knee) / headroom
                limited = sign * (knee + headroom * tanh(excess))
            }
            processed[i] = limited
            sumSq += Double(limited) * Double(limited)
        }

        onAudioChunk?(processed)

        let now = ProcessInfo.processInfo.systemUptime
        if now - lastMeterUpdateUptime >= 0.064 {
            lastMeterUpdateUptime = now
            let rms = Float(sqrt(sumSq / Double(processed.count)))
            let db: Float = rms > 1e-6 ? max(-60, min(0, 20 * log10(rms))) : -60
            let normalized = max(0, min(1, (db + 52) / 46))
            onMeterUpdated?(AudioMeterState(level: normalized, db: db, isDeadSilent: false))
        }
    }

    private func notifyConnectionState(_ connected: Bool) {
        guard isConnected != connected else { return }
        isConnected = connected
        let callback = onConnectionChanged
        DispatchQueue.main.async {
            callback?(connected)
        }
    }

    private func readUInt32LE(from data: Data, offset: Int) -> UInt32 {
        let start = data.startIndex + offset
        let b0 = UInt32(data[start])
        let b1 = UInt32(data[start + 1]) << 8
        let b2 = UInt32(data[start + 2]) << 16
        let b3 = UInt32(data[start + 3]) << 24
        return b0 | b1 | b2 | b3
    }

    private func findMagicOffset(in data: Data, startingAt offset: Int) -> Int? {
        guard data.count >= offset + 4 else { return nil }
        for i in offset...(data.count - 4) {
            if readUInt32LE(from: data, offset: i) == Self.packetMagic {
                return i
            }
        }
        return nil
    }
}
