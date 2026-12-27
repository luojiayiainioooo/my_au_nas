package io.github.auconputer.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.auconputer.app.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private object KeystoreSecretBox {
    private const val ALIAS = "my_au_nas_config_aes_gcm_v1"
    private const val PREFIX = "enc:v1:"

    @Synchronized
    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: run {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            kg.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            kg.generateKey()
        }
    }.getOrNull()

    fun encrypt(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX)) return plain
        val key = getOrCreateKey() ?: return plain
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    fun decrypt(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        val key = getOrCreateKey() ?: return ""
        return runCatching {
            val combined = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (combined.size <= 12) return ""
            val iv = combined.copyOfRange(0, 12)
            val ct = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }
}

private val Context.configDataStore by preferencesDataStore(name = "my_au_conputer_config")

/**
 * 开源通用配置模型（源码内零硬编码私人 IP、密码或密钥）
 */
data class ServerConfig(
    val terminalName: String = "My Home Terminal",
    val pcName: String = "Windows 电脑",
    val lanHost: String = "",
    val directHost: String = "",
    val directTlsPort: Int = 29443,
    val directUseHttps: Boolean = true,
    val directTlsPinSha256: String = "",
    val hmacSecret: String = "",
    val tailscaleHost: String = "",
    val hubPort: Int = 5245,
    val hubToken: String = "",
    val nasPort: Int = 5244,
    val nasUsername: String = "admin",
    val nasPassword: String = "",
    val autoLaunchPkg: String = "com.netease.uuremote",
    val autoLaunchOnReady: Boolean = true,
    // 客户端户外自动 Tailscale（去 Tailscale 化后默认关闭，保留兼容旧用户）
    val autoTailscaleOnOutdoor: Boolean = false,
    val tailscaleBackgroundGuard: Boolean = false,
    val tailscaleAutoDisconnectAtHome: Boolean = true,
    val offlineSystemTtsFallback: Boolean = false,
    // 服务端可选 Root 能力开关（无 Root 设备自动降级）
    val hubUseRootFeatures: Boolean = true,
    // 客户端 AI 助手系统通知后台常驻开关（默认开启）
    val aiPushEnabled: Boolean = true
) {
    val isConfigured: Boolean
        get() = lanHost.isNotBlank() || directHost.isNotBlank() || tailscaleHost.isNotBlank()

    fun toJsonString(): String {
        return JSONObject().apply {
            put("terminalName", terminalName)
            put("pcName", pcName)
            put("lanHost", lanHost)
            put("directHost", directHost)
            put("directTlsPort", directTlsPort)
            put("directUseHttps", directUseHttps)
            put("directTlsPinSha256", directTlsPinSha256)
            put("hmacSecret", hmacSecret)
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
            put("aiPushEnabled", aiPushEnabled)
        }.toString(2)
    }

    companion object {
        fun fromJsonString(raw: String): ServerConfig {
            val j = JSONObject(raw)
            return ServerConfig(
                terminalName = j.optString("terminalName", "My Home Terminal").ifBlank { "My Home Terminal" },
                pcName = j.optString("pcName", "Windows 电脑").ifBlank { "Windows 电脑" },
                lanHost = j.optString("lanHost", "").trim(),
                directHost = j.optString("directHost", "").trim(),
                directTlsPort = j.optInt("directTlsPort", 29443),
                directUseHttps = j.optBoolean("directUseHttps", true),
                directTlsPinSha256 = j.optString("directTlsPinSha256", "").trim().lowercase(),
                hmacSecret = j.optString("hmacSecret", "").trim(),
                tailscaleHost = j.optString("tailscaleHost", "").trim(),
                hubPort = j.optInt("hubPort", 5245),
                hubToken = j.optString("hubToken", "").trim(),
                nasPort = j.optInt("nasPort", 5244),
                nasUsername = j.optString("nasUsername", "admin").trim(),
                nasPassword = j.optString("nasPassword", ""),
                autoLaunchPkg = j.optString("autoLaunchPkg", "com.netease.uuremote").trim(),
                autoLaunchOnReady = j.optBoolean("autoLaunchOnReady", true),
                autoTailscaleOnOutdoor = j.optBoolean("autoTailscaleOnOutdoor", false),
                tailscaleBackgroundGuard = j.optBoolean("tailscaleBackgroundGuard", false),
                tailscaleAutoDisconnectAtHome = j.optBoolean("tailscaleAutoDisconnectAtHome", true),
                offlineSystemTtsFallback = j.optBoolean("offlineSystemTtsFallback", false),
                hubUseRootFeatures = j.optBoolean("hubUseRootFeatures", true),
                aiPushEnabled = j.optBoolean("aiPushEnabled", true)
            )
        }
    }
}

class ServerConfigStore(private val context: Context) {
    private object Keys {
        val TERMINAL_NAME = stringPreferencesKey("terminal_name")
        val PC_NAME = stringPreferencesKey("pc_name")
        val LAN_HOST = stringPreferencesKey("lan_host")
        val DIRECT_HOST = stringPreferencesKey("direct_host")
        val DIRECT_TLS_PORT = intPreferencesKey("direct_tls_port")
        val DIRECT_USE_HTTPS = booleanPreferencesKey("direct_use_https")
        val DIRECT_TLS_PIN = stringPreferencesKey("direct_tls_pin_sha256")
        val HMAC_SECRET = stringPreferencesKey("hmac_secret")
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
        val AI_PUSH_ENABLED = booleanPreferencesKey("ai_push_enabled")
    }

    val configFlow: Flow<ServerConfig> = context.configDataStore.data.map { p ->
        val cfg = ServerConfig(
            terminalName = p[Keys.TERMINAL_NAME] ?: "My Home Terminal",
            pcName = p[Keys.PC_NAME] ?: "Windows 电脑",
            lanHost = p[Keys.LAN_HOST] ?: "",
            directHost = p[Keys.DIRECT_HOST] ?: "",
            directTlsPort = p[Keys.DIRECT_TLS_PORT] ?: 29443,
            directUseHttps = p[Keys.DIRECT_USE_HTTPS] ?: true,
            directTlsPinSha256 = p[Keys.DIRECT_TLS_PIN] ?: "",
            hmacSecret = KeystoreSecretBox.decrypt(p[Keys.HMAC_SECRET] ?: ""),
            tailscaleHost = p[Keys.TAILSCALE_HOST] ?: "",
            hubPort = p[Keys.HUB_PORT] ?: 5245,
            hubToken = KeystoreSecretBox.decrypt(p[Keys.HUB_TOKEN] ?: ""),
            nasPort = p[Keys.NAS_PORT] ?: 5244,
            nasUsername = p[Keys.NAS_USERNAME] ?: "admin",
            nasPassword = KeystoreSecretBox.decrypt(p[Keys.NAS_PASSWORD] ?: ""),
            autoLaunchPkg = p[Keys.AUTO_LAUNCH_PKG] ?: "com.netease.uuremote",
            autoLaunchOnReady = p[Keys.AUTO_LAUNCH_ON_READY] ?: true,
            autoTailscaleOnOutdoor = p[Keys.AUTO_TAILSCALE_OUTDOOR] ?: false,
            tailscaleBackgroundGuard = p[Keys.TAILSCALE_BG_GUARD] ?: false,
            tailscaleAutoDisconnectAtHome = p[Keys.TAILSCALE_AUTO_DISC_HOME] ?: true,
            offlineSystemTtsFallback = p[Keys.OFFLINE_SYS_TTS] ?: false,
            hubUseRootFeatures = p[Keys.HUB_USE_ROOT] ?: true,
            aiPushEnabled = p[Keys.AI_PUSH_ENABLED] ?: true
        )
        // Hub 允许预配置只有 Token 没有 LAN 地址；轮换或清空仍要同步桥接客户端的请求头。
        if (BuildConfig.IS_HUB_EDITION || cfg.isConfigured) {
            SharedHttpPool.configureEnterpriseSecurity(
                directHost = cfg.directHost,
                certSha256Pin = cfg.directTlsPinSha256,
                hubToken = cfg.hubToken,
                hmacSecret = cfg.hmacSecret,
                tlsPort = cfg.directTlsPort,
                useHttps = cfg.directUseHttps,
                extraTrustedHosts = listOf(cfg.lanHost, cfg.tailscaleHost)
            )
        }
        cfg
    }

    /**
     * 仅供主进程内的桥接鉴权入口使用。直接读取已提交的单个字段，不触发 configFlow
     * 中 HTTP 连接池的全局配置，也不把其他服务器凭据传给独立进程。
     * 旧配置缺字段、显式清空或 Keystore 解密失败都按未配置处理；读取异常由调用方拒绝。
     */
    internal suspend fun persistedHubToken(): String {
        val stored = context.configDataStore.data.first()[Keys.HUB_TOKEN].orEmpty()
        return KeystoreSecretBox.decrypt(stored).trim()
    }

    /**
     * 仅内置引擎首次部署可生成凭据。判断依据是 DataStore 尚无任何字段，而非 Token 为空：
     * 老用户清空、解密失败或已有配置时不得重置。事务内再次判断，避免覆盖同时到达的预配置。
     */
    internal suspend fun initializeLocalHubIfNew() {
        context.configDataStore.edit { p ->
            if (p.asMap().isNotEmpty()) return@edit
            val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            val token = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
            bytes.fill(0)
            val encrypted = KeystoreSecretBox.encrypt(token)
            check(encrypted != token)
            p[Keys.HUB_TOKEN] = encrypted
            p[Keys.LAN_HOST] = "127.0.0.1"
            p[Keys.HUB_PORT] = 5245
            p[Keys.NAS_PORT] = 5244
        }
    }

    suspend fun getCurrent(): ServerConfig = configFlow.first()

    suspend fun save(config: ServerConfig) {
        context.configDataStore.edit { p ->
            p[Keys.TERMINAL_NAME] = config.terminalName.trim().ifBlank { "My Home Terminal" }
            p[Keys.PC_NAME] = config.pcName.trim().ifBlank { "Windows 电脑" }
            p[Keys.LAN_HOST] = config.lanHost.trim()
            p[Keys.DIRECT_HOST] = config.directHost.trim()
            p[Keys.DIRECT_TLS_PORT] = config.directTlsPort
            p[Keys.DIRECT_USE_HTTPS] = config.directUseHttps
            p[Keys.DIRECT_TLS_PIN] = config.directTlsPinSha256.trim().lowercase().replace(":", "")
            p[Keys.HMAC_SECRET] = KeystoreSecretBox.encrypt(config.hmacSecret.trim())
            p[Keys.TAILSCALE_HOST] = config.tailscaleHost.trim()
            p[Keys.HUB_PORT] = config.hubPort
            val token = config.hubToken.trim()
            val storedToken = KeystoreSecretBox.encrypt(token)
            // Hub 不接受伪装成密文的输入，也不在 Keystore 不可用时悄悄写下明文。
            // 事务中抛出异常会整体回滚，主动清空则必须正常提交以撤销旧凭据。
            if (BuildConfig.IS_HUB_EDITION && token.isNotEmpty()) {
                check(token != storedToken && KeystoreSecretBox.decrypt(storedToken) == token)
            }
            p[Keys.HUB_TOKEN] = storedToken
            p[Keys.NAS_PORT] = config.nasPort
            p[Keys.NAS_USERNAME] = config.nasUsername.trim()
            p[Keys.NAS_PASSWORD] = KeystoreSecretBox.encrypt(config.nasPassword)
            p[Keys.AUTO_LAUNCH_PKG] = config.autoLaunchPkg.trim()
            p[Keys.AUTO_LAUNCH_ON_READY] = config.autoLaunchOnReady
            p[Keys.AUTO_TAILSCALE_OUTDOOR] = config.autoTailscaleOnOutdoor
            p[Keys.TAILSCALE_BG_GUARD] = config.tailscaleBackgroundGuard
            p[Keys.TAILSCALE_AUTO_DISC_HOME] = config.tailscaleAutoDisconnectAtHome
            p[Keys.OFFLINE_SYS_TTS] = config.offlineSystemTtsFallback
            p[Keys.HUB_USE_ROOT] = config.hubUseRootFeatures
            p[Keys.AI_PUSH_ENABLED] = config.aiPushEnabled
        }
    }
}
