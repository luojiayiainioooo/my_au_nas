package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.network.TailscaleAutoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 客户使用端可选的「后台离家自动守护」轻量服务
 * 纯系统 NetworkCallback 事件驱动（零轮询、极低功耗）：
 * - 离家切到 5G 或外部 Wi-Fi 时，自动发送 Tailscale CONNECT_VPN 广播，若被拦截则弹一键拉起通知
 * - 回到家连上家庭局域网后，按设置自动发送 DISCONNECT_VPN 断开 Tailscale 省电
 */
class TailscaleGuardService : Service() {
    companion object {
        private const val CHANNEL_ID = "tailscale_guard_channel"
        private const val ALERT_CHANNEL_ID = "tailscale_alert_channel"
        private const val NOTIF_ID = 4208
        private const val ALERT_NOTIF_ID = 4209
        const val ACTION_START = "io.github.auconputer.action.TS_GUARD_START"
        const val ACTION_STOP = "io.github.auconputer.action.TS_GUARD_STOP"

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, TailscaleGuardService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }.onFailure { e ->
                Log.w("TailscaleGuardService", "startForegroundService failed: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, TailscaleGuardService::class.java))
            }.onFailure { e ->
                Log.w("TailscaleGuardService", "stopService failed: ${e.message}")
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cm: ConnectivityManager? = null
    private var callbackRegistered = false

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            triggerCheckDebounced()
        }

        override fun onLost(network: Network) {
            triggerCheckDebounced()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            triggerCheckDebounced()
        }
    }

    private fun triggerCheckDebounced() {
        scope.launch {
            delay(1200L)
            val cfg = ServerConfigStore(applicationContext).getCurrent()
            val st = TailscaleAutoManager.checkAndEnsureTunnel(applicationContext, cfg, forceBroadcast = false)
            updateForegroundText(st.label)
            if (st.isOutdoor && st.needsManualLaunch) {
                postManualLaunchAlert(st.label)
            } else {
                cancelManualLaunchAlert()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startForegroundSafe("离家自动 Tailscale 守护运行中")) {
            return START_NOT_STICKY
        }
        if (!callbackRegistered) {
            runCatching {
                cm?.registerDefaultNetworkCallback(netCallback)
                callbackRegistered = true
            }
        }
        triggerCheckDebounced()
        return START_STICKY
    }

    private fun startForegroundSafe(text: String): Boolean {
        val notif = buildForegroundNotif(text)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }.onFailure { e ->
            Log.w("TailscaleGuardService", "startForeground failed: ${e.message}")
            stopSelf()
        }.isSuccess
    }

    override fun onDestroy() {
        if (callbackRegistered) {
            runCatching { cm?.unregisterNetworkCallback(netCallback) }
            callbackRegistered = false
        }
        cancelManualLaunchAlert()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "户外自动 Tailscale 守护", NotificationManager.IMPORTANCE_LOW)
                )
            }
            if (nm.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(ALERT_CHANNEL_ID, "Tailscale 连接提醒", NotificationManager.IMPORTANCE_HIGH)
                )
            }
        }
    }

    private fun updateForegroundText(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(NOTIF_ID, buildForegroundNotif(text)) }
    }

    private fun buildForegroundNotif(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("my_au_nas · 户外网络守护")
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    private fun postManualLaunchAlert(title: String) {
        val tsIntent = packageManager.getLaunchIntentForPackage(TailscaleAutoManager.TAILSCALE_PKG)
            ?: Intent(this, MainActivity::class.java)
        tsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            this, 1, tsIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText("系统拦截了后台静默拉起，点击此处一键打开 Tailscale 连通回家")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(ALERT_NOTIF_ID, notif)
        }
    }

    private fun cancelManualLaunchAlert() {
        runCatching { getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIF_ID) }
    }
}
