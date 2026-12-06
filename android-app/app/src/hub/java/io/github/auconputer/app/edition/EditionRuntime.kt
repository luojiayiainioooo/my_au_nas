package io.github.auconputer.app.edition

import android.content.Context
import androidx.compose.runtime.Composable
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.service.BleLedBridge
import io.github.auconputer.app.ui.screens.HubDashboardScreen
import io.github.auconputer.app.ui.screens.HubSettingsScreen
import io.github.auconputer.app.voice.LocalSpeakerVerifier
import io.github.auconputer.app.voice.SherpaOnnxAsrEngine

/**
 * 服务端 (hub) 编译期运行时绑定：挂载端侧流式 ASR + 3D-Speaker 声纹锁 + BLE 蓝牙控制与精简中枢看板
 */
object EditionRuntime {
    const val isHub: Boolean = true

    fun getBleController(context: Context): BleController? = BleLedBridge.getInstance(context)

    fun getLocalAsrEngine(): LocalAsrEngine = SherpaOnnxAsrEngine

    fun getLocalSpeakerLock(): LocalSpeakerLock? = LocalSpeakerVerifier

    fun getTailscaleController(): TailscaleController? = null

    fun getContinuousCallController(): ContinuousCallController? = null

    @Composable
    fun RenderHubHomeScreen(config: ServerConfig, onOpenSettings: () -> Unit) {
        HubDashboardScreen(config = config, onOpenSettings = onOpenSettings)
    }

    @Composable
    fun RenderHubSettingsScreen(config: ServerConfig, onSave: (ServerConfig) -> Unit) {
        HubSettingsScreen(config = config, onSave = onSave)
    }

    @Composable
    fun RenderClientTailscaleSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        // 服务端无需客户端 Tailscale 自动守护设置
    }

    @Composable
    fun RenderClientOutdoorBanner(config: ServerConfig, onTunnelReady: () -> Unit) {
        // 服务端运行在家里中枢，无需户外自动拉起浮条
    }
}
