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
            context.startForegroundService(intent)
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
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    buildNotif("📸 正在扫描手机相册...", "准备增量同步至my_au_nas", 0, true),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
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

    private suspend fun runBackup(force: Boolean) {
        val extras = NasExtrasStore(applicationContext)
        try {
            if (!force && extras.photoWifiOnly && !isOnWifi()) {
                finishBackup("当前非 Wi-Fi，已跳过自动相册备份")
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
            val allMedia = scanLocalMedia(filter)
            val pending = allMedia.filter { it.signature !in backed }
            val skipped = allMedia.size - pending.size
            val pendingImgCount = pending.count { !it.isVideo }
            val pendingVidCount = pending.count { it.isVideo }

            if (pending.isEmpty()) {
                extras.lastBackupTimeMs = System.currentTimeMillis()
                finishBackup("✅ 相册已是最新（共已备份 ${backed.size} 项）")
                return
            }

            val baseDir = extras.photoBackupDir.trimEnd('/').ifBlank { "/Backups/Photos" }
            val ensuredDirs = mutableSetOf<String>()
            val ymFmt = SimpleDateFormat("yyyy/MM", Locale.US)

            var uploadedImg = 0
            var uploadedVid = 0
            for ((idx, item) in pending.withIndex()) {
                if (backupJob?.isCancelled == true) throw CancellationException("canceled")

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
                notifyProgress("📸 相册备份中 (${idx + 1}/${pending.size})", "[$kindTag] ${item.name}", pct)

                val res = openList.uploadFile(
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
                )
                if (res.isSuccess) {
                    extras.addBackedUpSignature(item.signature)
                    if (item.isVideo) uploadedVid++ else uploadedImg++
                }
            }

            extras.lastBackupTimeMs = System.currentTimeMillis()
            finishBackup("✅ 备份完成：新增 $uploadedImg 张图片、$uploadedVid 个视频（跳过已备 $skipped 项）")
        } catch (_: CancellationException) {
            finishBackup("已取消相册备份")
        } catch (e: Exception) {
            finishBackup("❌ 相册备份失败: ${e.message ?: "网络异常"}")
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

    private fun scanLocalMedia(filter: String = "all"): List<LocalMediaCandidate> {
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
            MediaStore.MediaColumns.DATE_MODIFIED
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
                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val name = c.getString(nameCol) ?: continue
                        val size = c.getLong(sizeCol)
                        if (size <= 0L) continue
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
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotif(title, body, pct, true))
    }

    private fun finishBackup(msg: String) {
        _state.value = PhotoBackupState(running = false, summary = msg)
        getSystemService(NotificationManager::class.java).notify(
            NOTIF_ID,
            buildNotif("my_au_nas · 相册备份", msg, 100, false)
        )
        stopForeground(STOP_FOREGROUND_DETACH)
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

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
