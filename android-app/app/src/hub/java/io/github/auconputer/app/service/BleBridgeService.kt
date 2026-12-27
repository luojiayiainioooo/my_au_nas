package io.github.auconputer.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.data.ServerConfigStore
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 不导出的主进程鉴权入口。Preferences DataStore 是单进程实例，不能让 :ble 再开一份
 * 并长期持有过期快照。Binder 只返回布尔值，不把持久化 Token 复制到另一个进程。
 */
class BleTokenProvider : ContentProvider() {
    companion object {
        private const val READY = "configured"
        private const val VERIFY = "verify"
        private const val RESULT = "accepted"

        /** null 仅用于服务启动前的就绪检查，HTTP 请求必须始终传入非空凭据。 */
        internal fun check(context: Context, candidate: String? = null): Boolean = runCatching {
            val uri = Uri.parse("content://${context.packageName}.ble-auth")
            val method = if (candidate == null) READY else VERIFY
            context.contentResolver.call(uri, method, candidate, null)?.getBoolean(RESULT) == true
        }.getOrDefault(false)
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val accepted = Binder.getCallingUid() == Process.myUid() &&
            (method == READY || method == VERIFY) && runCatching {
                // 同步 Binder 入口只在 :ble 的 IO 线程调用；超时、锁屏或解密失败一律拒绝。
                val token = runBlocking {
                    withTimeout(2500L) { ServerConfigStore(requireNotNull(context)).persistedHubToken() }
                }
                if (token.isBlank()) return@runCatching false
                if (method == READY) return@runCatching true
                if (arg.isNullOrBlank()) return@runCatching false
                val sha = MessageDigest.getInstance("SHA-256")
                MessageDigest.isEqual(sha.digest(token.toByteArray()), sha.digest(arg.trim().toByteArray()))
            }.getOrDefault(false)
        return Bundle().apply { putBoolean(RESULT, accepted) }
    }

    // 不提供通用读写接口，避免配置内容通过 Cursor 或 URI 泄露。
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/** 独立进程只负责本地蓝牙；开机、正常启动和系统黏性重建共用一个鉴权入口。 */
class BleBridgeService : Service() {
    companion object {
        const val ACTION_START = "io.github.auconputer.hub.BLE_START"
        const val ACTION_STOP = "io.github.auconputer.hub.BLE_STOP"
        private const val CHANNEL_ID = "grammer_hub_ble_bridge"
        private const val NOTIF_ID = 5249

        private fun granted(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED

        fun startService(context: Context) {
            if (!granted(context)) return
            val intent = Intent(context, BleBridgeService::class.java)
                .setAction(ACTION_START)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, BleBridgeService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var generation = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        // 仅清除历史明文副本，不触及灯带绑定信息；绝不读取或迁移旧令牌。
        getSharedPreferences("hub_ble_bridge_prefs", MODE_PRIVATE).edit().remove("bridge_token").apply()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = ++generation
        if (intent?.action == ACTION_STOP || !granted(this)) {
            BleLedBridge.getInstance(applicationContext).stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (runCatching {
                ServiceCompat.startForeground(
                    this, NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            }.isFailure) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            val ready = withContext(Dispatchers.IO) { BleTokenProvider.check(applicationContext) }
            // 防止耗时读取完成时，较新的停止指令已生效。
            if (generation != request) return@launch
            if (ready) BleLedBridge.getInstance(applicationContext).start() else stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        BleLedBridge.getInstance(applicationContext).stop()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = requireNotNull(getSystemService(NotificationManager::class.java))
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "BLE 蓝牙灯带桥接（独立进程）",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "保持 127.0.0.1:5248 本地蓝牙灯光直控服务常驻"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            5249,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("my_au_nas BLE 桥接运行中")
            .setContentText("独立无 UI 进程 · 127.0.0.1:5248")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openPi)
            .build()
    }

}

class BleBridgeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            HubEngineService.ensureStarted(context.applicationContext)
            BleBridgeService.startService(context.applicationContext)
        }
    }
}
