package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.auconputer.app.BuildConfig
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SmartEndpointResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PowerLiveState(
    val running: Boolean = false,
    val action: String = "",
    val progress: Float = 0f,
    val title: String = "",
    val detail: String = "",
    val finishedSuccess: Boolean? = null
)

/**
 * 前台实况通知服务：免 Root 实现状态栏三段式进度条 + 触觉震动 + 电脑就绪自动拉起远控 App
 */
class PowerActionService : Service() {
    companion object {
        const val EXTRA_ACTION = "power_action"
        private const val CHANNEL_ID = "grammer_power_live"
        private const val NOTIF_ID = 5245

        private val _liveState = MutableStateFlow(PowerLiveState())
        val liveState = _liveState.asStateFlow()

        fun start(context: Context, action: String) {
            val intent = Intent(context, PowerActionService::class.java).putExtra(EXTRA_ACTION, action)
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("PowerActionService", "startForegroundService failed: ${e.message}")
            }
        }

        fun launchRemoteApp(context: Context, packageName: String): Boolean {
            if (packageName.isBlank()) return false
            val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            return true
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private val hubClient = HomeHubClient()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.getStringExtra(EXTRA_ACTION) ?: return START_NOT_STICKY
        val isWake = action == "wake-wait"
        val initTitle = if (isWake) "⚡ 正在唤醒家中电脑..." else "🌙 正在让电脑进入睡眠..."

        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification(initTitle, "正在智能选择最优路由...", 10, ongoing = true),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        }.onFailure { e ->
            android.util.Log.w("PowerActionService", "startForeground failed: ${e.message}")
            stopSelf()
        }.isSuccess
        if (!started) return START_NOT_STICKY
        _liveState.value = PowerLiveState(running = true, action = action, progress = 0.1f, title = initTitle, detail = "正在连接终端...")

        activeJob?.cancel()
        activeJob = scope.launch {
            val store = ServerConfigStore(applicationContext)
            val cfg = store.getCurrent()
            val targetHost = if (BuildConfig.IS_HUB_EDITION) {
                "127.0.0.1"
            } else {
                SmartEndpointResolver.resolve(cfg).host
            }

            if (targetHost.isBlank()) {
                finishWithResult("❌ 尚未配置终端地址", "请先在「设置」页填写局域网或 Tailscale IP", false)
                return@launch
            }

            var completed = false
            val res = hubClient.streamPowerAction(targetHost, cfg.hubPort, cfg.hubToken, action) { ev ->
                when (ev.stage) {
                    "STAGE:ALREADY_ONLINE" -> {
                        completed = true
                        vibrateDouble()
                        finishWithResult("✅ 电脑本来就已开机在线", "延迟 ${ev.extra}ms，可直接连接远控", true)
                        if (!BuildConfig.IS_HUB_EDITION && cfg.autoLaunchOnReady) launchRemoteApp(applicationContext, cfg.autoLaunchPkg)
                    }
                    "STAGE:WOL_ERROR" -> {
                        completed = true
                        vibrateError()
                        finishWithResult("❌ 唤醒包发送失败", "请检查终端 nas.env 是否已配置正确的 PC_MAC", false)
                    }
                    "STAGE:WOL_SENT" -> updateLive(0.30f, "⚡ [1/3] 唤醒包已送达", "${cfg.terminalName} 已连发 3 次魔术包，等待主板通电...")
                    "STAGE:WOL_RETRY" -> updateLive(0.45f, "🔁 正在补发唤醒包 (${ev.seconds}s)", "电脑尚未响应，终端已自动补发 WoL...")
                    "STAGE:PING_UP" -> updateLive(0.65f, "🔄 [2/3] 电脑主板已通电！", "耗时 ${ev.seconds}s，正在启动 Windows 系统服务...")
                    "STAGE:SSH_READY" -> updateLive(0.88f, "🚀 [3/3] Windows 已进入系统", "耗时 ${ev.seconds}s，缓冲等待远控上线...")
                    "STAGE:UU_READY" -> {
                        completed = true
                        vibrateDouble()
                        finishWithResult("✅ 电脑已完全就绪！(${ev.seconds}s)", "正在打开远控 App，进去直接秒连！", true)
                        if (!BuildConfig.IS_HUB_EDITION && cfg.autoLaunchOnReady) launchRemoteApp(applicationContext, cfg.autoLaunchPkg)
                    }
                    "STAGE:TIMEOUT" -> {
                        completed = true
                        vibrateError()
                        finishWithResult("❌ 远程开机超时 (${ev.seconds}s)", "电脑未响应，请检查供电或 BIOS 网卡唤醒设置", false)
                    }
                    "STAGE:ALREADY_ASLEEP" -> {
                        completed = true
                        finishWithResult("💤 电脑本来就在睡眠", "无需重复操作", true)
                    }
                    "STAGE:SLEEP_SENT" -> updateLive(0.45f, "🌙 睡眠指令已下发", "正在监测电脑网卡断网确认...")
                    "STAGE:ASLEEP" -> {
                        completed = true
                        vibrateSingle()
                        finishWithResult("💤 已确认电脑进入睡眠 (${ev.seconds}s)", "网卡已彻底离线，放心收起手机", true)
                    }
                    "STAGE:STILL_AWAKE" -> {
                        completed = true
                        vibrateError()
                        finishWithResult("⚠️ 睡眠可能被拦截 (${ev.seconds}s)", "电脑仍在线，可能有程序阻止了睡眠", false)
                    }
                }
            }

            if (res.isFailure && !completed) {
                vibrateError()
                finishWithResult("❌ 连接终端失败", res.exceptionOrNull()?.message ?: "网络异常", false)
            }
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun updateLive(prog: Float, title: String, detail: String) {
        _liveState.value = _liveState.value.copy(progress = prog, title = title, detail = detail)
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(title, detail, (prog * 100).toInt(), ongoing = true))
    }

    private fun finishWithResult(title: String, detail: String, ok: Boolean) {
        _liveState.value = PowerLiveState(
            running = false,
            action = _liveState.value.action,
            progress = 1f,
            title = title,
            detail = detail,
            finishedSuccess = ok
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(title, detail, 100, ongoing = false))
    }

    private fun createChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            "终端电源实况进度",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "实时展示电脑远程唤醒与休眠闭环进度"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotification(title: String, body: String, pct: Int, ongoing: Boolean): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val largeIcon = BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_foreground_img)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setLargeIcon(largeIcon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(ongoing)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(openApp)
            .apply { if (ongoing) setProgress(100, pct, false) }
            .build()
    }

    private fun vibrator(): Vibrator {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
    }

    private fun vibrateSingle() {
        runCatching { vibrator().vibrate(VibrationEffect.createOneShot(130, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    private fun vibrateDouble() {
        runCatching {
            vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 110, 140, 170), -1))
        }
    }

    private fun vibrateError() {
        runCatching { vibrator().vibrate(VibrationEffect.createOneShot(380, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        android.util.Log.w("PowerActionService", "FGS timeout reached (startId=$startId, fgsType=$fgsType), stopping")
        activeJob?.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
