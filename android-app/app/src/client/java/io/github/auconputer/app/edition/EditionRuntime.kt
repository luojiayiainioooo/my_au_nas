package io.github.auconputer.app.edition

import android.content.Context
import androidx.compose.runtime.Composable
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.network.TailscaleAutoManager
import io.github.auconputer.app.ui.screens.ClientOutdoorTailscaleBanner
import io.github.auconputer.app.ui.screens.ClientTailscaleSettingsCard
import io.github.auconputer.app.voice.ContinuousVoiceController
import io.github.auconputer.app.voice.SherpaOnnxAsrEngine

/**
 * 客户使用端 (client) 编译期运行时绑定：挂载端侧离线 Sherpa-ONNX、实时连续对话与户外自动 Tailscale
 */
object EditionRuntime {
    const val isHub: Boolean = false

    fun getBleController(context: Context): BleController? = null

    fun getLocalAsrEngine(): LocalAsrEngine = SherpaOnnxAsrEngine

    fun getLocalSpeakerLock(): LocalSpeakerLock? = null

    fun getTailscaleController(): TailscaleController? = TailscaleAutoManager

    fun getContinuousCallController(): ContinuousCallController? = ContinuousVoiceController

    @Composable
    fun RenderHubHomeScreen(config: ServerConfig, onOpenSettings: () -> Unit) {
        // 客户端不使用服务端中枢看板
    }

    @Composable
    fun RenderHubSettingsScreen(config: ServerConfig, onSave: (ServerConfig) -> Unit) {
        // 客户端使用标准 SettingsScreen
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
