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
    @Volatile
    private var lastNetworkKey: String = ""

    /**
     * 全局监听 Wi-Fi ↔ 5G 默认网络切换，仅在网络实例或传输类型实质变化时清空端点缓存，
     * 避免 Wi-Fi 信号强度/链路速率波动高频触发 onCapabilitiesChanged 导致反复重探并误切公网 IPv6。
     */
    fun registerNetworkWatcher(context: Context) {
        if (!watcherRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    lastNetworkKey = ""
                    invalidate()
                }
                override fun onLost(network: Network) {
                    lastNetworkKey = ""
                    invalidate()
                }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    var mask = 0
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) mask = mask or 1
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mask = mask or 2
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) mask = mask or 4
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) mask = mask or 8
                    val netKey = "${network}|$mask"
                    if (netKey != lastNetworkKey) {
                        lastNetworkKey = netKey
                        invalidate()
                    }
                }
            })
        }
    }

    /** 清空端点缓存，下次 [resolve] 将重新并发探测（网络切换、手动刷新时调用） */
    fun invalidate() {
        cachedEndpoint = null
        cachedAtMs = 0L
    }

    /** IPv6 字面量需要加方括号才能拼进 URL（如 `[2408::1]`），IPv4/域名原样返回 */
    fun formatHostForUrl(rawHost: String): String {
        val h = rawHost.trim()
        return if (h.contains(':') && !h.startsWith('[')) "[$h]" else h
    }

    /** 判断 host 是否为「企业直连（IPv6 DDNS + TLS 网关）」地址，直连路由需走 HTTPS 与 HMAC 签名 */
    fun isEnterpriseDirectHost(host: String, config: ServerConfig): Boolean {
        val d = config.directHost.trim().trim('[', ']')
        return d.isNotBlank() && host.trim().trim('[', ']').equals(d, ignoreCase = true)
    }

    /** 拼 Hub(5245) 基础 URL：直连走 TLS 端口 + https，局域网/内网走明文 http */
    fun buildHubBaseUrl(host: String, port: Int, config: ServerConfig): String {
        val isDirect = isEnterpriseDirectHost(host, config)
        val scheme = if (isDirect && config.directUseHttps) "https" else "http"
        val realPort = if (isDirect) config.directTlsPort else port
        return "$scheme://${formatHostForUrl(host)}:$realPort"
    }

    /**
     * 拼 OpenList(5244) 基础 URL：
     * - 直连：经企业网关路径前缀转发；
     * - 内网且配置了 Hub Token：走 Hub 鉴权反代 `/nas`，不暴露 5244 裸端口；
     * - 否则直连 5244。
     */
    fun buildNasBaseUrl(host: String, port: Int, config: ServerConfig): String {
        val isDirect = isEnterpriseDirectHost(host, config)
        if (!isDirect) {
            val hubPort = config.hubPort.takeIf { it in 1..65535 } ?: 5245
            return if (config.hubToken.isNotBlank()) {
                "http://${formatHostForUrl(host)}:$hubPort/nas"
            } else {
                "http://${formatHostForUrl(host)}:$port"
            }
        }
        val scheme = if (config.directUseHttps) "https" else "http"
        return "$scheme://${formatHostForUrl(host)}:${config.directTlsPort}/nas"
    }

    suspend fun resolve(config: ServerConfig, forceRefresh: Boolean = false): ResolvedEndpoint =
        withContext(Dispatchers.IO) {
            val lanPort = config.hubPort.takeIf { it in 1..65535 } ?: 5245
            SharedHttpPool.configureEnterpriseSecurity(
                directHost = config.directHost,
                certSha256Pin = config.directTlsPinSha256,
                hubToken = config.hubToken,
                hmacSecret = config.hmacSecret,
                tlsPort = config.directTlsPort,
                useHttps = config.directUseHttps,
                extraTrustedHosts = listOf(config.lanHost, config.tailscaleHost),
                lanHubPort = lanPort
            )
            val directPort = config.directTlsPort.takeIf { it in 1..65535 } ?: 29443
            val key = "${config.lanHost}|${config.directHost}|$directPort|${config.tailscaleHost}|$lanPort|${config.directUseHttps}"
            val now = System.currentTimeMillis()

            if (!forceRefresh && key == cachedKey && now - cachedAtMs < CACHE_TTL_MS) {
                cachedEndpoint?.let { return@withContext it }
            }

            val hasLan = config.lanHost.isNotBlank()
            val hasDirect = config.directHost.isNotBlank()
            val hasTs = config.tailscaleHost.isNotBlank()
            val useLanNasProxy = config.hubToken.isNotBlank()

            val resolved = coroutineScope {
                // 放宽局域网探针超时至 500ms，避免 OPPO 闲时 Wi-Fi 省电首包唤醒(200-350ms)误判超时而切到公网 IPv6
                val lanJob = if (hasLan) async { probeTcp(config.lanHost, lanPort, 500) } else null
                val directJob = if (hasDirect) async { probeTcp(config.directHost, directPort, 1500) } else null

                val lanMs = lanJob?.await() ?: -1L
                if (lanMs >= 0) {
                    directJob?.cancel()
                    ResolvedEndpoint(
                        host = config.lanHost,
                        routeType = RouteType.LAN,
                        latencyMs = lanMs,
                        hubPort = lanPort,
                        nasPort = if (useLanNasProxy) lanPort else config.nasPort,
                        useHttps = false,
                        nasPathPrefix = if (useLanNasProxy) "/nas" else ""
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
                            nasPort = if (useLanNasProxy) lanPort else config.nasPort,
                            useHttps = false,
                            nasPathPrefix = if (useLanNasProxy) "/nas" else ""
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
                        ResolvedEndpoint(
                            config.lanHost,
                            RouteType.LAN,
                            -1L,
                            lanPort,
                            if (useLanNasProxy) lanPort else config.nasPort,
                            false,
                            if (useLanNasProxy) "/nas" else ""
                        )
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
