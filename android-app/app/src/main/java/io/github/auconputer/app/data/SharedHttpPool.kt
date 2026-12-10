package io.github.auconputer.app.data

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager
import java.net.Socket

/**
 * 全局共享 HTTP 底座 + 企业级安全拦截器：
 * - 统一复用 TCP Keep-Alive 连接池与线程池
 * - 对公网直连域名自动启用 TLS 证书 SHA-256 指纹钉扎（杜绝伪造 CA/中间人）
 * - 对公网 HTTPS 请求自动注入 X-Hub-Token + X-Timestamp + X-Nonce + HMAC-SHA256 防重放签名
 */
object SharedHttpPool {
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 48
        maxRequestsPerHost = 16
    }

    private val sharedConnectionPool = ConnectionPool(16, 5, TimeUnit.MINUTES)
    private val secureRng = SecureRandom()

    @Volatile private var pinnedHost: String = ""
    @Volatile private var pinnedSha256: String = ""
    @Volatile private var enterpriseTlsPort: Int = 29443
    @Volatile private var enterpriseUseHttps: Boolean = true
    @Volatile private var enterpriseToken: String = ""
    @Volatile private var enterpriseHmacSecret: String = ""
    @Volatile private var nasAuthToken: String = ""
    @Volatile private var trustedHosts: Set<String> = emptySet()
    private val vaultSessions = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    fun setNasAuthToken(token: String) {
        val clean = token.trim()
        if (clean.isNotBlank()) nasAuthToken = clean
    }

    fun addVaultSession(token: String) {
        val clean = token.trim()
        if (clean.isNotBlank()) vaultSessions.add(clean)
    }

    private fun vaultSessionHeaderValue(): String = synchronized(vaultSessions) {
        vaultSessions.joinToString(",")
    }

    fun configureEnterpriseSecurity(
        directHost: String,
        certSha256Pin: String,
        hubToken: String,
        hmacSecret: String,
        tlsPort: Int = 29443,
        useHttps: Boolean = true,
        extraTrustedHosts: Collection<String> = emptyList()
    ) {
        pinnedHost = directHost.trim().trim('[', ']').lowercase()
        pinnedSha256 = certSha256Pin.trim().lowercase().replace(":", "")
        enterpriseTlsPort = tlsPort.takeIf { it in 1..65535 } ?: 29443
        enterpriseUseHttps = useHttps
        enterpriseToken = hubToken.trim()
        enterpriseHmacSecret = hmacSecret.trim().ifBlank { hubToken.trim() }
        val hosts = LinkedHashSet<String>()
        if (pinnedHost.isNotBlank()) hosts.add(pinnedHost)
        for (h in extraTrustedHosts) {
            val clean = h.trim().trim('[', ']').lowercase()
            if (clean.isNotBlank()) hosts.add(clean)
        }
        trustedHosts = hosts
    }

    fun buildUrlFor(host: String, fallbackPort: Int, isNas: Boolean): String {
        val clean = host.trim()
        val hostPart = if (clean.contains(':') && !clean.startsWith('[')) "[$clean]" else clean
        val isDirect = pinnedHost.isNotBlank() && clean.trim('[', ']').lowercase() == pinnedHost
        if (!isDirect) return "http://$hostPart:$fallbackPort"
        val scheme = if (enterpriseUseHttps) "https" else "http"
        val prefix = if (isNas) "/nas" else ""
        return "$scheme://$hostPart:$enterpriseTlsPort$prefix"
    }

    private val defaultTrustManager: X509TrustManager by lazy {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private val pinnedTrustManager = object : X509ExtendedTrustManager() {
        private fun verifyPinnedOrDefault(chain: Array<out X509Certificate>?, authType: String?, peerHost: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("空证书链")
            val pin = pinnedSha256
            val targetHost = peerHost?.trim('[', ']')?.lowercase().orEmpty()
            val isPinnedTarget = pinnedHost.isNotBlank() && (targetHost == pinnedHost || targetHost.isEmpty())
            if (isPinnedTarget && pin.length == 64) {
                val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                val hex = digest.joinToString("") { "%02x".format(it) }
                if (hex.equals(pin, ignoreCase = true)) return
                // 严格证书钉扎：指纹不匹配直接拒绝，严禁回退系统 CA 防伪造证书中间人
                throw CertificateException("TLS 证书 SHA-256 指纹不匹配，已拦截疑似中间人连接")
            }
            defaultTrustManager.checkServerTrusted(chain, authType)
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            defaultTrustManager.checkClientTrusted(chain, authType)
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
            defaultTrustManager.checkClientTrusted(chain, authType)
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
            defaultTrustManager.checkClientTrusted(chain, authType)
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            verifyPinnedOrDefault(chain, authType, null)
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
            verifyPinnedOrDefault(chain, authType, (socket as? javax.net.ssl.SSLSocket)?.handshakeSession?.peerHost ?: socket?.inetAddress?.hostName)
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
            verifyPinnedOrDefault(chain, authType, engine?.peerHost)
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = defaultTrustManager.acceptedIssuers
    }

    private val pinnedSslSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(pinnedTrustManager), secureRng)
        }.socketFactory
    }

    private val hmacSignInterceptor = Interceptor { chain ->
        val orig = chain.request()
        val encPath = orig.url.encodedPath
        val encQuery = orig.url.encodedQuery
        val pathWithQuery = if (!encQuery.isNullOrEmpty()) "$encPath?$encQuery" else encPath
        val host = orig.url.host.trim('[', ']').lowercase()
        val isEnterpriseTarget = orig.isHttps && pinnedHost.isNotBlank() && host == pinnedHost
        val isTrustedNasHost = isEnterpriseTarget || host in trustedHosts
        val isNasFilePath = encPath.startsWith("/nas/d/") || encPath.startsWith("/nas/p/") ||
            encPath.startsWith("/d/") || encPath.startsWith("/p/")
        // 严格按信任主机白名单注入凭据头，杜绝外部 CDN/重定向泄露 Authorization 与 X-Vault-Session
        val needNasAuth = isTrustedNasHost && isNasFilePath && orig.header("Authorization").isNullOrBlank() && nasAuthToken.isNotBlank()
        val vaultHdr = vaultSessionHeaderValue()
        val needVaultHdr = isTrustedNasHost && vaultHdr.isNotBlank() && orig.header("X-Vault-Session").isNullOrBlank()

        if (!isEnterpriseTarget && !needNasAuth && !needVaultHdr) return@Interceptor chain.proceed(orig)

        val reqBuilder = orig.newBuilder()
        if (needNasAuth) {
            reqBuilder.header("Authorization", nasAuthToken)
        }
        if (needVaultHdr) {
            reqBuilder.header("X-Vault-Session", vaultHdr)
        }
        if (isEnterpriseTarget) {
            val ts = (System.currentTimeMillis() / 1000L).toString()
            val nonceBytes = ByteArray(16).also { secureRng.nextBytes(it) }
            val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
            val secret = enterpriseHmacSecret
            reqBuilder.header("X-Timestamp", ts).header("X-Nonce", nonce)
            if (enterpriseToken.isNotBlank() && orig.header("X-Hub-Token").isNullOrBlank()) {
                reqBuilder.header("X-Hub-Token", enterpriseToken)
            }
            if (secret.isNotBlank()) {
                val payload = "${orig.method.uppercase()}|$pathWithQuery|$ts|$nonce"
                val mac = Mac.getInstance("HmacSHA256").apply {
                    init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
                }
                val sig = mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
                reqBuilder.header("X-Signature", sig)
            }
        }
        chain.proceed(reqBuilder.build())
    }

    val baseClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(sharedDispatcher)
        .connectionPool(sharedConnectionPool)
        .sslSocketFactory(pinnedSslSocketFactory, pinnedTrustManager)
        .hostnameVerifier { hostname, session ->
            val h = hostname.trim('[', ']').lowercase()
            if (pinnedHost.isNotBlank() && pinnedSha256.length == 64 && h == pinnedHost) true
            else javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(hostname, session)
        }
        .addInterceptor(hmacSignInterceptor)
        .retryOnConnectionFailure(true)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun newClient(
        connectSec: Long = 8,
        readSec: Long = 20,
        writeSec: Long = 30
    ): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(connectSec, TimeUnit.SECONDS)
        .readTimeout(readSec, TimeUnit.SECONDS)
        .writeTimeout(writeSec, TimeUnit.SECONDS)
        .build()
}
