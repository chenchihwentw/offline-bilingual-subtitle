import CryptoKit
import Foundation
import zlib

enum ModelDownloadStatus: Equatable {
    case idle
    case downloading(downloadedBytes: Int64, totalBytes: Int64)
    case paused(downloadedBytes: Int64, totalBytes: Int64)
    case verifying(message: String)
    case installed
    case failed(message: String)

    var progress: Double {
        switch self {
        case .downloading(let done, let total):
            guard total > 0 else { return 0 }
            return min(1.0, max(0.0, Double(done) / Double(total)))
        default:
            return 0
        }
    }
}

/// iOS 遠端模型下載管理器：
/// - 讀取遠端 `models.json`（主連結 Cloudflare R2，失敗自動切換 Hugging Face 備援）
/// - 使用 `URLSessionDownloadTask` 背景下載、斷點續傳（`resumeData`）、進度條（% 與 MB / MB）
/// - 下載前安全防呆檢查剩餘空間 >= 模型大小 1.5 倍
/// - 完成後驗證大小與 SHA-256，若為 `.zip` 使用系統 `zlib` 自動解壓至 `Documents/asr/` 或 `Documents/llm/` 並刪除原壓縮檔
@MainActor
final class ModelDownloadManager: NSObject, ObservableObject {
    static let shared = ModelDownloadManager()

    @Published private(set) var catalog: [RemoteModelDescriptor] = ModelCatalogDefaults.fallbackCatalog
    @Published private(set) var isRefreshingCatalog = false
    @Published private(set) var catalogNotice: String?
    @Published private(set) var statuses: [String: ModelDownloadStatus] = [:]

    var onModelChanged: (() -> Void)?

    private struct DownloadJob {
        let descriptor: RemoteModelDescriptor
        let fileQueue: [FileDownloadSpec]
        var currentFileIndex: Int
        var completedPrefixBytes: Int64
        var totalExpectedBytes: Int64
        var currentUrlIndex: Int
        var stagedFiles: [(tempURL: URL, destURL: URL)]
    }

    private struct FileDownloadSpec {
        let relativePath: String
        let urls: [URL]
        let expectedBytes: Int64
        let sha256: String?
        let isZipArchive: Bool
    }

    private let fm = FileManager.default
    private let storage = ModelStorageManager.shared
    private var session: URLSession!
    private var activeTasks: [String: URLSessionDownloadTask] = [:]
    private var taskIdToModelId: [Int: String] = [:]
    private var activeJobs: [String: DownloadJob] = [:]

    private var cacheRoot: URL {
        let base = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let dir = base.appendingPathComponent("model_downloads", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private override init() {
        super.init()
        let sessionId = "\(Bundle.main.bundleIdentifier ?? AppConfig.bundleId).modeldownloads"
        let config = URLSessionConfiguration.background(withIdentifier: sessionId)
        config.isDiscretionary = false
        config.sessionSendsLaunchEvents = true
        config.allowsCellularAccess = true
        config.waitsForConnectivity = true
        self.session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
        refreshInstalledStatuses()
    }

    // MARK: - 遠端清單

    func fetchRemoteCatalog() async {
        isRefreshingCatalog = true
        catalogNotice = nil
        defer { isRefreshingCatalog = false }

        do {
            var request = URLRequest(url: AppConfig.remoteModelsJsonURL)
            request.timeoutInterval = 15
            request.cachePolicy = .reloadIgnoringLocalCacheData
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                throw URLError(.badServerResponse)
            }
            let manifest = try JSONDecoder().decode(RemoteModelsManifest.self, from: data)
            // iOS 內建高品質 AVSpeechSynthesizer，過濾僅供 Android 使用的 .tar.bz2 TTS 套件
            let iosModels = manifest.models.filter { $0.category == .asr || $0.category == .llm }
            if !iosModels.isEmpty {
                catalog = iosModels
            }
        } catch {
            catalogNotice = String(
                localized: "model.catalog_fallback_notice",
                defaultValue: "使用內建模型清單（離線或遠端清單尚未發佈）"
            )
        }
        refreshInstalledStatuses()
    }

    func isModelInstalled(_ descriptor: RemoteModelDescriptor) -> Bool {
        let dir = storage.documentsDir.appendingPathComponent(descriptor.installSubdir, isDirectory: true)
        if let files = descriptor.files, !files.isEmpty {
            return files.allSatisfy { f in
                let target = dir.appendingPathComponent(f.relativePath)
                return storage.fileSize(of: target) > 0
            }
        }
        guard let fileName = descriptor.targetFileName else {
            let items = (try? fm.contentsOfDirectory(atPath: dir.path)) ?? []
            return !items.isEmpty
        }
        let target = dir.appendingPathComponent(fileName)
        return storage.fileSize(of: target) > 0
    }

    func refreshInstalledStatuses() {
        for item in catalog {
            if case .downloading = statuses[item.id] { continue }
            if case .verifying = statuses[item.id] { continue }

            if isModelInstalled(item) {
                statuses[item.id] = .installed
            } else if fm.fileExists(atPath: resumeDataURL(for: item.id).path) {
                if case .paused = statuses[item.id] {
                    continue
                }
                statuses[item.id] = .paused(downloadedBytes: 0, totalBytes: item.sizeBytes)
            } else {
                statuses[item.id] = .idle
            }
        }
    }

    // MARK: - 下載、暫停、續傳與刪除

    func startOrResumeDownload(_ descriptor: RemoteModelDescriptor) {
        guard activeTasks[descriptor.id] == nil else { return }

        // 下載前安全防呆：剩餘儲存空間必須 >= 模型大小的 1.5 倍
        let requiredFree = Int64(Double(descriptor.sizeBytes) * 1.5)
        let available = availableDiskSpaceBytes()
        if descriptor.sizeBytes > 0 && available > 0 && available < requiredFree {
            let needMB = requiredFree / (1024 * 1024)
            let availMB = available / (1024 * 1024)
            statuses[descriptor.id] = .failed(
                message: "儲存空間不足：需要約 \(needMB) MB（含解壓緩衝），目前可用 \(availMB) MB"
            )
            return
        }

        let specs = buildFileSpecs(for: descriptor)
        guard !specs.isEmpty else {
            statuses[descriptor.id] = .failed(message: "無有效的模型下載連結")
            return
        }

        let totalExpected = max(descriptor.sizeBytes, specs.reduce(0) { $0 + $1.expectedBytes })
        var job = DownloadJob(
            descriptor: descriptor,
            fileQueue: specs,
            currentFileIndex: 0,
            completedPrefixBytes: 0,
            totalExpectedBytes: totalExpected,
            currentUrlIndex: 0,
            stagedFiles: []
        )

        // 若多檔案模型有部分檔案已存在且非空，直接跳過
        let installDir = storage.documentsDir.appendingPathComponent(descriptor.installSubdir, isDirectory: true)
        try? fm.createDirectory(at: installDir, withIntermediateDirectories: true)
        if specs.count > 1 {
            while job.currentFileIndex < specs.count {
                let spec = specs[job.currentFileIndex]
                let dest = installDir.appendingPathComponent(spec.relativePath)
                let existingSize = storage.fileSize(of: dest)
                if existingSize > 0 && (spec.sha256 == nil || spec.sha256?.isEmpty == true) {
                    job.completedPrefixBytes += existingSize
                    job.currentFileIndex += 1
                } else {
                    break
                }
            }
        }

        if job.currentFileIndex >= specs.count {
            statuses[descriptor.id] = .installed
            onModelChanged?()
            return
        }

        activeJobs[descriptor.id] = job
        startCurrentFileTask(for: descriptor.id)
    }

    func pauseDownload(modelId: String) {
        guard let task = activeTasks.removeValue(forKey: modelId) else { return }
        let savedBytes: Int64
        let totalBytes: Int64
        if case .downloading(let done, let total) = statuses[modelId] {
            savedBytes = done
            totalBytes = total
        } else {
            savedBytes = 0
            totalBytes = activeJobs[modelId]?.totalExpectedBytes ?? 0
        }
        taskIdToModelId.removeValue(forKey: task.taskIdentifier)
        task.cancel { [weak self] data in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if let data {
                    try? data.write(to: self.resumeDataURL(for: modelId), options: .atomic)
                }
                self.statuses[modelId] = .paused(downloadedBytes: savedBytes, totalBytes: totalBytes)
            }
        }
    }

    func deleteInstalledModel(_ descriptor: RemoteModelDescriptor) {
        pauseDownload(modelId: descriptor.id)
        activeJobs.removeValue(forKey: descriptor.id)
        try? fm.removeItem(at: resumeDataURL(for: descriptor.id))
        try? fm.removeItem(at: stagingDir(for: descriptor.id))

        let installDir = storage.documentsDir.appendingPathComponent(descriptor.installSubdir, isDirectory: true)
        if let files = descriptor.files, !files.isEmpty {
            for f in files {
                try? fm.removeItem(at: installDir.appendingPathComponent(f.relativePath))
            }
        } else if let targetName = descriptor.targetFileName {
            try? fm.removeItem(at: installDir.appendingPathComponent(targetName))
        }
        statuses[descriptor.id] = .idle
        onModelChanged?()
    }

    // MARK: - 內部下載流程

    private func startCurrentFileTask(for modelId: String) {
        guard let job = activeJobs[modelId],
              job.currentFileIndex < job.fileQueue.count else { return }
        let spec = job.fileQueue[job.currentFileIndex]
        guard job.currentUrlIndex < spec.urls.count else {
            activeJobs.removeValue(forKey: modelId)
            statuses[modelId] = .failed(message: "下載失敗，請檢查網路後重試")
            return
        }

        let resumeURL = resumeDataURL(for: modelId)
        let task: URLSessionDownloadTask
        if let resumeData = try? Data(contentsOf: resumeURL), !resumeData.isEmpty {
            try? fm.removeItem(at: resumeURL)
            task = session.downloadTask(withResumeData: resumeData)
        } else {
            let url = spec.urls[job.currentUrlIndex]
            task = session.downloadTask(with: url)
        }

        activeTasks[modelId] = task
        taskIdToModelId[task.taskIdentifier] = modelId
        statuses[modelId] = .downloading(
            downloadedBytes: job.completedPrefixBytes,
            totalBytes: job.totalExpectedBytes
        )
        task.resume()
    }

    private func buildFileSpecs(for descriptor: RemoteModelDescriptor) -> [FileDownloadSpec] {
        if let files = descriptor.files, !files.isEmpty {
            return files.compactMap { f in
                let urls = candidateURLs(primary: f.url, fallback: f.fallbackUrl)
                guard !urls.isEmpty else { return nil }
                return FileDownloadSpec(
                    relativePath: f.relativePath,
                    urls: urls,
                    expectedBytes: f.sizeBytes,
                    sha256: f.sha256,
                    isZipArchive: false
                )
            }
        }
        let urls = candidateURLs(primary: descriptor.url, fallback: descriptor.fallbackUrl)
        guard !urls.isEmpty else { return [] }
        let isZip = descriptor.archiveType?.lowercased() == "zip"
            || (descriptor.url?.lowercased().hasSuffix(".zip") ?? false)
        let name = descriptor.targetFileName ?? "\(descriptor.id).bin"
        return [
            FileDownloadSpec(
                relativePath: name,
                urls: urls,
                expectedBytes: descriptor.sizeBytes,
                sha256: descriptor.sha256,
                isZipArchive: isZip
            )
        ]
    }

    private func candidateURLs(primary: String?, fallback: String?) -> [URL] {
        var result: [URL] = []
        if let p = primary, !p.isEmpty, !p.contains("r2.example.com"), let u = URL(string: p) {
            result.append(u)
        }
        if let f = fallback, !f.isEmpty, let u = URL(string: f) {
            result.append(u)
        }
        if result.isEmpty, let p = primary, !p.isEmpty, let u = URL(string: p) {
            result.append(u)
        }
        return result
    }

    private func resumeDataURL(for modelId: String) -> URL {
        cacheRoot.appendingPathComponent("\(modelId).resume")
    }

    private func stagingDir(for modelId: String) -> URL {
        let dir = cacheRoot.appendingPathComponent(modelId, isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func availableDiskSpaceBytes() -> Int64 {
        let values = try? storage.documentsDir.resourceValues(forKeys: [
            .volumeAvailableCapacityForImportantUsageKey,
            .volumeAvailableCapacityKey
        ])
        if let important = values?.volumeAvailableCapacityForImportantUsage, important > 0 {
            return important
        }
        if let normal = values?.volumeAvailableCapacity, normal > 0 {
            return Int64(normal)
        }
        return 0
    }

    private func handleDownloadedFile(modelId: String, stagedTempURL: URL) async {
        guard var job = activeJobs[modelId],
              job.currentFileIndex < job.fileQueue.count else { return }

        let spec = job.fileQueue[job.currentFileIndex]
        let installDir = storage.documentsDir.appendingPathComponent(job.descriptor.installSubdir, isDirectory: true)

        statuses[modelId] = .verifying(message: "驗證 \(spec.relativePath)…")

        do {
            try await Task.detached(priority: .userInitiated) {
                try Self.verifyFile(at: stagedTempURL, expectedBytes: spec.expectedBytes, expectedSha256: spec.sha256)
            }.value

            if spec.isZipArchive {
                statuses[modelId] = .verifying(message: "正在解壓縮模型…")
                try await Task.detached(priority: .userInitiated) {
                    try ZipArchiveExtractor.extract(zipURL: stagedTempURL, to: installDir)
                    try? FileManager.default.removeItem(at: stagedTempURL)
                }.value
            } else {
                let destURL = installDir.appendingPathComponent(spec.relativePath)
                job.stagedFiles.append((stagedTempURL, destURL))
            }

            let actualSize = storage.fileSize(of: stagedTempURL)
            job.completedPrefixBytes += max(actualSize, spec.expectedBytes)
            job.currentFileIndex += 1
            job.currentUrlIndex = 0
            activeJobs[modelId] = job

            if job.currentFileIndex < job.fileQueue.count {
                startCurrentFileTask(for: modelId)
            } else {
                // 所有檔案均驗證通過，搬移至最終目錄
                for (temp, dest) in job.stagedFiles {
                    try fm.createDirectory(at: dest.deletingLastPathComponent(), withIntermediateDirectories: true)
                    if fm.fileExists(atPath: dest.path) {
                        try fm.removeItem(at: dest)
                    }
                    try fm.moveItem(at: temp, to: dest)
                }
                try? fm.removeItem(at: stagingDir(for: modelId))
                try? fm.removeItem(at: resumeDataURL(for: modelId))
                activeJobs.removeValue(forKey: modelId)
                statuses[modelId] = .installed
                onModelChanged?()
            }
        } catch {
            try? fm.removeItem(at: stagedTempURL)
            // 若還有備援網址，自動切換重試
            if job.currentUrlIndex + 1 < spec.urls.count {
                job.currentUrlIndex += 1
                activeJobs[modelId] = job
                startCurrentFileTask(for: modelId)
            } else {
                activeJobs.removeValue(forKey: modelId)
                statuses[modelId] = .failed(message: error.localizedDescription)
            }
        }
    }

    private func handleTaskError(modelId: String, error: Error) {
        guard var job = activeJobs[modelId],
              job.currentFileIndex < job.fileQueue.count else { return }

        let nsError = error as NSError
        if nsError.code == NSURLErrorCancelled {
            return
        }

        if let resumeData = nsError.userInfo[NSURLSessionDownloadTaskResumeData] as? Data {
            try? resumeData.write(to: resumeDataURL(for: modelId), options: .atomic)
        }

        let spec = job.fileQueue[job.currentFileIndex]
        if job.currentUrlIndex + 1 < spec.urls.count {
            try? fm.removeItem(at: resumeDataURL(for: modelId))
            job.currentUrlIndex += 1
            activeJobs[modelId] = job
            startCurrentFileTask(for: modelId)
        } else {
            activeJobs.removeValue(forKey: modelId)
            statuses[modelId] = .failed(message: error.localizedDescription)
        }
    }

    private nonisolated static func verifyFile(at url: URL, expectedBytes: Int64, expectedSha256: String?) throws {
        let attrs = try FileManager.default.attributesOfItem(atPath: url.path)
        let actualSize = (attrs[.size] as? NSNumber)?.int64Value ?? 0
        guard actualSize > 0 else {
            throw NSError(domain: "ModelDownload", code: -1, userInfo: [NSLocalizedDescriptionKey: "下載的檔案為空"])
        }
        if expectedBytes > 0 {
            let minAcceptable = Int64(Double(expectedBytes) * 0.75)
            if actualSize < minAcceptable {
                throw NSError(
                    domain: "ModelDownload",
                    code: -2,
                    userInfo: [NSLocalizedDescriptionKey: "檔案大小不完整（實際 \(actualSize / (1024 * 1024)) MB）"]
                )
            }
        }
        if let expected = expectedSha256?.trimmingCharacters(in: .whitespacesAndNewlines), !expected.isEmpty {
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            var hasher = SHA256()
            while true {
                let chunk = try handle.read(upToCount: 256 * 1024) ?? Data()
                if chunk.isEmpty { break }
                hasher.update(data: chunk)
            }
            let digest = hasher.finalize().map { String(format: "%02x", $0) }.joined()
            if digest.caseInsensitiveCompare(expected) != .orderedSame {
                throw NSError(
                    domain: "ModelDownload",
                    code: -3,
                    userInfo: [NSLocalizedDescriptionKey: "SHA-256 校驗失敗，請重新下載"]
                )
            }
        }
    }
}

extension ModelDownloadManager: URLSessionDownloadDelegate {
    nonisolated func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        let taskId = downloadTask.taskIdentifier
        Task { @MainActor [weak self] in
            guard let self,
                  let modelId = self.taskIdToModelId[taskId],
                  let job = self.activeJobs[modelId] else { return }
            let done = job.completedPrefixBytes + totalBytesWritten
            let total: Int64
            if job.fileQueue.count == 1 && totalBytesExpectedToWrite > 0 {
                total = totalBytesExpectedToWrite
            } else {
                total = max(job.totalExpectedBytes, done)
            }
            self.statuses[modelId] = .downloading(downloadedBytes: done, totalBytes: total)
        }
    }

    nonisolated func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {
        // 必須在 delegate callback 返回前同步將系統暫存檔移出，否則系統會立即刪除
        let taskId = downloadTask.taskIdentifier
        let fm = FileManager.default
        let tempCopy = fm.temporaryDirectory.appendingPathComponent("dl_\(UUID().uuidString).tmp")
        do {
            if fm.fileExists(atPath: tempCopy.path) {
                try fm.removeItem(at: tempCopy)
            }
            try fm.moveItem(at: location, to: tempCopy)
        } catch {
            Task { @MainActor [weak self] in
                guard let self, let modelId = self.taskIdToModelId.removeValue(forKey: taskId) else { return }
                self.activeTasks.removeValue(forKey: modelId)
                self.handleTaskError(modelId: modelId, error: error)
            }
            return
        }

        let httpStatus = (downloadTask.response as? HTTPURLResponse)?.statusCode ?? 200
        Task { @MainActor [weak self] in
            guard let self, let modelId = self.taskIdToModelId.removeValue(forKey: taskId) else {
                try? FileManager.default.removeItem(at: tempCopy)
                return
            }
            self.activeTasks.removeValue(forKey: modelId)
            if !(200...299).contains(httpStatus) {
                try? FileManager.default.removeItem(at: tempCopy)
                let err = NSError(
                    domain: "ModelDownload",
                    code: httpStatus,
                    userInfo: [NSLocalizedDescriptionKey: "伺服器回傳 HTTP \(httpStatus)"]
                )
                self.handleTaskError(modelId: modelId, error: err)
                return
            }
            await self.handleDownloadedFile(modelId: modelId, stagedTempURL: tempCopy)
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return }
        let taskId = task.taskIdentifier
        Task { @MainActor [weak self] in
            guard let self, let modelId = self.taskIdToModelId.removeValue(forKey: taskId) else { return }
            self.activeTasks.removeValue(forKey: modelId)
            self.handleTaskError(modelId: modelId, error: error)
        }
    }
}

/// 零第三方依賴的系統 `zlib` ZIP 解壓器（支援 Store 與 Deflate，含路徑穿越防呆）
private enum ZipArchiveExtractor {
    static func extract(zipURL: URL, to destinationDir: URL) throws {
        let data = try Data(contentsOf: zipURL, options: [.mappedIfSafe])
        let bytes = [UInt8](data)
        let count = bytes.count
        guard count >= 22 else {
            throw zipError("壓縮檔格式不完整")
        }

        // 尋找 End of Central Directory (0x06054b50)
        var eocdOffset = -1
        let minOffset = max(0, count - 65557)
        for i in stride(from: count - 22, through: minOffset, by: -1) {
            if readUInt32(bytes, i) == 0x06054b50 {
                eocdOffset = i
                break
            }
        }
        guard eocdOffset >= 0 else {
            throw zipError("找不到 ZIP 目錄表")
        }

        let totalEntries = Int(readUInt16(bytes, eocdOffset + 10))
        let centralDirOffset = Int(readUInt32(bytes, eocdOffset + 16))
        var cursor = centralDirOffset

        let fm = FileManager.default
        try fm.createDirectory(at: destinationDir, withIntermediateDirectories: true)
        let canonicalDest = destinationDir.standardizedFileURL.path

        for _ in 0..<totalEntries {
            guard cursor + 46 <= count, readUInt32(bytes, cursor) == 0x02014b50 else {
                throw zipError("ZIP 中央目錄結構異常")
            }
            let method = readUInt16(bytes, cursor + 10)
            let compressedSize = Int(readUInt32(bytes, cursor + 20))
            let uncompressedSize = Int(readUInt32(bytes, cursor + 24))
            let nameLen = Int(readUInt16(bytes, cursor + 28))
            let extraLen = Int(readUInt16(bytes, cursor + 30))
            let commentLen = Int(readUInt16(bytes, cursor + 32))
            let localHeaderOffset = Int(readUInt32(bytes, cursor + 42))

            let nameStart = cursor + 46
            guard nameStart + nameLen <= count else { throw zipError("ZIP 檔名資料越界") }
            let entryName = String(bytes: bytes[nameStart..<(nameStart + nameLen)], encoding: .utf8) ?? ""
            cursor = nameStart + nameLen + extraLen + commentLen

            guard !entryName.isEmpty,
                  !entryName.hasPrefix("/"),
                  !entryName.contains(".."),
                  !entryName.hasPrefix("__MACOSX/") else { continue }

            let targetURL = destinationDir.appendingPathComponent(entryName).standardizedFileURL
            guard targetURL.path.hasPrefix(canonicalDest) else {
                throw zipError("偵測到不安全的壓縮檔路徑：\(entryName)")
            }

            if entryName.hasSuffix("/") {
                try fm.createDirectory(at: targetURL, withIntermediateDirectories: true)
                continue
            }

            guard localHeaderOffset + 30 <= count, readUInt32(bytes, localHeaderOffset) == 0x04034b50 else {
                throw zipError("ZIP 本地標頭異常")
            }
            let localNameLen = Int(readUInt16(bytes, localHeaderOffset + 26))
            let localExtraLen = Int(readUInt16(bytes, localHeaderOffset + 28))
            let payloadStart = localHeaderOffset + 30 + localNameLen + localExtraLen
            let payloadEnd = payloadStart + compressedSize
            guard payloadEnd <= count else { throw zipError("ZIP 資料區段不完整") }

            try fm.createDirectory(at: targetURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            let compressedSlice = Data(bytes[payloadStart..<payloadEnd])

            let outputData: Data
            if method == 0 {
                outputData = compressedSlice
            } else if method == 8 {
                outputData = try inflateRawDeflate(compressedSlice, expectedSize: uncompressedSize)
            } else {
                throw zipError("不支援的 ZIP 壓縮方式：\(method)")
            }
            try outputData.write(to: targetURL, options: .atomic)
        }
    }

    private static func inflateRawDeflate(_ input: Data, expectedSize: Int) throws -> Data {
        var stream = z_stream()
        let initStatus = inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initStatus == Z_OK else {
            throw zipError("zlib 初始化失敗")
        }
        defer { inflateEnd(&stream) }

        var output = Data(capacity: max(expectedSize, 4096))
        let chunkSize = 64 * 1024
        var chunkBuffer = [UInt8](repeating: 0, count: chunkSize)

        try input.withUnsafeBytes { rawInput in
            guard let basePtr = rawInput.bindMemory(to: Bytef.self).baseAddress else { return }
            stream.next_in = UnsafeMutablePointer(mutating: basePtr)
            stream.avail_in = uInt(rawInput.count)

            while true {
                let status: Int32 = chunkBuffer.withUnsafeMutableBytes { rawOut in
                    guard let outPtr = rawOut.bindMemory(to: Bytef.self).baseAddress else { return Z_DATA_ERROR }
                    stream.next_out = outPtr
                    stream.avail_out = uInt(rawOut.count)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(chunkBuffer, count: produced)
                }
                if status == Z_STREAM_END {
                    break
                }
                if status != Z_OK {
                    throw zipError("ZIP 解壓失敗（zlib 錯誤碼 \(status)）")
                }
            }
        }
        return output
    }

    private static func readUInt16(_ bytes: [UInt8], _ offset: Int) -> UInt16 {
        UInt16(bytes[offset]) | (UInt16(bytes[offset + 1]) << 8)
    }

    private static func readUInt32(_ bytes: [UInt8], _ offset: Int) -> UInt32 {
        UInt32(bytes[offset])
            | (UInt32(bytes[offset + 1]) << 8)
            | (UInt32(bytes[offset + 2]) << 16)
            | (UInt32(bytes[offset + 3]) << 24)
    }

    private static func zipError(_ message: String) -> NSError {
        NSError(domain: "ZipArchiveExtractor", code: -1, userInfo: [NSLocalizedDescriptionKey: message])
    }
}
