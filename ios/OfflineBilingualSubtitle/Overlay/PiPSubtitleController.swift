import AVFoundation
import AVKit
import CoreMedia
import CoreVideo
import Foundation
import ReplayKit
import SwiftUI
import UIKit

/// 畫中畫（PiP）浮窗單句資料
struct PiPSubtitleItem: Equatable {
    let id: Int64
    let source: String
    let translation: String
    let isRecordOnly: Bool
    let isTranslating: Bool
}

/// 畫中畫（PiP）浮窗完整顯示快照（與 Android 懸浮字幕一致：保留近期多句、僅譯模式徹底隱藏原文、跟隨 App 語言）
struct PiPSubtitleSnapshot: Equatable {
    var modeLabel: String = ""
    var items: [PiPSubtitleItem] = []
    var draftText: String = ""
    var isRecordOnly: Bool = false
    var isBroadcastConnected: Bool = false
    var translationOnly: Bool = false
    var captionSize: CaptionSize = .small
    var freeRemainingSeconds: Int? = nil
    var freeLimitReached: Bool = false
    var bilingualBadge: String = "雙語"
    var translationOnlyBadge: String = "僅譯"
    var waitingBroadcastText: String = ""
    var waitingAudioText: String = ""
    var listeningLiveText: String = ""
    var translatingText: String = ""
    var freeLimitBannerText: String = ""
}

/// 畫中畫（Picture in Picture）離線懸浮字幕控制器：
/// - 透過 Apple 官方 `AVSampleBufferDisplayLayer` + `AVPictureInPictureController` 在其他 App 上層顯示懸浮雙語／僅譯字幕條
/// - 僅在字幕變動或設定變更時繪製一張精簡影格（`1080×390`），幾乎零耗電且 100% 符合 App Store 規範
/// - 支援底部自動捲動貼齊最新句、雙語／僅譯即時切換（僅譯模式不閃出原文）、跟隨 App 介面語言與免費每日倒數顯示
@MainActor
final class PiPSubtitleController: NSObject, ObservableObject {

    @Published private(set) var isPiPSupported: Bool = AVPictureInPictureController.isPictureInPictureSupported()
    @Published private(set) var isPiPPossible: Bool = false
    @Published private(set) var isPiPActive: Bool = false

    let displayLayer = AVSampleBufferDisplayLayer()

    private var pipController: AVPictureInPictureController?
    private var possibleObservation: NSKeyValueObservation?
    private var activeObservation: NSKeyValueObservation?
    private var heartbeatTimer: Timer?
    private var lastSnapshot = PiPSubtitleSnapshot()
    private var lastRenderUptime: TimeInterval = 0
    private var autoStartEnabled = false

    private static let frameWidth = 1080
    private static let frameHeight = 390

    override init() {
        super.init()
        configureDisplayLayer()
        configurePiPController()
    }

    deinit {
        heartbeatTimer?.invalidate()
        possibleObservation?.invalidate()
        activeObservation?.invalidate()
    }

    private func configureDisplayLayer() {
        displayLayer.videoGravity = .resizeAspect
        displayLayer.backgroundColor = UIColor(red: 11 / 255.0, green: 15 / 255.0, blue: 23 / 255.0, alpha: 1.0).cgColor

        var timebase: CMTimebase?
        if CMTimebaseCreateWithSourceClock(
            allocator: kCFAllocatorDefault,
            sourceClock: CMClockGetHostTimeClock(),
            timebaseOut: &timebase
        ) == noErr, let tb = timebase {
            CMTimebaseSetTime(tb, time: CMClockGetTime(CMClockGetHostTimeClock()))
            CMTimebaseSetRate(tb, rate: 1.0)
            displayLayer.controlTimebase = tb
        }
    }

    private func configurePiPController() {
        guard AVPictureInPictureController.isPictureInPictureSupported() else {
            isPiPSupported = false
            return
        }
        let source = AVPictureInPictureController.ContentSource(
            sampleBufferDisplayLayer: displayLayer,
            playbackDelegate: self
        )
        let controller = AVPictureInPictureController(contentSource: source)
        controller.delegate = self
        controller.requiresLinearPlayback = true
        controller.canStartPictureInPictureAutomaticallyFromInline = false
        pipController = controller

        possibleObservation = controller.observe(\.isPictureInPicturePossible, options: [.initial, .new]) { [weak self] ctrl, _ in
            let possible = ctrl.isPictureInPicturePossible
            Task { @MainActor in
                self?.isPiPPossible = possible
            }
        }
        activeObservation = controller.observe(\.isPictureInPictureActive, options: [.initial, .new]) { [weak self] ctrl, _ in
            let active = ctrl.isPictureInPictureActive
            Task { @MainActor in
                self?.isPiPActive = active
            }
        }
    }

    func setAutoStartOnBackground(_ enabled: Bool) {
        autoStartEnabled = enabled
        pipController?.canStartPictureInPictureAutomaticallyFromInline = enabled
        if enabled {
            pushCurrentFrame(force: true)
            startHeartbeatIfNeeded()
        } else {
            stopHeartbeat()
            stopPiP()
        }
    }

    func startPiP() {
        guard let controller = pipController else { return }
        pushCurrentFrame(force: true)
        startHeartbeatIfNeeded()
        if !controller.isPictureInPictureActive {
            // 延遲極短瞬間確保首幀已進入 displayLayer，使系統判定 isPictureInPicturePossible = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) { [weak self] in
                guard let self, let ctrl = self.pipController, !ctrl.isPictureInPictureActive else { return }
                ctrl.startPictureInPicture()
            }
        }
    }

    func stopPiP() {
        guard let controller = pipController, controller.isPictureInPictureActive else { return }
        controller.stopPictureInPicture()
    }

    func update(snapshot: PiPSubtitleSnapshot) {
        let changed = snapshot != lastSnapshot
        lastSnapshot = snapshot
        if changed && (isPiPActive || autoStartEnabled) {
            pushCurrentFrame(force: true)
        }
    }

    func ensureInitialFrameRendered() {
        pushCurrentFrame(force: true)
    }

    // MARK: - 心跳保活與影格繪製

    private func startHeartbeatIfNeeded() {
        guard heartbeatTimer == nil else { return }
        heartbeatTimer = Timer.scheduledTimer(withTimeInterval: 2.0, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                if self.isPiPActive || self.autoStartEnabled {
                    let elapsed = ProcessInfo.processInfo.systemUptime - self.lastRenderUptime
                    if elapsed >= 1.8 {
                        self.pushCurrentFrame(force: false)
                    }
                }
            }
        }
    }

    private func stopHeartbeat() {
        heartbeatTimer?.invalidate()
        heartbeatTimer = nil
    }

    private func pushCurrentFrame(force: Bool) {
        if !force && displayLayer.status == .rendering && !isPiPActive && !autoStartEnabled {
            return
        }
        if displayLayer.status == .failed {
            displayLayer.flush()
        }
        guard let pixelBuffer = renderPixelBuffer(for: lastSnapshot),
              let sampleBuffer = makeSampleBuffer(from: pixelBuffer) else {
            return
        }
        displayLayer.enqueue(sampleBuffer)
        lastRenderUptime = ProcessInfo.processInfo.systemUptime
    }

    private func makeSampleBuffer(from pixelBuffer: CVPixelBuffer) -> CMSampleBuffer? {
        var formatDesc: CMVideoFormatDescription?
        let descStatus = CMVideoFormatDescriptionCreateForImageBuffer(
            allocator: kCFAllocatorDefault,
            imageBuffer: pixelBuffer,
            formatDescriptionOut: &formatDesc
        )
        guard descStatus == noErr, let formatDescription = formatDesc else { return nil }

        let now = CMClockGetTime(CMClockGetHostTimeClock())
        var timing = CMSampleTimingInfo(
            duration: CMTime(value: 1, timescale: 2),
            presentationTimeStamp: now,
            decodeTimeStamp: .invalid
        )

        var sampleBuffer: CMSampleBuffer?
        let status = CMSampleBufferCreateReadyWithImageBuffer(
            allocator: kCFAllocatorDefault,
            imageBuffer: pixelBuffer,
            formatDescription: formatDescription,
            sampleTiming: &timing,
            sampleBufferOut: &sampleBuffer
        )
        guard status == noErr, let buffer = sampleBuffer else { return nil }

        if let attachments = CMSampleBufferGetSampleAttachmentsArray(buffer, createIfNecessary: true),
           CFArrayGetCount(attachments) > 0 {
            let dict = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
            CFDictionarySetValue(
                dict,
                Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                Unmanaged.passUnretained(kCFBooleanTrue).toOpaque()
            )
        }
        return buffer
    }

    private func renderPixelBuffer(for snap: PiPSubtitleSnapshot) -> CVPixelBuffer? {
        let width = Self.frameWidth
        let height = Self.frameHeight
        let attrs: [CFString: Any] = [
            kCVPixelBufferCGImageCompatibilityKey: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey: true,
            kCVPixelBufferIOSurfacePropertiesKey: [:]
        ]

        var pixelBufferOut: CVPixelBuffer?
        let status = CVPixelBufferCreate(
            kCFAllocatorDefault,
            width,
            height,
            kCVPixelFormatType_32BGRA,
            attrs as CFDictionary,
            &pixelBufferOut
        )
        guard status == kCVReturnSuccess, let pixelBuffer = pixelBufferOut else { return nil }

        CVPixelBufferLockBaseAddress(pixelBuffer, [])
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, []) }

        guard let baseAddress = CVPixelBufferGetBaseAddress(pixelBuffer) else { return nil }
        let bytesPerRow = CVPixelBufferGetBytesPerRow(pixelBuffer)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue

        guard let ctx = CGContext(
            data: baseAddress,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }

        // 翻轉座標系為 UIKit 左上角原點，方便使用 NSAttributedString 直接排版文字
        ctx.translateBy(x: 0, y: CGFloat(height))
        ctx.scaleBy(x: 1, y: -1)

        UIGraphicsPushContext(ctx)
        defer { UIGraphicsPopContext() }

        let bounds = CGRect(x: 0, y: 0, width: width, height: height)

        // 背景底色與外框
        UIColor(red: 11 / 255.0, green: 15 / 255.0, blue: 23 / 255.0, alpha: 1.0).setFill()
        UIRectFill(bounds)

        let borderRect = bounds.insetBy(dx: 4, dy: 4)
        let borderPath = UIBezierPath(roundedRect: borderRect, cornerRadius: 22)
        UIColor(red: 56 / 255.0, green: 189 / 255.0, blue: 248 / 255.0, alpha: 0.42).setStroke()
        borderPath.lineWidth = 3
        borderPath.stroke()

        // 頂部狀態列（左：連線綠點 + 語言模式 + 免費剩餘時間；右：雙語 / 僅譯 標籤）
        let headerY: CGFloat = 18
        let horizontalPad: CGFloat = 28

        let dotColor = snap.isBroadcastConnected
            ? UIColor(red: 74 / 255.0, green: 222 / 255.0, blue: 128 / 255.0, alpha: 1.0)
            : UIColor(red: 251 / 255.0, green: 191 / 255.0, blue: 36 / 255.0, alpha: 1.0)
        dotColor.setFill()
        UIBezierPath(ovalIn: CGRect(x: horizontalPad, y: headerY + 8, width: 12, height: 12)).fill()

        var leftHeader = snap.modeLabel
        if let rem = snap.freeRemainingSeconds {
            leftHeader += String(format: " · %02d:%02d", rem / 60, rem % 60)
        }
        let headerFont = UIFont.systemFont(ofSize: 22, weight: .semibold)
        let leftHeaderAttr: [NSAttributedString.Key: Any] = [
            .font: headerFont,
            .foregroundColor: UIColor(red: 148 / 255.0, green: 163 / 255.0, blue: 184 / 255.0, alpha: 1.0)
        ]
        (leftHeader as NSString).draw(
            in: CGRect(x: horizontalPad + 22, y: headerY, width: CGFloat(width) - 240, height: 32),
            withAttributes: leftHeaderAttr
        )

        if !snap.isRecordOnly {
            let modePillText = snap.translationOnly ? snap.translationOnlyBadge : snap.bilingualBadge
            let pillAttr: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 20, weight: .bold),
                .foregroundColor: UIColor(red: 125 / 255.0, green: 211 / 255.0, blue: 252 / 255.0, alpha: 1.0)
            ]
            let pillSize = (modePillText as NSString).size(withAttributes: pillAttr)
            let pillRect = CGRect(
                x: CGFloat(width) - horizontalPad - pillSize.width - 24,
                y: headerY - 2,
                width: pillSize.width + 24,
                height: 32
            )
            UIColor(red: 30 / 255.0, green: 41 / 255.0, blue: 59 / 255.0, alpha: 0.9).setFill()
            UIBezierPath(roundedRect: pillRect, cornerRadius: 10).fill()
            (modePillText as NSString).draw(
                at: CGPoint(x: pillRect.minX + 12, y: pillRect.minY + 3),
                withAttributes: pillAttr
            )
        }

        // 頂部分隔線
        UIColor(red: 148 / 255.0, green: 163 / 255.0, blue: 184 / 255.0, alpha: 0.16).setFill()
        UIRectFill(CGRect(x: horizontalPad, y: 58, width: CGFloat(width) - horizontalPad * 2, height: 1.5))

        // 主字幕內容區（固定由最新句貼齊底部，超長時自動向上推移舊句）
        let contentRect = CGRect(
            x: horizontalPad,
            y: 68,
            width: CGFloat(width) - horizontalPad * 2,
            height: CGFloat(height) - 86
        )

        let feed = buildSubtitleAttributedString(for: snap)
        let measured = feed.boundingRect(
            with: CGSize(width: contentRect.width, height: .greatestFiniteMagnitude),
            options: [.usesLineFragmentOrigin, .usesFontLeading],
            context: nil
        )
        let drawHeight = ceil(measured.height)

        ctx.saveGState()
        ctx.clip(to: contentRect)
        let drawY: CGFloat
        if drawHeight > contentRect.height {
            drawY = contentRect.maxY - drawHeight
        } else {
            drawY = contentRect.minY
        }
        feed.draw(
            with: CGRect(x: contentRect.minX, y: drawY, width: contentRect.width, height: max(drawHeight, contentRect.height)),
            options: [.usesLineFragmentOrigin, .usesFontLeading],
            context: nil
        )
        ctx.restoreGState()

        return pixelBuffer
    }

    private func buildSubtitleAttributedString(for snap: PiPSubtitleSnapshot) -> NSAttributedString {
        let baseSize: CGFloat = switch snap.captionSize {
        case .small: 33
        case .medium: 39
        case .large: 45
        }
        let subSize: CGFloat = round(baseSize * 0.80)

        let paragraph = NSMutableParagraphStyle()
        paragraph.lineSpacing = 5
        paragraph.lineBreakMode = .byWordWrapping

        let builder = NSMutableAttributedString()

        func append(_ text: String, size: CGFloat, weight: UIFont.Weight, color: UIColor, italic: Bool = false) {
            guard !text.isEmpty else { return }
            let font: UIFont
            if italic {
                font = UIFont.italicSystemFont(ofSize: size)
            } else {
                font = UIFont.systemFont(ofSize: size, weight: weight)
            }
            builder.append(NSAttributedString(
                string: text,
                attributes: [
                    .font: font,
                    .foregroundColor: color,
                    .paragraphStyle: paragraph
                ]
            ))
        }

        let recentItems = Array(snap.items.suffix(6))
        let draft = snap.draftText.trimmingCharacters(in: .whitespacesAndNewlines)

        if recentItems.isEmpty && draft.isEmpty && !snap.freeLimitReached {
            let placeholder = snap.isBroadcastConnected ? snap.waitingAudioText : snap.waitingBroadcastText
            append(
                placeholder,
                size: subSize,
                weight: .regular,
                color: UIColor(red: 148 / 255.0, green: 163 / 255.0, blue: 184 / 255.0, alpha: 1.0)
            )
            return builder
        }

        let lastIdx = recentItems.indices.last
        var blockCount = 0
        var hasPendingTranslationInTransOnly = false

        for (idx, item) in recentItems.enumerated() {
            let isNewest = (idx == lastIdx)
            let srcColor = isNewest
                ? UIColor(red: 241 / 255.0, green: 245 / 255.0, blue: 249 / 255.0, alpha: 1.0)
                : UIColor(red: 148 / 255.0, green: 163 / 255.0, blue: 184 / 255.0, alpha: 0.9)
            let transColor = isNewest
                ? UIColor(red: 125 / 255.0, green: 211 / 255.0, blue: 252 / 255.0, alpha: 1.0)
                : UIColor(red: 91 / 255.0, green: 181 / 255.0, blue: 229 / 255.0, alpha: 0.92)

            if snap.isRecordOnly || item.isRecordOnly {
                if !item.source.isEmpty {
                    if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
                    append(item.source, size: baseSize, weight: isNewest ? .bold : .medium, color: srcColor)
                    blockCount += 1
                }
            } else if snap.translationOnly {
                if !item.translation.isEmpty {
                    if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
                    let line = item.isTranslating ? "\(item.translation) ▍" : item.translation
                    append(line, size: baseSize, weight: .bold, color: transColor)
                    blockCount += 1
                } else if item.isTranslating {
                    hasPendingTranslationInTransOnly = true
                }
            } else {
                if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
                if !item.source.isEmpty {
                    append(item.source, size: subSize, weight: .regular, color: srcColor)
                }
                if !item.translation.isEmpty {
                    append("\n", size: subSize * 0.35, weight: .regular, color: .clear)
                    let line = item.isTranslating ? "\(item.translation) ▍" : item.translation
                    append(line, size: baseSize, weight: .bold, color: transColor)
                } else if item.isTranslating {
                    append("\n", size: subSize * 0.35, weight: .regular, color: .clear)
                    append(
                        snap.translatingText,
                        size: subSize,
                        weight: .regular,
                        color: UIColor(red: 125 / 255.0, green: 147 / 255.0, blue: 172 / 255.0, alpha: 1.0),
                        italic: true
                    )
                }
                blockCount += 1
            }
        }

        if snap.translationOnly && !snap.isRecordOnly {
            if hasPendingTranslationInTransOnly {
                if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
                append(
                    "… \(snap.translatingText)",
                    size: subSize,
                    weight: .regular,
                    color: UIColor(red: 148 / 255.0, green: 163 / 255.0, blue: 184 / 255.0, alpha: 1.0),
                    italic: true
                )
                blockCount += 1
            } else if !draft.isEmpty {
                if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
                append(
                    "● \(snap.listeningLiveText)",
                    size: subSize,
                    weight: .regular,
                    color: UIColor(red: 148 / 255.0, green: 163 / 255.0, blue: 184 / 255.0, alpha: 1.0),
                    italic: true
                )
                blockCount += 1
            }
        } else if !draft.isEmpty {
            if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
            append(
                "● \(draft)",
                size: subSize,
                weight: .regular,
                color: UIColor(red: 154 / 255.0, green: 164 / 255.0, blue: 178 / 255.0, alpha: 1.0),
                italic: true
            )
            blockCount += 1
        }

        if snap.freeLimitReached && !snap.freeLimitBannerText.isEmpty {
            if blockCount > 0 { append("\n\n", size: subSize * 0.45, weight: .regular, color: .clear) }
            append(
                snap.freeLimitBannerText,
                size: subSize,
                weight: .bold,
                color: UIColor(red: 253 / 255.0, green: 230 / 255.0, blue: 138 / 255.0, alpha: 1.0)
            )
        }

        return builder
    }
}

// MARK: - AVPictureInPictureControllerDelegate & PlaybackDelegate

extension PiPSubtitleController: AVPictureInPictureControllerDelegate {
    nonisolated func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        Task { @MainActor in
            self.isPiPActive = true
            self.pushCurrentFrame(force: true)
        }
    }

    nonisolated func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        Task { @MainActor in
            self.isPiPActive = false
        }
    }

    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        failedToStartPictureInPictureWithError error: Error
    ) {
        NSLog("[PiPSubtitleController] Failed to start PiP: %@", error.localizedDescription)
        Task { @MainActor in
            self.isPiPActive = false
        }
    }
}

extension PiPSubtitleController: AVPictureInPictureSampleBufferPlaybackDelegate {
    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        setPlaying playing: Bool
    ) {
        // 字幕為即時串流，保持播放狀態不暫停
    }

    nonisolated func pictureInPictureControllerTimeRangeForPlayback(
        _ pictureInPictureController: AVPictureInPictureController
    ) -> CMTimeRange {
        CMTimeRange(start: .negativeInfinity, duration: .positiveInfinity)
    }

    nonisolated func pictureInPictureControllerIsPlaybackPaused(
        _ pictureInPictureController: AVPictureInPictureController
    ) -> Bool {
        false
    }

    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        didTransitionToRenderSize newRenderSize: CMVideoDimensions
    ) {
        Task { @MainActor in
            self.pushCurrentFrame(force: true)
        }
    }

    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        skipByInterval skipInterval: CMTime,
        completion completionHandler: @escaping () -> Void
    ) {
        completionHandler()
    }
}

// MARK: - SwiftUI 承載視圖（供 AVSampleBufferDisplayLayer 與系統廣播啟動器掛載）

/// 隱藏式 PiP 圖層承載 View（保持非零尺寸與極低不透明度，符合 iOS 系統啟動畫中畫條件）
struct PiPDisplayHostView: UIViewRepresentable {
    let displayLayer: AVSampleBufferDisplayLayer
    let onMounted: () -> Void

    final class ContainerView: UIView {
        var sampleLayer: AVSampleBufferDisplayLayer?

        override func layoutSubviews() {
            super.layoutSubviews()
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            sampleLayer?.frame = bounds
            CATransaction.commit()
        }
    }

    func makeUIView(context: Context) -> ContainerView {
        let view = ContainerView(frame: CGRect(x: 0, y: 0, width: 3, height: 1))
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        view.alpha = 0.01
        view.sampleLayer = displayLayer
        displayLayer.frame = view.bounds
        if displayLayer.superlayer !== view.layer {
            displayLayer.removeFromSuperlayer()
            view.layer.addSublayer(displayLayer)
        }
        DispatchQueue.main.async {
            onMounted()
        }
        return view
    }

    func updateUIView(_ uiView: ContainerView, context: Context) {
        if displayLayer.superlayer !== uiView.layer {
            displayLayer.removeFromSuperlayer()
            uiView.layer.addSublayer(displayLayer)
        }
        displayLayer.frame = uiView.bounds
    }
}

/// 系統原生螢幕廣播啟動器（預先鎖定本 App 的 BroadcastUploadExtension，關閉麥克風只取 App 內音）
struct SystemBroadcastPickerOverlay: UIViewRepresentable {
    let preferredExtensionBundleId: String

    func makeUIView(context: Context) -> RPSystemBroadcastPickerView {
        let picker = RPSystemBroadcastPickerView(frame: CGRect(x: 0, y: 0, width: 200, height: 48))
        picker.preferredExtension = preferredExtensionBundleId
        picker.showsMicrophoneButton = false
        picker.backgroundColor = .clear
        for subview in picker.subviews {
            if let button = subview as? UIButton {
                button.setImage(nil, for: .normal)
                button.setTitle(nil, for: .normal)
                button.backgroundColor = .clear
            }
        }
        return picker
    }

    func updateUIView(_ uiView: RPSystemBroadcastPickerView, context: Context) {
        uiView.preferredExtension = preferredExtensionBundleId
        uiView.showsMicrophoneButton = false
    }
}
