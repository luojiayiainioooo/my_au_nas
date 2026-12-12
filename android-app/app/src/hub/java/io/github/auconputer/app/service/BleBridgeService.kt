package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.auconputer.app.MainActivity

/**
 * 运行在独立无 UI 进程 android:process=":ble" 的极简蓝牙灯光桥前台服务：
 * - 不加载 Compose / Skia 渲染管线，常驻内存仅约 15-25 MB
 * - 即使划掉 Hub 主界面，本机 127.0.0.1:5248 依然 24x7 响应控灯请求
 */
class BleBridgeService : Service() {
    companion object {
        const val ACTION_START = "io.github.auconputer.hub.BLE_START"
        const val ACTION_STOP = "io.github.auconputer.hub.BLE_STOP"
        const val EXTRA_BRIDGE_TOKEN = "bridge_token"
        private const val CHANNEL_ID = "grammer_hub_ble_bridge"
        private const val NOTIF_ID = 5249

        fun startService(context: Context) {
            val intent = Intent(context, BleBridgeService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_BRIDGE_TOKEN, io.github.auconputer.app.data.SharedHttpPool.currentHubToken())
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, BleBridgeService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            BleLedBridge.getInstance(applicationContext).stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        promoteForeground()
        val tok = intent?.getStringExtra(EXTRA_BRIDGE_TOKEN)?.trim().orEmpty()
        if (tok.isNotEmpty()) {
            BleLedBridge.getInstance(applicationContext).setBridgeToken(tok)
        }
        BleLedBridge.getInstance(applicationContext).start()
        return START_STICKY
    }

    override fun onDestroy() {
        BleLedBridge.getInstance(applicationContext).stop()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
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
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("my_au_nas BLE 桥接运行中")
            .setContentText("独立无 UI 进程 · 127.0.0.1:5248")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openPi)
            .build()
    }

    private fun promoteForeground() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            }.onFailure {
                runCatching {
                    ServiceCompat.startForeground(
                        this,
                        NOTIF_ID,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                }
            }
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }
}

class BleBridgeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            BleBridgeService.startService(context.applicationContext)
        }
    }
}
