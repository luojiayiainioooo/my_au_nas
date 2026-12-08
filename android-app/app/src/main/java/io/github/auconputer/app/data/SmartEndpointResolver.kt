package io.github.auconputer.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

enum class RouteType { LAN, TAILSCALE, NONE }

data class ResolvedEndpoint(
    val host: String,
    val routeType: RouteType,
    val latencyMs: Long
)

/**
 * 智能双网并发选路器（Happy Eyeballs + 45s 端点缓存）：
 * - 缓存命中时 0ms 直接返回，避免户外每次切目录白等局域网超时
 * - 未命中时并发探测 LAN(350ms) 与 Tailscale(2200ms)，LAN 优先且不串行拖慢远程回退
 */
object SmartEndpointResolver {
    private const val CACHE_TTL_MS = 45_000L

    @Volatile
    private var cachedKey: String = ""
    @Volatile
    private var cachedEndpoint: ResolvedEndpoint? = null
    @Volatile
    private var cachedAtMs: Long = 0L

    fun invalidate() {
        cachedEndpoint = null
        cachedAtMs = 0L
    }

    suspend fun resolve(config: ServerConfig, forceRefresh: Boolean = false): ResolvedEndpoint =
        withContext(Dispatchers.IO) {
            val probePort = config.hubPort.takeIf { it in 1..65535 } ?: 5245
            val key = "${config.lanHost}|${config.tailscaleHost}|$probePort"
            val now = System.currentTimeMillis()

            if (!forceRefresh && key == cachedKey && now - cachedAtMs < CACHE_TTL_MS) {
                cachedEndpoint?.let { return@withContext it }
            }

            val hasLan = config.lanHost.isNotBlank()
            val hasTs = config.tailscaleHost.isNotBlank()

            val resolved = when {
                hasLan && hasTs -> coroutineScope {
                    val lanJob = async { probeTcp(config.lanHost, probePort, 350) }
                    val tsJob = async { probeTcp(config.tailscaleHost, probePort, 2200) }
                    val lanMs = lanJob.await()
                    if (lanMs >= 0) {
                        tsJob.cancel()
                        ResolvedEndpoint(config.lanHost, RouteType.LAN, lanMs)
                    } else {
                        val tsMs = tsJob.await()
                        ResolvedEndpoint(config.tailscaleHost, RouteType.TAILSCALE, tsMs)
                    }
                }
                hasLan -> ResolvedEndpoint(config.lanHost, RouteType.LAN, probeTcp(config.lanHost, probePort, 600))
                hasTs -> ResolvedEndpoint(config.tailscaleHost, RouteType.TAILSCALE, probeTcp(config.tailscaleHost, probePort, 2200))
                else -> ResolvedEndpoint("", RouteType.NONE, -1)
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
