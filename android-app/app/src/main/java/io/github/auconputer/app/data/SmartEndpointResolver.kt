package io.github.auconputer.app.data

import kotlinx.coroutines.Dispatchers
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
 * 智能双网选路器：优先测试家庭局域网直连，不可达时无缝回退 Tailscale / 远程地址
 */
object SmartEndpointResolver {
    suspend fun resolve(config: ServerConfig): ResolvedEndpoint = withContext(Dispatchers.IO) {
        val probePort = config.hubPort.takeIf { it in 1..65535 } ?: 5245

        if (config.lanHost.isNotBlank()) {
            val ms = probeTcp(config.lanHost, probePort, 800)
            if (ms >= 0) {
                return@withContext ResolvedEndpoint(config.lanHost, RouteType.LAN, ms)
            }
        }
        if (config.tailscaleHost.isNotBlank()) {
            val ms = probeTcp(config.tailscaleHost, probePort, 2200)
            if (ms >= 0) {
                return@withContext ResolvedEndpoint(config.tailscaleHost, RouteType.TAILSCALE, ms)
            }
            return@withContext ResolvedEndpoint(config.tailscaleHost, RouteType.TAILSCALE, -1)
        }
        if (config.lanHost.isNotBlank()) {
            return@withContext ResolvedEndpoint(config.lanHost, RouteType.LAN, -1)
        }
        ResolvedEndpoint("", RouteType.NONE, -1)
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
