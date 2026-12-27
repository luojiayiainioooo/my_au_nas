package io.github.auconputer.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.SystemClock
import android.system.ErrnoException
import android.system.OsConstants
import android.util.AtomicFile
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.auconputer.app.data.ServerConfigStore
import java.io.File
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 引擎归属只由本次 ProcessBuilder.start() 返回的句柄决定，不按端口或进程名认领。
 * 冷启动先做无凭据探测；外部服务在线、鉴权失败、超时等情况均不写配置、不拉起子进程。
 * 只有明确拒绝连接且两个可执行文件齐全才能进入托管。UI 只观察状态，不持有进程。
 */
class HubEngineService : Service() {
    companion object {
        private const val CHANNEL = "hub_engine"
        private const val SHELL = "轻量壳模式（外部 Termux 守护）"
        private const val HOST = "127.0.0.1"
        // 此进程一旦看见外部监听，就不因切页或守护短暂重启而升级为内置托管。
        @Volatile private var externalSeen = false
        private val message = MutableStateFlow("正在探测本机引擎…")
        val status = message.asStateFlow()

        fun ensureStarted(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, HubEngineService::class.java))
            }.onFailure { message.value = "系统限制了后台启动，请在前台打开中枢" }
        }

        /**
         * 仅在用户要求发现时，由发布器的后台协程调用。两种引擎走同一条检查路径，
         * 不依赖可能已经过期的通知文案，也不需要读取或向网络发送任何登录凭据。
         *
         * 回环地址上的 HTTP 成功只说明本机 Hub 活着。内置引擎默认只绑定回环，
         * 因此还要从本机实际拥有的内网地址验证 HTTPS，不能仅凭端口号宣称支持 TLS。
         * 只尝试已保存的 Hub 端口和明确配置的直连 TLS 端口，不扫描邻居、不改监听地址。
         */
        internal fun verifiedLanPort(hubPort: Int, directTlsPort: Int): Int {
            check(hubPort in 1..65535 && hubPort != 5244 && probe(hubPort) == Probe.ONLINE)
            val addresses = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filter { it.isSiteLocalAddress && !it.isLoopbackAddress }
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            for (port in listOf(hubPort, directTlsPort).distinct()) {
                if (port !in 1..65535 || port == 5244) continue
                for (address in addresses) {
                    val host = address.hostAddress ?: continue
                    val ready = runCatching {
                        Socket(Proxy.NO_PROXY).use { socket ->
                            socket.connect(InetSocketAddress(address, port), 700)
                            socket.soTimeout = 1500
                            (factory.createSocket(socket, host, port, true) as SSLSocket).use { tls ->
                                // 使用系统信任链并校验证书中的地址；不安装“信任所有证书”的校验器。
                                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                                tls.startHandshake()
                                ping(tls, if (':' in host) "[$host]" else host, port)
                            }
                        }
                    }.getOrDefault(false)
                    if (ready) return port
                }
            }
            return 0
        }

        /** 仅收发固定的探活请求和状态前缀，不发送 Cookie、Token，也不跟随重定向。 */
        private fun ping(socket: Socket, host: String, port: Int): Boolean {
            val request = "GET /api/ping HTTP/1.1\r\nHost: $host:$port\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            val prefix = ByteArray(13)
            java.io.DataInputStream(socket.getInputStream()).readFully(prefix)
            return Regex("""HTTP/1\.[01] 2\d\d """).matches(String(prefix, Charsets.US_ASCII))
        }

        /** 本机探测不走代理。只有明确拒绝连接才能判为空闲，超时和权限错误均不可接管。 */
        private fun probe(port: Int): Probe {
            Socket(Proxy.NO_PROXY).use { socket ->
                try {
                    socket.connect(InetSocketAddress(HOST, port), 700)
                } catch (e: ConnectException) {
                    // Android 的连接异常可能包裹其他 errno；权限、路由异常均不能推断为端口空闲。
                    val errno = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<ErrnoException>().firstOrNull()
                    return if (errno?.errno == OsConstants.ECONNREFUSED ||
                        (errno == null && e.message.orEmpty().contains("ECONNREFUSED"))
                    ) Probe.FREE else Probe.BUSY
                } catch (_: Exception) {
                    return Probe.BUSY
                }
                if (port == 5244) return Probe.ONLINE
                return runCatching {
                    socket.soTimeout = 900
                    if (ping(socket, HOST, port)) Probe.ONLINE else Probe.BUSY
                }.getOrDefault(Probe.BUSY)
            }
        }
    }

    private enum class Probe { FREE, ONLINE, BUSY }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bin by lazy { File(applicationInfo.nativeLibraryDir) }
    private val home by lazy { File(noBackupFilesDir, "hub-engine") }
    private val privateNas by lazy { File(home, "NAS") }
    private val data by lazy { File(home, "openlist-data") }
    private val hub by lazy { File(bin, "libgrammer_hub_server.so") }
    private val openList by lazy { File(bin, "libopenlist.so") }
    private var supervising = false

    /**
     * 若已授予全部文件访问权限且共享存储 /storage/emulated/0/NAS 可用，则直接复用已有 NAS 目录；
     * 否则安全回退至应用私有目录，确保零权限弹窗也能开箱运行。
     */
    private fun resolveNasRoot(): File {
        val shared = File(Environment.getExternalStorageDirectory(), "NAS")
        if (Environment.isExternalStorageManager()) {
            if (shared.isDirectory || shared.mkdirs()) return shared
        }
        return privateNas
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 开机广播、默认时钟和看板可能连续进入；同一服务始终只有一个监管循环。
        if (supervising) return START_STICKY
        val promoted = runCatching {
            requireNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL, "本机服务引擎", NotificationManager.IMPORTANCE_LOW)
            )
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("my_au_nas · 服务引擎")
                .setContentText("检查本机服务并监管内置引擎")
                .setOnlyAlertOnce(true).setOngoing(true).build()
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, 5246, notification, type)
        }
        if (promoted.isFailure) {
            message.value = "无法启动引擎前台服务，请检查系统限制"
            stopSelf(startId)
            return START_NOT_STICKY
        }
        supervising = true
        scope.launch {
            try {
                val initial = probe(5245)
                val packaged = listOf(hub, openList).all { it.isFile && it.canExecute() }
                if (initial != Probe.FREE) externalSeen = true
                if (externalSeen || !packaged) {
                    val mode = if (packaged) "只读协同模式" else SHELL
                    message.value = when (initial) {
                        Probe.ONLINE -> "$mode · 外部 Hub 在线，仅只读协同"
                        Probe.BUSY -> "$mode · 5245 状态不明，不接管"
                        Probe.FREE -> "$mode · 未检测到外部 Hub"
                    }
                    return@launch
                }
                if (probe(5244) != Probe.FREE) {
                    externalSeen = true
                    message.value = "只读协同模式 · 5244 已占用或状态不明，不接管"
                    return@launch
                }

                // 只有确认托管且凭据有效后才初始化私有目录与 nas.env，保持 Fail-Closed。
                val store = ServerConfigStore(applicationContext)
                store.initializeLocalHubIfNew()
                store.configFlow.map { it.hubPort to it.hubToken.trim() }
                    .distinctUntilChanged().collectLatest { (port, token) ->
                        // 配置轮换先取消旧循环并回收自有句柄；明确清空的令牌绝不自动补回。
                        when {
                            token.isBlank() -> message.value = "内置引擎已暂停 · 请设置 Hub Token"
                            port != 5245 -> message.value = "内置引擎已暂停 · 仅支持本机 5245 端口"
                            externalSeen -> message.value = "只读协同模式 · 本次运行不再接管端口"
                            else -> {
                                initialize(token)
                                BleBridgeService.startService(applicationContext)
                                supervise(token)
                            }
                        }
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message.value = "引擎初始化失败，请检查应用私有配置和可执行文件"
            } finally {
                // 外部与轻量壳模式不需要常驻通知；保留最后一次探测结果供看板显示。
                if (isActive) stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun initialize(token: String) {
        val serviceDir = File(home, "nas-service")
        val nasRoot = resolveNasRoot()
        listOf(home, serviceDir, nasRoot, data).forEach { check(it.isDirectory || it.mkdirs()) }
        prepareSystemRoots()
        val env = File(serviceDir, "nas.env")
        val config = File(data, "config.json")
        // CREATE_NEW 防止重启时截断用户或原生引擎已扩充的配置。只使用应用私有路径。
        // 与 Rust 端 paths::service_dir()/nas.env 和 HUB_API_TOKEN 契约保持完全一致。
        if (!env.exists()) {
            val baseEnv = linkedMapOf<String, String>().apply {
                putAll(environment())
                put("HUB_API_TOKEN", token)
                put("OPENLIST_LOCAL_ONLY", "1")
            }
            val template = baseEnv.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" }
            Files.write(env.toPath(), template.toByteArray(), StandardOpenOption.CREATE_NEW)
            runCatching { env.setReadable(false, false); env.setReadable(true, true); env.setWritable(false, false); env.setWritable(true, true) }
        }
        if (!config.exists()) {
            val scheme = JSONObject().put("address", HOST).put("http_port", 5244).put("https_port", -1)
            val defaults = JSONObject().put("scheme", scheme)
            Files.write(config.toPath(), defaults.toString(2).toByteArray(), StandardOpenOption.CREATE_NEW)
        }
        // 不接管被改为全网监听的历史配置，也不擅自覆盖它。
        val scheme = JSONObject(config.readText()).getJSONObject("scheme")
        check(scheme.getString("address") == HOST && scheme.getInt("http_port") == 5244)
        check(scheme.optInt("https_port", -1) == -1)
    }

    /**
     * 原生程序不能直接读取 Android 的 Keystore 接口。每次冷启动从当前系统信任库
     * 生成独立 PEM，不把用户导入的根证书升级为系统根，也不下载证书或关闭 TLS 校验。
     * 原子提交避免子进程在中断后读到半份证书；没有可用系统根时拒绝启动。
     */
    private fun prepareSystemRoots() {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val pem = buildString {
            for (alias in store.aliases()) {
                if (!alias.startsWith("system:")) continue
                val certificate = store.getCertificate(alias) ?: continue
                appendLine("-----BEGIN CERTIFICATE-----")
                appendLine(Base64.encodeToString(certificate.encoded, Base64.NO_WRAP).chunked(64).joinToString("\n"))
                appendLine("-----END CERTIFICATE-----")
            }
        }
        check(pem.isNotEmpty())
        val file = AtomicFile(File(home, "system-roots.pem"))
        val stream = file.startWrite()
        try {
            stream.write(pem.toByteArray(Charsets.US_ASCII))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun environment() = mapOf(
        "HUB_HOME_DIR" to home.absolutePath,
        "HUB_BIN_DIR" to bin.absolutePath,
        "HUB_NAS_ROOT" to resolveNasRoot().absolutePath,
        "HUB_HOST" to "0.0.0.0",
        "HUB_PORT" to "5245",
        "OPENLIST_URL" to "http://$HOST:5244",
        "OPENLIST_LOCAL_ONLY" to "1",
        "GOGC" to "30",
        "GOMEMLIMIT" to "24MiB",
        "SSL_CERT_FILE" to File(home, "system-roots.pem").absolutePath
    )

    /** 读取 nas-service/nas.env 中的用户配置（如 HUB_TLS_PORT、STRICT_HMAC、DDNS、WoL 等），跳过注释与非法行。 */
    private fun readNasEnvFile(): Map<String, String> {
        val envFile = File(File(home, "nas-service"), "nas.env")
        if (!envFile.isFile) return emptyMap()
        val out = linkedMapOf<String, String>()
        runCatching {
            envFile.forEachLine(Charsets.UTF_8) { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                val idx = line.indexOf('=')
                if (idx <= 0) return@forEachLine
                val k = line.substring(0, idx).trim()
                var v = line.substring(idx + 1).trim()
                if ((v.startsWith("\"") && v.endsWith("\"") && v.length >= 2) ||
                    (v.startsWith("'") && v.endsWith("'") && v.length >= 2)
                ) {
                    v = v.substring(1, v.length - 1)
                }
                if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) out[k] = v
            }
        }
        return out
    }

    private fun spawn(binary: File, token: String? = null): java.lang.Process {
        // 不通过 shell，不执行 nas.env。原生程序输出可能包含初始密码，禁止写入 logcat；
        // 直接重定向同时消除无人消费 stdout/stderr 导致的管道阻塞。
        val command = if (binary == openList) {
            listOf(binary.absolutePath, "server", "--data", data.absolutePath)
        } else listOf(binary.absolutePath)
        val builder = ProcessBuilder(command).directory(home)
            .redirectErrorStream(true).redirectOutput(File("/dev/null"))
        builder.environment().apply {
            if (binary == hub) {
                putAll(readNasEnvFile())
            }
            putAll(this@HubEngineService.environment())
            remove("HUB_TOKEN")
            remove("HUB_API_TOKEN")
            if (token != null) put("HUB_API_TOKEN", token)
        }
        return builder.start()
    }

    /**
     * OpenList 就绪后才启动 Hub。任一子进程崩溃，只回收这一轮持有的子进程，
     * 按 1、2、4…60 秒退避；连续稳定运行一分钟后清零。每轮重试都重新判定端口归属。
     */
    private suspend fun supervise(token: String) {
        var backoff = 1L
        while (currentCoroutineContext().isActive) {
            var storage: java.lang.Process? = null
            var server: java.lang.Process? = null
            try {
                if (probe(5245) != Probe.FREE || probe(5244) != Probe.FREE) {
                    externalSeen = true
                    message.value = "只读协同模式 · 外部端口占用或探测不确定，已停止拉起"
                    return
                }
                currentCoroutineContext().ensureActive()
                message.value = "内置引擎 · 正在启动 OpenList"
                storage = spawn(openList)
                val deadline = SystemClock.elapsedRealtime() + 15_000L
                while (probe(5244) != Probe.ONLINE) {
                    check(storage.isAlive && SystemClock.elapsedRealtime() < deadline)
                    delay(300)
                }
                check(storage.isAlive)
                if (probe(5245) != Probe.FREE) {
                    externalSeen = true
                    message.value = "只读协同模式 · 已检测到其他 Hub，不接管"
                    return
                }
                currentCoroutineContext().ensureActive()
                server = spawn(hub, token)
                message.value = "内置引擎 · 等待 Hub 响应"
                val started = SystemClock.elapsedRealtime()
                while (storage.isAlive && server.isAlive) {
                    val online = probe(5245) == Probe.ONLINE
                    if (!online) HubNsdPublisher.stop(applicationContext)
                    message.value = if (online) "内置引擎 · Hub 与 OpenList 运行中" else "内置引擎 · Hub 未就绪"
                    if (SystemClock.elapsedRealtime() - started >= 60_000L) backoff = 1L
                    delay(if (online) 5000L else 1000L)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 不把可能包含私有路径及凭据的原生异常直接回传到通知栏或 UI。
            } finally {
                // 只撤销本轮自有 Hub 的发现记录。外部模式的探测服务随即退出，
                // 不能在通用 onDestroy 中误关仍在线的 Termux 广播。
                if (server != null) HubNsdPublisher.stop(applicationContext)
                listOfNotNull(server, storage).forEach { child ->
                    runCatching {
                        child.destroy()
                        if (!child.waitFor(2, TimeUnit.SECONDS)) child.destroyForcibly()
                    }
                }
            }
            message.value = "内置引擎退出 · ${backoff} 秒后重试"
            delay(backoff * 1000L)
            backoff = (backoff * 2).coerceAtMost(60L)
        }
    }
}
