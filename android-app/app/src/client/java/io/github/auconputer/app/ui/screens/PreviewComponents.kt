package io.github.auconputer.app.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

/**
 * 全屏液态玻璃图片缩放预览器
 */
@Composable
fun ImagePreviewDialog(
    fileName: String,
    imageUrl: String,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xEE040812))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = nextScale
                            offset = if (nextScale > 1f) offset + pan else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val previewContext = LocalContext.current
                val fullImageReq = remember(imageUrl) {
                    ImageRequest.Builder(previewContext)
                        .data(imageUrl)
                        .size(2048, 2048)
                        .precision(Precision.INEXACT)
                        .bitmapConfig(Bitmap.Config.RGB_565)
                        .allowRgb565(true)
                        .build()
                }
                SubcomposeAsyncImage(
                    model = fullImageReq,
                    contentDescription = fileName,
                    contentScale = ContentScale.Fit,
                    loading = { CircularProgressIndicator(color = LiquidPalette.FireflyTeal) },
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0x88060A14))
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = fileName,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 6.dp)
                )
                Row {
                    IconButton(onClick = onDownload) {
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
