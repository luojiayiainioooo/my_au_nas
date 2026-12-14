package io.github.auconputer.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.auconputer.app.data.ArchiveSecurity
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleTween
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.Charset
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private enum class HtmlReaderTheme(
    val label: String,
    val bgHex: String,
    val fgHex: String,
    val codeBgHex: String,
    val barBg: Color,
    val barFg: Color,
    val canvasColor: Int,
    val forceContrast: Boolean
) {
    PAPER(
        label = "纸白",
        bgHex = "#FFFFFF",
        fgHex = "#111827",
        codeBgHex = "#F3F4F6",
        barBg = Color(0xFFF8FAFC),
        barFg = Color(0xFF111827),
        canvasColor = 0xFFFFFFFF.toInt(),
        forceContrast = false
    ),
    WARM(
        label = "暖黄",
        bgHex = "#F4ECD8",
        fgHex = "#3B2F1E",
        codeBgHex = "#EAE0C8",
        barBg = Color(0xFFECE2CE),
        barFg = Color(0xFF3B2F1E),
        canvasColor = 0xFFF4ECD8.toInt(),
        forceContrast = true
    ),
    NIGHT(
        label = "深灰",
        bgHex = "#181A1F",
        fgHex = "#E5E7EB",
        codeBgHex = "#232730",
        barBg = Color(0xFF111318),
        barFg = Color(0xFFE5E7EB),
        canvasColor = 0xFF181A1F.toInt(),
        forceContrast = true
    );

    fun next(): HtmlReaderTheme {
        val all = entries
        return all[(all.indexOf(this) + 1) % all.size]
    }
}

private val HTML_IMAGE_EXT_REGEX = Regex(".*\\.(png|jpe?g|webp|gif|avif|ico|bmp)$", RegexOption.IGNORE_CASE)
private val META_CHARSET_REGEX = Regex("charset\\s*=\\s*[\"']?([A-Za-z0-9._-]+)", RegexOption.IGNORE_CASE)
private const val NAS_HTML_INDEX_URL = "https://nashtml.local/index.html"
private const val MAX_PAGE_EXTERNAL_IMAGE_REQUESTS = 120
private const val MAX_PAGE_EXTERNAL_IMAGE_BYTES = 60L * 1024L * 1024L

private fun readBoundedHtmlString(file: File): String {
    val len = file.length()
    if (len > ArchiveSecurity.MAX_HTML_FILE_BYTES) {
        throw SecurityException("HTML 文件超过 10 MB 安全上限")
    }
    val bytes = file.inputStream().use { inp ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = inp.read(buf)
            if (n <= 0) break
            total += n
            if (total > ArchiveSecurity.MAX_HTML_FILE_BYTES) {
                throw SecurityException("HTML 文件超过 10 MB 安全上限")
            }
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }
    val headSample = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
    val charsetName = META_CHARSET_REGEX.find(headSample)?.groupValues?.getOrNull(1)
    val charset = runCatching {
        if (!charsetName.isNullOrBlank()) Charset.forName(charsetName) else Charsets.UTF_8
    }.getOrDefault(Charsets.UTF_8)
    return String(bytes, charset)
}

private fun buildSandboxedHtmlDocument(
    rawHtml: String,
    theme: HtmlReaderTheme
): ByteArray {
    val forceBlockCss = if (theme.forceContrast) {
        """
        body, main, article, section, div, p, li, dt, dd, blockquote, td, th, h1, h2, h3, h4, h5, h6 {
            background-color: transparent !important;
            color: ${theme.fgHex} !important;
        }
        """.trimIndent()
    } else ""

    val injectedStyle = """
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=4.0">
        <style id="nas-html-reader-style">
            html, body {
                background-color: ${theme.bgHex} !important;
                color: ${theme.fgHex} !important;
                margin: 0 !important;
                padding: 14px 16px 44px 16px !important;
                max-width: 100vw !important;
                overflow-x: hidden !important;
                word-wrap: break-word !important;
                overflow-wrap: anywhere !important;
                line-height: 1.72 !important;
                -webkit-text-size-adjust: 100%;
            }
            * { max-width: 100% !important; box-sizing: border-box !important; }
            img, svg, picture, video { max-width: 100% !important; height: auto !important; border-radius: 8px; }
            pre, code {
                background-color: ${theme.codeBgHex} !important;
                color: ${theme.fgHex} !important;
                border-radius: 8px;
                overflow-x: auto !important;
            }
            pre { padding: 12px !important; white-space: pre-wrap !important; word-break: break-word !important; }
            table { display: block !important; max-width: 100% !important; overflow-x: auto !important; border-collapse: collapse !important; }
            a { color: #0A84FF !important; }
            $forceBlockCss
        </style>
    """.trimIndent()

    val headCloseIdx = rawHtml.indexOf("</head>", ignoreCase = true)
    val finalHtml = when {
        headCloseIdx >= 0 -> rawHtml.substring(0, headCloseIdx) + injectedStyle + rawHtml.substring(headCloseIdx)
        rawHtml.contains("<body", ignoreCase = true) -> {
            val bodyIdx = rawHtml.indexOf("<body", ignoreCase = true)
            rawHtml.substring(0, bodyIdx) + "<head>$injectedStyle</head>" + rawHtml.substring(bodyIdx)
        }
        else -> "<!DOCTYPE html><html><head>$injectedStyle</head><body>$rawHtml</body></html>"
    }
    return finalHtml.toByteArray(Charsets.UTF_8)
}

private fun emptyHtmlForbiddenResponse(): WebResourceResponse =
    WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )

/**
 * 离线 HTML 网页文章安全阅读器：
 * - 虚拟域沙盒 https://nashtml.local/index.html，默认严格离线（拦截全部外联）
 * - 禁用 JavaScript、file/content 访问、第三方 Cookie 与 addJavascriptInterface
 * - 可选开启「允许外网图片」：仅放行公网静态图片（SSRF 防护 + Content-Type 为 image/ 前缀校验 + 15 MB 上限）
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlReaderDialog(
    fileName: String,
    fileUrl: String,
    fullPath: String = fileUrl,
    onDownload: (() -> Unit)? = null,
    onDocumentLoaded: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { StudyWorkspaceStore.get(context) }

    var rawHtml by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var theme by remember { mutableStateOf(HtmlReaderTheme.PAPER) }
    var textZoom by remember { mutableIntStateOf(100) }
    var allowExternalImages by remember { mutableStateOf(false) }
    var blockedToastMsg by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var mainFrameLoadFailed by remember { mutableStateOf(false) }
    val notifiedDocKeys = remember { mutableSetOf<Pair<String, String>>() }

    LaunchedEffect(blockedToastMsg) {
        if (blockedToastMsg != null) {
            delay(2800L)
            blockedToastMsg = null
        }
    }

    LaunchedEffect(fileUrl, fullPath) {
        errorMsg = null
        rawHtml = null
        downloadProgress = 0f
        mainFrameLoadFailed = false
        try {
            val loaded = withContext(Dispatchers.IO) {
                val cached = store.resolveCachedFile(fullPath)
                if (cached != null && cached.isFile) {
                    downloadProgress = 1f
                    return@withContext readBoundedHtmlString(cached)
                }
                val localSafe = ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)
                if (localSafe != null) {
                    downloadProgress = 1f
                    return@withContext readBoundedHtmlString(localSafe)
                }
                val protectedPath = store.isPathProtected(fullPath)
                val fetched = OfficeDocumentCodec.fetchFileMultiThread(
                    context = context,
                    fileUrl = fileUrl,
                    fileName = fileName,
                    bypassCache = protectedPath,
                    ephemeral = protectedPath
                ) {
                    downloadProgress = it
                }
                try {
                    if (!protectedPath && fetched.isFile && fetched.length() > 0L && fullPath.startsWith("/")) {
                        store.putCacheFile(fullPath, fetched, pin = false, name = fileName)
                    }
                    readBoundedHtmlString(fetched)
                } finally {
                    if (protectedPath && fetched.name.startsWith("ephemeral_preview_")) {
                        runCatching { fetched.delete() }
                    }
                }
            }
            rawHtml = loaded
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            errorMsg = t.message ?: "HTML 文件读取失败"
        }
    }

    val htmlBytes = remember(rawHtml, theme) {
        rawHtml?.let { buildSandboxedHtmlDocument(it, theme) }
    }
    val extImageSemaphore = remember { Semaphore(4) }
    val extImageReqCount = remember { AtomicInteger(0) }
    val extImageTotalBytes = remember { AtomicLong(0L) }
    val latestHtmlBytes by rememberUpdatedState(htmlBytes)
    val latestAllowExternalImages by rememberUpdatedState(allowExternalImages)
    val latestTextZoom by rememberUpdatedState(textZoom)
    val latestOnDocumentLoaded by rememberUpdatedState(onDocumentLoaded)
    val latestFullPath by rememberUpdatedState(fullPath)
    val latestFileUrl by rememberUpdatedState(fileUrl)
    val latestErrorMsg by rememberUpdatedState(errorMsg)

    LaunchedEffect(htmlBytes, allowExternalImages) {
        extImageReqCount.set(0)
        extImageTotalBytes.set(0L)
        mainFrameLoadFailed = false
        val wv = webViewRef
        if (wv != null && htmlBytes != null) {
            wv.setBackgroundColor(theme.canvasColor)
            wv.loadUrl(NAS_HTML_INDEX_URL)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                removeAllViews()
                destroy()
            }
            webViewRef = null
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = theme.barBg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(theme.barBg)
                .navigationBarsPadding()
        ) {
            // 顶部阅读工具栏
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.barBg)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = theme.barFg, modifier = Modifier.size(20.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = fileName,
                            color = theme.barFg,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = if (allowExternalImages) LiquidPalette.SystemOrange else LiquidPalette.SystemGreen,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = if (allowExternalImages) "公网图片已开启 · ${theme.label} ${textZoom}%" else "严格离线 · ${theme.label} ${textZoom}%",
                                color = theme.barFg.copy(alpha = 0.65f),
                                fontSize = 11.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // 一键开关：允许外网图片
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (allowExternalImages) LiquidPalette.FireflyTeal.copy(alpha = 0.16f)
                                else theme.barFg.copy(alpha = 0.08f)
                            )
                            .border(
                                width = 0.8.dp,
                                color = if (allowExternalImages) LiquidPalette.FireflyTeal.copy(alpha = 0.55f) else Color.Transparent,
                                shape = CircleShape
                            )
                            .clickable {
                                allowExternalImages = !allowExternalImages
                                Toast.makeText(
                                    context,
                                    if (allowExternalImages) "已允许加载公网静态图片（拦截内网与脚本）" else "已切回严格离线模式",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (allowExternalImages) Icons.Rounded.Image else Icons.Rounded.HideImage,
                            contentDescription = "允许外网图片",
                            tint = if (allowExternalImages) LiquidPalette.FireflyTeal else theme.barFg.copy(alpha = 0.78f),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "外网图",
                            color = if (allowExternalImages) LiquidPalette.FireflyTeal else theme.barFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    IconButton(
                        onClick = { textZoom = (textZoom - 15).coerceAtLeast(70) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.TextDecrease, contentDescription = "缩小字号", tint = theme.barFg, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { textZoom = (textZoom + 15).coerceAtMost(180) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.TextIncrease, contentDescription = "放大字号", tint = theme.barFg, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { theme = theme.next() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        val themeIcon = when (theme) {
                            HtmlReaderTheme.PAPER -> Icons.Rounded.LightMode
                            HtmlReaderTheme.WARM -> Icons.Rounded.Palette
                            HtmlReaderTheme.NIGHT -> Icons.Rounded.DarkMode
                        }
                        Icon(themeIcon, contentDescription = "切换护眼主题", tint = theme.barFg, modifier = Modifier.size(18.dp))
                    }
                    if (onDownload != null) {
                        IconButton(onClick = onDownload, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Download, contentDescription = "下载", tint = theme.barFg, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                IosHairlineDivider(startIndent = 0.dp)
            }

            AnimatedVisibility(
                visible = blockedToastMsg != null,
                enter = expandVertically(appleTween(180)) + fadeIn(appleTween(180)),
                exit = shrinkVertically(appleTween(180)) + fadeOut(appleTween(180))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LiquidPalette.SystemOrange.copy(alpha = 0.16f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = blockedToastMsg.orEmpty(),
                        color = theme.barFg,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    errorMsg != null -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("无法打开 HTML 文档", color = theme.barFg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text(errorMsg.orEmpty(), color = theme.barFg.copy(alpha = 0.7f), fontSize = 13.sp)
                    }

                    htmlBytes == null -> Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (downloadProgress > 0f) "${(downloadProgress * 100).toInt()}%" else "正在准备安全沙盒...",
                            color = theme.barFg.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    else -> AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                setBackgroundColor(theme.canvasColor)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                settings.apply {
                                    javaScriptEnabled = false
                                    domStorageEnabled = false
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    allowUniversalAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    saveFormData = false
                                    databaseEnabled = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    cacheMode = WebSettings.LOAD_NO_CACHE
                                    textZoom = latestTextZoom
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    javaScriptCanOpenWindowsAutomatically = false
                                    setSupportMultipleWindows(false)
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val blockedHost = request?.url?.host ?: request?.url?.scheme ?: "外部链接"
                                        blockedToastMsg = "离线阅读沙盒已拦截页面跳转：$blockedHost"
                                        return true
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse {
                                        val uri = request?.url ?: return emptyHtmlForbiddenResponse()
                                        val scheme = uri.scheme?.lowercase().orEmpty()
                                        if (scheme == "https" &&
                                            uri.host.equals("nashtml.local", ignoreCase = true) &&
                                            uri.port == -1 &&
                                            uri.encodedPath == "/index.html"
                                        ) {
                                            val bytes = latestHtmlBytes ?: return emptyHtmlForbiddenResponse()
                                            val csp = if (latestAllowExternalImages) {
                                                "default-src 'none'; base-uri 'none'; form-action 'none'; style-src 'unsafe-inline'; img-src data: https: http:; font-src data:;"
                                            } else {
                                                "default-src 'none'; base-uri 'none'; form-action 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:;"
                                            }
                                            return WebResourceResponse(
                                                "text/html",
                                                "UTF-8",
                                                200,
                                                "OK",
                                                mapOf(
                                                    "Content-Security-Policy" to csp,
                                                    "X-Content-Type-Options" to "nosniff"
                                                ),
                                                ByteArrayInputStream(bytes)
                                            )
                                        }
                                        if (!latestAllowExternalImages || request.isForMainFrame) {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        if (scheme != "http" && scheme != "https") {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        val headers = request.requestHeaders.orEmpty()
                                        val secDest = headers.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value.orEmpty()
                                        if (secDest.isNotBlank() && !secDest.equals("image", ignoreCase = true)) {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        val accept = headers.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty()
                                        if (accept.contains("text/html", true) ||
                                            accept.contains("text/css", true) ||
                                            accept.contains("javascript", true)
                                        ) {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        val pathLower = uri.encodedPath.orEmpty()
                                        val looksLikeImage = accept.contains("image/", ignoreCase = true) ||
                                            HTML_IMAGE_EXT_REGEX.matches(pathLower)
                                        if (!looksLikeImage) {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        if (extImageReqCount.incrementAndGet() > MAX_PAGE_EXTERNAL_IMAGE_REQUESTS) {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        val remainingBudget = MAX_PAGE_EXTERNAL_IMAGE_BYTES - extImageTotalBytes.get()
                                        if (remainingBudget <= 0L) {
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        val perImgCap = minOf(ArchiveSecurity.MAX_EXTERNAL_IMAGE_BYTES, remainingBudget)
                                        extImageSemaphore.acquire()
                                        val payload = try {
                                            runCatching {
                                                ArchiveSecurity.fetchPublicImageSafely(uri.toString(), perImgCap)
                                            }.getOrNull()
                                        } finally {
                                            extImageSemaphore.release()
                                        } ?: return emptyHtmlForbiddenResponse()
                                        val newTotal = extImageTotalBytes.addAndGet(payload.bytes.size.toLong())
                                        if (newTotal > MAX_PAGE_EXTERNAL_IMAGE_BYTES) {
                                            extImageTotalBytes.addAndGet(-payload.bytes.size.toLong())
                                            return emptyHtmlForbiddenResponse()
                                        }
                                        return WebResourceResponse(
                                            payload.mimeType,
                                            null,
                                            200,
                                            "OK",
                                            mapOf("X-Content-Type-Options" to "nosniff"),
                                            ByteArrayInputStream(payload.bytes)
                                        )
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        super.onReceivedError(view, request, error)
                                        if (request?.isForMainFrame == true) {
                                            mainFrameLoadFailed = true
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (!mainFrameLoadFailed &&
                                            latestErrorMsg == null &&
                                            latestHtmlBytes != null &&
                                            url?.startsWith(NAS_HTML_INDEX_URL) == true
                                        ) {
                                            val docKey = latestFullPath to latestFileUrl
                                            if (notifiedDocKeys.add(docKey)) {
                                                latestOnDocumentLoaded?.invoke()
                                            }
                                        }
                                    }
                                }
                                loadUrl(NAS_HTML_INDEX_URL)
                            }
                        },
                        update = { wv ->
                            wv.setBackgroundColor(theme.canvasColor)
                            if (wv.settings.textZoom != latestTextZoom) {
                                wv.settings.textZoom = latestTextZoom
                            }
                        }
                    )
                }
            }
        }
    }
}
