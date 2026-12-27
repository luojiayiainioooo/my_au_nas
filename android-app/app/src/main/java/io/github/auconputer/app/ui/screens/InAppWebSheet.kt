package io.github.auconputer.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import io.github.auconputer.app.ui.components.SharedWebViewPool
import android.webkit.WebViewClient
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleEaseOut
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleTween
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream

data class InAppWebTarget(
    val title: String,
    val url: String,
    /** 仅用于局域网 Hub 反代套件面板（如 /suite/adguard/）的一次性路径受限会话 Cookie，关闭弹窗即清除 */
    val hubCookieToken: String = ""
)

private data class PendingHttpAuth(
    val host: String,
    val realm: String,
    val handler: HttpAuthHandler
)

private data class WebOrigin(
    val scheme: String,
    val host: String,
    val port: Int
)

private fun hasUnsafeAuthorityChars(rawUrl: String): Boolean {
    val schemeSep = rawUrl.indexOf("://")
    if (schemeSep <= 0) return true
    val afterScheme = schemeSep + 3
    var end = rawUrl.length
    for (i in afterScheme until rawUrl.length) {
        val ch = rawUrl[i]
        if (ch == '/' || ch == '?' || ch == '#') {
            end = i
            break
        }
    }
    val authority = rawUrl.substring(afterScheme, end)
    if (authority.isEmpty()) return true
    for (ch in authority) {
        if (ch == '\\' || ch == '@' || ch == ' ' || ch.code <= 0x1F || ch.code == 0x7F || ch.isWhitespace()) {
            return true
        }
    }
    return false
}

private fun normalizeAllowedHost(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val parsedHost = if (trimmed.contains("://")) {
        if (hasUnsafeAuthorityChars(trimmed)) "" else trimmed.toHttpUrlOrNull()?.host.orEmpty()
    } else {
        val candidate = if (trimmed.count { it == ':' } >= 2 && !trimmed.startsWith('[')) {
            "[$trimmed]"
        } else {
            trimmed
        }
        "http://$candidate".toHttpUrlOrNull()?.host.orEmpty()
    }
    if (parsedHost.isBlank()) return ""
    val lower = parsedHost.trim('[', ']').lowercase()
    val isIpLiteral = lower.contains(':') || lower.all { it in '0'..'9' || it == '.' }
    return if (isIpLiteral) {
        runCatching { InetAddress.getByName(lower).hostAddress?.lowercase() }.getOrNull() ?: lower
    } else {
        lower
    }
}

private fun parseSafeHttpUrl(rawUrl: String?): HttpUrl? {
    val raw = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (hasUnsafeAuthorityChars(raw)) return null
    val parsed = raw.toHttpUrlOrNull() ?: return null
    if (parsed.scheme != "http" && parsed.scheme != "https") return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    if (parsed.host.isBlank()) return null
    return parsed
}

private fun isAllowedWebUrl(
    rawUrl: String?,
    initialOrigin: WebOrigin?,
    allowedHosts: Set<String>,
    strictHttpsHosts: Set<String>
): Boolean {
    if (initialOrigin == null) return false
    val parsed = parseSafeHttpUrl(rawUrl) ?: return false
    val scheme = parsed.scheme
    val host = normalizeAllowedHost(parsed.host)
    if (host.isBlank()) return false
    val port = parsed.port
    if (initialOrigin.scheme == "https" && scheme != "https") return false
    if (host in strictHttpsHosts && scheme != "https") return false
    if (scheme == initialOrigin.scheme && host == initialOrigin.host && port == initialOrigin.port) {
        return true
    }
    return host in allowedHosts && port == initialOrigin.port
}

private fun emptyForbiddenWebResponse(): WebResourceResponse =
    WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )

/**
 * 全屏液态玻璃内置 Web 面板（main sourceSet，client 与 hub 共享）：
 * - Fail-Closed 主机白名单：仅允许导航到初始目标 Host 与用户配置的受信任 NAS/LAN/公网 Host
 * - 严格加固 WebSettings：禁用 file/content 访问、禁用 addJavascriptInterface、禁止跨协议降级与未知 Scheme
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppWebSheet(
    initialUrl: String,
    title: String = "",
    trustedHosts: Set<String> = emptySet(),
    strictHttpsHosts: Set<String> = emptySet(),
    hubCookieToken: String = "",
    onDismiss: () -> Unit
) {
    val normalizedStrictHttpsHosts = remember(strictHttpsHosts) {
        strictHttpsHosts.mapNotNull { normalizeAllowedHost(it).takeIf(String::isNotBlank) }.toSet()
    }
    val parsedInitial = remember(initialUrl) { parseSafeHttpUrl(initialUrl) }
    val initialScheme = parsedInitial?.scheme.orEmpty()
    val initialHost = remember(parsedInitial) {
        parsedInitial?.host?.let(::normalizeAllowedHost).orEmpty()
    }
    val initialOrigin = remember(parsedInitial, initialHost) {
        if (parsedInitial != null && initialHost.isNotBlank()) {
            WebOrigin(parsedInitial.scheme, initialHost, parsedInitial.port)
        } else {
            null
        }
    }
    val initialValid = initialOrigin != null && !(initialHost in normalizedStrictHttpsHosts && initialScheme != "https")

    val allowedHosts = remember(initialHost, trustedHosts) {
        buildSet {
            if (initialHost.isNotBlank()) add(initialHost)
            trustedHosts.forEach { raw ->
                val norm = normalizeAllowedHost(raw)
                if (norm.isNotBlank()) add(norm)
            }
        }
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageTitle by remember(title) { mutableStateOf(title.ifBlank { "内网服务" }) }
    var currentHost by remember(initialHost) { mutableStateOf(initialHost) }
    var isHttpsPage by remember(initialScheme) { mutableStateOf(initialScheme == "https") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(initialValid) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var blockedNotice by remember { mutableStateOf<String?>(null) }
    var sslWarningNotice by remember { mutableStateOf<String?>(null) }
    var pendingHttpAuth by remember { mutableStateOf<PendingHttpAuth?>(null) }
    var authUser by remember { mutableStateOf("") }
    var authPass by remember { mutableStateOf("") }

    LaunchedEffect(blockedNotice) {
        if (blockedNotice != null) {
            delay(3600L)
            blockedNotice = null
        }
    }

    PredictiveBackHandler(enabled = canGoBack) { progressFlow ->
        try {
            progressFlow.collect { }
            val wv = webViewRef
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
            }
        } catch (_: CancellationException) {
        }
    }

    val scopedCookieOrigin = remember(parsedInitial, initialValid, hubCookieToken) {
        val clean = hubCookieToken.trim()
        val okToken = clean.isNotEmpty() && !clean.any { it == ';' || it == '\r' || it == '\n' }
        val isAdGuardProxy = parsedInitial?.encodedPath?.startsWith("/suite/adguard") == true
        if (initialValid && okToken && isAdGuardProxy && parsedInitial != null) {
            val hostPart = if (parsedInitial.host.contains(':')) "[${parsedInitial.host}]" else parsedInitial.host
            "${parsedInitial.scheme}://$hostPart:${parsedInitial.port}" to clean
        } else {
            null
        }
    }

    DisposableEffect(scopedCookieOrigin) {
        onDispose {
            pendingHttpAuth?.handler?.cancel()
            pendingHttpAuth = null
            authUser = ""
            authPass = ""
            // 关闭内置面板立即失效并清空受限路径的 hub_token Cookie，不留持久化凭据
            scopedCookieOrigin?.let { (origin, _) ->
                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setCookie(origin, "hub_token=; Path=/suite/adguard; Max-Age=0")
                    cm.flush()
                }
            }
        }
    }

    val animatedProgress by animateFloatAsState(
        targetValue = (loadProgress.coerceIn(0, 100) / 100f),
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 180, easing = AppleEaseOut),
        label = "webProgress"
    )

    pendingHttpAuth?.let { auth ->
        AlertDialog(
            onDismissRequest = {
                auth.handler.cancel()
                pendingHttpAuth = null
                authUser = ""
                authPass = ""
            },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = {
                Text(
                    text = "服务认证 (${auth.host})",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (auth.realm.isNotBlank()) {
                        Text(auth.realm, fontSize = 12.sp, color = LiquidPalette.TextMuted)
                    }
                    OutlinedTextField(
                        value = authUser,
                        onValueChange = { authUser = it },
                        singleLine = true,
                        label = { Text("用户名", fontSize = 12.sp) },
                        shape = RoundedCornerShape(AppleInputRadius),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            unfocusedBorderColor = LiquidPalette.CardBorder,
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = authPass,
                        onValueChange = { authPass = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("密码", fontSize = 12.sp) },
                        shape = RoundedCornerShape(AppleInputRadius),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            unfocusedBorderColor = LiquidPalette.CardBorder,
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    shape = CircleShape,
                    onClick = {
                        val user = authUser
                        val pass = authPass
                        pendingHttpAuth = null
                        authUser = ""
                        authPass = ""
                        auth.handler.proceed(user, pass)
                    }
                ) {
                    Text("登录", color = LiquidPalette.FireflyTeal, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    shape = CircleShape,
                    onClick = {
                        auth.handler.cancel()
                        pendingHttpAuth = null
                        authUser = ""
                        authPass = ""
                    }
                ) {
                    Text("取消", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                }
            }
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = LiquidPalette.DeepSpace
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LiquidPalette.DeepSpace)
                .navigationBarsPadding()
        ) {
            // 顶部液态玻璃工具栏
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LiquidPalette.MidnightNavy)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = LiquidPalette.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = pageTitle,
                            color = LiquidPalette.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isHttpsPage) Icons.Rounded.Lock else Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = if (isHttpsPage) LiquidPalette.SystemGreen else LiquidPalette.FireflyTeal,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = currentHost.ifBlank { "未知主机" },
                                color = LiquidPalette.TextMuted,
                                fontSize = 12.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = { webViewRef?.takeIf { it.canGoBack() }?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "后退",
                            tint = if (canGoBack) LiquidPalette.TextPrimary else LiquidPalette.TextMuted.copy(alpha = 0.4f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { webViewRef?.takeIf { it.canGoForward() }?.goForward() },
                        enabled = canGoForward,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "前进",
                            tint = if (canGoForward) LiquidPalette.TextPrimary else LiquidPalette.TextMuted.copy(alpha = 0.4f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { webViewRef?.reload() },
                        enabled = initialValid,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            tint = LiquidPalette.TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // 极简 2dp 顶部进度细线
                if (isLoading && loadProgress in 1..99) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(LiquidPalette.Separator)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedProgress)
                                .height(2.dp)
                                .background(LiquidPalette.FireflyTeal)
                        )
                    }
                } else {
                    IosHairlineDivider(startIndent = 0.dp)
                }
            }

            // 外部域名拦截提示条
            AnimatedVisibility(
                visible = blockedNotice != null || sslWarningNotice != null,
                enter = expandVertically(appleTween(200)) + fadeIn(appleTween(200)),
                exit = shrinkVertically(appleTween(180)) + fadeOut(appleTween(180))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (sslWarningNotice != null) LiquidPalette.SystemRed.copy(alpha = 0.16f)
                            else LiquidPalette.SystemOrange.copy(alpha = 0.16f)
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = if (sslWarningNotice != null) LiquidPalette.SystemRed else LiquidPalette.SystemOrange,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = sslWarningNotice ?: blockedNotice.orEmpty(),
                        color = LiquidPalette.TextPrimary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!initialValid) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "目标地址协议或主机无效，已拒绝加载",
                        color = LiquidPalette.SystemRed,
                        fontSize = 14.sp
                    )
                }
            } else {
                AndroidView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    onReset = null,
                    onRelease = { view ->
                        if (webViewRef === view) webViewRef = null
                        SharedWebViewPool.release(view)
                    },
                    factory = { ctx ->
                        SharedWebViewPool.create(ctx).apply {
                            webViewRef = this
                            CookieManager.getInstance().setAcceptCookie(true)
                            scopedCookieOrigin?.let { (origin, token) ->
                                val cm = CookieManager.getInstance()
                                cm.setCookie(origin, "hub_token=$token; Path=/suite/adguard; HttpOnly; SameSite=Lax")
                                cm.flush()
                            }
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                @Suppress("DEPRECATION")
                                saveFormData = false
                                databaseEnabled = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                javaScriptCanOpenWindowsAutomatically = false
                                setSupportMultipleWindows(false)
                            }
                            setDownloadListener { _, _, _, _, _ ->
                                blockedNotice = "已拦截网页直接下载，请使用网盘文件页传输"
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                    isLoading = newProgress < 100
                                }

                                override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                                    if (!newTitle.isNullOrBlank() && !newTitle.startsWith("http", ignoreCase = true)) {
                                        pageTitle = newTitle
                                    }
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?
                                ): Boolean = false
                            }
                            webViewClient = object : WebViewClient() {
                                private fun syncNavState(view: WebView?, url: String?) {
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    val parsed = parseSafeHttpUrl(url)
                                    val h = parsed?.host?.let(::normalizeAllowedHost).orEmpty()
                                    if (h.isNotBlank()) currentHost = h
                                    isHttpsPage = parsed?.scheme == "https"
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val rawUrl = request?.url?.toString()
                                    if (!isAllowedWebUrl(rawUrl, initialOrigin, allowedHosts, normalizedStrictHttpsHosts)) {
                                        val blockedHost = request?.url?.host?.takeIf { it.isNotBlank() }
                                            ?: request?.url?.scheme
                                            ?: "未知链接"
                                        blockedNotice = "已拦截外部或非安全链接跳转：$blockedHost"
                                        return true
                                    }
                                    return false
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val rawUrl = request?.url?.toString() ?: return emptyForbiddenWebResponse()
                                    if (rawUrl.equals("about:blank", ignoreCase = true)) {
                                        return null
                                    }
                                    if (!isAllowedWebUrl(rawUrl, initialOrigin, allowedHosts, normalizedStrictHttpsHosts)) {
                                        if (request.isForMainFrame) {
                                            val blockedHost = request.url?.host?.takeIf { it.isNotBlank() }
                                                ?: request.url?.scheme
                                                ?: "未知"
                                            post { blockedNotice = "已拦截外部或非安全链接跳转：$blockedHost" }
                                        }
                                        return emptyForbiddenWebResponse()
                                    }
                                    return null
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    if (url != "about:blank" &&
                                        !isAllowedWebUrl(url, initialOrigin, allowedHosts, normalizedStrictHttpsHosts)
                                    ) {
                                        view?.stopLoading()
                                        val hostLabel = parseSafeHttpUrl(url)?.host ?: "未知"
                                        blockedNotice = "已拦截外部或非安全链接跳转：$hostLabel"
                                        return
                                    }
                                    isLoading = true
                                    syncNavState(view, url)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    isLoading = false
                                    loadProgress = 100
                                    syncNavState(view, url)
                                }

                                override fun onReceivedHttpAuthRequest(
                                    view: WebView?,
                                    handler: HttpAuthHandler?,
                                    host: String?,
                                    realm: String?
                                ) {
                                    if (handler == null) return
                                    val normalizedHost = normalizeAllowedHost(host.orEmpty())
                                    if (normalizedHost.isBlank() || normalizedHost !in allowedHosts) {
                                        handler.cancel()
                                        return
                                    }
                                    pendingHttpAuth?.handler?.cancel()
                                    authUser = ""
                                    authPass = ""
                                    pendingHttpAuth = PendingHttpAuth(
                                        host = normalizedHost.ifBlank { currentHost },
                                        realm = realm.orEmpty(),
                                        handler = handler
                                    )
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: android.net.http.SslError?
                                ) {
                                    handler?.cancel()
                                    sslWarningNotice = "TLS 证书校验未通过，已拦截不安全连接"
                                }
                            }
                            loadUrl(initialUrl.trim())
                        }
                    }
                )
            }
        }
    }
}
