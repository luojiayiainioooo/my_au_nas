package io.github.auconputer.app.ui.screens

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PdfDispatcher = Dispatchers.IO.limitedParallelism(1)
private val PaperBg = Color(0xFFF3F4F6)
private val PaperBar = Color(0xFFFFFFFF)
private val PaperInk = Color(0xFF111827)
private val DarkBg = Color(0xFF121418)
private val DarkBar = Color(0xFF1B1F26)
private val DarkInk = Color(0xFFE5E7EB)
private val PagePlaceholder = Color(0xFFDDE1E7)

private class PdfHolder {
    var pfd by mutableStateOf<ParcelFileDescriptor?>(null)
    var renderer by mutableStateOf<PdfRenderer?>(null)
    fun close() {
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
        renderer = null
        pfd = null
    }
}

private class ZoomState {
    var scale by mutableFloatStateOf(1f)
    var dx by mutableFloatStateOf(0f)
    var dy by mutableFloatStateOf(0f)
    fun reset() { scale = 1f; dx = 0f; dy = 0f }
    fun apply(zoomChange: Float, pan: Offset, size: IntSize) {
        scale = (scale * zoomChange).coerceIn(1f, 4f)
        if (scale <= 1.02f) { dx = 0f; dy = 0f; return }
        val mx = size.width * (scale - 1f) / 2f
        val my = size.height * (scale - 1f) / 2f
        dx = (dx + pan.x).coerceIn(-mx, mx)
        dy = (dy + pan.y).coerceIn(-my, my)
    }
}

@Composable
fun PdfPreviewDialog(
    fileName: String,
    fileUrl: String,
    onDownload: () -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val holder = remember { PdfHolder() }
    val zoom = remember { ZoomState() }
    var dark by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var error by remember { mutableStateOf<String?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    val ink = if (dark) DarkInk else PaperInk

    DisposableEffect(Unit) { onDispose { holder.close() } }

    LaunchedEffect(fileUrl) {
        progress = 0f
        runCatching {
            val file = withContext(Dispatchers.IO) {
                OfficeDocumentCodec.fetchFileMultiThread(context, fileUrl, fileName) { progress = it }
            }
            val pfd = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            holder.pfd = pfd
            val renderer = withContext(PdfDispatcher) { PdfRenderer(pfd) }
            holder.renderer = renderer
            pageCount = renderer.pageCount
        }.onFailure { error = it.message ?: "PDF 加载失败" }
        progress = 1f
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(if (dark) DarkBg else PaperBg)) {
            Column(Modifier.fillMaxSize()) {
                val renderer = holder.renderer
                Box(Modifier.fillMaxWidth().weight(1f).statusBarsPadding()) {
                    when {
                        error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(error.orEmpty(), color = ink, fontSize = 13.sp)
                        }
                        renderer == null -> Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                color = LiquidPalette.FireflyTeal,
                                trackColor = ink.copy(alpha = 0.15f),
                                modifier = Modifier.fillMaxWidth(0.7f).height(4.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (progress in 0f..1f) "正在下载 ${(progress * 100).toInt()}%" else "准备中…",
                                color = ink.copy(alpha = 0.8f), fontSize = 13.sp,
                            )
                        }
                        else -> PdfCanvas(renderer, pageCount, zoom, dark, Modifier.fillMaxSize())
                    }
                }

                // 底部纯黑工具栏（避开顶部状态栏，单手顺手操作）
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.Black)
                        .navigationBarsPadding()
                        .height(48.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PDF", color = LiquidPalette.FireflyTeal, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    if (pageCount > 0) {
                        Text("$pageCount 页", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        fileName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    BarIcon(if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        if (dark) "纸质模式" else "护眼暗色", Color.White) { dark = !dark }
                    BarIcon(Icons.Rounded.FitScreen, "适应屏幕", Color.White) { zoom.reset() }
                    BarIcon(Icons.AutoMirrored.Rounded.OpenInNew, "外部打开", Color.White, onOpenExternal)
                    BarIcon(Icons.Rounded.Download, "下载", Color.White, onDownload)
                    BarIcon(Icons.Rounded.Close, "关闭", Color.White, onDismiss)
                }
            }
        }
    }
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(30.dp, 36.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PdfCanvas(
    renderer: PdfRenderer,
    pageCount: Int,
    zoom: ZoomState,
    dark: Boolean,
    modifier: Modifier,
) {
    Box(
        modifier
            .pointerInput(zoom) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            zoom.apply(event.calculateZoom(), event.calculatePan(), size)
                            event.changes.forEach { it.consume() }
                        } else if (pressed.size == 1 && zoom.scale > 1.02f) {
                            zoom.apply(1f, event.calculatePan(), size)
                            pressed.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = { zoom.reset() }) },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.dx
                translationY = zoom.dy
            },
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pageCount) { index ->
                PdfPageImage(renderer, index, zoom.scale > 1.35f, dark, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun PdfPageImage(
    renderer: PdfRenderer,
    index: Int,
    highRes: Boolean,
    dark: Boolean,
    modifier: Modifier,
) {
    var bitmap by remember(index, highRes) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(renderer, index, highRes) {
        bitmap = withContext(PdfDispatcher) { renderPage(renderer, index, highRes) }
    }
    val bmp = bitmap
    DisposableEffect(bmp) { onDispose { bmp?.recycle() } }
    val ratio = if (bmp != null) bmp.width.toFloat() / bmp.height.toFloat() else 0.707f
    Box(
        modifier.aspectRatio(ratio).background(
            if (bmp == null) (if (dark) Color(0xFF262B33) else PagePlaceholder) else Color.White
        ),
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "第 ${index + 1} 页",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

private fun renderPage(renderer: PdfRenderer, index: Int, highRes: Boolean): Bitmap {
    val page = renderer.openPage(index)
    return try {
        val target = if (highRes) 2200 else 1200
        val height = (target * page.height.toFloat() / page.width.toFloat()).toInt().coerceAtLeast(1)
        Bitmap.createBitmap(target, height, Bitmap.Config.ARGB_8888).also { bmp ->
            bmp.eraseColor(android.graphics.Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    } finally {
        page.close()
    }
}
