package io.github.auconputer.app.edition

import android.content.Context
import io.github.auconputer.app.data.ServerConfig
import kotlinx.coroutines.flow.StateFlow

data class BleDiscoveredDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val isLedLikely: Boolean
)

data class BleBridgeUiState(
    val running: Boolean = false,
    val boundAddress: String = "",
    val boundName: String = "",
    val lastResult: String = "",
    val scanning: Boolean = false,
    val discovered: List<BleDiscoveredDevice> = emptyList()
)

interface BleController {
    val state: StateFlow<BleBridgeUiState>
    fun start()
    fun stop()
    fun scanNearby(timeoutMs: Long = 3500L)
    fun bindDevice(address: String, name: String)
    fun sendLedControl(
        power: Boolean? = null,
        rgb: Triple<Int, Int, Int>? = null,
        brightness: Int? = null,
        modeCode: Int? = null,
        onResult: ((Boolean, String) -> Unit)? = null
    )
}

data class TailscaleNetState(
    val label: String = "网络检测中",
    val isOutdoor: Boolean = false,
    val vpnActive: Boolean = false,
    val needsManualLaunch: Boolean = false,
    val tailscaleInstalled: Boolean = true,
    val detail: String = ""
)

interface TailscaleController {
    val state: StateFlow<TailscaleNetState>
    suspend fun checkAndEnsureTunnel(
        context: Context,
        config: ServerConfig,
        forceBroadcast: Boolean = false
    ): TailscaleNetState

    fun triggerConnectBroadcast(context: Context): Boolean
    fun triggerDisconnectBroadcast(context: Context): Boolean
    fun openTailscaleApp(context: Context): Boolean
    fun openTailscaleAppSettings(context: Context)
    fun syncBackgroundGuard(context: Context, enabled: Boolean)
}
