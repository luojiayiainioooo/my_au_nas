package io.github.auconputer.app.edition

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import io.github.auconputer.app.data.HubClockStore
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.service.BleBridgeClient
import io.github.auconputer.app.service.HubEngineService
import io.github.auconputer.app.ui.screens.HubDashboardScreen
import io.github.auconputer.app.ui.screens.HubFlipClockScreen
import io.github.auconputer.app.ui.screens.HubSettingsScreen
import kotlinx.coroutines.flow.first

/**
 * 服务端 (hub) 编译期运行时绑定：极简 NAS + 独立 :ble 蓝牙控制与中枢看板
 */
object EditionRuntime {
    const val isHub: Boolean = true

    // Hub 不启动客户端传输、备份或目录选择界面。
    fun triggerAutoPhotoBackupIfEnabled(context: Context) = Unit

    fun loadTransfers(context: Context) = Unit

    fun syncTransferAccount(context: Context, scopeKey: String) = Unit

    fun startUploadCachedFiles(context: Context, targetDir: String, files: List<Pair<String, String>>) = Unit

    @Composable
    fun RenderClientSettingsScreen(config: ServerConfig, onSave: suspend (ServerConfig) -> Unit) = Unit

    @Composable
    fun RenderUploadDirectoryPicker(
        title: String,
        subtitle: String,
        confirmText: String,
        initialPath: String,
        config: ServerConfig,
        onConfirm: (String) -> Unit,
        onDismiss: () -> Unit
    ) = Unit

    fun getBleController(context: Context): BleController? = BleBridgeClient.getInstance(context)

    fun getTailscaleController(): TailscaleController? = null

    fun syncAiPushService(context: Context, enabled: Boolean) {
        // 服务端不使用客户端 AI 推送通知常驻服务
    }

    fun dismissAiAlertNotification(context: Context, eventId: String) {
        // 服务端不使用客户端 AI 通知单槽位弹窗
    }

    suspend fun shouldDefaultLaunchClock(context: Context): Boolean =
        HubClockStore(context).configFlow.first().defaultLaunchClock

    @Composable
    fun RenderClientFilesScreen(
        config: ServerConfig,
        onBackToHome: () -> Unit,
        isActiveTab: Boolean = true,
        onInternalBackActiveChange: (Boolean) -> Unit = {}
    ) {
        // 服务端不集成客户端网盘浏览器与图库/播放器重依赖
    }

    /** 两个全屏入口互斥。默认直接进时钟时也要启动引擎，不在公共 Activity 引用 Hub 类。 */
    @Composable
    private fun EnsureHubServices(config: ServerConfig) {
        val context = LocalContext.current.applicationContext
        LaunchedEffect(context) { HubEngineService.ensureStarted(context) }
        LaunchedEffect(context, config.hubToken) {
            if (config.hubToken.isNotBlank()) BleBridgeClient.getInstance(context).start()
        }
    }

    @Composable
    fun RenderHubClockScreen(config: ServerConfig, onOpenDashboard: () -> Unit) {
        EnsureHubServices(config)
        HubFlipClockScreen(config = config, onOpenDashboard = onOpenDashboard)
    }

    @Composable
    fun RenderHubHomeScreen(
        config: ServerConfig,
        onOpenSettings: () -> Unit,
        onOpenClock: () -> Unit = {}
    ) {
        EnsureHubServices(config)
        HubDashboardScreen(config = config, onOpenSettings = onOpenSettings, onOpenClock = onOpenClock)
    }

    @Composable
    fun RenderHubSettingsScreen(config: ServerConfig, onSave: (ServerConfig) -> Unit) {
        HubSettingsScreen(config = config, onSave = onSave)
    }

    @Composable
    fun RenderClientAiPushSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        // 服务端不使用客户端 AI 通知常驻卡片
    }

    @Composable
    fun RenderClientTailscaleSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        // 服务端无需客户端 Tailscale 自动守护设置
    }

    @Composable
    fun RenderClientOutdoorBanner(config: ServerConfig, onTunnelReady: () -> Unit) {
        // 服务端运行在家里中枢，无需户外自动拉起浮条
    }

    @Composable
    fun RenderClientStudyCacheSettingsCard() {
        // 服务端无客户端离线学习缓存
    }

    @Composable
    fun RenderClientMediaHost(
        config: ServerConfig,
        dockHeightPx: Int,
        isInPipMode: Boolean
    ) {
        // 服务端不集成客户端媒体播放叠加层与迷你播条
    }
}
