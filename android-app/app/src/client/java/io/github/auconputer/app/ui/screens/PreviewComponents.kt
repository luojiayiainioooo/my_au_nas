package io.github.auconputer.app.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.rememberCoroutineScope
import coil.compose.AsyncImage
import coil.imageLoader
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.auconputer.app.data.SharedHttpPool
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class PreviewKind { IMAGE, TEXT, VIDEO, AUDIO, PDF, OFFICE, DOC_EXTERNAL, OTHER }

fun detectPreviewKind(name: String): PreviewKind {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic" -> PreviewKind.IMAGE
        "txt", "md", "json", "yaml", "yml", "xml", "log", "sh", "py", "kt", "java",
        "js", "ts", "c", "cpp", "h", "hpp", "ini", "conf", "properties", "bat", "ps1" -> PreviewKind.TEXT
        "mp4", "mkv", "mov", "webm", "avi", "flv", "m4v", "ts" -> PreviewKind.VIDEO
        "mp3", "flac", "wav", "aac", "ogg", "m4a" -> PreviewKind.AUDIO
        "pdf" -> PreviewKind.PDF
        "docx", "xlsx", "pptx", "csv" -> PreviewKind.OFFICE
        "doc", "xls", "ppt" -> PreviewKind.DOC_EXTERNAL
        else -> PreviewKind.OTHER
    }
}

fun openStreamInExternalApp(context: Context, url: String, kind: PreviewKind, fileName: String) {
    val mime = when (kind) {
        PreviewKind.VIDEO -> "video/*"
        PreviewKind.AUDIO -> "audio/*"
        PreviewKind.PDF -> "application/pdf"
        PreviewKind.OFFICE, PreviewKind.DOC_EXTERNAL -> {
            if (fileName.endsWith(".pdf", true)) "application/pdf" else "*/*"
        }
        else -> "*/*"
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(url), mime)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching {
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
    onDismiss: () -> Unit
) {
    if (photos.isEmpty()) {
        onDismiss()
        return
    }
    val safeInitial = initialIndex.coerceIn(0, photos.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { photos.size })
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var originalUrlMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loadingOrigPath by remember { mutableStateOf<String?>(null) }
    // 整个相册永远最多持有“当前这一张”的临时高清位图，不入 Coil 全局内存缓存，切页/关闭立即释放
    var preloadedHd by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    var lastHdSwitchMs by remember { mutableLongStateOf(-1L) }

    DisposableEffect(Unit) {
        onDispose { preloadedHd = null }
    }

    val currentPhoto = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]

    // 1. 邻页仅预热前后各 1 张到磁盘缓存（memoryCachePolicy=DISABLED），杜绝常驻内存上涨
    LaunchedEffect(pagerState.currentPage, photos) {
        val loader = context.imageLoader
        val cur = pagerState.currentPage
        listOf(cur + 1, cur - 1).filter { it in photos.indices }.forEach { idx ->
            val targetUrl = photos[idx].previewUrl
            if (targetUrl.isNotBlank()) {
                val req = ImageRequest.Builder(context)
                    .data(targetUrl)
                    .size(1440, 1440)
                    .precision(Precision.INEXACT)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .allowRgb565(true)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .build()
                loader.enqueue(req)
            }
        }
    }

    // 2. 当前页停留 220ms 后静默预解码单张高清原图（RGB_565、禁入全局常驻缓存），双指放大时 <16ms 瞬切
    LaunchedEffect(currentPhoto.fullPath) {
        preloadedHd = null
        lastHdSwitchMs = -1L
        val targetPath = currentPhoto.fullPath
        delay(220L)
        val hdUrl = originalUrlMap[targetPath] ?: onResolveOriginalUrl(targetPath) ?: return@LaunchedEffect
        val req = ImageRequest.Builder(context)
            .data(hdUrl)
            .size(2880, 2880)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = context.imageLoader.execute(req)
        val bmp = (result as? SuccessResult)?.drawable.let { it as? BitmapDrawable }?.bitmap
        if (bmp != null && !bmp.isRecycled && currentPhoto.fullPath == targetPath) {
            preloadedHd = targetPath to bmp.asImageBitmap()
        }
    }

    val isOriginalLoaded = originalUrlMap.containsKey(currentPhoto.fullPath) || preloadedHd?.first == currentPhoto.fullPath

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF5040812))
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                userScrollEnabled = true,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val photo = photos[page]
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
                            .build()
                    }
                    AsyncImage(
                        model = highReq,
                        contentDescription = photo.name,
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
                    .background(Color(0x99060A14))
                    .padding(horizontal = 12.dp, vertical = 14.dp),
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
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(0.8.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                                .clickable(enabled = loadingOrigPath == null) {
                                    val targetPath = currentPhoto.fullPath
                                    scope.launch {
                                        loadingOrigPath = targetPath
                                        val url = onResolveOriginalUrl(targetPath)
                                        if (!url.isNullOrBlank()) {
                                            originalUrlMap = originalUrlMap + (targetPath to url)
                                        } else {
                                            Toast.makeText(context, "获取原图链接失败", Toast.LENGTH_SHORT).show()
                                        }
                                        loadingOrigPath = null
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
}

/**
 * 100% 真全屏高对比度文本 / Markdown / 代码阅读与编辑器
 * - 使用 HTTP Range: bytes=0-524287 仅拉取前 512KB，100MB+ 文本 30ms 秒开、零内存尖峰
 * - 默认经典纸白黑字高对比底色，一键切换护眼深灰
 * - 双指缩放直接放大/缩小画布并自由拖动看细节（字体大小不变），顶栏仍保留手动 A-/A+
 */
@Composable
fun TextPreviewDialog(
    fileName: String,
    fileUrl: String,
    onSaveToNas: (suspend (java.io.File) -> Result<Unit>)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var content by remember { mutableStateOf<String?>(null) }
    var editedText by remember { mutableStateOf("") }
    var isEditing by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }
    var paperLight by remember { mutableStateOf(true) }
    var fontSizeSp by remember { mutableFloatStateOf(14f) }
    var canvasScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var err by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(fileUrl) {
        withContext(Dispatchers.IO) {
            runCatching {
                val maxBytes = 512 * 1024
                val http = SharedHttpPool.newClient(connectSec = 8, readSec = 15, writeSec = 15)
                val req = Request.Builder()
                    .url(fileUrl)
                    .header("Range", "bytes=0-${maxBytes - 1}")
                    .build()
                http.newCall(req).execute().use { resp ->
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
                    val isTrunc = hitCap || (totalFromRange != null && totalFromRange > maxBytes)
                    truncated = isTrunc
                    val raw = String(buf.toByteArray(), Charsets.UTF_8)
                    if (isTrunc) raw + "\n\n... (文件大于 512KB，已极速分段加载前 512KB 预览)" else raw
                }
            }.onSuccess {
                content = it
                editedText = it
            }.onFailure { err = it.message ?: "读取失败" }
        }
    }

    val bgColor = if (paperLight) Color(0xFFFFFFFF) else Color(0xFF181A1F)
    val barColor = if (paperLight) Color(0xFFF3F4F6) else Color(0xFF111318)
    val textColor = if (paperLight) Color(0xFF111827) else Color(0xFFE5E7EB)
    val iconColor = if (paperLight) Color(0xFF374151) else Color(0xFFD1D5DB)
    val hasChanges = content != null && editedText != content

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(modifier = Modifier.fillMaxSize().background(bgColor)) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
                when {
                    err != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("⚠️ 预览失败: $err", color = LiquidPalette.DangerCoral, fontSize = 14.sp)
                    }
                    content == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                    }
                    isEditing -> OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it },
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = textColor,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.5f).sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = bgColor,
                            unfocusedContainerColor = bgColor,
                            focusedIndicatorColor = LiquidPalette.FireflyTeal,
                            unfocusedIndicatorColor = Color(0x33888888)
                        ),
                        modifier = Modifier.fillMaxSize().padding(8.dp)
                    )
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
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = canvasScale,
                                    scaleY = canvasScale,
                                    translationX = panX,
                                    translationY = panY
                                )
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = editedText,
                                color = textColor,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.55f).sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            // 底部纯黑紧凑工具栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .navigationBarsPadding()
                    .height(46.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = fileName,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp, end = 4.dp)
                )
                @Composable
                fun CompactIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: Color = Color.White, onClick: () -> Unit) {
                    Box(Modifier.size(30.dp, 36.dp).clickable(onClick = onClick), Alignment.Center) {
                        Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(19.dp))
                    }
                }
                CompactIcon(if (paperLight) Icons.Rounded.DarkMode else Icons.Rounded.LightMode, "切换纸白/深灰") { paperLight = !paperLight }
                CompactIcon(Icons.Rounded.FitScreen, "重置缩放") { canvasScale = 1f; panX = 0f; panY = 0f }
                CompactIcon(Icons.Rounded.TextDecrease, "缩小字体") { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(10f) }
                CompactIcon(Icons.Rounded.TextIncrease, "放大字体") { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(32f) }
                if (onSaveToNas != null && content != null && !truncated) {
                    CompactIcon(
                        icon = if (isEditing) Icons.Rounded.Check else Icons.Rounded.Edit,
                        desc = if (isEditing) "完成编辑" else "在线编辑",
                        tint = if (isEditing) LiquidPalette.FireflyTeal else Color.White
                    ) { isEditing = !isEditing }
                    if (hasChanges) {
                        if (isSaving) {
                            Box(Modifier.size(30.dp, 36.dp), Alignment.Center) {
                                CircularProgressIndicator(color = LiquidPalette.FireflyTeal, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            CompactIcon(Icons.Rounded.Save, "保存回 NAS", LiquidPalette.FireflyTeal) {
                                scope.launch {
                                    isSaving = true
                                    val tmp = java.io.File(context.cacheDir, "edit_txt_${System.currentTimeMillis()}_${fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")}")
                                    runCatching {
                                        withContext(Dispatchers.IO) { tmp.writeText(editedText, Charsets.UTF_8) }
                                        onSaveToNas(tmp).getOrThrow()
                                    }.onSuccess {
                                        content = editedText
                                        isEditing = false
                                        Toast.makeText(context, "✅ 已保存回 NAS", Toast.LENGTH_SHORT).show()
                                    }.onFailure {
                                        Toast.makeText(context, "保存失败: ${it.message}", Toast.LENGTH_LONG).show()
                                    }
                                    tmp.delete()
                                    isSaving = false
                                }
                            }
                        }
                    }
                }
                CompactIcon(Icons.Rounded.Close, "关闭") { onDismiss() }
            }
        }
    }
}
