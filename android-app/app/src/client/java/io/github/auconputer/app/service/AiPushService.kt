package io.github.auconputer.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.AiAssistantEvent
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SmartEndpointResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * K80U 客户端后台 AI 助手系统通知常驻服务：
 * - 极低存在感保活通道 (ai_push_keepalive, IMPORTANCE_MIN)
 * - 高优先级即时弹窗通道 (ai_push_alerts, IMPORTANCE_HIGH)
 * - 纯 NetworkCallback 事件驱动，Wi-Fi ↔ 5G 切换立即重选最优 Endpoint 并秒连 /api/ai/events
 * - 点完即焚：按钮处理或 PC 端处理后通过 SSE deleted/decided/acked 自动撤回系统通知
 */
class AiPushService : Service() {
    companion object {
        const val CHANNEL_KEEPALIVE_ID = "ai_push_keepalive"
        const val CHANNEL_ALERTS_ID = "ai_push_alerts"
        private const val KEEPALIVE_NOTIF_ID = 4210
        const val ALERT_NOTIF_ID = 20001

        const val ACTION_START = "io.github.auconputer.action.AI_PUSH_START"
        const val ACTION_STOP = "io.github.auconputer.action.AI_PUSH_STOP"

        @Volatile
        var currentDisplayedEventId: String = ""
            private set

        fun markEventHandledLocally(eventId: String) {
            if (eventId.isBlank() || currentDisplayedEventId == eventId) {
                currentDisplayedEventId = ""
            }
        }

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, AiPushService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }.onFailure { e ->
                android.util.Log.w("AiPushService", "startForegroundService failed: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching { appCtx.stopService(Intent(appCtx, AiPushService::class.java)) }
        }

        fun sync(context: Context, enabled: Boolean) {
            if (enabled) start(context) else stop(context)
        }

        internal fun stripMarkdown(raw: String): String {
            if (raw.isBlank()) return ""
            return raw
                .replace(Regex("```[a-zA-Z0-9_-]*\\s*"), "")
                .replace("```", "")
                .replace(Regex("`([^`]*)`"), "$1")
                .replace("`", "")
                .replace(Regex("\\*\\*([^*]*)\\*\\*"), "$1")
                .replace("**", "")
                .replace(Regex("__([^_]*)__"), "$1")
                .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
                .replace("###", "")
                .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        }

        internal fun buildFullBody(ev: AiAssistantEvent): String {
            val cleanSummary = stripMarkdown(ev.summary)
            val cleanDetail = stripMarkdown(ev.detail)
            val merged = when {
                cleanSummary.isBlank() -> cleanDetail
                cleanDetail.isBlank() -> cleanSummary
                cleanSummary == cleanDetail || cleanSummary.contains(cleanDetail) -> cleanSummary
                cleanDetail.contains(cleanSummary) -> cleanDetail
                else -> "$cleanSummary\n\n$cleanDetail"
            }.ifBlank { ev.sourceLabel }
            return if (merged.length > 800) merged.take(800) else merged
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hubClient = HomeHubClient()
    private val sseLock = Any()

    @Volatile private var sseJob: Job? = null
    @Volatile private var latestConfig: ServerConfig? = null
    @Volatile private var lastConfigKey: String = ""
    @Volatile private var lastNetworkSig: String = ""

    private var cm: ConnectivityManager? = null
    private var callbackRegistered = false

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val sig = buildNetworkSig(network, cm?.getNetworkCapabilities(network))
            lastNetworkSig = sig
            SmartEndpointResolver.invalidate()
            restartSse(debounceMs = 150L)
        }

        override fun onLost(network: Network) {
            lastNetworkSig = ""
            SmartEndpointResolver.invalidate()
            restartSse(debounceMs = 250L)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val sig = buildNetworkSig(network, caps)
            if (sig != lastNetworkSig) {
                lastNetworkSig = sig
                SmartEndpointResolver.invalidate()
                restartSse(debounceMs = 150L)
            }
        }
    }

    private fun buildNetworkSig(network: Network, caps: NetworkCapabilities?): String {
        if (caps == null) return network.networkHandle.toString()
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val valid = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return "${network.networkHandle}|$wifi|$cell|$vpn|$valid"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (!startForegroundSafe("Antigravity 通知通道已连接")) return
        registerNetworkCallback()
        observeConfig()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startForegroundSafe("Antigravity 通知通道已连接")) {
            return START_NOT_STICKY
        }
        if (!callbackRegistered) {
            registerNetworkCallback()
        }
        if (sseJob == null || sseJob?.isActive != true) {
            restartSse(debounceMs = 50L)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (callbackRegistered) {
            runCatching { cm?.unregisterNetworkCallback(netCallback) }
            callbackRegistered = false
        }
        synchronized(sseLock) {
            sseJob?.cancel()
            sseJob = null
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundSafe(text: String): Boolean {
        val notif = buildKeepaliveNotif(text)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    KEEPALIVE_NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(KEEPALIVE_NOTIF_ID, notif)
            }
        }.onFailure { e ->
            android.util.Log.w("AiPushService", "startForeground failed: ${e.message}")
            stopSelf()
        }.isSuccess
    }

    private fun registerNetworkCallback() {
        if (callbackRegistered) return
        runCatching {
            cm?.registerDefaultNetworkCallback(netCallback)
            callbackRegistered = true
        }
    }

    private fun observeConfig() {
        scope.launch {
            ServerConfigStore(applicationContext).configFlow.collectLatest { cfg ->
                latestConfig = cfg
                if (!cfg.aiPushEnabled) {
                    stopSelf()
                    return@collectLatest
                }
                val key = buildString {
                    append(cfg.lanHost).append('|')
                    append(cfg.directHost).append('|')
                    append(cfg.directTlsPort).append('|')
                    append(cfg.directUseHttps).append('|')
                    append(cfg.directTlsPinSha256).append('|')
                    append(cfg.hmacSecret).append('|')
                    append(cfg.tailscaleHost).append('|')
                    append(cfg.hubPort).append('|')
                    append(cfg.hubToken)
                }
                if (key != lastConfigKey) {
                    lastConfigKey = key
                    SmartEndpointResolver.invalidate()
                    restartSse(debounceMs = 80L)
                }
            }
        }
    }

    private fun restartSse(debounceMs: Long) {
        synchronized(sseLock) {
            sseJob?.cancel()
            sseJob = scope.launch {
                if (debounceMs > 0L) delay(debounceMs)
                runSseLoop()
            }
        }
    }

    private suspend fun CoroutineScope.runSseLoop() {
        var backoffMs = 1_500L
        while (isActive) {
            val cfg = latestConfig ?: ServerConfigStore(applicationContext).getCurrent().also { latestConfig = it }
            if (!cfg.aiPushEnabled) {
                stopSelf()
                return
            }
            if (!cfg.isConfigured) {
                updateKeepaliveText("Antigravity 通知通道待配置服务器")
                delay(5_000L)
                continue
            }

            val ep = SmartEndpointResolver.resolve(cfg, forceRefresh = true)
            if (ep.host.isBlank() || ep.latencyMs < 0L) {
                updateKeepaliveText("Antigravity 通知通道重连中...")
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(15_000L)
                continue
            }

            val routeLabel = when (ep.routeType) {
                RouteType.LAN -> "局域网"
                RouteType.DIRECT_IPV6 -> "IPv6直连"
                RouteType.TAILSCALE -> "Tailscale"
                RouteType.NONE -> ""
            }
            val connectedLabel = if (routeLabel.isNotBlank()) {
                "Antigravity 通知通道已连接 · $routeLabel"
            } else {
                "Antigravity 通知通道已连接"
            }

            val res = hubClient.streamAiEvents(
                host = ep.host,
                port = ep.hubPort,
                token = cfg.hubToken,
                onSnapshot = { list ->
                    backoffMs = 1_500L
                    updateKeepaliveText(connectedLabel)
                    reconcileSnapshot(list)
                },
                onCreated = { ev ->
                    if (!ev.acked) {
                        postEventNotification(ev, onlyAlertOnce = false)
                    }
                },
                onAcked = { ids, all ->
                    cancelNotifications(ids, all)
                },
                onDeleted = { ids, all ->
                    cancelNotifications(ids, all)
                },
                onResync = {
                    scope.launch {
                        hubClient.fetchAiEvents(ep.host, ep.hubPort, cfg.hubToken).onSuccess { fetched ->
                            reconcileSnapshot(fetched.events)
                        }
                    }
                },
                onDecided = { id, _ ->
                    cancelNotifications(listOf(id), all = false)
                }
            )

            if (!isActive) break
            val errMsg = res.exceptionOrNull()?.message.orEmpty()
            val isAuthOrBan = errMsg.contains("401") || errMsg.contains("403") ||
                errMsg.contains("404") || errMsg.contains("429") ||
                errMsg.contains("鉴权") || errMsg.contains("防爆破") || errMsg.contains("令牌")
            if (isAuthOrBan) {
                updateKeepaliveText("Antigravity 通知通道已暂停（请核对 Token/HMAC）")
                return
            }
            updateKeepaliveText("Antigravity 通知通道重连中...")
            delay(backoffMs)
            backoffMs = if (res.isSuccess) 1_500L else (backoffMs * 2L).coerceAtMost(15_000L)
            SmartEndpointResolver.invalidate()
        }
    }

    private fun cancelLegacyAndAlertNotifications(nm: NotificationManager) {
        runCatching { nm.cancel(ALERT_NOTIF_ID) }
        runCatching {
            for (sbn in nm.activeNotifications) {
                if (sbn.id >= 20000) {
                    nm.cancel(sbn.id)
                }
            }
        }
    }

    private fun reconcileSnapshot(list: List<AiAssistantEvent>) {
        val unacked = list.filter { !it.acked }
        val nm = getSystemService(NotificationManager::class.java)
        if (unacked.isEmpty()) {
            currentDisplayedEventId = ""
            if (nm != null) {
                cancelLegacyAndAlertNotifications(nm)
            }
            return
        }

        val latest = unacked.maxByOrNull { it.createdAtMs } ?: unacked.first()
        if (nm != null) {
            runCatching {
                for (sbn in nm.activeNotifications) {
                    if (sbn.id >= 20000 && sbn.id != ALERT_NOTIF_ID) {
                        nm.cancel(sbn.id)
                    }
                }
            }
        }

        val isAlertVisible = runCatching {
            nm?.activeNotifications?.any { it.id == ALERT_NOTIF_ID } == true
        }.getOrDefault(false)
        val alreadyShown = isAlertVisible && currentDisplayedEventId == latest.id
        postEventNotification(latest, onlyAlertOnce = alreadyShown)
    }

    private fun cancelNotifications(ids: List<String>, all: Boolean) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val curId = currentDisplayedEventId
        val hitCurrent = all || (curId.isNotBlank() && ids.any { it == curId })
        if (hitCurrent) {
            currentDisplayedEventId = ""
            cancelLegacyAndAlertNotifications(nm)
        }
    }

    private fun postEventNotification(ev: AiAssistantEvent, onlyAlertOnce: Boolean) {
        if (ev.id.isBlank()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val nid = ALERT_NOTIF_ID
        val cleanTitle = ev.title.ifBlank { "${ev.sourceLabel} 通知" }
        val fullBody = buildFullBody(ev)
        val collapsedPreview = fullBody.replace('\r', ' ').replace('\n', ' ').replace(Regex("\\s+"), " ").trim()

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            action = "io.github.auconputer.action.OPEN_AI_EVENT"
            putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
            putExtra(MainActivity.EXTRA_AI_EVENT_ID, ev.id)
            putExtra(MainActivity.EXTRA_AI_EVENT_TITLE, cleanTitle)
            putExtra(MainActivity.EXTRA_AI_EVENT_BODY, fullBody)
            putExtra(MainActivity.EXTRA_AI_EVENT_IS_APPROVAL, ev.isApproval)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            ALERT_NOTIF_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deletePi = buildActionPendingIntent(ev.id, nid, AiNotificationActionReceiver.ACTION_DISMISS)
        val largeIcon = runCatching {
            BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_foreground_img)
        }.getOrNull()

        val builder = NotificationCompat.Builder(this, CHANNEL_ALERTS_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .apply { if (largeIcon != null) setLargeIcon(largeIcon) }
            .setContentTitle(cleanTitle)
            .setContentText(collapsedPreview)
            .setSubText(ev.sourceLabel)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(cleanTitle)
                    .bigText(fullBody)
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
            .setAutoCancel(false)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setContentIntent(contentPi)
            .setDeleteIntent(deletePi)

        if (ev.isApproval) {
            builder.addAction(
                0,
                "批准",
                buildActionPendingIntent(ev.id, nid, AiNotificationActionReceiver.ACTION_APPROVE)
            )
            builder.addAction(
                0,
                "拒绝",
                buildActionPendingIntent(ev.id, nid, AiNotificationActionReceiver.ACTION_DENY)
            )
            builder.addAction(
                0,
                "已完成",
                buildActionPendingIntent(ev.id, nid, AiNotificationActionReceiver.ACTION_DONE)
            )
        } else {
            builder.addAction(
                0,
                "已完成",
                buildActionPendingIntent(ev.id, nid, AiNotificationActionReceiver.ACTION_DONE)
            )
        }

        currentDisplayedEventId = ev.id
        runCatching { nm.notify(ALERT_NOTIF_ID, builder.build()) }
    }

    private fun buildActionPendingIntent(eventId: String, notifId: Int, action: String): PendingIntent {
        val intent = Intent(this, AiNotificationActionReceiver::class.java).apply {
            this.action = action
            setPackage(packageName)
            putExtra(AiNotificationActionReceiver.EXTRA_EVENT_ID, eventId)
            putExtra(AiNotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val reqCode = ("$ALERT_NOTIF_ID:$action").hashCode()
        return PendingIntent.getBroadcast(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_KEEPALIVE_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_KEEPALIVE_ID,
                        "Antigravity 通知通道",
                        NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        description = "极低存在感后台静默保活通道"
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                )
            }
            if (nm.getNotificationChannel(CHANNEL_ALERTS_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ALERTS_ID,
                        "AI 助手系统通知",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Codex / Antigravity / Claude Code 实时审批与任务通知"
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 180, 100, 180)
                        enableLights(true)
                    }
                )
            }
        }
    }

    private fun updateKeepaliveText(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(KEEPALIVE_NOTIF_ID, buildKeepaliveNotif(text)) }
    }

    private fun buildKeepaliveNotif(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            KEEPALIVE_NOTIF_ID,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_KEEPALIVE_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("my_au_nas · AI 助手")
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }
}

class AiPushBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val cfg = ServerConfigStore(appCtx).getCurrent()
                if (cfg.aiPushEnabled && cfg.isConfigured) {
                    runCatching { AiPushService.start(appCtx) }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
