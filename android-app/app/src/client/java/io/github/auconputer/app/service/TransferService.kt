package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.os.IBinder
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.NasFileMeta
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.SmartEndpointResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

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
 * 后台文件上传/下载前台服务（持久化串行队列 + Range 分片真断点续传）：
 * - 新任务一律追加至持久化队列并由唯一串行调度循环顺序执行，绝不打断正在执行的批次
 * - 大文件下载先写入应用私有 transfer_parts/<taskId>.part，核验通过后一次性发布至 MediaStore
 */
class TransferService : Service() {
    private enum class StopReason {
        CANCELED,
        PAUSED,
        REMOVED,
        ACCOUNT_SWITCHED,
        TIMEOUT
    }

    private data class RangeProbeMetadata(
        val supportsRange: Boolean,
        val totalBytes: Long,
        val versionTag: String
    )

    companion object {
        private const val ACTION_UPLOAD = "io.github.auconputer.TRANSFER_UPLOAD"
        private const val ACTION_UPLOAD_CACHE = "io.github.auconputer.TRANSFER_UPLOAD_CACHE"
        private const val ACTION_DOWNLOAD = "io.github.auconputer.TRANSFER_DOWNLOAD"
        private const val ACTION_DOWNLOAD_BATCH = "io.github.auconputer.TRANSFER_DOWNLOAD_BATCH"
        private const val ACTION_CANCEL = "io.github.auconputer.TRANSFER_CANCEL"
        private const val ACTION_PAUSE = "io.github.auconputer.TRANSFER_PAUSE"
        private const val ACTION_WAKE_QUEUE = "io.github.auconputer.TRANSFER_WAKE_QUEUE"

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

        private val _queueTasks = MutableStateFlow<List<TransferTaskRecord>>(emptyList())
        val queueTasks = _queueTasks.asStateFlow()

        private val storeLock = Any()
        @Volatile private var sharedStore: TransferQueueStore? = null
        @Volatile private var storeLoaded = false
        @Volatile private var activeAccountScopeOverride: String? = null
        @Volatile private var activeServiceRef: TransferService? = null

        private val stopReasons = ConcurrentHashMap<String, StopReason>()
        @Volatile private var activeTaskId: String? = null
        @Volatile private var activeTaskJob: Job? = null
        private val activeCalls = java.util.Collections.synchronizedSet(HashSet<Call>())

        private fun getStore(context: Context): TransferQueueStore {
            sharedStore?.let { return it }
            return synchronized(storeLock) {
                sharedStore ?: TransferQueueStore(context.applicationContext).also { sharedStore = it }
            }
        }

        private fun refreshQueueFlow(tasks: List<TransferTaskRecord>) {
            _queueTasks.value = tasks
        }

        private fun computeAccountScope(cfg: ServerConfig): String {
            val user = cfg.nasUsername.trim()
            val primaryHost = cfg.directHost.trim()
                .ifBlank { cfg.lanHost.trim() }
                .ifBlank { cfg.tailscaleHost.trim() }
                .lowercase()
            return "$user@$primaryHost:${cfg.nasPort}"
        }

        private fun wakeServiceQueue(context: Context) {
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_WAKE_QUEUE
            }
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "wakeServiceQueue failed: ${e.javaClass.simpleName}")
            }
        }

        private fun cancelActiveTaskWithReason(reason: StopReason) {
            val runningId = activeTaskId ?: return
            stopReasons[runningId] = reason
            cancelActiveCalls()
            activeTaskJob?.cancel()
        }

        private fun cancelActiveCalls() {
            val snapshot = synchronized(activeCalls) { activeCalls.toList() }
            snapshot.forEach { runCatching { it.cancel() } }
        }

        private fun cleanupCacheFileIfUnreferenced(tasks: List<TransferTaskRecord>, targetTask: TransferTaskRecord?) {
            if (targetTask == null || targetTask.direction != TransferDirection.UPLOAD_CACHE) return
            val path = targetTask.sourceRef
            if (path.isBlank()) return
            val stillReferenced = tasks.any {
                it.taskId != targetTask.taskId &&
                    it.direction == TransferDirection.UPLOAD_CACHE &&
                    it.sourceRef == path &&
                    !TransferResumePlanner.isTerminalStatus(it.status)
            }
            if (!stillReferenced) {
                runCatching { File(path).delete() }
            }
        }

        fun ensureLoaded(context: Context) {
            val store = getStore(context)
            val isRunning = activeServiceRef?.isQueueRunning?.get() == true
            val tasks = store.load(recoverInterrupted = !isRunning)
            storeLoaded = true
            refreshQueueFlow(tasks)
        }

        fun syncActiveAccount(context: Context, accountScope: String) {
            ensureLoaded(context)
            activeAccountScopeOverride = accountScope
            val store = getStore(context)
            val runningId = activeTaskId
            if (runningId != null) {
                val runningTask = _queueTasks.value.firstOrNull { it.taskId == runningId }
                if (runningTask != null &&
                    runningTask.accountScope.isNotBlank() &&
                    runningTask.accountScope != accountScope
                ) {
                    cancelActiveTaskWithReason(StopReason.ACCOUNT_SWITCHED)
                }
            }
            val updated = store.pauseOtherAccountActiveTasks(accountScope)
            refreshQueueFlow(updated)
            val currentScope = accountScope
            if (TransferResumePlanner.computeNextRunnableTask(updated, currentScope) != null) {
                wakeServiceQueue(context)
            }
        }

        fun startUpload(context: Context, remoteDir: String, uris: List<Uri>) {
            if (uris.isEmpty()) return
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_UPLOAD
                putExtra(EXTRA_REMOTE_DIR, remoteDir)
                putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map { it.toString() }))
            }
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "startUpload failed: ${e.javaClass.simpleName}")
            }
        }

        /**
         * 上传已暂存到应用缓存目录的外部共享文件（避免源 App URI 权限失效，仅单任务完成或显式取消时清理）
         */
        fun startUploadCachedFiles(context: Context, remoteDir: String, files: List<Pair<String, String>>) {
            if (files.isEmpty()) return
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_UPLOAD_CACHE
                putExtra(EXTRA_REMOTE_DIR, remoteDir)
                putStringArrayListExtra(EXTRA_CACHE_PATHS, ArrayList(files.map { it.first }))
                putStringArrayListExtra(EXTRA_CACHE_NAMES, ArrayList(files.map { it.second }))
            }
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "startUploadCachedFiles failed: ${e.javaClass.simpleName}")
            }
        }

        fun startDownload(context: Context, remoteFullPath: String, fileName: String) {
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_DOWNLOAD
                putExtra(EXTRA_REMOTE_PATH, remoteFullPath)
                putExtra(EXTRA_FILE_NAME, fileName)
            }
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "startDownload failed: ${e.javaClass.simpleName}")
            }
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
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "startDownloadBatch failed: ${e.javaClass.simpleName}")
            }
        }

        fun cancelCurrent(context: Context) {
            val runningId = activeTaskId
            if (runningId != null) {
                cancelTask(context, runningId)
                return
            }
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_CANCEL
            }
            runCatching { context.startService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "cancelCurrent failed: ${e.javaClass.simpleName}")
            }
        }

        fun cancelTask(context: Context, taskId: String) {
            ensureLoaded(context)
            val store = getStore(context)
            val target = _queueTasks.value.firstOrNull { it.taskId == taskId }
            if (taskId == activeTaskId) {
                cancelActiveTaskWithReason(StopReason.CANCELED)
                return
            }
            val updated = store.cancelTask(taskId)
            cleanupCacheFileIfUnreferenced(updated, target)
            refreshQueueFlow(updated)
        }

        fun pauseCurrent(context: Context) {
            ensureLoaded(context)
            val runningId = activeTaskId
            if (runningId != null) {
                cancelActiveTaskWithReason(StopReason.PAUSED)
                return
            }
            val intent = Intent(context, TransferService::class.java).apply {
                action = ACTION_PAUSE
            }
            runCatching { context.startService(intent) }.onFailure { e ->
                android.util.Log.w("TransferService", "pauseCurrent failed: ${e.javaClass.simpleName}")
            }
        }

        fun resumeTask(context: Context, taskId: String) {
            ensureLoaded(context)
            val updated = getStore(context).resumeTask(taskId)
            refreshQueueFlow(updated)
            if (updated.any { it.taskId == taskId && it.status == TransferTaskStatus.QUEUED }) {
                wakeServiceQueue(context)
            }
        }

        fun retryTask(context: Context, taskId: String) {
            ensureLoaded(context)
            val updated = getStore(context).retryTask(taskId)
            refreshQueueFlow(updated)
            if (updated.any { it.taskId == taskId && it.status == TransferTaskStatus.QUEUED }) {
                wakeServiceQueue(context)
            }
        }

        fun removeTask(context: Context, taskId: String) {
            ensureLoaded(context)
            val store = getStore(context)
            val target = _queueTasks.value.firstOrNull { it.taskId == taskId }
            if (taskId == activeTaskId) {
                cancelActiveTaskWithReason(StopReason.REMOVED)
                return
            }
            val updated = store.removeTask(taskId)
            cleanupCacheFileIfUnreferenced(updated, target)
            refreshQueueFlow(updated)
        }

        fun clearFinishedHistory(context: Context) {
            ensureLoaded(context)
            val updated = getStore(context).clearFinishedHistory()
            refreshQueueFlow(updated)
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
    private val enqueueMutex = Mutex()
    private val queueLoopMutex = Mutex()
    private val pendingEnqueueCount = AtomicInteger(0)
    private val isQueueRunning = AtomicBoolean(false)
    private val lastCreatedAtMs = AtomicLong(0L)
    private val openList = OpenListClient()
    private val http = SharedHttpPool.newClient(connectSec = 12, readSec = 180, writeSec = 600, forceHttp1 = true)
    private var lastSummaryMessage: String = "传输队列已完成"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeServiceRef = this
        val ch = NotificationChannel(CHANNEL_ID, "后台文件上传与下载", NotificationManager.IMPORTANCE_LOW).apply {
            description = "后台传输文件并实时显示速率与预计剩余时间"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        if (!storeLoaded) {
            ensureLoaded(applicationContext)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val runningId = activeTaskId
                if (runningId != null) {
                    cancelActiveTaskWithReason(StopReason.CANCELED)
                } else {
                    stopForegroundAndSelf(null)
                }
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                if (activeTaskId != null) {
                    cancelActiveTaskWithReason(StopReason.PAUSED)
                }
                return START_NOT_STICKY
            }
            ACTION_WAKE_QUEUE -> {
                if (!startForegroundSafe(buildNotif("⏳ 正在恢复传输队列...", "准备继续排队任务...", 0, true))) {
                    return START_NOT_STICKY
                }
                kickQueueLoop()
                return START_NOT_STICKY
            }
            ACTION_UPLOAD -> {
                val remoteDir = intent.getStringExtra(EXTRA_REMOTE_DIR) ?: "/"
                val uriStrings = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
                if (uriStrings.isEmpty()) return START_NOT_STICKY
                if (!startForegroundSafe(buildNotif("📤 已加入上传队列...", "准备后台上传 (${uriStrings.size} 项)", 0, true))) {
                    return START_NOT_STICKY
                }
                enqueueInBackground {
                    enqueueUriUploads(remoteDir, uriStrings)
                }
            }
            ACTION_UPLOAD_CACHE -> {
                val remoteDir = intent.getStringExtra(EXTRA_REMOTE_DIR) ?: "/"
                val paths = intent.getStringArrayListExtra(EXTRA_CACHE_PATHS).orEmpty()
                val names = intent.getStringArrayListExtra(EXTRA_CACHE_NAMES).orEmpty()
                if (paths.isEmpty()) return START_NOT_STICKY
                if (!startForegroundSafe(buildNotif("📤 已加入共享上传队列...", "准备上传 (${paths.size} 项)", 0, true))) {
                    return START_NOT_STICKY
                }
                enqueueInBackground {
                    val items = paths.mapIndexed { i, p -> p to (names.getOrNull(i) ?: File(p).name) }
                    enqueueCachedUploads(remoteDir, items)
                }
            }
            ACTION_DOWNLOAD -> {
                val fullPath = intent.getStringExtra(EXTRA_REMOTE_PATH) ?: return START_NOT_STICKY
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME) ?: "download.bin"
                if (!startForegroundSafe(buildNotif("⬇️ 已加入下载队列: $fileName", "等待排队执行...", 0, true))) {
                    return START_NOT_STICKY
                }
                enqueueInBackground {
                    enqueueSingleDownload(fullPath, fileName)
                }
            }
            ACTION_DOWNLOAD_BATCH -> {
                val paths = intent.getStringArrayListExtra(EXTRA_BATCH_PATHS) ?: return START_NOT_STICKY
                val names = intent.getStringArrayListExtra(EXTRA_BATCH_NAMES) ?: return START_NOT_STICKY
                val isDirs = intent.getBooleanArrayExtra(EXTRA_BATCH_IS_DIRS) ?: BooleanArray(paths.size)
                if (paths.isEmpty()) return START_NOT_STICKY
                if (!startForegroundSafe(buildNotif("⬇️ 已加入批量下载 (${paths.size} 项)...", "等待解析目录...", 0, true))) {
                    return START_NOT_STICKY
                }
                enqueueInBackground {
                    val entries = paths.mapIndexed { i, p ->
                        BatchEntrySpec(
                            remotePath = p,
                            name = names.getOrNull(i) ?: p.substringAfterLast('/'),
                            isDir = isDirs.getOrElse(i) { false }
                        )
                    }
                    enqueueBatchDownload(entries)
                }
            }
            else -> {
                if (!isQueueRunning.get() && pendingEnqueueCount.get() == 0) {
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSafe(notif: Notification): Boolean {
        return runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        }.onFailure { e ->
            android.util.Log.w("TransferService", "startForeground failed: ${e.javaClass.simpleName}")
            stopSelf()
        }.isSuccess
    }

    private fun nextMonotonicTimestamp(): Long {
        while (true) {
            val prev = lastCreatedAtMs.get()
            val candidate = maxOf(System.currentTimeMillis(), prev + 1L)
            if (lastCreatedAtMs.compareAndSet(prev, candidate)) return candidate
        }
    }

    private suspend fun currentAccountScope(): String {
        activeAccountScopeOverride?.let { return it }
        val cfg = runCatching { ServerConfigStore(applicationContext).getCurrent() }.getOrNull() ?: return ""
        return computeAccountScope(cfg)
    }

    private fun enqueueInBackground(block: suspend () -> Unit) {
        pendingEnqueueCount.incrementAndGet()
        scope.launch {
            try {
                enqueueMutex.withLock {
                    if (!storeLoaded) ensureLoaded(applicationContext)
                    block()
                }
            } catch (e: Exception) {
                android.util.Log.w("TransferService", "enqueue failed: ${e.javaClass.simpleName}")
            } finally {
                pendingEnqueueCount.decrementAndGet()
                kickQueueLoop()
            }
        }
    }

    private suspend fun enqueueUriUploads(remoteDir: String, uriStrings: List<String>) {
        val accountScope = currentAccountScope()
        val batchId = UUID.randomUUID().toString()
        val now = nextMonotonicTimestamp()
        val records = uriStrings.mapIndexed { idx, uriStr ->
            val uri = Uri.parse(uriStr)
            var fileName = "upload_${now}_$idx"
            var totalBytes = -1L
            runCatching {
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (nIdx >= 0) fileName = c.getString(nIdx) ?: fileName
                        if (sIdx >= 0) totalBytes = c.getLong(sIdx)
                    }
                }
            }
            val targetPath = if (remoteDir == "/" || remoteDir.isBlank()) {
                "/$fileName"
            } else {
                "${remoteDir.trimEnd('/')}/$fileName"
            }
            TransferTaskRecord(
                taskId = UUID.randomUUID().toString(),
                batchId = batchId,
                accountScope = accountScope,
                direction = TransferDirection.UPLOAD_URI,
                sourceRef = uriStr,
                targetPath = targetPath,
                fileName = fileName,
                totalBytes = totalBytes,
                status = TransferTaskStatus.QUEUED,
                createdAtMs = nextMonotonicTimestamp(),
                updatedAtMs = now
            )
        }
        val updated = getStore(applicationContext).enqueue(records)
        refreshQueueFlow(updated)
    }

    private suspend fun enqueueCachedUploads(remoteDir: String, items: List<Pair<String, String>>) {
        val accountScope = currentAccountScope()
        val batchId = UUID.randomUUID().toString()
        val now = nextMonotonicTimestamp()
        val records = items.map { (path, name) ->
            val file = File(path)
            val totalBytes = if (file.exists()) file.length() else -1L
            val targetPath = if (remoteDir == "/" || remoteDir.isBlank()) {
                "/$name"
            } else {
                "${remoteDir.trimEnd('/')}/$name"
            }
            TransferTaskRecord(
                taskId = UUID.randomUUID().toString(),
                batchId = batchId,
                accountScope = accountScope,
                direction = TransferDirection.UPLOAD_CACHE,
                sourceRef = path,
                targetPath = targetPath,
                fileName = name,
                totalBytes = totalBytes,
                status = TransferTaskStatus.QUEUED,
                createdAtMs = nextMonotonicTimestamp(),
                updatedAtMs = now
            )
        }
        val updated = getStore(applicationContext).enqueue(records)
        refreshQueueFlow(updated)
    }

    private suspend fun enqueueSingleDownload(fullPath: String, fileName: String) {
        val accountScope = currentAccountScope()
        val batchId = UUID.randomUUID().toString()
        val ts = nextMonotonicTimestamp()
        val record = TransferTaskRecord(
            taskId = UUID.randomUUID().toString(),
            batchId = batchId,
            accountScope = accountScope,
            direction = TransferDirection.DOWNLOAD_FILE,
            sourceRef = fullPath,
            targetPath = "Download/my_au_conputer",
            fileName = fileName,
            relativeSubDir = "",
            status = TransferTaskStatus.QUEUED,
            createdAtMs = ts,
            updatedAtMs = ts
        )
        val updated = getStore(applicationContext).enqueue(listOf(record))
        refreshQueueFlow(updated)
    }

    private suspend fun enqueueBatchDownload(entries: List<BatchEntrySpec>) {
        val accountScope = currentAccountScope()
        val batchId = UUID.randomUUID().toString()
        val ts = nextMonotonicTimestamp()
        val hasDir = entries.any { it.isDir }
        val records = if (!hasDir) {
            entries.map { e ->
                TransferTaskRecord(
                    taskId = UUID.randomUUID().toString(),
                    batchId = batchId,
                    accountScope = accountScope,
                    direction = TransferDirection.DOWNLOAD_FILE,
                    sourceRef = e.remotePath,
                    targetPath = "Download/my_au_conputer",
                    fileName = e.name,
                    relativeSubDir = "",
                    status = TransferTaskStatus.QUEUED,
                    createdAtMs = nextMonotonicTimestamp(),
                    updatedAtMs = ts
                )
            }
        } else {
            listOf(
                TransferTaskRecord(
                    taskId = UUID.randomUUID().toString(),
                    batchId = batchId,
                    accountScope = accountScope,
                    direction = TransferDirection.DOWNLOAD_BATCH,
                    sourceRef = TransferQueueJsonCodec.encodeBatchEntries(entries),
                    targetPath = "Download/my_au_conputer",
                    fileName = "批量下载 (${entries.size} 项)",
                    status = TransferTaskStatus.QUEUED,
                    createdAtMs = ts,
                    updatedAtMs = ts
                )
            )
        }
        val updated = getStore(applicationContext).enqueue(records)
        refreshQueueFlow(updated)
    }

    private fun kickQueueLoop() {
        if (isQueueRunning.compareAndSet(false, true)) {
            scope.launch {
                processQueueLoop()
            }
        }
    }

    private suspend fun processQueueLoop() {
        try {
            queueLoopMutex.withLock {
                if (!storeLoaded) ensureLoaded(applicationContext)
                while (coroutineContext.isActive) {
                    val accountScope = currentAccountScope()
                    val currentTasks = getStore(applicationContext).load(recoverInterrupted = false)
                    refreshQueueFlow(currentTasks)
                    val nextTask = TransferResumePlanner.computeNextRunnableTask(currentTasks, accountScope)
                    if (nextTask == null) {
                        if (pendingEnqueueCount.get() > 0) {
                            kotlinx.coroutines.delay(40L)
                            continue
                        }
                        break
                    }
                    executeSingleTask(nextTask)
                }
            }
        } finally {
            isQueueRunning.set(false)
            if (pendingEnqueueCount.get() > 0) {
                kickQueueLoop()
            } else {
                val accountScope = runCatching { currentAccountScope() }.getOrDefault("")
                val remaining = getStore(applicationContext).load(recoverInterrupted = false)
                if (TransferResumePlanner.computeNextRunnableTask(remaining, accountScope) != null) {
                    kickQueueLoop()
                } else {
                    stopForegroundAndSelf(lastSummaryMessage)
                }
            }
        }
    }

    private suspend fun executeSingleTask(initialTask: TransferTaskRecord) {
        val taskId = initialTask.taskId
        stopReasons.remove(taskId)
        activeTaskId = taskId
        val job = scope.launch {
            when (initialTask.direction) {
                TransferDirection.DOWNLOAD_BATCH -> runBatchPrepareTask(initialTask)
                TransferDirection.UPLOAD_URI,
                TransferDirection.UPLOAD_CACHE -> runUploadTask(initialTask)
                TransferDirection.DOWNLOAD_FILE -> runDownloadTask(initialTask)
            }
        }
        activeTaskJob = job
        try {
            job.join()
        } finally {
            activeTaskJob = null
            activeTaskId = null
            stopReasons.remove(taskId)
            cancelActiveCalls()
        }
    }

    private fun isTaskAborted(taskId: String): Boolean = stopReasons.containsKey(taskId)

    private fun registerActiveCall(call: Call) {
        synchronized(activeCalls) { activeCalls.add(call) }
    }

    private fun unregisterActiveCall(call: Call) {
        synchronized(activeCalls) { activeCalls.remove(call) }
    }

    private fun updateTaskInStore(
        taskId: String,
        transform: (TransferTaskRecord) -> TransferTaskRecord
    ): TransferTaskRecord? {
        val updated = getStore(applicationContext).updateTask(taskId, transform)
        refreshQueueFlow(updated)
        return updated.firstOrNull { it.taskId == taskId }
    }

    private fun buildIndexLabel(task: TransferTaskRecord): String {
        val batchTasks = _queueTasks.value.filter {
            it.batchId == task.batchId && it.direction != TransferDirection.DOWNLOAD_BATCH
        }
        if (batchTasks.size <= 1) return ""
        val idx = batchTasks.indexOfFirst { it.taskId == task.taskId }
        return if (idx >= 0) "(${idx + 1}/${batchTasks.size}) " else ""
    }

    private suspend fun resolveConnectedConfig(task: TransferTaskRecord): Triple<ServerConfig, String, String>? {
        val cfg = ServerConfigStore(applicationContext).getCurrent()
        val liveScope = activeAccountScopeOverride ?: computeAccountScope(cfg)
        if (task.accountScope.isNotBlank() && task.accountScope != liveScope) {
            withContext(NonCancellable) {
                updateTaskInStore(task.taskId) {
                    it.copy(
                        status = TransferTaskStatus.PAUSED,
                        errorCategory = "ACCOUNT_SWITCHED",
                        errorMessage = "已切换账号，任务已暂停",
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
            }
            return null
        }
        val ep = SmartEndpointResolver.resolve(cfg)
        if (ep.host.isBlank()) error("尚未配置服务器地址")
        val tok = openList.ensureToken(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword)
        return Triple(cfg, ep.host, tok)
    }

    private suspend fun runBatchPrepareTask(task: TransferTaskRecord) {
        val taskId = task.taskId
        try {
            updateTaskInStore(taskId) {
                it.copy(
                    status = TransferTaskStatus.PREPARING,
                    errorCategory = "",
                    errorMessage = "",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            publishPreparingNotification(task.fileName)
            val resolved = resolveConnectedConfig(task) ?: return
            val (cfg, host, _) = resolved
            val entries = TransferQueueJsonCodec.decodeBatchEntries(task.sourceRef)
            val collected = mutableListOf<Triple<String, String, String>>()
            for (entry in entries) {
                if (isTaskAborted(taskId) || !coroutineContext.isActive) throw CancellationException("Aborted")
                if (entry.isDir) {
                    collectFilesRecursively(
                        taskId = taskId,
                        host = host,
                        nasPort = cfg.nasPort,
                        nasUser = cfg.nasUsername,
                        nasPass = cfg.nasPassword,
                        remoteDir = entry.remotePath,
                        relativeSubDir = entry.name,
                        depth = 0,
                        out = collected
                    )
                } else {
                    collected += Triple(entry.remotePath, entry.name, "")
                }
            }
            if (collected.isEmpty()) {
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.COMPLETED,
                        transferredBytes = 0L,
                        totalBytes = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                lastSummaryMessage = "所选目录为空，无文件可下载"
                return
            }
            val now = System.currentTimeMillis()
            val subtasks = collected.map { (fullPath, name, subDir) ->
                val subClean = subDir.trim('/').replace("\\", "/")
                val targetPath = if (subClean.isBlank()) {
                    "Download/my_au_conputer"
                } else {
                    "Download/my_au_conputer/$subClean"
                }
                TransferTaskRecord(
                    taskId = UUID.randomUUID().toString(),
                    batchId = task.batchId,
                    accountScope = task.accountScope,
                    direction = TransferDirection.DOWNLOAD_FILE,
                    sourceRef = fullPath,
                    targetPath = targetPath,
                    fileName = name,
                    relativeSubDir = subDir,
                    status = TransferTaskStatus.QUEUED,
                    createdAtMs = task.createdAtMs,
                    updatedAtMs = now
                )
            }
            val replaced = getStore(applicationContext).replaceTaskWithSubtasks(taskId, subtasks)
            refreshQueueFlow(replaced)
            lastSummaryMessage = "批量下载队列已展开 (${subtasks.size} 个文件)"
        } catch (ce: CancellationException) {
            handleTaskCancellation(task, ce)
        } catch (e: Exception) {
            handleTaskFailure(task, e)
        }
    }

    private suspend fun collectFilesRecursively(
        taskId: String,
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
        if (isTaskAborted(taskId) || !coroutineContext.isActive) throw CancellationException("Aborted")
        val children = openList.listDir(host, nasPort, nasUser, nasPass, remoteDir).getOrElse { return }
        for (child in children) {
            if (isTaskAborted(taskId) || !coroutineContext.isActive) throw CancellationException("Aborted")
            val childPath = if (remoteDir == "/") "/${child.name}" else "${remoteDir.trimEnd('/')}/${child.name}"
            if (child.isDir) {
                val nextSub = if (relativeSubDir.isBlank()) child.name else "$relativeSubDir/${child.name}"
                collectFilesRecursively(taskId, host, nasPort, nasUser, nasPass, childPath, nextSub, depth + 1, out)
            } else {
                out += Triple(childPath, child.name, relativeSubDir)
            }
        }
    }

    private suspend fun runUploadTask(task: TransferTaskRecord) {
        val taskId = task.taskId
        val idxLabel = buildIndexLabel(task)
        try {
            updateTaskInStore(taskId) {
                it.copy(
                    status = TransferTaskStatus.RUNNING,
                    errorCategory = "",
                    errorMessage = "",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            val resolved = resolveConnectedConfig(task) ?: return
            val (cfg, host, tok) = resolved

            val cacheFile = if (task.direction == TransferDirection.UPLOAD_CACHE) File(task.sourceRef) else null
            if (cacheFile != null && !cacheFile.exists()) {
                error("本地共享暂存文件不存在，无法上传")
            }
            val uri = if (task.direction == TransferDirection.UPLOAD_URI) Uri.parse(task.sourceRef) else null
            val totalBytes = if (cacheFile != null) {
                cacheFile.length()
            } else {
                task.totalBytes
            }
            val encodedPath = URLEncoder.encode(task.targetPath, "UTF-8").replace("+", "%20")
            val startMs = System.currentTimeMillis()
            var lastUiMs = 0L

            val body = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength(): Long = if (totalBytes >= 0L) totalBytes else -1L
                override fun isOneShot(): Boolean = true
                override fun writeTo(sink: BufferedSink) {
                    val stream = if (cacheFile != null) {
                        cacheFile.inputStream()
                    } else {
                        contentResolver.openInputStream(uri!!) ?: error("无法读取本地文件")
                    }
                    stream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        while (true) {
                            if (isTaskAborted(taskId)) throw CancellationException("Task aborted")
                            val read = input.read(buf)
                            if (read <= 0) break
                            sink.write(buf, 0, read)
                            sent += read
                            val now = System.currentTimeMillis()
                            if (now - lastUiMs >= 350L || (totalBytes > 0L && sent >= totalBytes)) {
                                lastUiMs = now
                                publishProgress(true, task.fileName, idxLabel, sent, totalBytes, startMs, now, 0L)
                            }
                        }
                    }
                }
            }

            val req = Request.Builder()
                .url("${SharedHttpPool.buildUrlFor(host, cfg.nasPort, isNas = true)}/api/fs/put")
                .header("Authorization", tok)
                .header("File-Path", encodedPath)
                .header("As-Task", "false")
                .put(body)
                .build()

            val call = http.newCall(req)
            registerActiveCall(call)
            try {
                call.execute().use { resp ->
                    when (resp.code) {
                        401, 403 -> error("鉴权失败 (HTTP ${resp.code})，请检查 Token 或重新登录")
                        404 -> error("安全网关拒绝或签名校验失败 (HTTP 404)")
                        429 -> error("当前设备已触发服务端防爆破保护 (HTTP 429)")
                    }
                    val raw = resp.body?.string().orEmpty()
                    val j = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                    if (!resp.isSuccessful && j.optInt("code") == 0) error("上传失败 (HTTP ${resp.code})")
                    if (j.optInt("code") != 200) error(j.optString("message", "上传失败"))
                }
            } finally {
                unregisterActiveCall(call)
            }

            val remoteDir = task.targetPath.substringBeforeLast('/', "").ifBlank { "/" }
            OpenListClient.invalidateDir(host, cfg.nasPort, remoteDir)

            val doneNow = System.currentTimeMillis()
            val updated = getStore(applicationContext).updateTask(taskId) {
                it.copy(
                    status = TransferTaskStatus.COMPLETED,
                    totalBytes = if (totalBytes >= 0L) totalBytes else it.totalBytes,
                    transferredBytes = if (totalBytes >= 0L) totalBytes else it.transferredBytes,
                    errorCategory = "",
                    errorMessage = "",
                    updatedAtMs = doneNow
                )
            }
            refreshQueueFlow(updated)
            cleanupCacheFileIfUnreferenced(updated, task)
            lastSummaryMessage = "✅ 上传完成: ${task.fileName}"
        } catch (ce: CancellationException) {
            handleTaskCancellation(task, ce)
        } catch (e: Exception) {
            handleTaskFailure(task, e)
        }
    }

    private suspend fun runDownloadTask(initialTask: TransferTaskRecord) {
        val taskId = initialTask.taskId
        val idxLabel = buildIndexLabel(initialTask)
        var activeSegments: List<RangeSegmentState> = initialTask.segments
        var activeSegWritten: LongArray? = null

        try {
            updateTaskInStore(taskId) {
                it.copy(
                    status = TransferTaskStatus.PREPARING,
                    errorCategory = "",
                    errorMessage = "",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            val resolved = resolveConnectedConfig(initialTask) ?: return
            val (cfg, host, tok) = resolved

            val meta = openList.getFileMeta(host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword, initialTask.sourceRef)
                .getOrThrow()
            val probe = probeRangeMetadata(meta.rawUrl, tok, meta)

            val store = getStore(applicationContext)
            val partFile = store.partFileFor(taskId)
            val hasPriorRangeState = initialTask.segments.isNotEmpty() &&
                initialTask.segments.any { it.written > 0L }

            if (hasPriorRangeState) {
                if (!TransferResumePlanner.canResumeWithVersion(
                        savedVersionTag = initialTask.versionTag,
                        currentVersionTag = probe.versionTag,
                        savedTotalBytes = initialTask.totalBytes,
                        currentTotalBytes = probe.totalBytes
                    )
                ) {
                    store.deletePartFile(taskId)
                    updateTaskInStore(taskId) {
                        it.copy(
                            status = TransferTaskStatus.FAILED,
                            segments = emptyList(),
                            partFileName = "",
                            versionTag = "",
                            transferredBytes = 0L,
                            errorCategory = "VERSION_CHANGED",
                            errorMessage = "远端文件已更新，请重新下载",
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    lastSummaryMessage = "⚠️ 远端文件已更新，请重新下载: ${initialTask.fileName}"
                    return
                }
                if (!probe.supportsRange) {
                    store.deletePartFile(taskId)
                    updateTaskInStore(taskId) {
                        it.copy(
                            status = TransferTaskStatus.FAILED,
                            segments = emptyList(),
                            partFileName = "",
                            versionTag = "",
                            transferredBytes = 0L,
                            errorCategory = "RANGE_UNSUPPORTED",
                            errorMessage = "服务端暂不支持分段续传，请重新下载",
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    lastSummaryMessage = "⚠️ 服务端不支持分段续传，请重新下载: ${initialTask.fileName}"
                    return
                }
                if (!partFile.exists() || partFile.length() > probe.totalBytes) {
                    store.deletePartFile(taskId)
                    updateTaskInStore(taskId) {
                        it.copy(
                            status = TransferTaskStatus.FAILED,
                            segments = emptyList(),
                            partFileName = "",
                            transferredBytes = 0L,
                            errorCategory = "PART_MISSING",
                            errorMessage = "本地续传缓存失效，请重新下载",
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    lastSummaryMessage = "⚠️ 本地续传缓存失效，请重新下载: ${initialTask.fileName}"
                    return
                }
            }

            if (probe.totalBytes == 0L) {
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.VERIFYING,
                        totalBytes = 0L,
                        transferredBytes = 0L,
                        versionTag = probe.versionTag,
                        segments = emptyList(),
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                if (!partFile.exists()) {
                    partFile.parentFile?.mkdirs()
                    partFile.createNewFile()
                }
                publishPartFileToMediaStore(partFile, initialTask.fileName, initialTask.relativeSubDir)
                store.deletePartFile(taskId)
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.COMPLETED,
                        totalBytes = 0L,
                        transferredBytes = 0L,
                        partFileName = "",
                        errorCategory = "",
                        errorMessage = "",
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                lastSummaryMessage = "✅ 已下载至 ${initialTask.targetPath}/${initialTask.fileName}"
                return
            }

            if (probe.supportsRange && probe.versionTag.isNotBlank() && probe.totalBytes > 0L) {
                val segmentsToUse = if (hasPriorRangeState) {
                    initialTask.segments
                } else {
                    store.deletePartFile(taskId)
                    TransferResumePlanner.planSegments(probe.totalBytes)
                }
                activeSegments = segmentsToUse
                val segWritten = LongArray(segmentsToUse.size) { i -> segmentsToUse[i].written }
                activeSegWritten = segWritten

                val alreadySum = segWritten.sum()
                val remainingNeeded = (probe.totalBytes - alreadySum).coerceAtLeast(0L)
                if (remainingNeeded > 0L) {
                    val avail = runCatching { StatFs(applicationContext.filesDir.absolutePath).availableBytes }
                        .getOrDefault(Long.MAX_VALUE)
                    if (avail < remainingNeeded) {
                        updateTaskInStore(taskId) {
                            it.copy(
                                status = TransferTaskStatus.FAILED,
                                totalBytes = probe.totalBytes,
                                transferredBytes = alreadySum,
                                versionTag = probe.versionTag,
                                segments = segmentsToUse,
                                partFileName = partFile.name,
                                errorCategory = "DISK_FULL",
                                errorMessage = "设备存储空间不足，无法继续下载",
                                updatedAtMs = System.currentTimeMillis()
                            )
                        }
                        lastSummaryMessage = "❌ 设备存储空间不足: ${initialTask.fileName}"
                        return
                    }
                }

                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.RUNNING,
                        totalBytes = probe.totalBytes,
                        transferredBytes = alreadySum,
                        versionTag = probe.versionTag,
                        segments = segmentsToUse,
                        partFileName = partFile.name,
                        errorCategory = "",
                        errorMessage = "",
                        updatedAtMs = System.currentTimeMillis()
                    )
                }

                if (!TransferResumePlanner.isAllSegmentsComplete(segmentsToUse, probe.totalBytes)) {
                    partFile.parentFile?.mkdirs()
                    val totalWrittenAtomic = AtomicLong(alreadySum)
                    val lastFlushBytes = AtomicLong(alreadySum)
                    val lastFlushTimeMs = AtomicLong(System.currentTimeMillis())
                    val lastUiMs = AtomicLong(0L)
                    val startMs = System.currentTimeMillis()

                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.channel.use { channel ->
                            try {
                                coroutineScope {
                                    segmentsToUse.mapIndexed { segIdx, seg ->
                                        async(Dispatchers.IO) {
                                            val already = segWritten[segIdx]
                                            if (already >= seg.length) return@async
                                            val reqStart = seg.start + already
                                            val reqEnd = seg.end
                                            val expectedLen = reqEnd - reqStart + 1L
                                            val partReq = Request.Builder()
                                                .url(meta.rawUrl)
                                                .header("Authorization", tok)
                                                .header("Range", "bytes=$reqStart-$reqEnd")
                                                .build()
                                            val call = http.newCall(partReq)
                                            registerActiveCall(call)
                                            try {
                                                call.execute().use { resp ->
                                                    TransferResumePlanner.validateRangeResponse(
                                                        httpCode = resp.code,
                                                        contentRangeHeader = resp.header("Content-Range"),
                                                        expectedStart = reqStart,
                                                        expectedEnd = reqEnd,
                                                        expectedTotal = probe.totalBytes
                                                    ).getOrThrow()
                                                    val body = resp.body ?: error("分片 #$segIdx 空响应体")
                                                    body.byteStream().use { stream ->
                                                        RangeSegmentWriter.copyStreamToChannel(
                                                            input = stream,
                                                            channel = channel,
                                                            startOffset = reqStart,
                                                            expectedBytes = expectedLen,
                                                            isAborted = { isTaskAborted(taskId) || !coroutineContext.isActive }
                                                        ) { delta, writtenInCall ->
                                                            synchronized(segWritten) {
                                                                segWritten[segIdx] = already + writtenInCall
                                                            }
                                                            val totalDone = totalWrittenAtomic.addAndGet(delta)
                                                            val now = System.currentTimeMillis()
                                                            val prevUi = lastUiMs.get()
                                                            if ((now - prevUi >= 300L || totalDone >= probe.totalBytes) &&
                                                                lastUiMs.compareAndSet(prevUi, now)
                                                            ) {
                                                                publishProgress(
                                                                    isUpload = false,
                                                                    fileName = initialTask.fileName,
                                                                    idxLabel = idxLabel,
                                                                    done = totalDone,
                                                                    total = probe.totalBytes,
                                                                    startMs = startMs,
                                                                    nowMs = now,
                                                                    baselineBytes = alreadySum
                                                                )
                                                            }
                                                            val prevFlushT = lastFlushTimeMs.get()
                                                            val prevFlushB = lastFlushBytes.get()
                                                            if ((totalDone - prevFlushB >= 512L * 1024L || now - prevFlushT >= 1000L) &&
                                                                lastFlushTimeMs.compareAndSet(prevFlushT, now)
                                                            ) {
                                                                lastFlushBytes.set(totalDone)
                                                                runCatching { channel.force(false) }
                                                                persistSegmentProgress(taskId, segmentsToUse, segWritten, totalDone, now)
                                                            }
                                                        }
                                                    }
                                                }
                                            } finally {
                                                unregisterActiveCall(call)
                                            }
                                        }
                                    }.awaitAll()
                                }
                            } finally {
                                runCatching { channel.force(false) }
                                val finalTotal = synchronized(segWritten) { segWritten.sum() }
                                persistSegmentProgress(
                                    taskId = taskId,
                                    baseSegments = segmentsToUse,
                                    segWritten = segWritten,
                                    totalDone = finalTotal,
                                    nowMs = System.currentTimeMillis()
                                )
                            }
                        }
                    }
                }

                val finalSegments = snapshotSegments(segmentsToUse, segWritten)
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.VERIFYING,
                        segments = finalSegments,
                        transferredBytes = probe.totalBytes,
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                publishVerifyingNotification(initialTask.fileName)
                if (!TransferResumePlanner.isAllSegmentsComplete(finalSegments, probe.totalBytes) ||
                    !partFile.exists() ||
                    partFile.length() != probe.totalBytes
                ) {
                    error("分段校验未通过，文件长度不一致")
                }
                publishPartFileToMediaStore(partFile, initialTask.fileName, initialTask.relativeSubDir)
                store.deletePartFile(taskId)
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.COMPLETED,
                        totalBytes = probe.totalBytes,
                        transferredBytes = probe.totalBytes,
                        partFileName = "",
                        errorCategory = "",
                        errorMessage = "",
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                lastSummaryMessage = "✅ 已下载至 ${initialTask.targetPath}/${initialTask.fileName}"
            } else {
                // 不支持 Range 或无可靠 versionTag：单流写入临时文件 -> 核验 -> 一次性发布 MediaStore
                store.deletePartFile(taskId)
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.RUNNING,
                        totalBytes = probe.totalBytes,
                        transferredBytes = 0L,
                        segments = emptyList(),
                        partFileName = partFile.name,
                        errorCategory = "",
                        errorMessage = "",
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                val req = Request.Builder()
                    .url(meta.rawUrl)
                    .header("Authorization", tok)
                    .build()
                val call = http.newCall(req)
                registerActiveCall(call)
                var totalDownloaded = 0L
                var expectedStreamTotal = probe.totalBytes
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val body = resp.body ?: error("空文件流")
                        val bodyLen = body.contentLength()
                        if (expectedStreamTotal < 0L && bodyLen >= 0L) expectedStreamTotal = bodyLen
                        partFile.parentFile?.mkdirs()
                        val startMs = System.currentTimeMillis()
                        var lastUiMs = 0L
                        partFile.outputStream().use { out ->
                            body.byteStream().use { input ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    if (isTaskAborted(taskId) || !coroutineContext.isActive) {
                                        throw CancellationException("Aborted")
                                    }
                                    val r = input.read(buf)
                                    if (r <= 0) break
                                    out.write(buf, 0, r)
                                    totalDownloaded += r
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiMs >= 350L || (expectedStreamTotal > 0L && totalDownloaded >= expectedStreamTotal)) {
                                        lastUiMs = now
                                        publishProgress(false, initialTask.fileName, idxLabel, totalDownloaded, expectedStreamTotal, startMs, now, 0L)
                                    }
                                }
                                out.flush()
                            }
                        }
                    }
                } finally {
                    unregisterActiveCall(call)
                }

                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.VERIFYING,
                        totalBytes = if (expectedStreamTotal >= 0L) expectedStreamTotal else totalDownloaded,
                        transferredBytes = totalDownloaded,
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                publishVerifyingNotification(initialTask.fileName)
                if (expectedStreamTotal > 0L && partFile.length() != expectedStreamTotal) {
                    error("文件长度校验失败 ($totalDownloaded/$expectedStreamTotal)")
                }
                publishPartFileToMediaStore(partFile, initialTask.fileName, initialTask.relativeSubDir)
                store.deletePartFile(taskId)
                updateTaskInStore(taskId) {
                    it.copy(
                        status = TransferTaskStatus.COMPLETED,
                        totalBytes = totalDownloaded,
                        transferredBytes = totalDownloaded,
                        partFileName = "",
                        errorCategory = "",
                        errorMessage = "",
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                lastSummaryMessage = "✅ 已下载至 ${initialTask.targetPath}/${initialTask.fileName}"
            }
        } catch (ce: CancellationException) {
            if (activeSegWritten != null) {
                val segs = snapshotSegments(activeSegments, activeSegWritten!!)
                withContext(NonCancellable) {
                    updateTaskInStore(taskId) {
                        it.copy(segments = segs, transferredBytes = segs.sumOf { s -> s.written })
                    }
                }
            }
            handleTaskCancellation(initialTask, ce)
        } catch (e: Exception) {
            handleTaskFailure(initialTask, e)
        }
    }

    private fun snapshotSegments(base: List<RangeSegmentState>, segWritten: LongArray): List<RangeSegmentState> {
        return synchronized(segWritten) {
            base.mapIndexed { idx, s -> s.copy(written = segWritten.getOrElse(idx) { s.written }) }
        }
    }

    private fun persistSegmentProgress(
        taskId: String,
        baseSegments: List<RangeSegmentState>,
        segWritten: LongArray,
        totalDone: Long,
        nowMs: Long
    ) {
        val snap = snapshotSegments(baseSegments, segWritten)
        updateTaskInStore(taskId) {
            it.copy(
                segments = snap,
                transferredBytes = totalDone,
                updatedAtMs = nowMs
            )
        }
    }

    private fun probeRangeMetadata(rawUrl: String, tok: String, meta: NasFileMeta): RangeProbeMetadata {
        val probeReq = Request.Builder()
            .url(rawUrl)
            .header("Authorization", tok)
            .header("Range", "bytes=0-0")
            .build()
        val call = http.newCall(probeReq)
        registerActiveCall(call)
        try {
            call.execute().use { resp ->
                val etag = resp.header("ETag")
                val lastModified = resp.header("Last-Modified")
                return when (resp.code) {
                    206 -> {
                        val cr = resp.header("Content-Range")
                        val parsedTotal = TransferResumePlanner
                            .validateRangeResponse(206, cr, 0L, 0L, -1L)
                            .getOrNull()
                        if (parsedTotal != null && parsedTotal >= 0L) {
                            val tag = TransferResumePlanner.buildVersionTag(
                                etag = etag,
                                lastModified = lastModified,
                                totalBytes = parsedTotal,
                                metaModified = meta.modified,
                                metaSize = meta.size
                            )
                            RangeProbeMetadata(
                                supportsRange = parsedTotal > 0L,
                                totalBytes = parsedTotal,
                                versionTag = tag
                            )
                        } else {
                            val fallbackTotal = resp.header("Content-Length")?.toLongOrNull() ?: meta.size
                            RangeProbeMetadata(
                                supportsRange = false,
                                totalBytes = fallbackTotal,
                                versionTag = TransferResumePlanner.buildVersionTag(
                                    etag, lastModified, fallbackTotal, meta.modified, meta.size
                                )
                            )
                        }
                    }
                    200 -> {
                        val cl = resp.header("Content-Length")?.toLongOrNull()
                            ?: resp.body?.contentLength()
                            ?: -1L
                        val total = if (cl >= 0L) cl else meta.size
                        RangeProbeMetadata(
                            supportsRange = false,
                            totalBytes = total,
                            versionTag = TransferResumePlanner.buildVersionTag(
                                etag, lastModified, total, meta.modified, meta.size
                            )
                        )
                    }
                    416 -> {
                        val isZero = meta.size == 0L || resp.header("Content-Range")?.trim()?.endsWith("/0") == true
                        if (isZero) {
                            RangeProbeMetadata(
                                supportsRange = false,
                                totalBytes = 0L,
                                versionTag = TransferResumePlanner.buildVersionTag(
                                    etag, lastModified, 0L, meta.modified, meta.size
                                )
                            )
                        } else {
                            error("探测文件区间失败 HTTP 416")
                        }
                    }
                    else -> error("获取文件元数据失败 HTTP ${resp.code}")
                }
            }
        } finally {
            unregisterActiveCall(call)
        }
    }

    private fun publishPartFileToMediaStore(partFile: File, fileName: String, relativeSubDir: String) {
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
        try {
            contentResolver.openOutputStream(dstUri)?.use { out ->
                partFile.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                    }
                    out.flush()
                }
            } ?: error("输出流打开失败")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(dstUri, values, null, null)
        } catch (e: Exception) {
            runCatching { contentResolver.delete(dstUri, null, null) }
            throw e
        }
    }

    private suspend fun handleTaskCancellation(task: TransferTaskRecord, ce: CancellationException) {
        val taskId = task.taskId
        val reason = stopReasons[taskId]
        val store = getStore(applicationContext)
        withContext(NonCancellable) {
            val now = System.currentTimeMillis()
            when (reason) {
                StopReason.REMOVED -> {
                    val updated = store.removeTask(taskId)
                    cleanupCacheFileIfUnreferenced(updated, task)
                    refreshQueueFlow(updated)
                    lastSummaryMessage = "已移除任务"
                }
                StopReason.CANCELED -> {
                    val updated = store.cancelTask(taskId, now)
                    cleanupCacheFileIfUnreferenced(updated, task)
                    refreshQueueFlow(updated)
                    lastSummaryMessage = "已取消传输"
                }
                StopReason.PAUSED -> {
                    val updated = store.pauseTask(taskId, "已暂停，可继续", now)
                    refreshQueueFlow(updated)
                    lastSummaryMessage = "已暂停传输，进度已保留"
                }
                StopReason.ACCOUNT_SWITCHED -> {
                    val updated = store.pauseTask(taskId, "已切换账号，任务已暂停", now)
                    refreshQueueFlow(updated)
                    lastSummaryMessage = "已切换账号，旧账号任务已暂停"
                }
                StopReason.TIMEOUT, null -> {
                    val isUpload = task.direction == TransferDirection.UPLOAD_URI ||
                        task.direction == TransferDirection.UPLOAD_CACHE
                    updateTaskInStore(taskId) {
                        it.copy(
                            status = TransferTaskStatus.PENDING_RESUME,
                            errorCategory = "INTERRUPTED",
                            errorMessage = if (isUpload) "上次中断，可重传" else "上次中断，可继续",
                            updatedAtMs = now
                        )
                    }
                    lastSummaryMessage = "传输已中断，进度已保存"
                }
            }
        }
        if (reason == null && !scope.isActive) {
            throw ce
        }
    }

    private suspend fun handleTaskFailure(task: TransferTaskRecord, e: Exception) {
        val taskId = task.taskId
        val msg = e.message ?: "网络异常"
        val isRange200Reject = msg.contains("服务端未响应分段请求")
        val store = getStore(applicationContext)
        withContext(NonCancellable) {
            android.util.Log.w("TransferService", "taskId=$taskId failed: ${e.javaClass.simpleName}")
            if (isRange200Reject) {
                store.deletePartFile(taskId)
            }
            updateTaskInStore(taskId) {
                it.copy(
                    status = TransferTaskStatus.FAILED,
                    segments = if (isRange200Reject) emptyList() else it.segments,
                    partFileName = if (isRange200Reject) "" else it.partFileName,
                    transferredBytes = if (isRange200Reject) 0L else it.transferredBytes,
                    errorCategory = if (isRange200Reject) "RANGE_200_REJECTED" else e.javaClass.simpleName,
                    errorMessage = msg,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            lastSummaryMessage = "❌ 传输失败: $msg"
        }
    }

    private fun publishPreparingNotification(fileName: String) {
        _state.value = TransferLiveState(
            active = true,
            isUpload = false,
            fileName = fileName,
            indexLabel = "",
            progress = 0f,
            transferredBytes = 0L,
            totalBytes = -1L,
            speedBytesPerSec = 0.0,
            etaSeconds = -1L,
            finishedMessage = null,
            finishedVersion = _state.value.finishedVersion
        )
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(
                NOTIF_ID,
                buildNotif("⬇️ 正在统计目录文件...", fileName, 0, true)
            )
        }
    }

    private fun publishVerifyingNotification(fileName: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(
                NOTIF_ID,
                buildNotif("⬇️ 正在核验并保存文件...", fileName, 100, true)
            )
        }
    }

    private fun publishProgress(
        isUpload: Boolean,
        fileName: String,
        idxLabel: String,
        done: Long,
        total: Long,
        startMs: Long,
        nowMs: Long,
        baselineBytes: Long
    ) {
        val elapsedSec = ((nowMs - startMs).coerceAtLeast(200L)) / 1000.0
        val sessionBytes = (done - baselineBytes).coerceAtLeast(0L)
        val speed = sessionBytes / elapsedSec
        val pct = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
        val eta = if (total > 0L && speed > 10.0) ((total - done).coerceAtLeast(0L) / speed).toLong() else -1L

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
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotif(title, sub, pctInt, true))
        }
    }

    private fun stopForegroundAndSelf(msg: String?) {
        val prevVer = _state.value.finishedVersion
        val displayMsg = msg?.takeIf { it.isNotBlank() } ?: "传输队列空闲"
        _state.value = TransferLiveState(
            active = false,
            progress = 1f,
            finishedMessage = msg,
            finishedVersion = prevVer + 1
        )
        if (!msg.isNullOrBlank()) {
            runCatching {
                getSystemService(NotificationManager::class.java)?.notify(
                    NOTIF_ID,
                    buildNotif("my_au_nas · 传输通知", displayMsg, 100, false)
                )
            }
        }
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        stopSelf()
    }

    private fun buildNotif(title: String, body: String, pct: Int, ongoing: Boolean): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pausePi = PendingIntent.getService(
            this, 2, Intent(this, TransferService::class.java).setAction(ACTION_PAUSE),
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
                    addAction(0, "暂停", pausePi)
                    addAction(0, "取消", cancelPi)
                }
            }
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        android.util.Log.w("TransferService", "FGS timeout reached (startId=$startId, fgsType=$fgsType), saving state")
        cancelActiveTaskWithReason(StopReason.TIMEOUT)
        val recovered = getStore(applicationContext).load(recoverInterrupted = true)
        refreshQueueFlow(recovered)
        val prevVer = _state.value.finishedVersion
        _state.value = TransferLiveState(
            active = false,
            finishedMessage = "已达到系统后台传输时长限制，进度已保存，可继续传输",
            finishedVersion = prevVer + 1
        )
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        if (activeServiceRef === this) activeServiceRef = null
        cancelActiveCalls()
        scope.cancel()
        super.onDestroy()
    }
}
