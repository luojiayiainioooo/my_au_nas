package io.github.auconputer.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

enum class RouteType { LAN, DIRECT_IPV6, TAILSCALE, NONE }

data class ResolvedEndpoint(
    val host: String,
    val routeType: RouteType,
    val latencyMs: Long,
    val hubPort: Int = 5245,
    val nasPort: Int = 5244,
    val useHttps: Boolean = false,
    val nasPathPrefix: String = ""
)

/**
 * 智能多网并发选路器（Happy Eyeballs + 45s 端点缓存）：
 * - 优先级：LAN IPv4 (350ms) -> IPv6 DDNS 企业 TLS 网关 (1200ms) -> 可选 Tailscale (2000ms)
 * - 缓存命中时 0ms 直接返回，彻底摆脱对第三方 VPN 的依赖
 */
object SmartEndpointResolver {
    private const val CACHE_TTL_MS = 45_000L

    @Volatile
    private var cachedKey: String = ""
    @Volatile
    private var cachedEndpoint: ResolvedEndpoint? = null
    @Volatile
    private var cachedAtMs: Long = 0L

    private val watcherRegistered = AtomicBoolean(false)

    /**
     * 全局监听 Wi-Fi ↔ 5G 默认网络切换，立即清空端点缓存，避免切回局域网后仍死抱公网 DDNS 导致卡死。
     */
    fun registerNetworkWatcher(context: Context) {
        if (!watcherRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { invalidate() }
                override fun onLost(network: Network) { invalidate() }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { invalidate() }
            })
        }
    }

    fun invalidate() {
        cachedEndpoint = null
        cachedAtMs = 0L
    }

    fun formatHostForUrl(rawHost: String): String {
        val h = rawHost.trim()
        return if (h.contains(':') && !h.startsWith('[')) "[$h]" else h
    }

    fun isEnterpriseDirectHost(host: String, config: ServerConfig): Boolean {
        val d = config.directHost.trim().trim('[', ']')
        return d.isNotBlank() && host.trim().trim('[', ']').equals(d, ignoreCase = true)
    }

    fun buildHubBaseUrl(host: String, port: Int, config: ServerConfig): String {
        val isDirect = isEnterpriseDirectHost(host, config)
        val scheme = if (isDirect && config.directUseHttps) "https" else "http"
        val realPort = if (isDirect) config.directTlsPort else port
        return "$scheme://${formatHostForUrl(host)}:$realPort"
    }

    fun buildNasBaseUrl(host: String, port: Int, config: ServerConfig): String {
        val isDirect = isEnterpriseDirectHost(host, config)
        val scheme = if (isDirect && config.directUseHttps) "https" else "http"
        val realPort = if (isDirect) config.directTlsPort else port
        val prefix = if (isDirect) "/nas" else ""
        return "$scheme://${formatHostForUrl(host)}:$realPort$prefix"
    }

    suspend fun resolve(config: ServerConfig, forceRefresh: Boolean = false): ResolvedEndpoint =
        withContext(Dispatchers.IO) {
            SharedHttpPool.configureEnterpriseSecurity(
                directHost = config.directHost,
                certSha256Pin = config.directTlsPinSha256,
                hubToken = config.hubToken,
                hmacSecret = config.hmacSecret,
                tlsPort = config.directTlsPort,
                useHttps = config.directUseHttps,
                extraTrustedHosts = listOf(config.lanHost, config.tailscaleHost)
            )
            val lanPort = config.hubPort.takeIf { it in 1..65535 } ?: 5245
            val directPort = config.directTlsPort.takeIf { it in 1..65535 } ?: 29443
            val key = "${config.lanHost}|${config.directHost}|$directPort|${config.tailscaleHost}|$lanPort|${config.directUseHttps}"
            val now = System.currentTimeMillis()

            if (!forceRefresh && key == cachedKey && now - cachedAtMs < CACHE_TTL_MS) {
                cachedEndpoint?.let { return@withContext it }
            }

            val hasLan = config.lanHost.isNotBlank()
            val hasDirect = config.directHost.isNotBlank()
            val hasTs = config.tailscaleHost.isNotBlank()

            val resolved = coroutineScope {
                val lanJob = if (hasLan) async { probeTcp(config.lanHost, lanPort, 150) } else null
                val directJob = if (hasDirect) async { probeTcp(config.directHost, directPort, 1500) } else null

                val lanMs = lanJob?.await() ?: -1L
                if (lanMs >= 0) {
                    directJob?.cancel()
                    ResolvedEndpoint(
                        host = config.lanHost,
                        routeType = RouteType.LAN,
                        latencyMs = lanMs,
                        hubPort = lanPort,
                        nasPort = config.nasPort,
                        useHttps = false,
                        nasPathPrefix = ""
                    )
                } else {
                    val directMs = directJob?.await() ?: -1L
                    if (directMs >= 0) {
                        ResolvedEndpoint(
                            host = config.directHost,
                            routeType = RouteType.DIRECT_IPV6,
                            latencyMs = directMs,
                            hubPort = directPort,
                            nasPort = directPort,
                            useHttps = config.directUseHttps,
                            nasPathPrefix = "/nas"
                        )
                    } else if (hasTs) {
                        val tsMs = probeTcp(config.tailscaleHost, lanPort, 2000)
                        ResolvedEndpoint(
                            host = config.tailscaleHost,
                            routeType = RouteType.TAILSCALE,
                            latencyMs = tsMs,
                            hubPort = lanPort,
                            nasPort = config.nasPort,
                            useHttps = false,
                            nasPathPrefix = ""
                        )
                    } else if (hasDirect) {
                        ResolvedEndpoint(
                            host = config.directHost,
                            routeType = RouteType.DIRECT_IPV6,
                            latencyMs = -1L,
                            hubPort = directPort,
                            nasPort = directPort,
                            useHttps = config.directUseHttps,
                            nasPathPrefix = "/nas"
                        )
                    } else if (hasLan) {
                        ResolvedEndpoint(config.lanHost, RouteType.LAN, -1L, lanPort, config.nasPort, false, "")
                    } else {
                        ResolvedEndpoint("", RouteType.NONE, -1L)
                    }
                }
            }

            if (resolved.latencyMs >= 0) {
                cachedKey = key
                cachedEndpoint = resolved
                cachedAtMs = System.currentTimeMillis()
            } else {
                invalidate()
            }
            resolved
        }

    private fun probeTcp(host: String, port: Int, timeoutMs: Int): Long {
        val start = System.currentTimeMillis()
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            System.currentTimeMillis() - start
        } catch (_: Exception) {
            -1L
        }
    }
}
