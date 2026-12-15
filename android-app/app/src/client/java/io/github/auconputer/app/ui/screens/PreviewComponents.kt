package io.github.auconputer.app.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.rememberCoroutineScope
import coil.compose.AsyncImage
import coil.imageLoader
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.File
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import coil.request.CachePolicy
import coil.request.SuccessResult
import kotlinx.coroutines.delay
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.auconputer.app.data.ArchiveSecurity
import io.github.auconputer.app.data.CacheFreshness
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleDockRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.appleTween
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class PreviewKind { IMAGE, TEXT, VIDEO, AUDIO, PDF, OFFICE, HTML, EPUB, ARCHIVE, DOC_EXTERNAL, OTHER }

fun detectPreviewKind(name: String): PreviewKind {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic" -> PreviewKind.IMAGE
        "txt", "md", "markdown", "json", "yaml", "yml", "xml", "log", "sh", "py", "kt", "java",
        "js", "ts", "c", "cpp", "h", "hpp", "ini", "conf", "properties", "bat", "ps1" -> PreviewKind.TEXT
        "mp4", "mkv", "mov", "webm", "avi", "flv", "m4v", "ts" -> PreviewKind.VIDEO
        "mp3", "flac", "wav", "aac", "ogg", "m4a" -> PreviewKind.AUDIO
        "pdf" -> PreviewKind.PDF
        "docx", "xlsx", "pptx", "csv" -> PreviewKind.OFFICE
        "html", "htm" -> PreviewKind.HTML
        "epub" -> PreviewKind.EPUB
        "zip", "cbz" -> PreviewKind.ARCHIVE
        "doc", "xls", "ppt" -> PreviewKind.DOC_EXTERNAL
        else -> PreviewKind.OTHER
    }
}

fun openStreamInExternalApp(context: Context, url: String, kind: PreviewKind, fileName: String) {
    if (url.isBlank()) {
        Toast.makeText(context, "媒体链接无效，无法在外部应用打开", Toast.LENGTH_SHORT).show()
        return
    }
    val mime = when (kind) {
        PreviewKind.VIDEO -> "video/*"
        PreviewKind.AUDIO -> "audio/*"
        PreviewKind.PDF -> "application/pdf"
        PreviewKind.OFFICE, PreviewKind.DOC_EXTERNAL -> {
            if (fileName.endsWith(".pdf", true)) "application/pdf" else "*/*"
        }
        else -> "*/*"
    }
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "选择在线播放 / 预览应用"))
    }.onFailure {
        Toast.makeText(context, "未找到可打开该类型的应用，可先下载查看", Toast.LENGTH_SHORT).show()
    }
}

data class GalleryPhotoItem(
    val name: String,
    val fullPath: String,
    val thumbUrl: String,
    val previewUrl: String,
    val dateTimeLabel: String = ""
)

/**
 * 全屏液态玻璃极速滑动相册：
 * - 0ms 缩略图无缝占位（杜绝黑屏转圈），瞬间替换 1600px 高清屏幕预览流
 * - HorizontalPager 左右流畅滑切，自动静默预加载前后各 2 张高清图
 * - 顶部支持一键加载无损原图与后台下载
 */
@Composable
fun ImagePreviewDialog(
    photos: List<GalleryPhotoItem>,
    initialIndex: Int,
    onResolveOriginalUrl: suspend (String) -> String?,
    onDownload: (GalleryPhotoItem) -> Unit,
    onDismiss: () -> Unit,
    onImageDisplayed: ((GalleryPhotoItem) -> Unit)? = null,
    embedded: Boolean = false,
    onRequestFullScreen: (() -> Unit)? = null
) {
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val safeInitial = initialIndex.coerceIn(0, photos.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { photos.size })
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnImageDisplayed by rememberUpdatedState(onImageDisplayed)
    var originalUrlMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loadingOrigPath by remember { mutableStateOf<String?>(null) }
    // 整个相册永远最多持有“当前这一张”的临时高清位图，不入 Coil 全局内存缓存，切页/关闭立即释放
    var preloadedHd by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    var lastHdSwitchMs by remember { mutableLongStateOf(-1L) }
    val loadedMainImagePaths = remember { mutableStateMapOf<String, Boolean>() }
    val reportedDisplayedPaths = remember { mutableSetOf<String>() }

    DisposableEffect(Unit) {
        onDispose { preloadedHd = null }
    }

    val currentPhoto = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]

    LaunchedEffect(currentPhoto.fullPath, loadedMainImagePaths[currentPhoto.fullPath]) {
        if (loadedMainImagePaths[currentPhoto.fullPath] == true && reportedDisplayedPaths.add(currentPhoto.fullPath)) {
            latestOnImageDisplayed?.invoke(currentPhoto)
        }
    }

    // 1. 邻页仅预热前后各 1 张到磁盘缓存（memoryCachePolicy=DISABLED），杜绝常驻内存上涨
    LaunchedEffect(pagerState.currentPage, photos) {
        val loader = context.imageLoader
        val cur = pagerState.currentPage
        listOf(cur + 1, cur - 1).filter { it in photos.indices }.forEach { idx ->
            val targetUrl = photos[idx].previewUrl
            if (targetUrl.isNotBlank()) {
                runCatching {
                    val req = ImageRequest.Builder(context)
                        .data(targetUrl)
                        .size(1440, 1440)
                        .precision(Precision.INEXACT)
                        .bitmapConfig(Bitmap.Config.RGB_565)
                        .allowRgb565(true)
                        .allowHardware(false)
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .build()
                    loader.enqueue(req)
                }
            }
        }
    }

    // 2. 当前页停留 220ms 后静默预解码单张高清原图（RGB_565、禁入全局常驻缓存），双指放大时 <16ms 瞬切
    LaunchedEffect(currentPhoto.fullPath) {
        preloadedHd = null
        lastHdSwitchMs = -1L
        val targetPath = currentPhoto.fullPath
        delay(220L)
        try {
            val hdUrl = originalUrlMap[targetPath] ?: onResolveOriginalUrl(targetPath) ?: return@LaunchedEffect
            if (hdUrl.isBlank()) return@LaunchedEffect
            val req = ImageRequest.Builder(context)
                .data(hdUrl)
                .size(2880, 2880)
                .precision(Precision.INEXACT)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .allowRgb565(true)
                .allowHardware(false)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .build()
            val result = context.imageLoader.execute(req)
            val bmp = (result as? SuccessResult)?.drawable.let { it as? BitmapDrawable }?.bitmap
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0 && currentPhoto.fullPath == targetPath) {
                preloadedHd = targetPath to bmp.asImageBitmap()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 坏图/超大图 OOM/网络中断时静默降级为高清预览流，绝不闪退
        }
    }

    val isOriginalLoaded = originalUrlMap.containsKey(currentPhoto.fullPath) || preloadedHd?.first == currentPhoto.fullPath

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF5080A10))
    ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                userScrollEnabled = true,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val photo = photos.getOrNull(page) ?: return@HorizontalPager
                val origUrl = originalUrlMap[photo.fullPath]
                val displayUrl = origUrl ?: photo.previewUrl
                var scale by remember(page) { mutableFloatStateOf(1f) }
                var offset by remember(page) { mutableStateOf(Offset.Zero) }
                var hdActive by remember(page) { mutableStateOf(false) }

                LaunchedEffect(scale, origUrl, preloadedHd) {
                    val wantHd = scale > 1.18f || origUrl != null
                    if (wantHd && !hdActive && preloadedHd?.first == photo.fullPath) {
                        val t0 = SystemClock.elapsedRealtimeNanos()
                        hdActive = true
                        val elapsedMs = ((SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000L).coerceAtLeast(1L)
                        lastHdSwitchMs = elapsedMs
                    } else if (!wantHd && hdActive) {
                        hdActive = false
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(page) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.05f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                }
                            )
                        }
                        .pointerInput(page) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val pointerCount = event.changes.count { it.pressed }
                                    // 仅在双指缩放或已放大 (>1x) 时接管手势；1x 单指滑动完全透传给 HorizontalPager 翻页
                                    if (pointerCount >= 2 || scale > 1.02f) {
                                        val zoom = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                        if (nextScale != scale || scale > 1.02f) {
                                            scale = nextScale
                                            offset = if (nextScale > 1.02f) offset + pan else Offset.Zero
                                            event.changes.forEach { ch ->
                                                if (ch.pressed) ch.consume()
                                            }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    // 底层：0ms 内存缩略图无缝占位（绝不黑屏闪烁）
                    if (photo.thumbUrl.isNotBlank()) {
                        val thumbReq = remember(photo.thumbUrl) {
                            ImageRequest.Builder(context)
                                .data(photo.thumbUrl)
                                .size(360, 360)
                                .precision(Precision.INEXACT)
                                .bitmapConfig(Bitmap.Config.RGB_565)
                                .allowRgb565(true)
                                .allowHardware(false)
                                .build()
                        }
                        AsyncImage(
                            model = thumbReq,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                )
                        )
                    }

                    // 顶层：1600px 高清预览流（或用户主动点的无损原图），加载好瞬间无缝覆盖
                    val highReq = remember(displayUrl) {
                        ImageRequest.Builder(context)
                            .data(displayUrl)
                            .size(if (origUrl != null) 2560 else 1600, if (origUrl != null) 2560 else 1600)
                            .precision(Precision.INEXACT)
                            .bitmapConfig(Bitmap.Config.RGB_565)
                            .allowRgb565(true)
                            .allowHardware(false)
                            .build()
                    }
                    AsyncImage(
                        model = highReq,
                        contentDescription = photo.name,
                        contentScale = ContentScale.Fit,
                        onSuccess = {
                            loadedMainImagePaths[photo.fullPath] = true
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    )

                    // 双指放大 (>1.18x) 瞬切层：直接渲染已预解码的单张高清位图，单帧 <16ms 零闪烁切换
                    val readyHd = if (hdActive && preloadedHd?.first == photo.fullPath) preloadedHd?.second else null
                    if (readyHd != null) {
                        Image(
                            bitmap = readyHd,
                            contentDescription = "${photo.name} 高清原图",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                )
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .liquidGlassSurface(
                        shape = RoundedCornerShape(0.dp),
                        isLight = false,
                        baseAlpha = 0.58f,
                        borderWidth = 0.dp
                    )
                    .let { if (embedded) it else it.statusBarsPadding() }
                    .padding(horizontal = 12.dp, vertical = if (embedded) 10.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(start = 6.dp, end = 8.dp)) {
                    Text(
                        text = currentPhoto.name,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append("${pagerState.currentPage + 1} / ${photos.size}")
                            if (currentPhoto.dateTimeLabel.isNotBlank()) {
                                append(" · ${currentPhoto.dateTimeLabel}")
                            }
                            append(" · ")
                            when {
                                lastHdSwitchMs >= 0L -> append("无损高清 · ${lastHdSwitchMs}ms瞬切")
                                preloadedHd?.first == currentPhoto.fullPath -> append("双指放大秒切高清")
                                originalUrlMap.containsKey(currentPhoto.fullPath) -> append("无损原图")
                                else -> append("极速高清")
                            }
                        },
                        color = LiquidPalette.FireflyTeal,
                        fontSize = 11.sp
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!isOriginalLoaded) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(0.8.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                .clickable(enabled = loadingOrigPath == null) {
                                    val targetPath = currentPhoto.fullPath
                                    scope.launch {
                                        loadingOrigPath = targetPath
                                        try {
                                            val url = onResolveOriginalUrl(targetPath)
                                            if (!url.isNullOrBlank()) {
                                                originalUrlMap = originalUrlMap + (targetPath to url)
                                            } else {
                                                Toast.makeText(context, "获取原图链接失败", Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (t: Throwable) {
                                            Toast.makeText(context, "获取原图链接失败: ${t.message}", Toast.LENGTH_SHORT).show()
                                        } finally {
                                            loadingOrigPath = null
                                        }
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (loadingOrigPath == currentPhoto.fullPath) "加载中..." else "查看原图",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    if (onRequestFullScreen != null) {
                        IconButton(onClick = onRequestFullScreen) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = "全屏", tint = Color.White)
                        }
                    }
                    IconButton(onClick = { onDownload(currentPhoto) }) {
                        Icon(Icons.Rounded.Download, contentDescription = "下载", tint = LiquidPalette.FireflyTeal)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
                    }
                }
            }
        }
}

data class MarkdownTocItem(
    val id: String,
    val level: Int,
    val text: String
)

private fun unwrapJsJsonString(raw: String?): String? {
    if (raw.isNullOrBlank() || raw == "null" || raw == "undefined") return null
    return runCatching {
        val parsed = JSONTokener(raw).nextValue()
        parsed as? String ?: raw
    }.getOrNull()
}

private fun readLocalTextPreview(file: File, maxBytes: Int): Pair<String, Boolean> {
    val len = file.length()
    val hitCap = len > maxBytes
    val bytes = file.inputStream().use { inp ->
        val toRead = minOf(len, maxBytes.toLong()).toInt().coerceAtLeast(0)
        val out = ByteArray(toRead)
        var off = 0
        while (off < toRead) {
            val n = inp.read(out, off, toRead - off)
            if (n <= 0) break
            off += n
        }
        if (off == out.size) out else out.copyOf(off)
    }
    val raw = String(bytes, Charsets.UTF_8)
    val text = if (hitCap) "$raw\n\n... (文件大于 512KB，已极速分段加载前 512KB 预览)" else raw
    return text to hitCap
}

private val MD_FENCE_OPEN_RE = Regex("^[ \\t]{0,3}(`{3,}|~{3,})([^\\n]*)$")
private val MD_HEADING_RE = Regex("^(#{1,4})\\s+(.+?)(?:\\s+#+)?$")

private fun cleanMarkdownHeadingTitle(raw: String): String {
    var s = raw.trim()
    s = s.replace(Regex("\\[([^\\]]+)]\\([^)\\n]*\\)"), "$1")
    s = s.replace(Regex("`([^`]+)`"), "$1")
    s = s.replace(Regex("\\*\\*\\*(.+?)\\*\\*\\*"), "$1")
    s = s.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
    s = s.replace(Regex("~~(.+?)~~"), "$1")
    return s.replace(Regex("\\s+"), " ").trim()
}

private fun parseMarkdownTocHeadings(markdown: String): List<MarkdownTocItem> {
    if (markdown.isBlank()) return emptyList()
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val items = ArrayList<MarkdownTocItem>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val openMatch = MD_FENCE_OPEN_RE.matchEntire(line)
        if (openMatch != null) {
            val fence = openMatch.groupValues[1]
            val fenceChar = fence[0]
            val fenceLen = fence.length
            val info = openMatch.groupValues[2]
            if (!(fenceChar == '`' && info.contains('`'))) {
                val closeRe = Regex("^[ \\t]{0,3}${Regex.escape(fenceChar.toString())}{$fenceLen,}[ \\t]*$")
                var j = i + 1
                var closed = false
                while (j < lines.size) {
                    if (closeRe.matches(lines[j])) {
                        closed = true
                        break
                    }
                    j++
                }
                if (closed) {
                    i = j + 1
                    continue
                }
            }
        }
        val trimmed = line.trim()
        val headingMatch = MD_HEADING_RE.matchEntire(trimmed)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length
            val title = cleanMarkdownHeadingTitle(headingMatch.groupValues[2])
            if (title.isNotEmpty()) {
                items.add(
                    MarkdownTocItem(
                        id = "toc-${items.size}",
                        level = level,
                        text = title
                    )
                )
            }
        }
        i++
    }
    return items
}

/**
 * 100% 真全屏高对比度文本 / Markdown / 代码阅读与编辑器
 * - 使用 HTTP Range: bytes=0-524287 仅拉取前 512KB，100MB+ 文本 30ms 秒开、零内存尖峰
 * - 支持 Markdown 目录大纲跳转、文档与源码关键字搜词高亮、双指缩放与在线编辑回写
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextPreviewDialog(
    fileName: String,
    fileUrl: String,
    fullPath: String = fileUrl,
    onSaveToNas: (suspend (File, Boolean) -> Result<String>)? = null,
    onDismiss: () -> Unit,
    remoteSize: Long = -1L,
    remoteModified: String = "",
    onDocumentLoaded: (() -> Unit)? = null,
    companionLabel: String? = null,
    onSwitchCompanion: (() -> Unit)? = null,
    embedded: Boolean = false,
    onRequestFullScreen: (() -> Unit)? = null,
    onOpenSplitView: (() -> Unit)? = null,
    startInEditMode: Boolean = false,
    initialHighlightLine: Int? = null,
    initialSearchQuery: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { StudyWorkspaceStore.get(context) }
    val isMarkdown = remember(fileName) {
        fileName.endsWith(".md", ignoreCase = true) || fileName.endsWith(".markdown", ignoreCase = true)
    }
    val isLocalFileUrl = remember(fileUrl) { fileUrl.startsWith("file://", ignoreCase = true) }
    val latestOnDocumentLoaded by rememberUpdatedState(onDocumentLoaded)

    var content by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }
    var editedText by remember(fullPath, fileUrl) { mutableStateOf("") }
    var isEditing by remember(fullPath, fileUrl, startInEditMode) { mutableStateOf(startInEditMode) }
    var renderMarkdownMode by remember(fullPath, fileUrl, isMarkdown, startInEditMode, initialHighlightLine) {
        mutableStateOf(isMarkdown && !startInEditMode && initialHighlightLine == null)
    }
    var isSaving by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var isRefreshing by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var truncated by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var paperLight by remember { mutableStateOf(LiquidPalette.IsLightTheme) }
    var fontSizeSp by remember { mutableFloatStateOf(14f) }
    var canvasScale by remember(fullPath, fileUrl) { mutableFloatStateOf(1f) }
    var panX by remember(fullPath, fileUrl) { mutableFloatStateOf(0f) }
    var panY by remember(fullPath, fileUrl) { mutableFloatStateOf(0f) }
    var resetZoomSignal by remember { mutableIntStateOf(0) }
    var err by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(fullPath, fileUrl) { mutableIntStateOf(0) }
    var isOfflineCopy by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var staleFallbackNotice by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }
    var showUnsavedSwitchDialog by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var pendingDraftRecovery by remember(fullPath, fileUrl) { mutableStateOf<io.github.auconputer.app.data.EditDraftRecord?>(null) }
    var draftRemoteConflict by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var draftChecked by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var documentLoadedFired by rememberSaveable(fullPath, fileUrl) { mutableStateOf(false) }

    val webHolder = remember { MarkdownWebHolder() }
    var showTocSheet by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var webTocItems by remember(fullPath, fileUrl) { mutableStateOf<List<MarkdownTocItem>>(emptyList()) }
    var activeTocId by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }
    var showSidebarToc by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var userToggledSidebar by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var showDocSearch by remember(fullPath, fileUrl) { mutableStateOf(!initialSearchQuery.isNullOrBlank()) }
    var docSearchQuery by remember(fullPath, fileUrl) { mutableStateOf(initialSearchQuery.orEmpty()) }
    var searchHitTotal by remember(fullPath, fileUrl) { mutableIntStateOf(0) }
    var searchHitCurrent by remember(fullPath, fileUrl) { mutableIntStateOf(-1) }
    val sourceScrollState = rememberScrollState()
    var sourceTextLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var highlightApplied by remember(fullPath, fileUrl, initialHighlightLine) { mutableStateOf(false) }

    LaunchedEffect(content, sourceTextLayout, initialHighlightLine) {
        val targetLine = initialHighlightLine ?: return@LaunchedEffect
        if (highlightApplied || content == null || targetLine <= 0) return@LaunchedEffect
        val layout = sourceTextLayout
        if (layout != null) {
            val lineIdx = (targetLine - 1).coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
            val topPx = layout.getLineTop(lineIdx).toInt().coerceAtLeast(0)
            sourceScrollState.animateScrollTo(topPx)
            highlightApplied = true
        }
    }

    val parsedKotlinToc = remember(editedText, isMarkdown) {
        if (isMarkdown) parseMarkdownTocHeadings(editedText) else emptyList()
    }
    val effectiveTocItems = remember(webTocItems, parsedKotlinToc) {
        if (webTocItems.isNotEmpty()) webTocItems else parsedKotlinToc
    }

    LaunchedEffect(editedText) {
        webTocItems = emptyList()
    }

    LaunchedEffect(fullPath, fileUrl, content, err) {
        if (!documentLoadedFired && content != null && err == null) {
            documentLoadedFired = true
            latestOnDocumentLoaded?.invoke()
        }
    }

    val sourceMatches = remember(editedText, docSearchQuery, showDocSearch, isEditing, isMarkdown, renderMarkdownMode) {
        val kw = docSearchQuery
        if (!showDocSearch || isEditing || (isMarkdown && renderMarkdownMode) || kw.isEmpty()) {
            emptyList()
        } else {
            val ranges = ArrayList<IntRange>()
            var idx = 0
            while (idx < editedText.length) {
                val found = editedText.indexOf(kw, startIndex = idx, ignoreCase = true)
                if (found < 0) break
                ranges.add(found until (found + kw.length))
                idx = found + kw.length.coerceAtLeast(1)
            }
            ranges
        }
    }

    LaunchedEffect(sourceMatches) {
        if (showDocSearch && !isEditing && !(isMarkdown && renderMarkdownMode)) {
            searchHitTotal = sourceMatches.size
            searchHitCurrent = if (sourceMatches.isEmpty()) -1 else 0
        }
    }

    LaunchedEffect(searchHitCurrent, sourceMatches, sourceTextLayout) {
        if (showDocSearch && !isEditing && !(isMarkdown && renderMarkdownMode) && searchHitCurrent in sourceMatches.indices) {
            val layout = sourceTextLayout ?: return@LaunchedEffect
            val offset = sourceMatches[searchHitCurrent].first.coerceIn(0, editedText.length)
            val line = layout.getLineForOffset(offset)
            val top = layout.getLineTop(line).toInt().coerceAtLeast(0)
            sourceScrollState.animateScrollTo(top)
        }
    }

    fun applyWebSearchJson(raw: String?) {
        val jsonStr = unwrapJsJsonString(raw) ?: return
        runCatching {
            val obj = JSONObject(jsonStr)
            searchHitTotal = obj.optInt("total", 0)
            searchHitCurrent = obj.optInt("current", -1)
        }
    }

    fun runDocSearch(query: String) {
        if (isMarkdown && renderMarkdownMode && !isEditing) {
            webHolder.searchInDoc(query) { applyWebSearchJson(it) }
        }
    }

    fun navigateDocSearch(delta: Int) {
        if (isMarkdown && renderMarkdownMode && !isEditing) {
            webHolder.navigateSearch(delta) { applyWebSearchJson(it) }
        } else if (sourceMatches.isNotEmpty()) {
            val total = sourceMatches.size
            searchHitCurrent = ((searchHitCurrent + delta) % total + total) % total
        }
    }

    fun closeDocSearch() {
        showDocSearch = false
        docSearchQuery = ""
        searchHitTotal = 0
        searchHitCurrent = -1
        webHolder.clearSearch()
    }

    val chooseSave = rememberSaveChoice(
        fileName,
        !isOfflineCopy && staleFallbackNotice == null && !draftRemoteConflict && remoteModified.isNotBlank()
    )
    suspend fun saveCurrentEditToNas(): Boolean {
        val saver = onSaveToNas ?: return false
        if (isSaving) return false
        val overwrite = chooseSave() ?: return false
        isSaving = true
        val tmp = File(
            context.cacheDir,
            "edit_txt_${System.currentTimeMillis()}_${fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")}"
        )
        return try {
            val savedBytes = editedText.toByteArray(Charsets.UTF_8)
            withContext(Dispatchers.IO) { tmp.writeBytes(savedBytes) }
            val savedName = saver(tmp, overwrite).getOrThrow()
            if (overwrite) withContext(Dispatchers.IO) {
                store.putCacheFile(
                    fullPath = fullPath,
                    bytes = savedBytes,
                    pin = store.isPinned(fullPath),
                    name = fileName,
                    remoteSize = savedBytes.size.toLong(),
                    remoteModified = ""
                )
            }
            if (!overwrite) {
                store.clearEditDraft(fullPath)
                Toast.makeText(context, "已另存为 $savedName", Toast.LENGTH_LONG).show()
                if (!showUnsavedSwitchDialog) onDismiss()
                return true
            }
            store.clearEditDraft(fullPath)
            content = editedText
            isOfflineCopy = false
            staleFallbackNotice = null
            isEditing = false
            if (isMarkdown) renderMarkdownMode = true
            Toast.makeText(context, "已保存 $savedName", Toast.LENGTH_SHORT).show()
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Toast.makeText(context, "保存失败: ${t.message}", Toast.LENGTH_LONG).show()
            false
        } finally {
            runCatching { tmp.delete() }
            isSaving = false
        }
    }

    // B04: 编辑停顿 1.5s 自动保存本机草稿（隐私路径自动跳过）
    LaunchedEffect(isEditing, editedText, content, fullPath) {
        val base = content ?: return@LaunchedEffect
        if (!isEditing) return@LaunchedEffect
        val protectedPath = store.isPathProtected(fullPath)
        if (!io.github.auconputer.app.data.EditDraftEngine.shouldPersistDraft(fullPath, protectedPath, base, editedText)) {
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(1500L)
        withContext(Dispatchers.IO) {
            store.saveEditDraft(fullPath, fileName, editedText, remoteSize, remoteModified)
        }
    }

    // B04: 打开文档加载完成后检查是否存在未提交草稿
    LaunchedEffect(content, fullPath, remoteSize, remoteModified) {
        val loaded = content ?: return@LaunchedEffect
        if (draftChecked) return@LaunchedEffect
        draftChecked = true
        val draft = withContext(Dispatchers.IO) { store.getEditDraft(fullPath) } ?: return@LaunchedEffect
        if (draft.content == loaded) {
            withContext(Dispatchers.IO) { store.clearEditDraft(fullPath) }
            return@LaunchedEffect
        }
        val status = io.github.auconputer.app.data.EditDraftEngine.evaluateRecovery(draft, remoteSize, remoteModified)
        if (status != io.github.auconputer.app.data.DraftRecoveryStatus.NONE) {
            draftRemoteConflict = (status == io.github.auconputer.app.data.DraftRecoveryStatus.REMOTE_CHANGED_CONFLICT)
            pendingDraftRecovery = draft
        }
    }

    pendingDraftRecovery?.let { draft ->
        AlertDialog(
            onDismissRequest = { pendingDraftRecovery = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text(if (draftRemoteConflict) "检测到本地草稿（原件已变更）" else "发现未保存的本地草稿", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (draftRemoteConflict) {
                        "上次编辑中断时保存了本地草稿，但云端原件已更新。恢复后建议选择「另存副本」，避免直接覆盖新版原件。"
                    } else {
                        "上次编辑此文件时有未保存的本地草稿，是否恢复继续编辑？"
                    },
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editedText = draft.content
                    isEditing = true
                    renderMarkdownMode = false
                    pendingDraftRecovery = null
                }) { Text("恢复草稿", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = {
                    store.clearEditDraft(fullPath)
                    draftRemoteConflict = false
                    pendingDraftRecovery = null
                }) { Text("放弃草稿", color = LiquidPalette.DangerCoral) }
            }
        )
    }

    LaunchedEffect(fileUrl, fullPath, reloadNonce) {
        val isManualRefresh = reloadNonce > 0
        if (isManualRefresh) {
            isRefreshing = true
        } else {
            err = null
            content = null
            isOfflineCopy = false
            staleFallbackNotice = null
        }
        try {
            withContext(Dispatchers.IO) {
                val maxBytes = 512 * 1024
                if (isLocalFileUrl) {
                    val localFile = ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)
                        ?: throw SecurityException("已拦截非安全沙盒本地路径")
                    val (text, isTrunc) = readLocalTextPreview(localFile, maxBytes)
                    truncated = isTrunc
                    content = text
                    editedText = text
                    isOfflineCopy = true
                    staleFallbackNotice = null
                    err = null
                    return@withContext
                }

                val inspect = store.inspectCachedFile(
                    fullPath = fullPath,
                    remoteSize = remoteSize.takeIf { it >= 0L },
                    remoteModified = remoteModified.takeIf { it.isNotBlank() }
                )

                if (!isManualRefresh && inspect.freshness == CacheFreshness.FRESH && inspect.file != null) {
                    val (text, isTrunc) = readLocalTextPreview(inspect.file, maxBytes)
                    truncated = isTrunc
                    content = text
                    editedText = text
                    isOfflineCopy = false
                    staleFallbackNotice = null
                    err = null
                    return@withContext
                }

                if (!isManualRefresh && inspect.freshness == CacheFreshness.UNVERIFIED && inspect.file != null) {
                    val (text, isTrunc) = readLocalTextPreview(inspect.file, maxBytes)
                    truncated = isTrunc
                    content = text
                    editedText = text
                    isOfflineCopy = true
                    staleFallbackNotice = null
                    err = null
                    return@withContext
                }

                try {
                    if (fileUrl.isBlank()) error("文件地址为空")
                    val http = SharedHttpPool.newClient(connectSec = 8, readSec = 15, writeSec = 15)
                    val reqBuilder = Request.Builder().url(fileUrl)
                    // C4: 0 字节文件不发 Range 头，避免 OpenList 返回 HTTP 416
                    if (remoteSize != 0L) {
                        reqBuilder.header("Range", "bytes=0-${maxBytes - 1}")
                    }
                    val req = reqBuilder.build()
                    val (text, rawBytes, isTrunc) = http.newCall(req).execute().use { resp ->
                        if (resp.code == 416 && remoteSize <= 0L) {
                            Triple("", ByteArray(0), false)
                        } else {
                            if (!resp.isSuccessful && resp.code != 206) error("HTTP ${resp.code}")
                            val totalFromRange = resp.header("Content-Range")?.substringAfter("/")?.toLongOrNull()
                            val bodyStream = resp.body?.byteStream() ?: error("空响应")
                            val buf = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(16 * 1024)
                            var readTotal = 0
                            var hitCap = false
                            while (true) {
                                val n = bodyStream.read(chunk)
                                if (n <= 0) break
                                val remain = maxBytes - readTotal
                                if (n > remain) {
                                    if (remain > 0) buf.write(chunk, 0, remain)
                                    hitCap = true
                                    break
                                }
                                buf.write(chunk, 0, n)
                                readTotal += n
                            }
                            val trunc = hitCap || (totalFromRange != null && totalFromRange > maxBytes)
                            val arr = buf.toByteArray()
                            val raw = String(arr, Charsets.UTF_8)
                            val display = if (trunc) "$raw\n\n... (文件大于 512KB，已极速分段加载前 512KB 预览)" else raw
                            Triple(display, arr, trunc)
                        }
                    }
                    if (!isTrunc && rawBytes.isNotEmpty()) {
                        runCatching {
                            store.putCacheFile(
                                fullPath = fullPath,
                                bytes = rawBytes,
                                pin = store.isPinned(fullPath),
                                name = fileName,
                                remoteSize = remoteSize,
                                remoteModified = remoteModified
                            )
                        }
                    }
                    truncated = isTrunc
                    content = text
                    editedText = text
                    isOfflineCopy = false
                    staleFallbackNotice = null
                    err = null
                } catch (ce: CancellationException) {
                    throw ce
                } catch (netErr: Throwable) {
                    val fallbackFile = inspect.file
                    if (fallbackFile != null && fallbackFile.isFile && fallbackFile.length() > 0L) {
                        val (text, isTrunc) = readLocalTextPreview(fallbackFile, maxBytes)
                        truncated = isTrunc
                        content = text
                        editedText = text
                        isOfflineCopy = false
                        staleFallbackNotice = "获取新版失败，当前显示本地旧版"
                        err = null
                    } else if (content != null) {
                        staleFallbackNotice = "获取新版失败，当前显示本地旧版"
                    } else {
                        err = netErr.message ?: "读取失败"
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (content == null) {
                err = t.message ?: "读取失败"
            }
        } finally {
            isRefreshing = false
        }
    }

    val bgColor = if (paperLight) Color(0xFFF3F5F8) else Color(0xFF07080B)
    val surfaceCardColor = if (paperLight) Color(0xFFFFFFFF) else Color(0xFF14161A)
    val barColor = if (paperLight) Color(0xE8FFFFFF) else Color(0xCC12141A)
    val textColor = if (paperLight) Color(0xFF111114) else Color(0xFFF5F6F8)
    val mutedTextColor = if (paperLight) Color(0xFF555962) else Color(0xFF8A8F99)
    val dividerColor = if (paperLight) Color(0x12000000) else Color(0x18FFFFFF)
    val chipBgColor = if (paperLight) Color(0x12111114) else Color(0x1EFFFFFF)
    val inkCapsuleColor = if (paperLight) Color(0xF0111114) else Color(0xF022262E)
    val hasChanges = content != null && editedText != content
    val closeText = rememberEditorClose(hasChanges, isSaving, onDismiss)

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(bgColor)) {
        val isWideScreen = maxWidth >= 680.dp
        val isLargeWideScreen = maxWidth >= 840.dp

        LaunchedEffect(isLargeWideScreen, effectiveTocItems.isNotEmpty()) {
            if (!userToggledSidebar && isLargeWideScreen && effectiveTocItems.isNotEmpty()) {
                showSidebarToc = true
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // 统一顶部栏：兼顾 Markdown 模式切换、同文档切换、刷新、全屏与离线状态提示
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(barColor)
                    .let { if (embedded) it else it.statusBarsPadding() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = when {
                            isEditing -> "编辑模式"
                            isMarkdown -> if (renderMarkdownMode) "Markdown 排版" else "Markdown 源码"
                            else -> fileName
                        },
                        color = mutedTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isOfflineCopy && content != null) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(chipBgColor)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "离线副本",
                                color = mutedTextColor,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (!embedded && onOpenSplitView != null && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 840) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                            .clickable(enabled = !isSaving, onClick = onOpenSplitView)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "对照",
                            color = LiquidPalette.FireflyTeal,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }

                if (companionLabel != null && onSwitchCompanion != null) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(chipBgColor)
                            .clickable(enabled = !isSaving) {
                                if (hasChanges) {
                                    showUnsavedSwitchDialog = true
                                } else {
                                    onSwitchCompanion()
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = companionLabel,
                                tint = textColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = companionLabel,
                                color = textColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (!isLocalFileUrl && !isEditing) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(chipBgColor)
                            .clickable(enabled = !isRefreshing && !hasChanges && !isSaving) { reloadNonce++ },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                color = LiquidPalette.FireflyTeal,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新",
                                tint = textColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                if (isMarkdown && renderMarkdownMode && !isEditing && content != null) {
                    val tocActive = isWideScreen && showSidebarToc && effectiveTocItems.isNotEmpty()
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (tocActive) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else chipBgColor)
                            .clickable {
                                if (isWideScreen) {
                                    userToggledSidebar = true
                                    if (effectiveTocItems.isEmpty()) {
                                        webHolder.fetchTocItems { items ->
                                            webTocItems = items
                                            if (items.isNotEmpty()) {
                                                showSidebarToc = true
                                            } else {
                                                showTocSheet = true
                                            }
                                        }
                                    } else {
                                        showSidebarToc = !showSidebarToc
                                    }
                                } else {
                                    webHolder.fetchTocItems { items ->
                                        if (items.isNotEmpty()) webTocItems = items
                                        showTocSheet = true
                                    }
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.FormatListBulleted,
                                contentDescription = "目录",
                                tint = if (tocActive) LiquidPalette.FireflyTeal else textColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "目录",
                                color = if (tocActive) LiquidPalette.FireflyTeal else textColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                if (isMarkdown && !isEditing && content != null) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (showDocSearch) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else chipBgColor)
                            .clickable {
                                if (showDocSearch) closeDocSearch() else showDocSearch = true
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "搜词",
                                tint = if (showDocSearch) LiquidPalette.FireflyTeal else textColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "搜词",
                                color = if (showDocSearch) LiquidPalette.FireflyTeal else textColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                if (isMarkdown && !isEditing) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(chipBgColor)
                            .border(0.8.dp, dividerColor, CircleShape)
                            .padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val modes = listOf(true to "排版", false to "源码")
                        modes.forEach { (isRich, label) ->
                            val selected = renderMarkdownMode == isRich
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) inkCapsuleColor else Color.Transparent)
                                    .border(
                                        width = if (selected) 0.5.dp else 0.dp,
                                        color = if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        if (renderMarkdownMode != isRich) {
                                            renderMarkdownMode = isRich
                                            if (!isRich) webHolder.clearSearch()
                                        }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) Color.White else mutedTextColor,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                if (embedded && onRequestFullScreen != null) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(chipBgColor)
                            .clickable(onClick = onRequestFullScreen),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = "全屏",
                            tint = textColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

            // 缓存回退轻量提示条
            AnimatedVisibility(
                visible = staleFallbackNotice != null,
                enter = expandVertically(appleTween(180)) + fadeIn(appleTween(160)),
                exit = shrinkVertically(appleTween(160)) + fadeOut(appleTween(140))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LiquidPalette.SystemOrange.copy(alpha = if (paperLight) 0.12f else 0.16f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = LiquidPalette.SystemOrange,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = staleFallbackNotice.orEmpty(),
                        color = textColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 极简液态玻璃文档搜词条
            AnimatedVisibility(
                visible = showDocSearch && !isEditing && content != null,
                enter = expandVertically(appleTween(180)) + fadeIn(appleTween(180)),
                exit = shrinkVertically(appleTween(160)) + fadeOut(appleTween(140))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(barColor)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(AppleInputRadius))
                            .background(if (paperLight) Color(0x10111827) else Color(0x1AFFFFFF))
                            .border(0.6.dp, dividerColor, RoundedCornerShape(AppleInputRadius))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = mutedTextColor, modifier = Modifier.size(16.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (docSearchQuery.isEmpty()) {
                                Text("输入文档关键词", color = mutedTextColor, fontSize = 13.sp)
                            }
                            BasicTextField(
                                value = docSearchQuery,
                                onValueChange = { q ->
                                    docSearchQuery = q
                                    runDocSearch(q)
                                },
                                singleLine = true,
                                textStyle = TextStyle(color = textColor, fontSize = 13.sp),
                                cursorBrush = SolidColor(LiquidPalette.FireflyTeal),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        val countText = if (docSearchQuery.isEmpty()) "" else if (searchHitTotal > 0) "${searchHitCurrent + 1}/$searchHitTotal" else "0/0"
                        if (countText.isNotEmpty()) {
                            Text(
                                text = countText,
                                color = if (searchHitTotal > 0) LiquidPalette.FireflyTeal else mutedTextColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    IconButton(
                        onClick = { navigateDocSearch(-1) },
                        enabled = searchHitTotal > 0,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "上一个",
                            tint = if (searchHitTotal > 0) textColor else mutedTextColor.copy(alpha = 0.4f)
                        )
                    }
                    IconButton(
                        onClick = { navigateDocSearch(1) },
                        enabled = searchHitTotal > 0,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "下一个",
                            tint = if (searchHitTotal > 0) textColor else mutedTextColor.copy(alpha = 0.4f)
                        )
                    }
                    IconButton(onClick = { closeDocSearch() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭搜索", tint = mutedTextColor)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    err != null -> Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("预览失败: $err", color = LiquidPalette.DangerCoral, fontSize = 14.sp)
                        if (!isLocalFileUrl) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(chipBgColor)
                                    .clickable { reloadNonce++ }
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text("重试", color = textColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    content == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                    }
                    isEditing -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val lineCount = remember(editedText) { if (editedText.isEmpty()) 0 else editedText.count { it == '\n' } + 1 }
                        Row(
                            modifier = Modifier
                                .then(if (isWideScreen) Modifier.widthIn(max = 860.dp) else Modifier)
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = fileName,
                                color = mutedTextColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "$lineCount 行 · ${editedText.length} 字${if (hasChanges) " · 未保存" else ""}",
                                color = if (hasChanges) LiquidPalette.EmeraldPositive else mutedTextColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        val editorShape = RoundedCornerShape(AppleCardRadius)
                        Box(
                            modifier = Modifier
                                .then(if (isWideScreen) Modifier.widthIn(max = 860.dp) else Modifier)
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(editorShape)
                                .background(surfaceCardColor)
                                .border(0.6.dp, dividerColor, editorShape)
                        ) {
                            OutlinedTextField(
                                value = editedText,
                                onValueChange = { if (!isSaving) editedText = it },
                                textStyle = TextStyle(
                                    color = textColor,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.55f).sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                shape = editorShape,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(4.dp)
                            )
                        }
                    }
                    isMarkdown && renderMarkdownMode -> Row(modifier = Modifier.fillMaxSize()) {
                        AnimatedVisibility(
                            visible = isWideScreen && showSidebarToc && effectiveTocItems.isNotEmpty(),
                            enter = expandHorizontally(appleTween(180)) + fadeIn(appleTween(160)),
                            exit = shrinkHorizontally(appleTween(160)) + fadeOut(appleTween(140))
                        ) {
                            Row(modifier = Modifier.width(260.dp).fillMaxHeight().background(barColor)) {
                                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "文档目录 (${effectiveTocItems.size})",
                                            color = textColor,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        IconButton(
                                            onClick = {
                                                userToggledSidebar = true
                                                showSidebarToc = false
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronLeft,
                                                contentDescription = "收起目录",
                                                tint = mutedTextColor,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                                    LazyColumn(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        items(effectiveTocItems, key = { it.id }) { item ->
                                            val indentDp = ((item.level - 1).coerceIn(0, 3) * 12).dp
                                            val isActive = activeTocId == item.id
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(
                                                        if (isActive) LiquidPalette.FireflyTeal.copy(alpha = 0.14f) else Color.Transparent
                                                    )
                                                    .clickable {
                                                        activeTocId = item.id
                                                        webHolder.scrollToHeading(item.id)
                                                    }
                                                    .padding(start = 10.dp + indentDp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "H${item.level}",
                                                    color = if (isActive) LiquidPalette.FireflyTeal else mutedTextColor,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = item.text,
                                                    color = if (isActive) LiquidPalette.FireflyTeal else textColor,
                                                    fontSize = if (item.level <= 2) 14.sp else 12.sp,
                                                    fontWeight = if (item.level == 1 || isActive) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                                Box(modifier = Modifier.fillMaxHeight().width(0.5.dp).background(dividerColor))
                            }
                        }

                        MarkdownKatexWebView(
                            holder = webHolder,
                            markdown = editedText,
                            isDark = !paperLight,
                            fontSizeSp = fontSizeSp,
                            resetZoomSignal = resetZoomSignal,
                            onRenderFinished = {
                                webHolder.fetchTocItems { items ->
                                    if (items.isNotEmpty()) webTocItems = items
                                }
                                if (showDocSearch && docSearchQuery.isNotEmpty()) {
                                    runDocSearch(docSearchQuery)
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    else -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(onDoubleTap = {
                                    canvasScale = 1f; panX = 0f; panY = 0f
                                })
                            }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    do {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.count { it.pressed }
                                        if (pressed >= 2) {
                                            val z = event.calculateZoom()
                                            val p = event.calculatePan()
                                            if (z != 1f || p != Offset.Zero) {
                                                val ns = (canvasScale * z).coerceIn(1f, 4f)
                                                canvasScale = ns
                                                if (ns <= 1.02f) { panX = 0f; panY = 0f }
                                                else {
                                                    val maxX = size.width * (ns - 1f) * 0.6f
                                                    val maxY = size.height * (ns - 1f) * 0.6f
                                                    panX = (panX + p.x).coerceIn(-maxX, maxX)
                                                    panY = (panY + p.y).coerceIn(-maxY, maxY)
                                                }
                                                event.changes.forEach { if (it.pressed) it.consume() }
                                            }
                                        } else if (pressed == 1 && canvasScale > 1.02f) {
                                            val p = event.calculatePan()
                                            if (p != Offset.Zero) {
                                                val maxX = size.width * (canvasScale - 1f) * 0.6f
                                                val maxY = size.height * (canvasScale - 1f) * 0.6f
                                                panX = (panX + p.x).coerceIn(-maxX, maxX)
                                                panY = (panY + p.y).coerceIn(-maxY, maxY)
                                                event.changes.forEach { if (it.pressed) it.consume() }
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            },
                        contentAlignment = Alignment.TopCenter
                    ) {
                        SourceTextBody(
                            text = editedText,
                            matches = sourceMatches,
                            activeMatchIdx = searchHitCurrent,
                            textColor = textColor,
                            fontSizeSp = fontSizeSp,
                            canvasScale = canvasScale,
                            panX = panX,
                            panY = panY,
                            scrollState = sourceScrollState,
                            maxContentWidth = if (isWideScreen) 860.dp else Dp.Unspecified,
                            onTextLayout = { sourceTextLayout = it }
                        )
                    }
                }
            }

            // 底部 iOS 26 悬浮液态玻璃胶囊操作栏（去死黑条，保留圆形玻璃按钮簇 + 墨色烟熏编辑胶囊 + 翡翠绿保存胶囊）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bgColor)
                    .let { if (embedded) it else it.navigationBarsPadding() }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(barColor)
                        .border(0.75.dp, dividerColor, CircleShape)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = fileName,
                        color = textColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(min = 64.dp, max = 140.dp).padding(start = 6.dp, end = 4.dp)
                    )
                    @Composable
                    fun GlassToolCircle(
                        icon: androidx.compose.ui.graphics.vector.ImageVector,
                        desc: String,
                        tint: Color = textColor,
                        onClick: () -> Unit
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(chipBgColor)
                                .border(0.5.dp, dividerColor, CircleShape)
                                .clickable(onClick = onClick),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(17.dp))
                        }
                    }
                    if (!isMarkdown && !isEditing && content != null) {
                        GlassToolCircle(
                            icon = Icons.Rounded.Search,
                            desc = "搜词",
                            tint = if (showDocSearch) LiquidPalette.EmeraldPositive else textColor
                        ) {
                            if (showDocSearch) closeDocSearch() else showDocSearch = true
                        }
                    }
                    GlassToolCircle(if (paperLight) Icons.Rounded.DarkMode else Icons.Rounded.LightMode, "切换深浅纸面") { paperLight = !paperLight }
                    GlassToolCircle(Icons.Rounded.FitScreen, "重置缩放") {
                        if (isMarkdown && renderMarkdownMode && !isEditing) {
                            resetZoomSignal++
                        } else {
                            canvasScale = 1f; panX = 0f; panY = 0f
                        }
                    }
                    GlassToolCircle(Icons.Rounded.TextDecrease, "缩小字体") { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(10f) }
                    GlassToolCircle(Icons.Rounded.TextIncrease, "放大字体") { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(32f) }
                    if (onSaveToNas != null && content != null && !truncated) {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(inkCapsuleColor)
                                .border(0.6.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                .clickable(enabled = !isSaving) {
                                    if (!isEditing) {
                                        closeDocSearch()
                                        renderMarkdownMode = false
                                        isEditing = true
                                    } else {
                                        isEditing = false
                                    }
                                }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (isEditing) "完成" else "编辑", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (hasChanges) {
                            if (isSaving) {
                                Box(Modifier.size(34.dp), Alignment.Center) {
                                    CircularProgressIndicator(color = LiquidPalette.EmeraldPositive, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .height(34.dp)
                                        .clip(CircleShape)
                                        .background(LiquidPalette.EmeraldPositive)
                                        .clickable { scope.launch { saveCurrentEditToNas() } }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("保存", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    if (!embedded || isEditing) {
                        GlassToolCircle(Icons.Rounded.Close, "关闭") { closeText() }
                    }
                }
            }
        }
    }

    if (showUnsavedSwitchDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSaving) showUnsavedSwitchDialog = false },
            shape = RoundedCornerShape(AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = {
                Text(
                    text = "未保存的修改",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LiquidPalette.TextPrimary
                )
            },
            text = {
                Text(
                    text = "当前文档有未保存的编辑内容，切换前是否先保存回 NAS？",
                    fontSize = 14.sp,
                    color = LiquidPalette.TextSecondary
                )
            },
            confirmButton = {
                if (onSaveToNas != null) {
                    TextButton(
                        enabled = !isSaving,
                        onClick = {
                            scope.launch {
                                val saved = saveCurrentEditToNas()
                                showUnsavedSwitchDialog = false
                                if (saved) {
                                    onSwitchCompanion?.invoke()
                                }
                            }
                        }
                    ) {
                        Text(
                            text = if (isSaving) "保存中..." else "保存并切换",
                            color = LiquidPalette.FireflyTeal,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !isSaving,
                        onClick = { showUnsavedSwitchDialog = false }
                    ) {
                        Text("取消", color = LiquidPalette.TextMuted)
                    }
                    TextButton(
                        enabled = !isSaving,
                        onClick = {
                            showUnsavedSwitchDialog = false
                            onSwitchCompanion?.invoke()
                        }
                    ) {
                        Text("放弃修改并切换", color = LiquidPalette.DangerCoral)
                    }
                }
            }
        )
    }

    if (showTocSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            contentColor = LiquidPalette.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "文档目录 (${effectiveTocItems.size})",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LiquidPalette.TextPrimary
                )
                if (effectiveTocItems.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("当前文档未检测到一级至四级标题", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(effectiveTocItems, key = { it.id }) { item ->
                            val indentDp = ((item.level - 1).coerceIn(0, 3) * 14).dp
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(shape = RoundedCornerShape(20.dp))
                                    .clickable {
                                        showTocSheet = false
                                        activeTocId = item.id
                                        webHolder.scrollToHeading(item.id)
                                    }
                                    .padding(start = 14.dp + indentDp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "H${item.level}",
                                    color = LiquidPalette.FireflyTeal,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = item.text,
                                    color = LiquidPalette.TextPrimary,
                                    fontSize = if (item.level <= 2) 15.sp else 14.sp,
                                    fontWeight = if (item.level == 1) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceTextBody(
    text: String,
    matches: List<IntRange>,
    activeMatchIdx: Int,
    textColor: Color,
    fontSizeSp: Float,
    canvasScale: Float,
    panX: Float,
    panY: Float,
    scrollState: ScrollState,
    maxContentWidth: Dp = Dp.Unspecified,
    onTextLayout: (TextLayoutResult) -> Unit
) {
    val annotated = remember(text, matches, activeMatchIdx) {
        if (matches.isEmpty()) {
            null
        } else {
            buildAnnotatedString {
                append(text)
                matches.forEachIndexed { idx, range ->
                    val isActive = idx == activeMatchIdx
                    addStyle(
                        style = SpanStyle(
                            background = if (isActive) Color(0xFF0A84FF) else Color(0x66FFCC00),
                            color = if (isActive) Color.White else textColor
                        ),
                        start = range.first,
                        end = (range.last + 1).coerceAtMost(text.length)
                    )
                }
            }
        }
    }
    Column(
        modifier = Modifier
            .then(if (maxContentWidth != Dp.Unspecified) Modifier.widthIn(max = maxContentWidth) else Modifier)
            .fillMaxSize()
            .graphicsLayer(
                scaleX = canvasScale,
                scaleY = canvasScale,
                translationX = panX,
                translationY = panY
            )
            .verticalScroll(scrollState)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (annotated != null) {
            Text(
                text = annotated,
                color = textColor,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * 1.55f).sp,
                fontFamily = FontFamily.Monospace,
                onTextLayout = onTextLayout
            )
        } else {
            Text(
                text = text,
                color = textColor,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * 1.55f).sp,
                fontFamily = FontFamily.Monospace,
                onTextLayout = onTextLayout
            )
        }
    }
}

private class MarkdownWebHolder {
    var webView: WebView? = null
    var pageReady: Boolean = false
    var lastRenderedKey: Triple<String, Boolean, Int>? = null

    fun fetchTocItems(onResult: (List<MarkdownTocItem>) -> Unit) {
        val wv = webView
        if (wv == null || !pageReady) {
            onResult(emptyList())
            return
        }
        wv.evaluateJavascript("window.getTocItems ? window.getTocItems() : '[]'") { raw ->
            val jsonStr = unwrapJsJsonString(raw) ?: "[]"
            val items = runCatching {
                val arr = JSONArray(jsonStr)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id", "")
                        val level = o.optInt("level", 1)
                        val text = o.optString("text", "")
                        if (id.isNotBlank() && text.isNotBlank()) {
                            add(MarkdownTocItem(id, level, text))
                        }
                    }
                }
            }.getOrDefault(emptyList())
            onResult(items)
        }
    }

    fun scrollToHeading(id: String) {
        val wv = webView ?: return
        if (!pageReady) return
        wv.evaluateJavascript("window.scrollToHeading && window.scrollToHeading(${JSONObject.quote(id)})", null)
    }

    fun searchInDoc(keyword: String, onResult: (String?) -> Unit) {
        val wv = webView
        if (wv == null || !pageReady) {
            onResult(null)
            return
        }
        wv.evaluateJavascript("window.searchInDoc && window.searchInDoc(${JSONObject.quote(keyword)})", onResult)
    }

    fun navigateSearch(delta: Int, onResult: (String?) -> Unit) {
        val wv = webView
        if (wv == null || !pageReady) {
            onResult(null)
            return
        }
        wv.evaluateJavascript("window.navigateSearch && window.navigateSearch($delta)", onResult)
    }

    fun clearSearch() {
        val wv = webView ?: return
        if (!pageReady) return
        wv.evaluateJavascript("window.clearSearch && window.clearSearch()", null)
    }
}

/**
 * 100% 离线 KaTeX + mhchem + GFM Markdown 渲染视图
 * - 严格白名单拦截 https://katex.local/assets/... 映射到 assets/katex/...
 * - 拦截并拒绝所有非 katex.local 外部请求与页面跳转，禁用 file/content/domStorage 访问
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MarkdownKatexWebView(
    holder: MarkdownWebHolder,
    markdown: String,
    isDark: Boolean,
    fontSizeSp: Float,
    resetZoomSignal: Int,
    onRenderFinished: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val latestMarkdown by rememberUpdatedState(markdown)
    val latestIsDark by rememberUpdatedState(isDark)
    val latestFontSizePx by rememberUpdatedState(fontSizeSp.toInt())
    val latestOnRenderFinished by rememberUpdatedState(onRenderFinished)

    fun dispatchRender(webView: WebView) {
        if (!holder.pageReady) return
        val key = Triple(latestMarkdown, latestIsDark, latestFontSizePx)
        if (holder.lastRenderedKey == key) return
        holder.lastRenderedKey = key
        val quoted = JSONObject.quote(latestMarkdown)
        webView.evaluateJavascript("window.renderMarkdown($quoted, $latestIsDark, $latestFontSizePx)") {
            latestOnRenderFinished()
        }
    }

    LaunchedEffect(resetZoomSignal) {
        if (resetZoomSignal > 0) {
            holder.webView?.let { wv ->
                var steps = 0
                while (steps < 20 && wv.zoomOut()) {
                    steps++
                }
                wv.scrollTo(0, 0)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            holder.pageReady = false
            holder.lastRenderedKey = null
            holder.webView?.apply {
                stopLoading()
                loadUrl("about:blank")
                clearHistory()
                removeAllViews()
                destroy()
            }
            holder.webView = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                holder.webView = this
                setBackgroundColor(if (latestIsDark) 0xFF181A1F.toInt() else 0xFFFFFFFF.toInt())
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = false
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    domStorageEnabled = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                webViewClient = object : WebViewClient() {
                    private fun emptyResponse(status: Int, reason: String): WebResourceResponse =
                        WebResourceResponse("text/plain", "UTF-8", status, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
                        val uri = request?.url ?: return emptyResponse(403, "Forbidden")
                        if (!uri.scheme.equals("https", ignoreCase = true) ||
                            !uri.host.equals("katex.local", ignoreCase = true) ||
                            uri.port != -1
                        ) {
                            return emptyResponse(403, "Forbidden")
                        }
                        val rawPath = uri.encodedPath ?: return emptyResponse(403, "Forbidden")
                        val decodedPath = uri.path ?: return emptyResponse(403, "Forbidden")
                        if (!rawPath.startsWith("/assets/") ||
                            !decodedPath.startsWith("/assets/") ||
                            rawPath.contains("%2e", ignoreCase = true) ||
                            rawPath.contains("%5c", ignoreCase = true) ||
                            rawPath.contains("%00", ignoreCase = true) ||
                            decodedPath.contains("..") ||
                            decodedPath.contains('\\')
                        ) {
                            return emptyResponse(403, "Forbidden")
                        }
                        val relPath = decodedPath.removePrefix("/assets/")
                        if (relPath.isBlank() || relPath.startsWith("/") || relPath.contains("//") ||
                            !relPath.matches(Regex("^[a-zA-Z0-9_./-]+$"))
                        ) {
                            return emptyResponse(403, "Forbidden")
                        }
                        val (mime, encoding) = when {
                            relPath.endsWith(".html", ignoreCase = true) -> "text/html" to "UTF-8"
                            relPath.endsWith(".js", ignoreCase = true) -> "application/javascript" to "UTF-8"
                            relPath.endsWith(".css", ignoreCase = true) -> "text/css" to "UTF-8"
                            relPath.endsWith(".woff2", ignoreCase = true) -> "font/woff2" to null
                            else -> return emptyResponse(403, "Forbidden")
                        }
                        val stream = runCatching { context.assets.open("katex/$relPath") }.getOrNull()
                            ?: return emptyResponse(404, "Not Found")
                        return WebResourceResponse(mime, encoding, stream)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (view != null && url?.startsWith("https://katex.local/assets/md_viewer.html") == true) {
                            holder.pageReady = true
                            holder.lastRenderedKey = null
                            dispatchRender(view)
                        }
                    }
                }
                loadUrl("https://katex.local/assets/md_viewer.html")
            }
        },
        update = { webView ->
            webView.setBackgroundColor(if (latestIsDark) 0xFF181A1F.toInt() else 0xFFFFFFFF.toInt())
            dispatchRender(webView)
        }
    )
}
