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

interface LocalAsrSession {
    fun acceptPcm16(samples: ShortArray, count: Int)
    fun getText(): String
    fun isEndpoint(): Boolean
    fun reset()
    fun release()
}

data class SpeakerVerifyResult(
    val ok: Boolean,
    val score: Double,
    val threshold: Double,
    val enrolled: Boolean,
    val mode: String
)

interface LocalSpeakerLock {
    suspend fun ensureLoaded(context: Context): Result<Unit>
    fun isReady(): Boolean
    fun isEnrolled(): Boolean
    fun templateCount(): Int
    fun verifyPcm16(samples: ShortArray, count: Int, mode: String = "cmd"): SpeakerVerifyResult
    fun enrollWavBase64(audioB64: String): String
    fun clearTemplates(): String
    fun statusJson(): String
    fun reload(): Int
}

interface LocalAsrEngine {
    val isAvailable: Boolean
    val engineName: String
    suspend fun ensureLoaded(context: Context): Result<Unit>
    fun createSession(): LocalAsrSession?
    fun release()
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

enum class ContinuousCallPhase {
    IDLE,
    LOADING_MODEL,
    LISTENING,
    THINKING,
    SPEAKING
}

data class ContinuousCallState(
    val phase: ContinuousCallPhase = ContinuousCallPhase.IDLE,
    val partialText: String = "",
    val lastUserText: String = "",
    val lastReplyText: String = "",
    val routeBadge: String = "",
    val pcVoiceOnline: Boolean = false,
    val errorText: String = ""
)

interface ContinuousCallController {
    val state: StateFlow<ContinuousCallState>
    fun startCall(
        context: Context,
        config: ServerConfig,
        offlineTtsEnabled: Boolean,
        onHistoryUpdated: () -> Unit
    )
    fun setOfflineTtsEnabled(enabled: Boolean)
    fun interruptSpeaking()
    fun stopCall()
}
