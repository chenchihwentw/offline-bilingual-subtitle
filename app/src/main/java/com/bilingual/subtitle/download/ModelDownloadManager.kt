package com.bilingual.subtitle.download

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.bilingual.subtitle.config.AppConfig
import com.bilingual.subtitle.model.ModelCatalogParser
import com.bilingual.subtitle.model.RemoteModelDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

sealed interface ModelDownloadStatus {
    data object Idle : ModelDownloadStatus
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : ModelDownloadStatus {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }
    data class Paused(val downloadedBytes: Long, val totalBytes: Long) : ModelDownloadStatus
    data class Verifying(val message: String) : ModelDownloadStatus
    data object Installed : ModelDownloadStatus
    data class Failed(val message: String) : ModelDownloadStatus
}

data class ModelManagerState(
    val catalog: List<RemoteModelDescriptor> = ModelCatalogParser.fallbackCatalog,
    val isRefreshingCatalog: Boolean = false,
    val catalogNotice: String? = null,
    val statuses: Map<String, ModelDownloadStatus> = emptyMap()
)

/**
 * Android 遠端模型下載管理器：
 * - 讀取遠端 `models.json`（主連結 Cloudflare R2，失敗自動切 Hugging Face 備援）
 * - 支援 HTTP `Range` 斷點續傳、暫停／恢復、進度回報（% 與 MB / MB）
 * - 下載前檢查剩餘儲存空間 >= 模型大小 1.5 倍
 * - 完成後驗證檔案大小與 SHA-256（若提供），若為 `.zip` 自動解壓並刪除原壓縮檔
 */
class ModelDownloadManager(context: Context) {

    companion object {
        private const val TAG = "ModelDownloadManager"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val BUFFER_SIZE = 128 * 1024
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = mutableMapOf<String, Job>()

    private val _state = MutableStateFlow(ModelManagerState())
    val state: StateFlow<ModelManagerState> = _state.asStateFlow()

    init {
        refreshInstalledStatuses()
    }

    fun fetchRemoteCatalog() {
        scope.launch {
            _state.update { it.copy(isRefreshingCatalog = true, catalogNotice = null) }
            val fetched = runCatching {
                val conn = (URL(AppConfig.REMOTE_MODELS_JSON_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                }
                try {
                    check(conn.responseCode in 200..299) { "HTTP ${conn.responseCode}" }
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }.mapCatching { ModelCatalogParser.parse(it) }

            fetched.fold(
                onSuccess = { list ->
                    if (list.isNotEmpty()) {
                        _state.update { it.copy(catalog = list, isRefreshingCatalog = false) }
                    } else {
                        _state.update { it.copy(isRefreshingCatalog = false) }
                    }
                    refreshInstalledStatuses()
                },
                onFailure = { err ->
                    Log.w(TAG, "Remote models.json fetch failed; using built-in catalog", err)
                    _state.update {
                        it.copy(
                            isRefreshingCatalog = false,
                            catalogNotice = "使用內建模型清單（離線或清單尚未發佈）"
                        )
                    }
                    refreshInstalledStatuses()
                }
            )
        }
    }

    fun isModelInstalled(descriptor: RemoteModelDescriptor): Boolean {
        val dir = File(appContext.filesDir, descriptor.installSubdir)
        if (descriptor.files.isNotEmpty()) {
            return descriptor.files.all { f ->
                val target = File(dir, f.relativePath)
                target.exists() && target.length() > 0L
            }
        }
        val targetName = descriptor.targetFileName
        if (targetName != null) {
            val file = File(dir, targetName)
            return file.exists() && file.length() > 0L
        }
        return dir.isDirectory && dir.walkTopDown().any { it.isFile && it.name.endsWith(".onnx") && it.length() > 0L }
    }

    fun refreshInstalledStatuses() {
        _state.update { cur ->
            val updated = cur.statuses.toMutableMap()
            for (item in cur.catalog) {
                val existing = updated[item.id]
                if (existing is ModelDownloadStatus.Downloading || existing is ModelDownloadStatus.Verifying) {
                    continue
                }
                updated[item.id] = if (isModelInstalled(item)) {
                    ModelDownloadStatus.Installed
                } else {
                    val partBytes = existingPartBytes(item)
                    if (partBytes > 0L) {
                        ModelDownloadStatus.Paused(partBytes, item.sizeBytes)
                    } else {
                        ModelDownloadStatus.Idle
                    }
                }
            }
            cur.copy(statuses = updated)
        }
    }

    fun startOrResumeDownload(
        descriptor: RemoteModelDescriptor,
        onModelInstalled: () -> Unit
    ) {
        if (activeJobs[descriptor.id]?.isActive == true) return

        // 下載前安全防呆：檢查剩餘儲存空間須 >= 模型大小 1.5 倍
        val requiredFreeBytes = (descriptor.sizeBytes * 1.5).toLong()
        val availableBytes = availableStorageBytes()
        if (descriptor.sizeBytes > 0L && availableBytes < requiredFreeBytes) {
            val needMb = requiredFreeBytes / (1024 * 1024)
            val availMb = availableBytes / (1024 * 1024)
            updateStatus(
                descriptor.id,
                ModelDownloadStatus.Failed("儲存空間不足：需要約 ${needMb} MB（含解壓緩衝），目前可用 ${availMb} MB")
            )
            return
        }

        val job = scope.launch {
            try {
                val installDir = File(appContext.filesDir, descriptor.installSubdir).apply { mkdirs() }
                val cacheDir = File(appContext.cacheDir, "model_downloads/${descriptor.id}").apply { mkdirs() }

                if (descriptor.files.isNotEmpty()) {
                    // 多檔案模型（例如 SenseVoice-Small：model.int8.onnx + tokens.txt）
                    val totalSize = descriptor.files.sumOf { it.sizeBytes }.coerceAtLeast(descriptor.sizeBytes)
                    var completedPrefix = 0L
                    val downloadedTempFiles = mutableListOf<Pair<File, File>>()

                    for (fileItem in descriptor.files) {
                        val partFile = File(cacheDir, "${fileItem.relativePath.replace('/', '_')}.part")
                        val destFile = File(installDir, fileItem.relativePath)
                        if (destFile.exists() && destFile.length() > 0L &&
                            (fileItem.sha256.isBlank() || sha256Hex(destFile).equals(fileItem.sha256, ignoreCase = true))
                        ) {
                            completedPrefix += destFile.length()
                            continue
                        }
                        downloadFileWithFallback(
                            primaryUrl = fileItem.url,
                            fallbackUrl = fileItem.fallbackUrl,
                            partFile = partFile,
                            expectedBytes = fileItem.sizeBytes
                        ) { fileDone, _ ->
                            updateStatus(
                                descriptor.id,
                                ModelDownloadStatus.Downloading(completedPrefix + fileDone, totalSize)
                            )
                        }
                        updateStatus(descriptor.id, ModelDownloadStatus.Verifying("驗證 ${fileItem.relativePath}…"))
                        verifyIntegrity(partFile, fileItem.sizeBytes, fileItem.sha256)
                        completedPrefix += partFile.length()
                        downloadedTempFiles.add(partFile to destFile)
                    }

                    for ((partFile, destFile) in downloadedTempFiles) {
                        destFile.parentFile?.mkdirs()
                        if (destFile.exists()) destFile.delete()
                        check(partFile.renameTo(destFile)) { "無法寫入模型檔案 ${destFile.name}" }
                    }
                } else {
                    val isTarBz2 = descriptor.archiveType.equals("tar.bz2", ignoreCase = true) ||
                        descriptor.archiveType.equals("tar_bz2", ignoreCase = true) ||
                        descriptor.url.endsWith(".tar.bz2", ignoreCase = true)
                    val isZip = !isTarBz2 && (
                        descriptor.archiveType.equals("zip", ignoreCase = true) ||
                            descriptor.url.endsWith(".zip", ignoreCase = true)
                        )
                    val fileName = descriptor.targetFileName ?: "${descriptor.id}.bin"
                    val partFile = File(cacheDir, "$fileName.part")

                    downloadFileWithFallback(
                        primaryUrl = descriptor.url,
                        fallbackUrl = descriptor.fallbackUrl,
                        partFile = partFile,
                        expectedBytes = descriptor.sizeBytes
                    ) { done, total ->
                        updateStatus(
                            descriptor.id,
                            ModelDownloadStatus.Downloading(done, if (total > 0L) total else descriptor.sizeBytes)
                        )
                    }

                    updateStatus(descriptor.id, ModelDownloadStatus.Verifying("驗證模型完整性…"))
                    verifyIntegrity(partFile, descriptor.sizeBytes, descriptor.sha256)

                    when {
                        isTarBz2 -> {
                            updateStatus(descriptor.id, ModelDownloadStatus.Verifying("正在解壓縮語音包…"))
                            if (installDir.exists()) installDir.deleteRecursively()
                            installDir.mkdirs()
                            extractTarBz2Safely(partFile, installDir)
                            partFile.delete()
                        }
                        isZip -> {
                            updateStatus(descriptor.id, ModelDownloadStatus.Verifying("正在解壓縮模型…"))
                            extractZipSafely(partFile, installDir)
                            partFile.delete()
                        }
                        else -> {
                            val destFile = File(installDir, fileName)
                            if (destFile.exists()) destFile.delete()
                            check(partFile.renameTo(destFile)) { "無法儲存模型檔案 ${destFile.name}" }
                        }
                    }
                }

                cacheDir.deleteRecursively()
                updateStatus(descriptor.id, ModelDownloadStatus.Installed)
                withContext(Dispatchers.Main) {
                    onModelInstalled()
                }
            } catch (e: CancellationException) {
                val currentBytes = existingPartBytes(descriptor)
                updateStatus(descriptor.id, ModelDownloadStatus.Paused(currentBytes, descriptor.sizeBytes))
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Download failed for ${descriptor.id}", e)
                updateStatus(
                    descriptor.id,
                    ModelDownloadStatus.Failed(e.message ?: "下載失敗，請檢查網路連線")
                )
            } finally {
                activeJobs.remove(descriptor.id)
            }
        }
        activeJobs[descriptor.id] = job
    }

    fun pauseDownload(modelId: String) {
        activeJobs[modelId]?.cancel()
        activeJobs.remove(modelId)
    }

    fun deleteInstalledModel(descriptor: RemoteModelDescriptor, onDeleted: () -> Unit) {
        pauseDownload(descriptor.id)
        scope.launch {
            val dir = File(appContext.filesDir, descriptor.installSubdir)
            if (descriptor.files.isNotEmpty()) {
                descriptor.files.forEach { f -> File(dir, f.relativePath).delete() }
            } else if (descriptor.targetFileName != null) {
                File(dir, descriptor.targetFileName).delete()
            } else if (dir.exists()) {
                dir.deleteRecursively()
            }
            File(appContext.cacheDir, "model_downloads/${descriptor.id}").deleteRecursively()
            updateStatus(descriptor.id, ModelDownloadStatus.Idle)
            withContext(Dispatchers.Main) {
                onDeleted()
            }
        }
    }

    private suspend fun downloadFileWithFallback(
        primaryUrl: String,
        fallbackUrl: String?,
        partFile: File,
        expectedBytes: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) {
        val urls = buildList {
            if (primaryUrl.isNotBlank() && !primaryUrl.contains("r2.example.com")) {
                add(primaryUrl)
            }
            if (!fallbackUrl.isNullOrBlank()) {
                add(fallbackUrl)
            }
            if (isEmpty() && primaryUrl.isNotBlank()) {
                add(primaryUrl)
            }
        }
        var lastError: Throwable? = null
        for (url in urls) {
            try {
                downloadWithRangeResume(url, partFile, expectedBytes, onProgress)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Download failed from $url: ${e.message}")
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("沒有可用的模型下載網址")
    }

    private suspend fun downloadWithRangeResume(
        urlStr: String,
        partFile: File,
        expectedBytes: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "OfflineBilingualSubtitle/1.0")
            if (existingBytes > 0L) {
                setRequestProperty("Range", "bytes=$existingBytes-")
            }
        }

        try {
            val code = conn.responseCode
            if (code == 416 && existingBytes > 0L) {
                // 已達檔尾
                onProgress(existingBytes, existingBytes)
                return@withContext
            }
            check(code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                "伺服器回應錯誤 (HTTP $code)"
            }

            val isResuming = code == HttpURLConnection.HTTP_PARTIAL
            if (!isResuming) {
                existingBytes = 0L
            }

            val contentLen = conn.contentLengthLong
            val totalBytes = when {
                contentLen > 0L -> existingBytes + contentLen
                expectedBytes > 0L -> expectedBytes
                else -> -1L
            }

            onProgress(existingBytes, totalBytes)

            BufferedInputStream(conn.inputStream, BUFFER_SIZE).use { input ->
                RandomAccessFile(partFile, "rw").use { raf ->
                    if (isResuming) {
                        raf.seek(existingBytes)
                    } else {
                        raf.setLength(0L)
                    }
                    val buf = ByteArray(BUFFER_SIZE)
                    var downloaded = existingBytes
                    var lastEmitTime = 0L
                    while (isActive) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        raf.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitTime >= 150L) {
                            lastEmitTime = now
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    if (!isActive) {
                        throw CancellationException("下載已暫停")
                    }
                    onProgress(downloaded, totalBytes)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun verifyIntegrity(file: File, expectedBytes: Long, expectedSha256: String) {
        check(file.exists() && file.length() > 0L) { "下載的檔案為空" }
        if (expectedSha256.isNotBlank()) {
            val actual = sha256Hex(file)
            check(actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                "檔案 SHA-256 校驗失敗，請重新下載"
            }
        } else if (expectedBytes > 10_000_000L) {
            // 尚未設定 SHA-256 時做基本檔案下限防呆（避免下載到 HTML 錯誤頁）
            check(file.length() >= (expectedBytes * 0.5).toLong()) {
                "下載檔案異常偏小（${file.length() / (1024 * 1024)} MB），請重新下載"
            }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 安全解壓 `.tar.bz2`（自動剝離單一頂層資料夾，例如 `sherpa-onnx-supertonic-3-.../tts.json` -> `tts.json`）
     */
    private fun extractTarBz2Safely(tarBz2File: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath
        FileInputStream(tarBz2File).use { fis ->
            BufferedInputStream(fis, BUFFER_SIZE).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        val buf = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val entry = tis.nextEntry ?: break
                            val normalized = entry.name.trimStart('/').removePrefix("./")
                            val slashIdx = normalized.indexOf('/')
                            val stripped = if (slashIdx >= 0) normalized.substring(slashIdx + 1) else normalized
                            if (stripped.isBlank()) continue

                            val outFile = File(targetDir, stripped)
                            check(outFile.canonicalPath.startsWith(canonicalTarget + File.separator)) {
                                "偵測到不安全的壓縮路徑：${entry.name}"
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val n = tis.read(buf)
                                        if (n <= 0) break
                                        fos.write(buf, 0, n)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun extractZipSafely(zipFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val entry = zis.nextEntry ?: break
                val outFile = File(targetDir, entry.name)
                check(outFile.canonicalPath.startsWith(canonicalTarget + File.separator)) {
                    "偵測到不安全的壓縮路徑：${entry.name}"
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                        }
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private fun existingPartBytes(descriptor: RemoteModelDescriptor): Long {
        val cacheDir = File(appContext.cacheDir, "model_downloads/${descriptor.id}")
        if (!cacheDir.exists()) return 0L
        return cacheDir.listFiles()?.filter { it.name.endsWith(".part") }?.sumOf { it.length() } ?: 0L
    }

    private fun availableStorageBytes(): Long {
        return runCatching {
            val stat = StatFs(appContext.filesDir.absolutePath)
            stat.availableBytes
        }.getOrDefault(Long.MAX_VALUE)
    }

    private fun updateStatus(modelId: String, status: ModelDownloadStatus) {
        _state.update { cur ->
            cur.copy(statuses = cur.statuses + (modelId to status))
        }
    }
}
