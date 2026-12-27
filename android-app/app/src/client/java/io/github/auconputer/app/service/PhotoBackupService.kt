package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.ContentHashUploader
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SmartEndpointResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PhotoBackupState(
    val running: Boolean = false,
    val currentFile: String = "",
    val doneCount: Int = 0,
    val totalPending: Int = 0,
    val skippedCount: Int = 0,
    val pendingImages: Int = 0,
    val pendingVideos: Int = 0,
    val summary: String = ""
)

private data class LocalMediaCandidate(
    val uri: Uri,
    val name: String,
    val size: Long,
    val dateSec: Long,
    val signature: String,
    val isVideo: Boolean
)

/**
 * 手机相册增量后台备份前台服务
 * - 自动扫描 DCIM/Pictures/Movies 的照片和视频，基于签名增量去重
 * - 按 YYYY/MM 自动归档上传至 NAS（默认 /Backups/Photos/YYYY/MM）
 */
class PhotoBackupService : Service() {
    companion object {
        private const val ACTION_START = "io.github.auconputer.PHOTO_BACKUP_START"
        private const val ACTION_CANCEL = "io.github.auconputer.PHOTO_BACKUP_CANCEL"
        private const val EXTRA_FORCE = "force_run"
        private const val CHANNEL_ID = "grammer_photo_backup"
        private const val NOTIF_ID = 5249

        private val _state = MutableStateFlow(PhotoBackupState())
        val state = _state.asStateFlow()

        fun startBackup(context: Context, forceRun: Boolean = true) {
            val intent = Intent(context, PhotoBackupService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_FORCE, forceRun)
            }
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("PhotoBackupService", "startForegroundService failed: ${e.message}")
            }
        }

        fun cancelBackup(context: Context) {
            val intent = Intent(context, PhotoBackupService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }

        /** 快速统计本机相册中图片与视频数量 Pair(图片张数, 视频个数) */
        fun countLocalMedia(context: Context): Pair<Int, Int> {
            fun countUri(uri: Uri): Int {
                return runCatching {
                    context.contentResolver.query(
                        uri,
                        arrayOf(MediaStore.MediaColumns._ID),
                        "${MediaStore.MediaColumns.SIZE} > 0",
                        null,
                        null
                    )?.use { it.count } ?: 0
                }.getOrDefault(0)
            }
            return countUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI) to
                countUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var backupJob: Job? = null
    private val openList = OpenListClient()
    private val hubClient = HomeHubClient()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ch = NotificationChannel(CHANNEL_ID, "相册后台自动备份", NotificationManager.IMPORTANCE_LOW).apply {
            description = "将手机相册照片与视频增量备份至家庭轻 NAS"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                backupJob?.cancel()
                finishBackup("已取消相册备份")
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val force = intent.getBooleanExtra(EXTRA_FORCE, true)
                val started = runCatching {
                    ServiceCompat.startForeground(
                        this,
                        NOTIF_ID,
                        buildNotif("正在扫描手机相册...", "准备增量同步至 my_au_nas", 0, true),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                }.onFailure { e ->
                    android.util.Log.w("PhotoBackupService", "startForeground failed: ${e.message}")
                    stopSelf()
                }.isSuccess
                if (!started) return START_NOT_STICKY
                if (backupJob?.isActive == true) return START_NOT_STICKY
                backupJob = scope.launch { runBackup(force) }
            }
        }
        return START_NOT_STICKY
    }

    private fun isOnWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun isCharging(): Boolean {
        val bm = getSystemService(android.os.BatteryManager::class.java)
        return bm?.isCharging == true
    }

    private fun isWithinScheduleWindow(window: String): Boolean {
        val clean = window.trim()
        if (clean.isBlank()) return true
        val parts = clean.split("-")
        if (parts.size != 2) return true
        fun parseMin(s: String): Int? {
            val hm = s.trim().split(":")
            if (hm.size != 2) return null
            val h = hm[0].toIntOrNull() ?: return null
            val m = hm[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
        val start = parseMin(parts[0]) ?: return true
        val end = parseMin(parts[1]) ?: return true
        val cal = java.util.Calendar.getInstance()
        val now = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return if (start <= end) now in start..end else (now >= start || now <= end)
    }

    private fun hasRequiredMediaPermission(filter: String): Boolean {
        val needImg = filter == "all" || filter == "image"
        val needVid = filter == "all" || filter == "video"
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val imgOk = !needImg || androidx.core.content.ContextCompat.checkSelfPermission(
                applicationContext, android.Manifest.permission.READ_MEDIA_IMAGES
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val vidOk = !needVid || androidx.core.content.ContextCompat.checkSelfPermission(
                applicationContext, android.Manifest.permission.READ_MEDIA_VIDEO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            imgOk && vidOk
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(
                applicationContext, android.Manifest.permission.READ_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    private suspend fun runBackup(force: Boolean) {
        val extras = NasExtrasStore(applicationContext)
        try {
            val filterPrecheck = extras.photoBackupFilter
            if (!hasRequiredMediaPermission(filterPrecheck)) {
                finishBackup("缺少相册读取权限，请先在相册备份面板重新授权")
                return
            }
            if (!force && extras.photoWifiOnly && !isOnWifi()) {
                finishBackup("当前非 Wi-Fi，已跳过自动相册备份")
                return
            }
            if (!force && extras.photoChargingOnly && !isCharging()) {
                finishBackup("当前未充电，已跳过自动相册备份")
                return
            }
            if (!force && !isWithinScheduleWindow(extras.photoScheduleWindow)) {
                finishBackup("不在计划备份时段 (${extras.photoScheduleWindow})，已跳过")
                return
            }

            val cfg = ServerConfigStore(applicationContext).getCurrent()
            val ep = SmartEndpointResolver.resolve(cfg)
            if (ep.host.isBlank()) {
                finishBackup("无法连接终端服务器，稍后重试")
                return
            }

            val backed = extras.getBackedUpSignatures()
            val filter = extras.photoBackupFilter
            val splitByType = extras.photoSplitByType
            val whitelist = extras.photoAlbumWhitelist
                .split(",", "，")
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
                .toSet()
            val allMedia = scanLocalMedia(filter, extras.photoExcludeScreenshots, whitelist)
            val pending = allMedia.filter { it.signature !in backed }
            val skipped = allMedia.size - pending.size
            val pendingImgCount = pending.count { !it.isVideo }
            val pendingVidCount = pending.count { it.isVideo }

            if (pending.isEmpty()) {
                extras.lastBackupTimeMs = System.currentTimeMillis()
                finishBackup("相册已是最新（共已备份 ${backed.size} 项）")
                return
            }

            val baseDir = extras.photoBackupDir.trimEnd('/').ifBlank { "/Backups/Photos" }
            val ensuredDirs = mutableSetOf<String>()
            val ymFmt = SimpleDateFormat("yyyy/MM", Locale.US)

            var uploadedImg = 0
            var uploadedVid = 0
            var instantCount = 0
            for ((idx, item) in pending.withIndex()) {
                currentCoroutineContext().ensureActive()

                val ym = ymFmt.format(Date(item.dateSec * 1000L))
                val targetDir = if (splitByType) {
                    val typeDir = if (item.isVideo) "视频" else "图片"
                    "$baseDir/$typeDir/$ym"
                } else {
                    "$baseDir/$ym"
                }
                if (targetDir !in ensuredDirs) {
                    ensureDirChain(ep.host, cfg.nasPort, cfg.nasUsername, cfg.nasPassword, targetDir)
                    ensuredDirs += targetDir
                }

                val kindTag = if (item.isVideo) "视频" else "图片"
                _state.value = PhotoBackupState(
                    running = true,
                    currentFile = item.name,
                    doneCount = idx,
                    totalPending = pending.size,
                    skippedCount = skipped,
                    pendingImages = pendingImgCount,
                    pendingVideos = pendingVidCount,
                    summary = "正在备份$kindTag (${idx + 1}/${pending.size}) ${item.name}"
                )
                val pct = ((idx.toFloat() / pending.size.toFloat()) * 100).toInt()
                notifyProgress("相册备份中 (${idx + 1}/${pending.size})", "[$kindTag] ${item.name}", pct)

                // 查重走控制中枢，普通上传走网盘；两条路径必须指向同一份年月目录和文件名。
                // 未配置控制令牌时不做无效的整文件读取。媒体提供方暂时不可读时仍让原上传器重试。
                val instant = if (cfg.hubToken.isBlank() || cfg.hubPort !in 1..65535) false else try {
                    val digest = ContentHashUploader.sha256(applicationContext, item.uri, item.size)
                    ContentHashUploader.tryInstantDedup(
                        hubClient, ep.host, cfg.hubPort, cfg.hubToken, "$targetDir/${item.name}", item.size, digest
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                currentCoroutineContext().ensureActive()
                // 利用短路求值：秒传成功时不会再打开上传流，两种成功路径共用一次签名落库。
                val success = instant || openList.uploadFile(
                    context = applicationContext,
                    host = ep.host,
                    port = cfg.nasPort,
                    user = cfg.nasUsername,
                    pass = cfg.nasPassword,
                    remoteDir = targetDir,
                    fileName = item.name,
                    uri = item.uri,
                    totalBytes = item.size,
                    onProgress = {}
                ).isSuccess
                currentCoroutineContext().ensureActive()
                if (success) {
                    extras.addBackedUpSignature(item.signature)
                    if (instant) instantCount++
                    if (item.isVideo) uploadedVid++ else uploadedImg++
                }
            }

            extras.lastBackupTimeMs = System.currentTimeMillis()
            val failed = pending.size - uploadedImg - uploadedVid
            finishBackup("已备份 $uploadedImg 张图片、$uploadedVid 个视频（含秒传去重 $instantCount 项）· 已备跳过 $skipped 项 · 失败 $failed 项")
        } catch (_: CancellationException) {
            finishBackup("已取消相册备份")
        } catch (e: Exception) {
            finishBackup("相册备份失败: ${e.message ?: "网络异常"}")
        }
    }

    private suspend fun ensureDirChain(host: String, port: Int, user: String, pass: String, fullDir: String) {
        val parts = fullDir.split("/").filter { it.isNotBlank() }
        var cur = ""
        for (p in parts) {
            cur = "$cur/$p"
            openList.mkdir(host, port, user, pass, cur)
        }
    }

    private fun scanLocalMedia(
        filter: String = "all",
        excludeScreenshots: Boolean = false,
        albumWhitelist: Set<String> = emptySet()
    ): List<LocalMediaCandidate> {
        val result = mutableListOf<LocalMediaCandidate>()
        val targets = mutableListOf<Pair<Uri, Boolean>>()
        if (filter == "all" || filter == "image") {
            targets += MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false
        }
        if (filter == "all" || filter == "video") {
            targets += MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        for ((collection, isVideo) in targets) {
            runCatching {
                contentResolver.query(
                    collection,
                    projection,
                    null,
                    null,
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val addedCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    val modCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                    val bucketCol = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                    val relCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val name = c.getString(nameCol) ?: continue
                        val size = c.getLong(sizeCol)
                        if (size <= 0L) continue
                        val bucket = if (bucketCol >= 0) c.getString(bucketCol).orEmpty() else ""
                        val relPath = if (relCol >= 0) c.getString(relCol).orEmpty() else ""
                        val bucketLower = bucket.lowercase(Locale.ROOT)
                        val relLower = relPath.lowercase(Locale.ROOT)
                        if (excludeScreenshots && (bucketLower.contains("screenshot") || bucketLower.contains("截图") || relLower.contains("screenshot"))) {
                            continue
                        }
                        val relSegments = relLower.split('/', '\\').filter { it.isNotBlank() }
                        if (albumWhitelist.isNotEmpty() && bucketLower !in albumWhitelist && relSegments.none { it in albumWhitelist }) {
                            continue
                        }
                        val added = c.getLong(addedCol).takeIf { it > 0L } ?: (System.currentTimeMillis() / 1000L)
                        val mod = c.getLong(modCol)
                        val uri = ContentUris.withAppendedId(collection, id)
                        val sig = "$name|$size|$mod"
                        result += LocalMediaCandidate(uri, name, size, added, sig, isVideo)
                    }
                }
            }
        }
        return result
    }

    private fun notifyProgress(title: String, body: String, pct: Int) {
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotif(title, body, pct, true))
        }
    }

    private fun finishBackup(msg: String) {
        _state.value = PhotoBackupState(running = false, summary = msg)
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(
                NOTIF_ID,
                buildNotif("my_au_nas · 相册备份", msg, 100, false)
            )
        }
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        stopSelf()
    }

    private fun buildNotif(title: String, body: String, pct: Int, ongoing: Boolean): Notification {
        val openPi = PendingIntent.getActivity(
            this, 20, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelPi = PendingIntent.getService(
            this, 21, Intent(this, PhotoBackupService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val largeIcon = BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_foreground_img)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setLargeIcon(largeIcon)
            .setContentTitle(title)
            .setContentText(body)
            .setOnlyAlertOnce(ongoing)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(openPi)
            .apply {
                if (ongoing) {
                    setProgress(100, pct, pct <= 0)
                    addAction(0, "取消", cancelPi)
                }
            }
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        android.util.Log.w("PhotoBackupService", "FGS timeout reached (startId=$startId, fgsType=$fgsType), stopping")
        backupJob?.cancel()
        _state.value = PhotoBackupState(running = false, summary = "已达到系统后台传输时长限制，备份已暂停")
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
