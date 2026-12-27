package io.github.auconputer.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.ext.SdkExtensions
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

data class DiscoveredNas(val serviceName: String, val host: String, val port: Int)

/**
 * 发现结果只是同一网络上的设备自报信息，不代表可信身份。
 * 这里不接收服务器配置、不读取 TXT 中的凭据或证书，也不对候选地址发起连接。
 */
object NasDiscovery {
    private const val SERVICE_TYPE = "_myaunas._tcp."
    private const val SCAN_MS = 8_000L
    private data class Event(val info: NsdServiceInfo, val found: Boolean)

    /**
     * 每次扫描独享监听器。系统线程只投递事件，解析、去重和界面更新均由调用协程串行完成。
     * 关闭弹窗会取消调用协程；局部超时只结束本轮扫描，不会吞掉外层的取消请求。
     */
    suspend fun scan(context: Context, onUpdate: (List<DiscoveredNas>) -> Unit = {}): List<DiscoveredNas> {
        val manager = checkNotNull(context.applicationContext.getSystemService(NsdManager::class.java))
        val events = Channel<Event>(64)
        val services = linkedMapOf<String, DiscoveredNas>()
        fun snapshot() = services.values.distinctBy { it.host to it.port }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) { events.close() }
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                events.close(IllegalStateException("无法启动局域网扫描（$code）"))
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) {
                events.close(IllegalStateException("无法停止局域网扫描（$code）"))
            }
            override fun onServiceFound(info: NsdServiceInfo) { events.trySend(Event(info, true)) }
            override fun onServiceLost(info: NsdServiceInfo) { events.trySend(Event(info, false)) }
        }
        try {
            withTimeoutOrNull(SCAN_MS) {
                manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
                for ((info, found) in events) {
                    currentCoroutineContext().ensureActive()
                    val name = info.serviceName?.takeIf { it.isNotBlank() } ?: continue
                    if (!found) {
                        if (services.remove(name) != null) onUpdate(snapshot())
                        continue
                    }
                    // 旧系统同一时刻只能解析一条，不能在每次 onServiceFound 中并发启动解析。
                    if (name in services) continue
                    val candidate = try {
                        if (Build.VERSION.SDK_INT >= 34 ||
                            (Build.VERSION.SDK_INT >= 33 && SdkExtensions.getExtensionVersion(33) >= 7)
                        ) {
                            // 单台设备不响应时给后续设备留出时间。新版可以主动注销，旧版不能抢跑。
                            withTimeoutOrNull(2_000L) { resolveModern(manager, info) }
                        } else {
                            resolveLegacy(manager, info)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (denied: SecurityException) {
                        throw denied
                    } catch (_: RuntimeException) {
                        null
                    } ?: continue
                    services[name] = candidate
                    onUpdate(snapshot())
                }
            }
        } finally {
            // 启动失败或系统已经停止时，部分机型会抛出“未注册”。先断开事件队列，再尝试注销。
            events.cancel()
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        return snapshot()
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveLegacy(manager: NsdManager, info: NsdServiceInfo): DiscoveredNas? {
        // 没有 T 扩展 7 的系统不提供停止单次解析的接口。监听器只持有这个结果容器，
        // 不持有页面或扫描队列；取消后迟到的系统回调无法再更新界面。
        val result = CompletableDeferred<DiscoveredNas?>()
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(service: NsdServiceInfo, code: Int) { result.complete(null) }
            override fun onServiceResolved(service: NsdServiceInfo) {
                result.complete(candidate(service, listOfNotNull(service.host)))
            }
        }
        try {
            manager.resolveService(info, listener)
            return result.await()
        } finally {
            result.cancel()
        }
    }

    // 调用处已检查 API 34 或 Android 13 的 T 扩展 7；旧系统不创建新版回调对象。
    @SuppressLint("NewApi")
    private suspend fun resolveModern(manager: NsdManager, info: NsdServiceInfo): DiscoveredNas? {
        val result = CompletableDeferred<DiscoveredNas?>()
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(code: Int) { result.complete(null) }
            override fun onServiceInfoCallbackUnregistered() { result.complete(null) }
            override fun onServiceLost() { result.complete(null) }
            override fun onServiceUpdated(service: NsdServiceInfo) {
                candidate(service, service.hostAddresses)?.let { result.complete(it) }
            }
        }
        try {
            manager.registerServiceInfoCallback(info, Executor { it.run() }, callback)
            return result.await()
        } finally {
            // 这是持续订阅而非一次性查询，取到地址后也要注销，不能等到整个扫描窗口结束。
            result.cancel()
            runCatching { manager.unregisterServiceInfoCallback(callback) }
        }
    }

    private fun candidate(info: NsdServiceInfo, addresses: List<InetAddress>): DiscoveredNas? {
        if (info.port !in 1..65535) return null
        val usable = addresses.filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isMulticastAddress }
        val address = usable.firstOrNull { it is Inet4Address } ?: usable.firstOrNull() ?: return null
        val host = address.hostAddress ?: return null
        // 服务名来自网络，只作单行展示。实际填入的地址取自系统解析结果，不从名称里截取。
        val name = info.serviceName.orEmpty().filterNot { it.isISOControl() || it in '\u202a'..'\u202e' }
        return DiscoveredNas(name.ifBlank { "未命名 NAS" }, host, info.port)
    }
}
