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
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 客户使用端：户外非家庭 Wi-Fi 自动 Tailscale 隧道管理器
 * 1. 零定位权限：通过「蜂窝网络」或「Wi-Fi 下家庭局域网 IP 不可达」精准判断处于户外
 * 2. 发送 Tailscale 官方 CONNECT_VPN 广播尝试静默建连，并 3 秒探针确认 TRANSPORT_VPN 上线
 * 3. 若被国产 ROM 后台冻结未能静默拉起，暴露 needsManualLaunch 状态供顶部浮条一键拉起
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
        val activeNet = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(activeNet)

        val vpnUp = hasActiveVpn(cm)
        val onWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val onCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        // 判断家庭局域网直连是否可达（仅 Wi-Fi 环境下探测）
        val hubPort = config.hubPort.takeIf { it in 1..65535 } ?: 5245
        val homeLanReachable = onWifi && config.lanHost.isNotBlank() && probeTcp(config.lanHost, hubPort, 800)

        if (homeLanReachable) {
            val st = TailscaleNetState(
                label = "家庭局域网直连",
                isOutdoor = false,
                vpnActive = vpnUp,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "已直连 ${config.lanHost}:$hubPort"
            )
            _state.value = st
            // 后台守护且配置了回家自动断开时，自动断开 Tailscale 省电
            if (vpnUp && config.tailscaleBackgroundGuard && config.tailscaleAutoDisconnectAtHome) {
                val now = System.currentTimeMillis()
                if (now - lastDisconnectTriggerMs > 45_000L) {
                    lastDisconnectTriggerMs = now
                    triggerDisconnectBroadcast(appCtx)
                }
            }
            return@withContext st
        }

        // 未直连家庭局域网：要么是蜂窝 4G/5G，要么是外部 Wi-Fi（公司/公共 Wi-Fi）
        val isOutdoor = onCellular || !onWifi || (onWifi && config.lanHost.isNotBlank())
        if (!isOutdoor) {
            val st = TailscaleNetState(
                label = "本地网络",
                isOutdoor = false,
                vpnActive = vpnUp,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "请先配置家庭局域网与 Tailscale 地址"
            )
            _state.value = st
            return@withContext st
        }

        val envLabel = if (onCellular && !onWifi) "户外移动网络" else "外部 Wi-Fi"
        if (vpnUp) {
            val st = TailscaleNetState(
                label = "$envLabel · Tailscale 已连通",
                isOutdoor = true,
                vpnActive = true,
                needsManualLaunch = false,
                tailscaleInstalled = installed,
                detail = "安全隧道在线，可直接语音对话与访问家庭网盘"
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

        // 户外且 VPN 未上线：若开启了自动拉起，先发官方 CONNECT_VPN 广播并等待 3 秒验证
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
            triggerConnectBroadcast(appCtx)

            // 最多等待 3 秒（每 500ms 检测一次 VPN 上线）
            repeat(6) {
                delay(500L)
                if (hasActiveVpn(cm)) {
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
        return runCatching {
            val intent = Intent(ACTION_CONNECT_VPN).apply {
                component = ComponentName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
                setPackage(TAILSCALE_PKG)
            }
            context.applicationContext.sendBroadcast(intent)
            true
        }.getOrDefault(false)
    }

    override fun triggerDisconnectBroadcast(context: Context): Boolean {
        return runCatching {
            val intent = Intent(ACTION_DISCONNECT_VPN).apply {
                component = ComponentName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
                setPackage(TAILSCALE_PKG)
            }
            context.applicationContext.sendBroadcast(intent)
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

    private fun hasActiveVpn(cm: ConnectivityManager?): Boolean {
        if (cm == null) return false
        return runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)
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
