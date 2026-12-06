package io.github.auconputer.app.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class PreviewKind { IMAGE, TEXT, VIDEO, AUDIO, PDF, OFFICE, DOC_EXTERNAL, OTHER }

fun detectPreviewKind(name: String): PreviewKind {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic" -> PreviewKind.IMAGE
        "txt", "md", "json", "yaml", "yml", "xml", "log", "sh", "py", "kt", "java",
        "js", "ts", "c", "cpp", "h", "hpp", "ini", "conf", "csv", "properties", "bat", "ps1" -> PreviewKind.TEXT
        "mp4", "mkv", "mov", "webm", "avi", "flv", "m4v", "ts" -> PreviewKind.VIDEO
        "mp3", "flac", "wav", "aac", "ogg", "m4a" -> PreviewKind.AUDIO
        "pdf" -> PreviewKind.PDF
        "docx", "xlsx", "pptx" -> PreviewKind.OFFICE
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

    // 每次停在当前页时，自动静默预加载前后各 2 张 1600px 高清图，滑切 0ms 瞬出
    LaunchedEffect(pagerState.currentPage, photos) {
        val loader = context.imageLoader
        val cur = pagerState.currentPage
        val neighborIndices = listOf(cur + 1, cur - 1, cur + 2, cur - 2)
            .filter { it in photos.indices }
        neighborIndices.forEach { idx ->
            val targetUrl = photos[idx].previewUrl
            if (targetUrl.isNotBlank()) {
                val req = ImageRequest.Builder(context)
                    .data(targetUrl)
                    .size(1600, 1600)
                    .precision(Precision.INEXACT)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .allowRgb565(true)
                    .build()
                loader.enqueue(req)
            }
        }
    }

    val currentPhoto = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]
    val isOriginalLoaded = originalUrlMap.containsKey(currentPhoto.fullPath)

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

                    // 顶层：1600px 高清流（或用户主动点的无损原图），加载好瞬间无缝覆盖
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
                            append(" · ${if (isOriginalLoaded) "无损原图" else "极速高清"}")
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
 * 全屏液态玻璃文本 / Markdown / 代码阅读器
 */
@Composable
fun TextPreviewDialog(
    fileName: String,
    fileUrl: String,
    onDismiss: () -> Unit
) {
    var content by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(fileUrl) {
        withContext(Dispatchers.IO) {
            runCatching {
                val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
                val req = Request.Builder().url(fileUrl).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val maxBytes = 512 * 1024
                    if (bytes.size > maxBytes) {
                        String(bytes, 0, maxBytes, Charsets.UTF_8) + "\n\n... (文件超过 512KB，已截断预览，请下载查看完整内容)"
                    } else {
                        String(bytes, Charsets.UTF_8)
                    }
                }
            }.onSuccess { content = it }.onFailure { err = it.message ?: "读取失败" }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xEE060A14))
                .padding(14.dp)
        ) {
            LiquidGlassCard(modifier = Modifier.fillMaxSize(), contentPadding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = fileName,
                        color = LiquidPalette.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextPrimary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    err != null -> Text("⚠️ 预览失败: $err", color = LiquidPalette.DangerCoral, fontSize = 13.sp)
                    content == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                    }
                    else -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = content ?: "",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}
