import AVFoundation
import CoreMedia
import Foundation
import Network
import ReplayKit

/// iOS 系統螢幕廣播音訊轉發擴充套件（Broadcast Upload Extension）：
/// - 嚴格遵守 iOS Extension 50 MB 記憶體上限：完全不載入任何 ASR / LLM 模型，僅做超輕量音訊擷取與轉發
/// - 僅處理 `RPSampleBufferType.audioApp`（手機內部 App 聲音），忽略視訊幀與麥克風，大幅降低耗電與記憶體
/// - 將各種系統格式（Big-Endian / Little-Endian Int16 / Int32 / Float32、單／雙聲道、44.1k/48kHz）
///   即時轉為 16 kHz Mono Float32 PCM，透過本機迴環 `127.0.0.1:41928`（不連外網、免 App Group 權限）串流至主 App
final class SampleHandler: RPBroadcastSampleHandler {

    private static let loopbackPort: UInt16 = 41928
    private static let packetMagic: UInt32 = 0x4F425331 // "OBS1"
    private static let targetSampleRate: Double = 16000.0
    private static let maxPendingSends = 10

    private let workQueue = DispatchQueue(label: "com.chenchihwentw.airtrans.broadcast.audio", qos: .userInitiated)
    private var connection: NWConnection?
    private var isConnected = false
    private var isConnecting = false
    private var isFinished = false
    private var pendingSends = 0
    private var lastConnectAttemptUptime: TimeInterval = 0

    // 跨緩衝區線性重採樣狀態（避免封包邊界產生爆音）
    private var resamplePhase: Double = 0.0
    private var previousSample: Float = 0.0
    private var hasPreviousSample = false
    private var lastInputRate: Double = 0.0

    // 累積約 ~64ms（1024 samples @ 16kHz）再封包送出，減少小封包 syscall 開銷
    private var pcmAccumulator: [Float] = []
    private let chunkTargetSamples = 1024

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        workQueue.async { [weak self] in
            guard let self else { return }
            self.isFinished = false
            self.resetResamplerLocked()
            self.pcmAccumulator.removeAll(keepingCapacity: true)
            self.pcmAccumulator.reserveCapacity(self.chunkTargetSamples * 2)
            self.connectIfNeededLocked(force: true)
        }
    }

    override func broadcastPaused() {
        workQueue.async { [weak self] in
            self?.pcmAccumulator.removeAll(keepingCapacity: true)
        }
    }

    override func broadcastResumed() {
        workQueue.async { [weak self] in
            self?.connectIfNeededLocked(force: false)
        }
    }

    override func broadcastFinished() {
        workQueue.async { [weak self] in
            guard let self else { return }
            self.isFinished = true
            self.pcmAccumulator.removeAll(keepingCapacity: false)
            self.teardownConnectionLocked()
        }
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        // 僅取 App 內部聲音（YouTube / 影片 / 網頁音訊），忽略視訊影格與麥克風以壓低記憶體與耗電
        guard sampleBufferType == .audioApp else { return }
        guard CMSampleBufferDataIsReady(sampleBuffer),
              let monoSamples = Self.extractMonoFloat32(from: sampleBuffer),
              !monoSamples.samples.isEmpty else {
            return
        }

        workQueue.async { [weak self] in
            guard let self, !self.isFinished else { return }
            self.connectIfNeededLocked(force: false)

            let resampled = self.resampleTo16kLocked(
                samples: monoSamples.samples,
                inputSampleRate: monoSamples.sampleRate
            )
            guard !resampled.isEmpty else { return }
            self.pcmAccumulator.append(contentsOf: resampled)

            while self.pcmAccumulator.count >= self.chunkTargetSamples {
                let chunk = Array(self.pcmAccumulator.prefix(self.chunkTargetSamples))
                self.pcmAccumulator.removeFirst(self.chunkTargetSamples)
                self.sendChunkLocked(chunk)
            }
        }
    }

    // MARK: - 本機 Loopback TCP 連線管理（純本機 127.0.0.1，不經過任何外部網路）

    private func connectIfNeededLocked(force: Bool) {
        guard !isFinished else { return }
        if isConnected || isConnecting { return }

        let now = ProcessInfo.processInfo.systemUptime
        if !force && (now - lastConnectAttemptUptime) < 0.75 {
            return
        }
        lastConnectAttemptUptime = now
        teardownConnectionLocked()

        guard let port = NWEndpoint.Port(rawValue: Self.loopbackPort) else { return }
        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.noDelay = true
        let params = NWParameters(tls: nil, tcp: tcpOptions)
        let conn = NWConnection(host: .ipv4(.loopback), port: port, using: params)
        isConnecting = true
        connection = conn

        conn.stateUpdateHandler = { [weak self, weak conn] state in
            guard let self, let conn, self.connection === conn else { return }
            switch state {
            case .ready:
                self.isConnecting = false
                self.isConnected = true
                self.pendingSends = 0
            case .failed, .cancelled:
                self.isConnecting = false
                self.isConnected = false
                self.pendingSends = 0
                if self.connection === conn {
                    self.connection = nil
                }
            case .waiting:
                self.isConnected = false
            default:
                break
            }
        }
        conn.start(queue: workQueue)
    }

    private func teardownConnectionLocked() {
        isConnected = false
        isConnecting = false
        pendingSends = 0
        connection?.stateUpdateHandler = nil
        connection?.cancel()
        connection = nil
    }

    private func sendChunkLocked(_ samples: [Float]) {
        guard isConnected, let conn = connection else { return }
        // 若主 App 暫時忙線導致待送佇列積壓，主動丟棄舊音訊包避免記憶體飆升觸發 50 MB Jetsam
        guard pendingSends < Self.maxPendingSends else { return }

        let count = UInt32(samples.count)
        var data = Data(capacity: 8 + samples.count * MemoryLayout<Float>.size)
        var magicLE = Self.packetMagic.littleEndian
        var countLE = count.littleEndian
        withUnsafeBytes(of: &magicLE) { data.append(contentsOf: $0) }
        withUnsafeBytes(of: &countLE) { data.append(contentsOf: $0) }
        samples.withUnsafeBytes { raw in
            data.append(contentsOf: raw)
        }

        pendingSends += 1
        conn.send(content: data, completion: .contentProcessed { [weak self, weak conn] error in
            guard let self else { return }
            if self.pendingSends > 0 {
                self.pendingSends -= 1
            }
            if error != nil, let conn, self.connection === conn {
                self.teardownConnectionLocked()
            }
        })
    }

    // MARK: - PCM 解析與線性重採樣至 16 kHz Mono Float32

    private struct ExtractedMonoAudio {
        let samples: [Float]
        let sampleRate: Double
    }

    private static func extractMonoFloat32(from sampleBuffer: CMSampleBuffer) -> ExtractedMonoAudio? {
        guard let formatDesc = CMSampleBufferGetFormatDescription(sampleBuffer),
              let asbdPtr = CMAudioFormatDescriptionGetStreamBasicDescription(formatDesc) else {
            return nil
        }
        let asbd = asbdPtr.pointee
        guard asbd.mFormatID == kAudioFormatLinearPCM,
              asbd.mSampleRate > 0,
              asbd.mChannelsPerFrame > 0 else {
            return nil
        }

        let numFrames = CMSampleBufferGetNumSamples(sampleBuffer)
        guard numFrames > 0 else { return nil }

        let channels = Int(asbd.mChannelsPerFrame)
        let isNonInterleaved = (asbd.mFormatFlags & kAudioFormatFlagIsNonInterleaved) != 0
        let isFloat = (asbd.mFormatFlags & kAudioFormatFlagIsFloat) != 0
        let isSignedInt = (asbd.mFormatFlags & kAudioFormatFlagIsSignedInteger) != 0
        let isBigEndian = (asbd.mFormatFlags & kAudioFormatFlagIsBigEndian) != 0
        let bitsPerChannel = Int(asbd.mBitsPerChannel)

        var listSizeNeeded = 0
        CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: &listSizeNeeded,
            bufferListOut: nil,
            bufferListSize: 0,
            blockBufferAllocator: nil,
            blockBufferMemoryAllocator: nil,
            flags: 0,
            blockBufferOut: nil
        )
        guard listSizeNeeded > 0 else { return nil }

        let rawListPtr = UnsafeMutableRawPointer.allocate(
            byteCount: listSizeNeeded,
            alignment: MemoryLayout<AudioBufferList>.alignment
        )
        defer { rawListPtr.deallocate() }

        let audioBufferListPtr = rawListPtr.assumingMemoryBound(to: AudioBufferList.self)
        var blockBuffer: CMBlockBuffer?
        let status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: nil,
            bufferListOut: audioBufferListPtr,
            bufferListSize: listSizeNeeded,
            blockBufferAllocator: kCFAllocatorDefault,
            blockBufferMemoryAllocator: kCFAllocatorDefault,
            flags: kCMSampleBufferFlag_AudioBufferList_Assure16ByteAlignment,
            blockBufferOut: &blockBuffer
        )
        guard status == noErr else { return nil }

        let buffers = UnsafeMutableAudioBufferListPointer(audioBufferListPtr)
        guard !buffers.isEmpty else { return nil }

        var mono = [Float](repeating: 0, count: numFrames)

        if isNonInterleaved {
            let activeBuffers = min(buffers.count, channels)
            guard activeBuffers > 0 else { return nil }
            let invCh = 1.0 / Float(activeBuffers)

            for ch in 0..<activeBuffers {
                let buf = buffers[ch]
                guard let mData = buf.mData, buf.mDataByteSize > 0 else { continue }
                let byteCount = Int(buf.mDataByteSize)
                if isFloat && bitsPerChannel == 32 {
                    let count = min(numFrames, byteCount / 4)
                    if isBigEndian {
                        let ptr = mData.assumingMemoryBound(to: UInt32.self)
                        for i in 0..<count {
                            mono[i] += Float(bitPattern: UInt32(bigEndian: ptr[i])) * invCh
                        }
                    } else {
                        let ptr = mData.assumingMemoryBound(to: Float.self)
                        for i in 0..<count {
                            mono[i] += ptr[i] * invCh
                        }
                    }
                } else if isSignedInt && bitsPerChannel == 16 {
                    let count = min(numFrames, byteCount / 2)
                    let ptr = mData.assumingMemoryBound(to: Int16.self)
                    let scale = invCh / 32768.0
                    for i in 0..<count {
                        let raw = isBigEndian ? Int16(bigEndian: ptr[i]) : Int16(littleEndian: ptr[i])
                        mono[i] += Float(raw) * scale
                    }
                } else if isSignedInt && bitsPerChannel == 32 {
                    let count = min(numFrames, byteCount / 4)
                    let ptr = mData.assumingMemoryBound(to: Int32.self)
                    let scale = invCh / 2147483648.0
                    for i in 0..<count {
                        let raw = isBigEndian ? Int32(bigEndian: ptr[i]) : Int32(littleEndian: ptr[i])
                        mono[i] += Float(raw) * scale
                    }
                } else {
                    return nil
                }
            }
        } else {
            let buf = buffers[0]
            guard let mData = buf.mData, buf.mDataByteSize > 0 else { return nil }
            let byteCount = Int(buf.mDataByteSize)
            let invCh = 1.0 / Float(channels)

            if isFloat && bitsPerChannel == 32 {
                let totalSamples = byteCount / 4
                let frames = min(numFrames, totalSamples / channels)
                if isBigEndian {
                    let ptr = mData.assumingMemoryBound(to: UInt32.self)
                    for i in 0..<frames {
                        var sum: Float = 0
                        let base = i * channels
                        for ch in 0..<channels {
                            sum += Float(bitPattern: UInt32(bigEndian: ptr[base + ch]))
                        }
                        mono[i] = sum * invCh
                    }
                } else {
                    let ptr = mData.assumingMemoryBound(to: Float.self)
                    for i in 0..<frames {
                        var sum: Float = 0
                        let base = i * channels
                        for ch in 0..<channels {
                            sum += ptr[base + ch]
                        }
                        mono[i] = sum * invCh
                    }
                }
            } else if isSignedInt && bitsPerChannel == 16 {
                let totalSamples = byteCount / 2
                let frames = min(numFrames, totalSamples / channels)
                let ptr = mData.assumingMemoryBound(to: Int16.self)
                let scale = invCh / 32768.0
                for i in 0..<frames {
                    var sum: Float = 0
                    let base = i * channels
                    for ch in 0..<channels {
                        let raw = isBigEndian ? Int16(bigEndian: ptr[base + ch]) : Int16(littleEndian: ptr[base + ch])
                        sum += Float(raw)
                    }
                    mono[i] = sum * scale
                }
            } else if isSignedInt && bitsPerChannel == 32 {
                let totalSamples = byteCount / 4
                let frames = min(numFrames, totalSamples / channels)
                let ptr = mData.assumingMemoryBound(to: Int32.self)
                let scale = invCh / 2147483648.0
                for i in 0..<frames {
                    var sum: Float = 0
                    let base = i * channels
                    for ch in 0..<channels {
                        let raw = isBigEndian ? Int32(bigEndian: ptr[base + ch]) : Int32(littleEndian: ptr[base + ch])
                        sum += Float(raw)
                    }
                    mono[i] = sum * scale
                }
            } else {
                return nil
            }
        }

        return ExtractedMonoAudio(samples: mono, sampleRate: asbd.mSampleRate)
    }

    private func resetResamplerLocked() {
        resamplePhase = 0.0
        previousSample = 0.0
        hasPreviousSample = false
        lastInputRate = 0.0
    }

    private func resampleTo16kLocked(samples: [Float], inputSampleRate: Double) -> [Float] {
        guard !samples.isEmpty, inputSampleRate > 0 else { return [] }
        if abs(inputSampleRate - Self.targetSampleRate) < 1.0 {
            return samples
        }
        if abs(inputSampleRate - lastInputRate) > 1.0 {
            resetResamplerLocked()
            lastInputRate = inputSampleRate
        }

        let step = inputSampleRate / Self.targetSampleRate
        let count = samples.count
        var output: [Float] = []
        output.reserveCapacity(Int(Double(count) / step) + 2)

        var pos = resamplePhase
        while pos < Double(count) {
            let idx = Int(floor(pos))
            let frac = Float(pos - Double(idx))
            let s0: Float
            let s1: Float
            if idx < 0 {
                s0 = hasPreviousSample ? previousSample : samples[0]
                s1 = samples[0]
            } else if idx + 1 < count {
                s0 = samples[idx]
                s1 = samples[idx + 1]
            } else {
                s0 = samples[count - 1]
                s1 = samples[count - 1]
            }
            output.append(s0 + (s1 - s0) * frac)
            pos += step
        }

        resamplePhase = pos - Double(count)
        previousSample = samples[count - 1]
        hasPreviousSample = true
        return output
    }
}
