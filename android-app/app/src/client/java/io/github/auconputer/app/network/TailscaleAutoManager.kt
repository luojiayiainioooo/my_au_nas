package io.github.auconputer.app.network

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.edition.TailscaleController
import io.github.auconputer.app.edition.TailscaleNetState
import io.github.auconputer.app.service.TailscaleGuardService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * 客户使用端：户外非家庭 Wi-Fi 自动 Tailscale 隧道管理器（防 Clash 等第三方 VPN 抢占版）
 * 1. 零定位权限：遍历底层非 VPN 网络精准识别 onWifi/onCellular，避免开 VPN 时误判离线/户外
 * 2. 仅将持有 100.64.0.0/10 (Tailscale CGNAT) 隧道地址的 VPN 识别为 Tailscale
 * 3. 检测到 Clash/Mihomo 等第三方 VPN 在线时，严禁发送 CONNECT_VPN / DISCONNECT_VPN 广播，彻底避免抢占系统 VPN 槽位
 */
object TailscaleAutoManager : TailscaleController {
    const val TAILSCALE_PKG = "com.tailscale.ipn"
    private const val TAILSCALE_RECEIVER = "com.tailscale.ipn.IPNReceiver"
    private const val ACTION_CONNECT_VPN = "com.tailscale.ipn.CONNECT_VPN"
    private const val ACTION_DISCONNECT_VPN = "com.tailscale.ipn.DISCONNECT_VPN"

    private val _state = MutableStateFlow(TailscaleNetState())
    override val state: StateFlow<TailscaleNetState> = _state

    @Volatile
    private var lastConnectTriggerMs = 0L
    @Volatile
    private var lastDisconnectTriggerMs = 0L

    override suspend fun checkAndEnsureTunnel(
        context: Context,
        config: ServerConfig,
        forceBroadcast: Boolean
    ): TailscaleNetState = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val installed = isTailscaleInstalled(appCtx)
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        val anyVpnUp = hasAnyActiveVpn(cm)
        val tailscaleUp = hasTailscaleTunnel(cm)
        val thirdPartyVpnUp = anyVpnUp && !tailscaleUp

        val (onWifi, onCellular) = detectUnderlyingTransports(cm)

        // 判断家庭局域网直连是否可达（只要底层连着 Wi-Fi 就允许探测，哪怕开着第三方 VPN/Clash）
        val hubPort = config.hubPort.takeIf { it in 1..65535 } ?: 5245
        val homeLanReachable = onWifi && config.lanHost.isNotBlank() && probeTcp(config.lanHost, hubPort, 800)

        if (homeLanReachable) {
            val label = if (thirdPartyVpnUp) "家庭局域网直连 · 第三方 VPN 共存" else "家庭局域网直连"
            val st = TailscaleNetState(
                label = label,
                isOutdoor = false,
                vpnActive = tailscaleUp,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = if (thirdPartyVpnUp) {
                    "已直连 ${config.lanHost}:$hubPort（检测到第三方 VPN，已避让不发断开广播）"
                } else {
                    "已直连 ${config.lanHost}:$hubPort"
                }
            )
            _state.value = st
            // 仅确认运行的是 Tailscale 自身隧道（非第三方 VPN）时，才按设置自动断开省电
            if (tailscaleUp && !thirdPartyVpnUp && config.tailscaleBackgroundGuard && config.tailscaleAutoDisconnectAtHome) {
                val now = System.currentTimeMillis()
                if (now - lastDisconnectTriggerMs > 45_000L) {
                    lastDisconnectTriggerMs = now
                    triggerDisconnectBroadcast(appCtx)
                }
            }
            return@withContext st
        }

        // 企业级 IPv6 TLS 直连可达时，无需 Tailscale，直接隐藏户外提示横幅
        val directPort = config.directTlsPort.takeIf { it in 1..65535 } ?: 29443
        val directIpv6Reachable = config.directHost.isNotBlank() && probeTcp(config.directHost, directPort, 1200)
        if (directIpv6Reachable) {
            val st = TailscaleNetState(
                label = "🔒 IPv6 TLS 直连",
                isOutdoor = false,
                vpnActive = tailscaleUp,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "已通过 TLS 1.3 加密直连 ${config.directHost}:$directPort（免 Tailscale）"
            )
            _state.value = st
            return@withContext st
        }

        // 未直连家庭局域网：要么是蜂窝 4G/5G，要么是外部 Wi-Fi（公司/公共 Wi-Fi）
        val isOutdoor = onCellular || !onWifi || (onWifi && config.lanHost.isNotBlank())
        if (!isOutdoor) {
            val st = TailscaleNetState(
                label = "本地网络",
                isOutdoor = false,
                vpnActive = tailscaleUp,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "请先配置家庭局域网与 Tailscale 地址"
            )
            _state.value = st
            return@withContext st
        }

        val envLabel = if (onCellular && !onWifi) "户外移动网络" else "外部 Wi-Fi"

        // 1. Tailscale 自身 100.64.0.0/10 隧道已在线
        if (tailscaleUp) {
            val st = TailscaleNetState(
                label = "$envLabel · Tailscale 已连通",
                isOutdoor = true,
                vpnActive = true,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "Tailscale 隧道在线，可直接访问家庭网盘与服务"
            )
            _state.value = st
            return@withContext st
        }

        // 2. 检测到 Clash 等第三方 VPN 正在占用系统 VPN 槽位：严禁发广播抢占！
        if (thirdPartyVpnUp) {
            val st = TailscaleNetState(
                label = "$envLabel · 第三方 VPN 运行中（已避让）",
                isOutdoor = true,
                vpnActive = false,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "检测到第三方 VPN 在线，已禁止拉起 Tailscale 以防冲突"
            )
            _state.value = st
            return@withContext st
        }

        if (!installed) {
            val st = TailscaleNetState(
                label = "$envLabel · 未安装 Tailscale",
                isOutdoor = true,
                vpnActive = false,
                needsManualLaunch = true,
                tailscaleInstalled = false,
                detail = "请先安装官方 Tailscale App 并登录同一账号"
            )
            _state.value = st
            return@withContext st
        }

        // 3. 户外且无任何 VPN 在线：按配置发送官方 CONNECT_VPN 广播并等待 3 秒验证 100.64.0.0/10 上线
        val shouldTryAuto = config.autoTailscaleOnOutdoor || forceBroadcast
        val now = System.currentTimeMillis()
        if (shouldTryAuto && (forceBroadcast || now - lastConnectTriggerMs > 25_000L)) {
            lastConnectTriggerMs = now
            _state.value = TailscaleNetState(
                label = "$envLabel · 正在自动打开 Tailscale...",
                isOutdoor = true,
                vpnActive = false,
                needsManualLaunch = false,
                tailscaleInstalled = true,
                detail = "已发送 Tailscale 隧道拉起指令，正在等待 VPN 上线"
            )
            if (triggerConnectBroadcast(appCtx)) {
                repeat(6) {
                    delay(500L)
                    if (hasTailscaleTunnel(cm)) {
                        val okState = TailscaleNetState(
                            label = "$envLabel · Tailscale 已自动连通",
                            isOutdoor = true,
                            vpnActive = true,
                            needsManualLaunch = false,
                            tailscaleInstalled = true,
                            detail = "已自动切换至 Tailscale 回家通道"
                        )
                        _state.value = okState
                        return@withContext okState
                    }
                }
            }
        }

        val fallback = TailscaleNetState(
            label = "$envLabel · Tailscale 未连接",
            isOutdoor = true,
            vpnActive = false,
            needsManualLaunch = true,
            tailscaleInstalled = true,
            detail = "若系统拦截了后台拉起，点此一键打开 Tailscale 并在系统设置放行自启动"
        )
        _state.value = fallback
        fallback
    }

    override fun triggerConnectBroadcast(context: Context): Boolean {
        val appCtx = context.applicationContext
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        // 二次兜底护栏：第三方 VPN 在线时绝不发送 CONNECT_VPN 抢占 VPN
        if (hasAnyActiveVpn(cm) && !hasTailscaleTunnel(cm)) {
            return false
        }
        return runCatching {
            val intent = Intent(ACTION_CONNECT_VPN).apply {
                component = ComponentName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
                setPackage(TAILSCALE_PKG)
            }
            appCtx.sendBroadcast(intent)
            true
        }.getOrDefault(false)
    }

    override fun triggerDisconnectBroadcast(context: Context): Boolean {
        val appCtx = context.applicationContext
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        // 二次兜底护栏：仅 Tailscale 隧道在线且非第三方 VPN 时才允许发 DISCONNECT_VPN
        if (!hasTailscaleTunnel(cm)) {
            return false
        }
        return runCatching {
            val intent = Intent(ACTION_DISCONNECT_VPN).apply {
                component = ComponentName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
                setPackage(TAILSCALE_PKG)
            }
            appCtx.sendBroadcast(intent)
            true
        }.getOrDefault(false)
    }

    override fun openTailscaleApp(context: Context): Boolean {
        return runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(TAILSCALE_PKG) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    override fun openTailscaleAppSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", TAILSCALE_PKG, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    override fun syncBackgroundGuard(context: Context, enabled: Boolean) {
        if (enabled) {
            TailscaleGuardService.start(context)
        } else {
            TailscaleGuardService.stop(context)
        }
    }

    private fun isTailscaleInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(TAILSCALE_PKG, 0)
            true
        }.getOrDefault(false)
    }

    /**
     * 遍历底层非 VPN 网络识别真实的 Wi-Fi / 蜂窝连接状态，修复开启 Clash/Tailscale 后 activeNetwork 不含 TRANSPORT_WIFI 的问题
     */
    private fun detectUnderlyingTransports(cm: ConnectivityManager?): Pair<Boolean, Boolean> {
        if (cm == null) return false to false
        var wifi = false
        var cellular = false
        runCatching {
            @Suppress("DEPRECATION")
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cellular = true
            }
        }
        if (!wifi && !cellular) {
            val activeCaps = cm.getNetworkCapabilities(cm.activeNetwork)
            wifi = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            cellular = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }
        return wifi to cellular
    }

    private fun hasAnyActiveVpn(cm: ConnectivityManager?): Boolean {
        if (cm == null) return false
        return runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)
    }

    /**
     * 精准识别 Tailscale 自身隧道：仅当活跃 VPN 链路或虚拟 tun/tailscale 接口持有 100.64.0.0/10 (CGNAT) IPv4 地址时返回 true
     */
    private fun hasTailscaleTunnel(cm: ConnectivityManager?): Boolean {
        if (cm == null) return false
        val viaCm = runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                val caps = cm.getNetworkCapabilities(net)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) return@any false
                val lp = cm.getLinkProperties(net) ?: return@any false
                lp.linkAddresses.any { la -> isTailscaleCgnat(la.address) }
            }
        }.getOrDefault(false)
        if (viaCm) return true

        // 兜底：部分 ROM 在 LinkProperties 中隐藏了 VPN IP，直接检查虚拟隧道网卡地址
        if (!hasAnyActiveVpn(cm)) return false
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching false
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val n = nif.name.lowercase()
                if (!(n.startsWith("tun") || n.startsWith("tailscale") || n.startsWith("wg"))) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    if (isTailscaleCgnat(addrs.nextElement())) return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }

    /**
     * 判断是否为 Tailscale 专用 CGNAT 地址段 100.64.0.0/10 (100.64.0.0 ~ 100.127.255.255)
     */
    private fun isTailscaleCgnat(addr: InetAddress?): Boolean {
        if (addr !is Inet4Address) return false
        val b = addr.address
        if (b.size != 4) return false
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return b0 == 100 && (b1 and 0xC0) == 64
    }

    private fun probeTcp(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
