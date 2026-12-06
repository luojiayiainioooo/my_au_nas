package io.github.auconputer.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.configDataStore by preferencesDataStore(name = "my_au_conputer_config")

/**
 * 开源通用配置模型（源码内零硬编码私人 IP、密码或密钥）
 */
data class ServerConfig(
    val terminalName: String = "My Home Terminal",
    val pcName: String = "Windows 电脑",
    val lanHost: String = "",
    val tailscaleHost: String = "",
    val hubPort: Int = 5245,
    val hubToken: String = "",
    val nasPort: Int = 5244,
    val nasUsername: String = "admin",
    val nasPassword: String = "",
    val autoLaunchPkg: String = "com.netease.uuremote",
    val autoLaunchOnReady: Boolean = true,
    // 客户端户外自动 Tailscale 与离线语音播报配置
    val autoTailscaleOnOutdoor: Boolean = true,
    val tailscaleBackgroundGuard: Boolean = false,
    val tailscaleAutoDisconnectAtHome: Boolean = true,
    val offlineSystemTtsFallback: Boolean = false,
    // 服务端可选 Root 能力开关（无 Root 设备自动降级）
    val hubUseRootFeatures: Boolean = true
) {
    val isConfigured: Boolean
        get() = lanHost.isNotBlank() || tailscaleHost.isNotBlank()

    fun toJsonString(): String {
        return JSONObject().apply {
            put("terminalName", terminalName)
            put("pcName", pcName)
            put("lanHost", lanHost)
            put("tailscaleHost", tailscaleHost)
            put("hubPort", hubPort)
            put("hubToken", hubToken)
            put("nasPort", nasPort)
            put("nasUsername", nasUsername)
            put("nasPassword", nasPassword)
            put("autoLaunchPkg", autoLaunchPkg)
            put("autoLaunchOnReady", autoLaunchOnReady)
            put("autoTailscaleOnOutdoor", autoTailscaleOnOutdoor)
            put("tailscaleBackgroundGuard", tailscaleBackgroundGuard)
            put("tailscaleAutoDisconnectAtHome", tailscaleAutoDisconnectAtHome)
            put("offlineSystemTtsFallback", offlineSystemTtsFallback)
            put("hubUseRootFeatures", hubUseRootFeatures)
        }.toString(2)
    }

    companion object {
        fun fromJsonString(raw: String): ServerConfig {
            val j = JSONObject(raw)
            return ServerConfig(
                terminalName = j.optString("terminalName", "My Home Terminal").ifBlank { "My Home Terminal" },
                pcName = j.optString("pcName", "Windows 电脑").ifBlank { "Windows 电脑" },
                lanHost = j.optString("lanHost", "").trim(),
                tailscaleHost = j.optString("tailscaleHost", "").trim(),
                hubPort = j.optInt("hubPort", 5245),
                hubToken = j.optString("hubToken", "").trim(),
                nasPort = j.optInt("nasPort", 5244),
                nasUsername = j.optString("nasUsername", "admin").trim(),
                nasPassword = j.optString("nasPassword", ""),
                autoLaunchPkg = j.optString("autoLaunchPkg", "com.netease.uuremote").trim(),
                autoLaunchOnReady = j.optBoolean("autoLaunchOnReady", true),
                autoTailscaleOnOutdoor = j.optBoolean("autoTailscaleOnOutdoor", true),
                tailscaleBackgroundGuard = j.optBoolean("tailscaleBackgroundGuard", false),
                tailscaleAutoDisconnectAtHome = j.optBoolean("tailscaleAutoDisconnectAtHome", true),
                offlineSystemTtsFallback = j.optBoolean("offlineSystemTtsFallback", false),
                hubUseRootFeatures = j.optBoolean("hubUseRootFeatures", true)
            )
        }
    }
}

class ServerConfigStore(private val context: Context) {
    private object Keys {
        val TERMINAL_NAME = stringPreferencesKey("terminal_name")
        val PC_NAME = stringPreferencesKey("pc_name")
        val LAN_HOST = stringPreferencesKey("lan_host")
        val TAILSCALE_HOST = stringPreferencesKey("tailscale_host")
        val HUB_PORT = intPreferencesKey("hub_port")
        val HUB_TOKEN = stringPreferencesKey("hub_token")
        val NAS_PORT = intPreferencesKey("nas_port")
        val NAS_USERNAME = stringPreferencesKey("nas_username")
        val NAS_PASSWORD = stringPreferencesKey("nas_password")
        val AUTO_LAUNCH_PKG = stringPreferencesKey("auto_launch_pkg")
        val AUTO_LAUNCH_ON_READY = booleanPreferencesKey("auto_launch_on_ready")
        val AUTO_TAILSCALE_OUTDOOR = booleanPreferencesKey("auto_tailscale_outdoor")
        val TAILSCALE_BG_GUARD = booleanPreferencesKey("tailscale_bg_guard")
        val TAILSCALE_AUTO_DISC_HOME = booleanPreferencesKey("tailscale_auto_disc_home")
        val OFFLINE_SYS_TTS = booleanPreferencesKey("offline_sys_tts")
        val HUB_USE_ROOT = booleanPreferencesKey("hub_use_root")
    }

    val configFlow: Flow<ServerConfig> = context.configDataStore.data.map { p ->
        ServerConfig(
            terminalName = p[Keys.TERMINAL_NAME] ?: "My Home Terminal",
            pcName = p[Keys.PC_NAME] ?: "Windows 电脑",
            lanHost = p[Keys.LAN_HOST] ?: "",
            tailscaleHost = p[Keys.TAILSCALE_HOST] ?: "",
            hubPort = p[Keys.HUB_PORT] ?: 5245,
            hubToken = p[Keys.HUB_TOKEN] ?: "",
            nasPort = p[Keys.NAS_PORT] ?: 5244,
            nasUsername = p[Keys.NAS_USERNAME] ?: "admin",
            nasPassword = p[Keys.NAS_PASSWORD] ?: "",
            autoLaunchPkg = p[Keys.AUTO_LAUNCH_PKG] ?: "com.netease.uuremote",
            autoLaunchOnReady = p[Keys.AUTO_LAUNCH_ON_READY] ?: true,
            autoTailscaleOnOutdoor = p[Keys.AUTO_TAILSCALE_OUTDOOR] ?: true,
            tailscaleBackgroundGuard = p[Keys.TAILSCALE_BG_GUARD] ?: false,
            tailscaleAutoDisconnectAtHome = p[Keys.TAILSCALE_AUTO_DISC_HOME] ?: true,
            offlineSystemTtsFallback = p[Keys.OFFLINE_SYS_TTS] ?: false,
            hubUseRootFeatures = p[Keys.HUB_USE_ROOT] ?: true
        )
    }

    suspend fun getCurrent(): ServerConfig = configFlow.first()

    suspend fun save(config: ServerConfig) {
        context.configDataStore.edit { p ->
            p[Keys.TERMINAL_NAME] = config.terminalName.trim().ifBlank { "My Home Terminal" }
            p[Keys.PC_NAME] = config.pcName.trim().ifBlank { "Windows 电脑" }
            p[Keys.LAN_HOST] = config.lanHost.trim()
            p[Keys.TAILSCALE_HOST] = config.tailscaleHost.trim()
            p[Keys.HUB_PORT] = config.hubPort
            p[Keys.HUB_TOKEN] = config.hubToken.trim()
            p[Keys.NAS_PORT] = config.nasPort
            p[Keys.NAS_USERNAME] = config.nasUsername.trim()
            p[Keys.NAS_PASSWORD] = config.nasPassword
            p[Keys.AUTO_LAUNCH_PKG] = config.autoLaunchPkg.trim()
            p[Keys.AUTO_LAUNCH_ON_READY] = config.autoLaunchOnReady
            p[Keys.AUTO_TAILSCALE_OUTDOOR] = config.autoTailscaleOnOutdoor
            p[Keys.TAILSCALE_BG_GUARD] = config.tailscaleBackgroundGuard
            p[Keys.TAILSCALE_AUTO_DISC_HOME] = config.tailscaleAutoDisconnectAtHome
            p[Keys.OFFLINE_SYS_TTS] = config.offlineSystemTtsFallback
            p[Keys.HUB_USE_ROOT] = config.hubUseRootFeatures
        }
    }
}
