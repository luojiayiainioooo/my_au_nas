package io.github.auconputer.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SmartEndpointResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * AI 通知原生按钮 & 划掉广播接收器（严格 exported="false"）：
 * - 立即 cancel(notifId) 保证零延迟手感
 * - 后台协程调用 /api/ai/decide 或 /api/ai/delete 完成服务端点完即焚
 */
class AiNotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_APPROVE = "APPROVE"
        const val ACTION_DENY = "DENY"
        const val ACTION_DONE = "DONE"
        const val ACTION_DISMISS = "DISMISS"

        const val EXTRA_EVENT_ID = "extra_ai_event_id"
        const val EXTRA_NOTIF_ID = "extra_ai_notif_id"

        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_APPROVE &&
            action != ACTION_DENY &&
            action != ACTION_DONE &&
            action != ACTION_DISMISS
        ) {
            return
        }
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)?.trim().orEmpty()
        if (eventId.isEmpty()) return

        val appCtx = context.applicationContext
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, AiPushService.ALERT_NOTIF_ID)
        runCatching {
            val nm = appCtx.getSystemService(NotificationManager::class.java)
            nm?.cancel(AiPushService.ALERT_NOTIF_ID)
            if (notifId > 0 && notifId != AiPushService.ALERT_NOTIF_ID) {
                nm?.cancel(notifId)
            }
        }
        AiPushService.markEventHandledLocally(eventId)

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                val cfg = ServerConfigStore(appCtx).getCurrent()
                if (!cfg.isConfigured) return@launch
                val ep = SmartEndpointResolver.resolve(cfg)
                if (ep.host.isBlank()) return@launch
                val client = HomeHubClient()
                when (action) {
                    ACTION_APPROVE -> client.decideAiEvent(ep.host, ep.hubPort, cfg.hubToken, eventId, "approve")
                    ACTION_DENY -> client.decideAiEvent(ep.host, ep.hubPort, cfg.hubToken, eventId, "deny")
                    ACTION_DONE, ACTION_DISMISS -> client.deleteAiEvent(ep.host, ep.hubPort, cfg.hubToken, id = eventId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
