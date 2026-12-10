package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.SmartEndpointResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class TransferLiveState(
    val active: Boolean = false,
    val isUpload: Boolean = true,
    val fileName: String = "",
    val indexLabel: String = "",
    val progress: Float = 0f,
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Double = 0.0,
    val etaSeconds: Long = -1L,
    val finishedMessage: String? = null,
    val finishedVersion: Long = 0L
)

/**
 * 后台文件上传/下载前台服务：锁屏与切后台持续传输，实时计算速率 (MB/s) 与预计剩余时间 (ETA)
 */
class TransferService : Service() {
    companion object {
        private const val ACTION_UPLOAD = "io.github.auconputer.TRANSFER_UPLOAD"
        private const val ACTION_UPLOAD_CACHE = "io.github.auconputer.TRANSFER_UPLOAD_CACHE"
        private const val ACTION_DOWNLOAD = "io.github.auconputer.TRANSFER_DOWNLOAD"
        private const val ACTION_DOWNLOAD_BATCH = "io.github.auconputer.TRANSFER_DOWNLOAD_BATCH"
        private const val ACTION_CANCEL = "io.github.auconputer.TRANSFER_CANCEL"

        private const val EXTRA_REMOTE_DIR = "remote_dir"
        private const val EXTRA_REMOTE_PATH = "remote_path"
        private const val EXTRA_FILE_NAME = "file_name"
        private const val EXTRA_URIS = "upload_uris"
        private const val EXTRA_CACHE_PATHS = "cache_paths"
        private const val EXTRA_CACHE_NAMES = "cache_names"
        private const val EXTRA_BATCH_PATHS = "batch_paths"
        private const val EXTRA_BATCH_NAMES = "batch_names"
        private const val EXTRA_BATCH_IS_DIRS = "batch_is_dirs"

        private const val CHANNEL_ID = "grammer_transfer_live"
        private const val NOTIF_ID = 5246

        private val _state = MutableStateFlow(TransferLiveState())
        val state = _state.asStateFlow()

        fun startUpload(context: Context, remoteDir: String, uris: List<Uri>) {
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_UPLOAD
                putExtra(EXTRA_REMOTE_DIR, remoteDir)
                putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map { it.toString() }))
            }
            context.startForegroundService(intent)
        }

        /**
         * 上传已暂存到应用缓存目录的外部共享文件（避免源 App URI 权限失效，上传后自动清理缓存）
         */
        fun startUploadCachedFiles(context: Context, remoteDir: String, files: List<Pair<String, String>>) {
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_UPLOAD_CACHE
                putExtra(EXTRA_REMOTE_DIR, remoteDir)
                putStringArrayListExtra(EXTRA_CACHE_PATHS, ArrayList(files.map { it.first }))
                putStringArrayListExtra(EXTRA_CACHE_NAMES, ArrayList(files.map { it.second }))
            }
            context.startForegroundService(intent)
        }

        fun startDownload(context: Context, remoteFullPath: String, fileName: String) {
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_DOWNLOAD
                putExtra(EXTRA_REMOTE_PATH, remoteFullPath)
                putExtra(EXTRA_FILE_NAME, fileName)
            }
            context.startForegroundService(intent)
        }

        /**
         * 批量后台下载多个文件/文件夹（文件夹自动递归展开并保留子目录结构）
         * items: Triple(remoteFullPath, name, isDir)
         */
        fun startDownloadBatch(context: Context, items: List<Triple<String, String, Boolean>>) {
            if (items.isEmpty()) return
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_DOWNLOAD_BATCH
                putStringArrayListExtra(EXTRA_BATCH_PATHS, ArrayList(items.map { it.first }))
                putStringArrayListExtra(EXTRA_BATCH_NAMES, ArrayList(items.map { it.second }))
                putExtra(EXTRA_BATCH_IS_DIRS, items.map { it.third }.toBooleanArray())
            }
            context.startForegroundService(intent)
        }

        fun cancelCurrent(context: Context) {
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }

        fun formatSpeed(bytesPerSec: Double): String {
            if (bytesPerSec <= 1.0) return "计算中..."
            val kb = bytesPerSec / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB/s", kb)
            return String.format(Locale.US, "%.2f MB/s", kb / 1024.0)
        }

        fun formatEta(sec: Long): String {
            if (sec < 0) return "计算中"
            if (sec < 60) return "剩余 ${sec}秒"
            val m = sec / 60
            val s = sec % 60
            if (m < 60) return "剩余 ${m}分${s}秒"
            val h = m / 60
            return "剩余 ${h}小时${m % 60}分"
        }

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0) return "0 B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            return String.format(Locale.US, "%.2f GB", mb / 1024.0)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentJob: Job? = null
    private val openList = OpenListClient()
    private val http = SharedHttpPool.newClient(connectSec = 12, readSec = 180, writeSec = 600)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ch = NotificationChannel(CHANNEL_ID, "后台文件上传与下载", NotificationManager.IMPORTANCE_LOW).apply {
            description = "后台传输文件并实时显示速率与预计剩余时间"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                currentJob?.cancel()
                finishTransfer("已取消传输")
                return START_NOT_STICKY
            }
            ACTION_UPLOAD -> {
                val remoteDir = intent.getStringExtra(EXTRA_REMOTE_DIR) ?: "/"
                val uris = intent.getStringArrayListExtra(EXTRA_URIS)?.map { Uri.parse(it) }.orEmpty()
                if (uris.isEmpty()) return START_NOT_STICKY
                startForeground(NOTIF_ID, buildNotif("📤 准备后台上传...", "正在连接my_au_nas...", 0, true))
                currentJob?.cancel()
                currentJob = scope.launch { runUploadBatch(remoteDir, uris) }
            }
            ACTION_UPLOAD_CACHE -> {
                val remoteDir = intent.getStringExtra(EXTRA_REMOTE_DIR) ?: "/"
                val paths = intent.getStringArrayListExtra(EXTRA_CACHE_PATHS).orEmpty()
                val names = intent.getStringArrayListExtra(EXTRA_CACHE_NAMES).orEmpty()
                if (paths.isEmpty()) return START_NOT_STICKY
                startForeground(NOTIF_ID, buildNotif("📤 准备上传共享文件...", "正在连接my_au_nas...", 0, true))
                currentJob?.cancel()
                currentJob = scope.launch {
                    val items = paths.mapIndexed { i, p -> p to (names.getOrNull(i) ?: File(p).name) }
                    runUploadCachedBatch(remoteDir, items)
                }
            }
            ACTION_DOWNLOAD -> {
                val fullPath = intent.getStringExtra(EXTRA_REMOTE_PATH) ?: return START_NOT_STICKY
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME) ?: "download.bin"
                startForeground(NOTIF_ID, buildNotif("⬇️ 准备后台下载: $fileName", "正在建立高速连接...", 0, true))
                currentJob?.cancel()
                currentJob = scope.launch { runDownload(fullPath, fileName) }
            }
            ACTION_DOWNLOAD_BATCH -> {
                val paths = intent.getStringArrayListExtra(EXTRA_BATCH_PATHS) ?: return START_NOT_STICKY
                val names = intent.getStringArrayListExtra(EXTRA_BATCH_NAMES) ?: return START_NOT_STICKY
                val isDirs = intent.getBooleanArrayExtra(EXTRA_BATCH_IS_DIRS) ?: BooleanArray(paths.size)
                if (paths.isEmpty()) return START_NOT_STICKY
                startForeground(NOTIF_ID, buildNotif("⬇️ 准备批量下载 (${paths.size} 项)...", "正在解析下载队列...", 0, true))
                currentJob?.cancel()
                currentJob = scope.launch {
                    val entries = paths.mapIndexed { i, p ->
                        Triple(p, names.getOrNull(i) ?: p.substringAfterLast('/'), isDirs.getOrElse(i) { false })
                    }
                    runDownloadBatch(entries)
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runUploadBatch(remoteDir: String, uris: List<Uri>) {
        try {
            val cfg = ServerConfigStore(applicationContext).getCurrent()
            val ep = SmartEndpointResolver.resolve(cfg)
            if (ep.host.isBlank()) error("尚未配置服务器地址")
            val tok = openList.ensureToken(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword)

            var okCount = 0
            for ((idx, uri) in uris.withIndex()) {
                var fileName = "upload_${System.currentTimeMillis()}"
                var totalBytes = -1L
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (nIdx >= 0) fileName = c.getString(nIdx) ?: fileName
                        if (sIdx >= 0) totalBytes = c.getLong(sIdx)
                    }
                }

                val idxLabel = if (uris.size > 1) "(${idx + 1}/${uris.size}) " else ""
                val targetPath = if (remoteDir == "/" || remoteDir.isBlank()) "/$fileName" else "${remoteDir.trimEnd('/')}/$fileName"
                val encodedPath = URLEncoder.encode(targetPath, "UTF-8").replace("+", "%20")

                val startMs = System.currentTimeMillis()
                var lastUiMs = 0L

                val body = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength(): Long = if (totalBytes > 0) totalBytes else -1L
                    override fun writeTo(sink: BufferedSink) {
                        val stream = contentResolver.openInputStream(uri) ?: error("无法读取本地文件")
                        stream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sent = 0L
                            while (true) {
                                if (currentJob?.isCancelled == true) throw CancellationException("User canceled")
                                val read = input.read(buf)
                                if (read <= 0) break
                                sink.write(buf, 0, read)
                                sent += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiMs >= 350 || (totalBytes > 0 && sent >= totalBytes)) {
                                    lastUiMs = now
                                    publishProgress(true, fileName, idxLabel, sent, totalBytes, startMs, now)
                                }
                            }
                        }
                    }
                }

                val req = Request.Builder()
                    .url("${SharedHttpPool.buildUrlFor(ep.host, cfg.nasPort, isNas = true)}/api/fs/put")
                    .header("Authorization", tok)
                    .header("File-Path", encodedPath)
                    .header("As-Task", "false")
                    .put(body)
                    .build()

                http.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (j.optInt("code") != 200) error(j.optString("message", "上传失败"))
                    okCount++
                }
            }
            finishTransfer("✅ 上传完成 ($okCount/${uris.size} 个文件)")
        } catch (_: CancellationException) {
            finishTransfer("已取消上传")
        } catch (e: Exception) {
            finishTransfer("❌ 上传失败: ${e.message ?: "网络异常"}")
        }
    }

    private suspend fun runUploadCachedBatch(remoteDir: String, items: List<Pair<String, String>>) {
        try {
            val cfg = ServerConfigStore(applicationContext).getCurrent()
            val ep = SmartEndpointResolver.resolve(cfg)
            if (ep.host.isBlank()) error("尚未配置服务器地址")
            val tok = openList.ensureToken(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword)

            var okCount = 0
            for ((idx, pair) in items.withIndex()) {
                val file = File(pair.first)
                if (!file.exists()) continue
                val fileName = pair.second
                val totalBytes = file.length()
                val idxLabel = if (items.size > 1) "(${idx + 1}/${items.size}) " else ""
                val targetPath = if (remoteDir == "/" || remoteDir.isBlank()) "/$fileName" else "${remoteDir.trimEnd('/')}/$fileName"
                val encodedPath = URLEncoder.encode(targetPath, "UTF-8").replace("+", "%20")

                val startMs = System.currentTimeMillis()
                var lastUiMs = 0L

                val body = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength(): Long = if (totalBytes > 0) totalBytes else -1L
                    override fun writeTo(sink: BufferedSink) {
                        file.inputStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sent = 0L
                            while (true) {
                                if (currentJob?.isCancelled == true) throw CancellationException("User canceled")
                                val read = input.read(buf)
                                if (read <= 0) break
                                sink.write(buf, 0, read)
                                sent += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiMs >= 350 || (totalBytes > 0 && sent >= totalBytes)) {
                                    lastUiMs = now
                                    publishProgress(true, fileName, idxLabel, sent, totalBytes, startMs, now)
                                }
                            }
                        }
                    }
                }

                val req = Request.Builder()
                    .url("${SharedHttpPool.buildUrlFor(ep.host, cfg.nasPort, isNas = true)}/api/fs/put")
                    .header("Authorization", tok)
                    .header("File-Path", encodedPath)
                    .header("As-Task", "false")
                    .put(body)
                    .build()

                http.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (j.optInt("code") != 200) error(j.optString("message", "上传失败"))
                    okCount++
                }
                file.delete()
            }
            finishTransfer("✅ 共享文件上传完成 ($okCount/${items.size} 个) -> $remoteDir")
        } catch (_: CancellationException) {
            items.forEach { runCatching { File(it.first).delete() } }
            finishTransfer("已取消上传")
        } catch (e: Exception) {
            items.forEach { runCatching { File(it.first).delete() } }
            finishTransfer("❌ 共享上传失败: ${e.message ?: "网络异常"}")
        }
    }

    private fun probeRangeTotalBytes(rawUrl: String, tok: String): Long {
        val probeReq = Request.Builder()
            .url(rawUrl)
            .header("Authorization", tok)
            .header("Range", "bytes=0-0")
            .build()
        return runCatching {
            http.newCall(probeReq).execute().use { resp ->
                if (resp.code != 206) return@use -1L
                val cr = resp.header("Content-Range") ?: return@use -1L
                cr.substringAfterLast("/", "").trim().toLongOrNull() ?: -1L
            }
        }.getOrDefault(-1L)
    }

    private suspend fun downloadSingleFile(
        host: String,
        nasPort: Int,
        nasUser: String,
        nasPass: String,
        tok: String,
        fullPath: String,
        fileName: String,
        relativeSubDir: String,
        idxLabel: String
    ) {
        val rawUrl = openList.getDownloadUrl(host, nasPort, nasUser, nasPass, fullPath).getOrThrow()
        val subClean = relativeSubDir.trim('/').replace("\\", "/")
        val relPath = if (subClean.isBlank()) {
            "${Environment.DIRECTORY_DOWNLOADS}/my_au_conputer"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/my_au_conputer/$subClean"
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val dstUri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("无法创建下载文件")

        val startMs = System.currentTimeMillis()
        try {
            val rangeTotal = probeRangeTotalBytes(rawUrl, tok)
            if (rangeTotal >= 4L * 1024L * 1024L) {
                // 大文件 (>=4MB) 启用 4 线程 HTTP Range 并发分片直写（FileChannel 按偏移线程安全写入，总临时缓冲仅 256KB）
                val pfd = contentResolver.openFileDescriptor(dstUri, "rw")
                    ?: error("无法打开并发写入句柄")
                pfd.use { fd ->
                    FileOutputStream(fd.fileDescriptor).channel.use { channel ->
                        val copied = AtomicLong(0L)
                        val lastUiMs = AtomicLong(0L)
                        val threadCount = 4
                        val chunkSize = (rangeTotal + threadCount - 1) / threadCount
                        coroutineScope {
                            (0 until threadCount).map { partIdx ->
                                val start = partIdx * chunkSize
                                val end = minOf(rangeTotal - 1, start + chunkSize - 1)
                                async(Dispatchers.IO) {
                                    if (start > end) return@async
                                    val partReq = Request.Builder()
                                        .url(rawUrl)
                                        .header("Authorization", tok)
                                        .header("Range", "bytes=$start-$end")
                                        .build()
                                    http.newCall(partReq).execute().use { resp ->
                                        if (resp.code != 206 && !resp.isSuccessful) error("分片 #$partIdx HTTP ${resp.code}")
                                        val input = resp.body?.byteStream() ?: error("分片 #$partIdx 空流")
                                        input.use { stream ->
                                            val buf = ByteArray(64 * 1024)
                                            var writePos = start
                                            while (true) {
                                                if (currentJob?.isCancelled == true) throw CancellationException("User canceled")
                                                val r = stream.read(buf)
                                                if (r <= 0) break
                                                val bb = ByteBuffer.wrap(buf, 0, r)
                                                while (bb.hasRemaining()) {
                                                    val w = channel.write(bb, writePos)
                                                    if (w <= 0) error("写入文件失败")
                                                    writePos += w
                                                }
                                                val totalDone = copied.addAndGet(r.toLong())
                                                val now = System.currentTimeMillis()
                                                val prev = lastUiMs.get()
                                                if ((now - prev >= 300 || totalDone >= rangeTotal) && lastUiMs.compareAndSet(prev, now)) {
                                                    publishProgress(false, fileName, idxLabel, totalDone, rangeTotal, startMs, now)
                                                }
                                            }
                                        }
                                    }
                                }
                            }.awaitAll()
                        }
                        channel.force(false)
                    }
                }
            } else {
                // 小文件 (<4MB) 或不支持 Range：保持单线程流式直写
                val req = Request.Builder().url(rawUrl).header("Authorization", tok).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body ?: error("空文件流")
                    val totalBytes = body.contentLength()
                    var lastUiMs = 0L
                    contentResolver.openOutputStream(dstUri)?.use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                if (currentJob?.isCancelled == true) throw CancellationException("User canceled")
                                val r = input.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                                copied += r
                                val now = System.currentTimeMillis()
                                if (now - lastUiMs >= 350 || (totalBytes > 0 && copied >= totalBytes)) {
                                    lastUiMs = now
                                    publishProgress(false, fileName, idxLabel, copied, totalBytes, startMs, now)
                                }
                            }
                        }
                    } ?: error("输出流打开失败")
                }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(dstUri, values, null, null)
        } catch (e: Exception) {
            contentResolver.delete(dstUri, null, null)
            throw e
        }
    }

    private suspend fun collectFilesRecursively(
        host: String,
        nasPort: Int,
        nasUser: String,
        nasPass: String,
        remoteDir: String,
        relativeSubDir: String,
        depth: Int,
        out: MutableList<Triple<String, String, String>>
    ) {
        if (depth > 8) return
        if (currentJob?.isCancelled == true) throw CancellationException("User canceled")
        val children = openList.listDir(host, nasPort, nasUser, nasPass, remoteDir).getOrElse { return }
        for (child in children) {
            val childPath = if (remoteDir == "/") "/${child.name}" else "${remoteDir.trimEnd('/')}/${child.name}"
            if (child.isDir) {
                val nextSub = if (relativeSubDir.isBlank()) child.name else "$relativeSubDir/${child.name}"
                collectFilesRecursively(host, nasPort, nasUser, nasPass, childPath, nextSub, depth + 1, out)
            } else {
                out += Triple(childPath, child.name, relativeSubDir)
            }
        }
    }

    private suspend fun runDownload(fullPath: String, fileName: String) {
        try {
            val cfg = ServerConfigStore(applicationContext).getCurrent()
            val ep = SmartEndpointResolver.resolve(cfg)
            if (ep.host.isBlank()) error("尚未配置服务器地址")
            val tok = openList.ensureToken(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword)
            downloadSingleFile(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword, tok, fullPath, fileName, "", "")
            finishTransfer("✅ 已下载至 Download/my_au_conputer/$fileName")
        } catch (_: CancellationException) {
            finishTransfer("已取消下载")
        } catch (e: Exception) {
            finishTransfer("❌ 下载失败: ${e.message ?: "网络异常"}")
        }
    }

    private suspend fun runDownloadBatch(entries: List<Triple<String, String, Boolean>>) {
        try {
            val cfg = ServerConfigStore(applicationContext).getCurrent()
            val ep = SmartEndpointResolver.resolve(cfg)
            if (ep.host.isBlank()) error("尚未配置服务器地址")
            val tok = openList.ensureToken(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword)

            // 展开所有选中的文件与文件夹
            val tasks = mutableListOf<Triple<String, String, String>>()
            for ((fullPath, name, isDir) in entries) {
                if (isDir) {
                    collectFilesRecursively(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword, fullPath, name, 0, tasks)
                } else {
                    tasks += Triple(fullPath, name, "")
                }
            }
            if (tasks.isEmpty()) {
                finishTransfer("所选目录为空，无文件可下载")
                return
            }

            var okCount = 0
            var failCount = 0
            for ((idx, task) in tasks.withIndex()) {
                val (fullPath, fileName, subDir) = task
                val idxLabel = if (tasks.size > 1) "(${idx + 1}/${tasks.size}) " else ""
                try {
                    downloadSingleFile(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword, tok, fullPath, fileName, subDir, idxLabel)
                    okCount++
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    failCount++
                }
            }
            val msg = if (failCount == 0) {
                "✅ 批量下载完成 ($okCount/${tasks.size} 个文件) → Download/my_au_conputer"
            } else {
                "⚠️ 批量下载完成：成功 $okCount，失败 $failCount"
            }
            finishTransfer(msg)
        } catch (_: CancellationException) {
            finishTransfer("已取消批量下载")
        } catch (e: Exception) {
            finishTransfer("❌ 批量下载失败: ${e.message ?: "网络异常"}")
        }
    }

    private fun publishProgress(
        isUpload: Boolean,
        fileName: String,
        idxLabel: String,
        done: Long,
        total: Long,
        startMs: Long,
        nowMs: Long
    ) {
        val elapsedSec = ((nowMs - startMs).coerceAtLeast(200L)) / 1000.0
        val speed = done / elapsedSec
        val pct = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
        val eta = if (total > 0 && speed > 10.0) ((total - done) / speed).toLong().coerceAtLeast(0L) else -1L

        _state.value = TransferLiveState(
            active = true,
            isUpload = isUpload,
            fileName = fileName,
            indexLabel = idxLabel,
            progress = pct,
            transferredBytes = done,
            totalBytes = total,
            speedBytesPerSec = speed,
            etaSeconds = eta,
            finishedMessage = null,
            finishedVersion = _state.value.finishedVersion
        )

        val prefix = if (isUpload) "📤 上传中" else "⬇️ 下载中"
        val pctInt = (pct * 100).toInt()
        val title = "$prefix $idxLabel$fileName ($pctInt%)"
        val sub = "${formatSpeed(speed)} · ${formatEta(eta)} · ${formatBytes(done)}/${formatBytes(total)}"
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotif(title, sub, pctInt, true))
    }

    private fun finishTransfer(msg: String) {
        val prevVer = _state.value.finishedVersion
        _state.value = TransferLiveState(
            active = false,
            progress = 1f,
            finishedMessage = msg,
            finishedVersion = prevVer + 1
        )
        getSystemService(NotificationManager::class.java).notify(
            NOTIF_ID,
            buildNotif("my_au_nas · 传输通知", msg, 100, false)
        )
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    private fun buildNotif(title: String, body: String, pct: Int, ongoing: Boolean): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelPi = PendingIntent.getService(
            this, 1, Intent(this, TransferService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val largeIcon = BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_foreground_img)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setLargeIcon(largeIcon)
            .setContentTitle(title)
            .setContentText(body)
            .setOnlyAlertOnce(ongoing)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(openApp)
            .apply {
                if (ongoing) {
                    setProgress(100, pct, pct <= 0)
                    addAction(0, "取消", cancelPi)
                }
            }
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
