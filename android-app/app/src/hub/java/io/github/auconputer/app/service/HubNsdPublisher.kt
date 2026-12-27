package io.github.auconputer.app.service

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 开关表示用户的请求；只有系统明确回调注册成功，才显示“广播中”。 */
sealed class NsdBroadcastState(val hint: String, val checked: Boolean) {
    object Stopped : NsdBroadcastState("已停止", false)
    object Checking : NsdBroadcastState("正在检查本机 Hub 和局域网 TLS 入口…", true)
    object Registering : NsdBroadcastState("正在向系统注册…", true)
    class Broadcasting(val port: Int) : NsdBroadcastState("广播中 · 端口 $port", true)
    object Stopping : NsdBroadcastState("正在停止广播…", false)
    class Error(message: String, retryStop: Boolean = false) : NsdBroadcastState(message, retryStop)
}

/**
 * 在局域网通过 Android 原生 DNS-SD 发布 Hub，供其他设备免输地址找到服务。
 * 发现不是授权：同一网络的其他人也能看见记录，客户端仍需独立核对证书及凭据。
 *
 * 安全红线：实例名只允许固定前缀和随机四位数；TXT 只允许 proto=v6、tls=1。
 * 禁止附带 Token、证书指纹、用户名、目录、容量、设备型号，亦不可拼入实例名或错误提示。
 * 仅持久化随机后缀，不保存开关；进程重启后默认关闭，切换页面则不影响已经开启的广播。
 *
 * 外部 Termux 模式下引擎探测服务会主动退出，因此由进程持有注册，而不是由页面或
 * 短命的探测服务持有。仅在开启期间检查入口；失联就撤销，不自动改播另一个服务。
 */
object HubNsdPublisher {
    private const val SERVICE_TYPE = "_myaunas._tcp."
    private const val SUFFIX_KEY = "instance_suffix"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow<NsdBroadcastState>(NsdBroadcastState.Stopped)
    val state: StateFlow<NsdBroadcastState> = mutableState.asStateFlow()

    // 所有请求和系统回调都在同一把锁下交接。耗时的网络检查及偏好读写不占锁。
    private data class Request(val app: Context, val hubPort: Int, val tlsPort: Int)
    private var request: Request? = null
    private var monitor: Job? = null
    private var registration: Registration? = null
    private var afterStop: NsdBroadcastState = NsdBroadcastState.Stopped

    /** 重复开启不会注册两次。切换端口时必须先等旧记录注销成功，再检查新入口。 */
    @Synchronized
    fun start(context: Context, port: Int = 5245, directTlsPort: Int = port) {
        val next = Request(context.applicationContext, port, directTlsPort)
        if (request == next) return
        request = next
        withdraw(NsdBroadcastState.Stopped)
    }

    /** 只用注册时取得的管理器和监听器注销，不持有 Activity，也不重新查找系统服务。 */
    @Synchronized
    fun stop(@Suppress("UNUSED_PARAMETER") context: Context) {
        if (request == null && registration == null) return
        request = null
        withdraw(NsdBroadcastState.Stopped)
    }

    /** 即使关停发生在探测中，旧协程返回时也必须重新核对请求身份，不能把广播重新打开。 */
    private fun begin(next: Request) {
        mutableState.value = NsdBroadcastState.Checking
        monitor = scope.launch {
            var publishedPort: Int? = null
            while (isActive) {
                val port = runCatching {
                    HubEngineService.verifiedLanPort(next.hubPort, next.tlsPort)
                }.getOrNull()
                val name = if (publishedPort == null && port != null && port > 0) {
                    runCatching { instanceName(next.app) }.getOrNull()
                } else null
                synchronized(this@HubNsdPublisher) {
                    if (request !== next) return@launch
                    when {
                        port == null -> fail("未确认本机 Hub 在线，请检查引擎和已保存的端口")
                        port == 0 -> fail("未找到可信的局域网 TLS 入口，请检查监听地址和证书")
                        publishedPort != null && publishedPort != port -> fail("入口端口已变更，请重新开启")
                        publishedPort == null -> {
                            if (name == null) {
                                fail("无法保存发现名称，请检查应用存储")
                            } else {
                                publishedPort = port
                                register(next.app, name, port)
                            }
                        }
                        else -> Unit // 同一入口仍在线，沿用原注册，不重复发起系统请求。
                    }
                }
                delay(15_000L)
            }
        }
    }

    /** 四位数字只用于区分同名实例，绝不是配对码。先确认已写入磁盘，再向系统提交。 */
    private fun instanceName(app: Context): String {
        val prefs = app.getSharedPreferences("hub_nsd", Context.MODE_PRIVATE)
        val suffix = prefs.getString(SUFFIX_KEY, null)?.takeIf { it.matches(Regex("[0-9]{4}")) }
            ?: SecureRandom().nextInt(10_000).toString().padStart(4, '0').also {
                check(prefs.edit().putString(SUFFIX_KEY, it).commit())
            }
        return "MY-AU-NAS-$suffix"
    }

    private fun register(app: Context, name: String, lanPort: Int) {
        try {
            val manager = requireNotNull(app.getSystemService(NsdManager::class.java))
            // 从空记录开始逐项写入白名单；禁止从配置对象、设备属性或服务器响应复制字段。
            val info = NsdServiceInfo().apply {
                serviceName = name
                serviceType = SERVICE_TYPE
                port = lanPort
                setAttribute("proto", "v6")
                setAttribute("tls", "1")
            }
            val listener = Registration(manager, lanPort)
            registration = listener
            mutableState.value = NsdBroadcastState.Registering
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: IllegalArgumentException) {
            registration = null
            fail("系统拒绝了发现记录，请检查服务端口")
        } catch (_: RuntimeException) {
            registration = null
            fail("无法注册，请检查系统的本地网络权限")
        }
    }

    private fun fail(hint: String) {
        request = null
        withdraw(NsdBroadcastState.Error(hint))
    }

    /** 注销是异步的。注销失败不能假装已停止，更不能叠加第二条广播。 */
    private fun withdraw(result: NsdBroadcastState) {
        monitor?.cancel()
        monitor = null
        afterStop = result
        val current = registration
        if (current == null) {
            finishStop()
            return
        }
        if (mutableState.value === NsdBroadcastState.Stopping) return
        mutableState.value = NsdBroadcastState.Stopping
        try {
            current.manager.unregisterService(current)
        } catch (_: IllegalArgumentException) {
            // 系统已经移除了该监听器（例如注册失败与用户关闭同时发生）。
            finishStop()
        } catch (_: RuntimeException) {
            stopFailed()
        }
    }

    private fun finishStop() {
        registration = null
        mutableState.value = afterStop
        request?.let { begin(it) }
    }

    private fun stopFailed() {
        request = null
        mutableState.value = NsdBroadcastState.Error("无法确认已停止，请再次关闭", retryStop = true)
    }

    /** 每次注册都分配独立监听器，过期回调不能改变下一次注册的状态。 */
    private class Registration(val manager: NsdManager, val port: Int) : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = synchronized(HubNsdPublisher) {
            if (registration === this && mutableState.value === NsdBroadcastState.Registering) {
                mutableState.value = NsdBroadcastState.Broadcasting(port)
            }
        }

        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = synchronized(HubNsdPublisher) {
            if (registration !== this) return@synchronized
            if (mutableState.value === NsdBroadcastState.Stopping) {
                finishStop()
            } else {
                registration = null
                fail("注册失败（系统代码 $errorCode），请检查网络后重试")
            }
        }

        override fun onServiceUnregistered(info: NsdServiceInfo) = synchronized(HubNsdPublisher) {
            if (registration === this) finishStop()
        }

        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = synchronized(HubNsdPublisher) {
            if (registration === this) stopFailed()
        }
    }
}
