package io.github.auconputer.app.edition

import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.Composable
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.network.TailscaleAutoManager
import io.github.auconputer.app.service.AiPushService
import io.github.auconputer.app.ui.screens.ClientAiPushSettingsCard
import io.github.auconputer.app.ui.screens.ClientOutdoorTailscaleBanner
import io.github.auconputer.app.ui.screens.ClientTailscaleSettingsCard
import io.github.auconputer.app.ui.screens.FilesScreen

/**
 * 客户使用端 (client) 编译期运行时绑定：极轻 NAS 网盘 + 远程开机 + 户外自动 Tailscale
 */
object EditionRuntime {
    const val isHub: Boolean = false

    fun getBleController(context: Context): BleController? = null

    fun getTailscaleController(): TailscaleController? = TailscaleAutoManager

    fun syncAiPushService(context: Context, enabled: Boolean) {
        AiPushService.sync(context, enabled)
    }

    fun dismissAiAlertNotification(context: Context, eventId: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(AiPushService.ALERT_NOTIF_ID)
        }
        AiPushService.markEventHandledLocally(eventId)
    }

    suspend fun shouldDefaultLaunchClock(context: Context): Boolean = false

    @Composable
    fun RenderClientFilesScreen(
        config: ServerConfig,
        onBackToHome: () -> Unit,
        isActiveTab: Boolean = true,
        onInternalBackActiveChange: (Boolean) -> Unit = {}
    ) {
        FilesScreen(
            config = config,
            onBackToHome = onBackToHome,
            isActiveTab = isActiveTab,
            onInternalBackActiveChange = onInternalBackActiveChange
        )
    }

    @Composable
    fun RenderHubClockScreen(config: ServerConfig, onOpenDashboard: () -> Unit) {
        // 客户端不使用服务端桌面时钟
    }

    @Composable
    fun RenderHubHomeScreen(
        config: ServerConfig,
        onOpenSettings: () -> Unit,
        onOpenClock: () -> Unit = {}
    ) {
        // 客户端不使用服务端中枢看板
    }

    @Composable
    fun RenderHubSettingsScreen(config: ServerConfig, onSave: (ServerConfig) -> Unit) {
        // 客户端使用标准 SettingsScreen
    }

    @Composable
    fun RenderClientAiPushSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        ClientAiPushSettingsCard(config = config, onConfigChanged = onConfigChanged)
    }

    @Composable
    fun RenderClientTailscaleSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        ClientTailscaleSettingsCard(config = config, onConfigChanged = onConfigChanged)
    }

    @Composable
    fun RenderClientOutdoorBanner(config: ServerConfig, onTunnelReady: () -> Unit) {
        ClientOutdoorTailscaleBanner(config = config, onTunnelReady = onTunnelReady)
    }
}
