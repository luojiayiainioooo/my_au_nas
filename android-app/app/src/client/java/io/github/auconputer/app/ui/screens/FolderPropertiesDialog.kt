package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.CategoryStat
import io.github.auconputer.app.data.ExtCount
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.PathStatsResult
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import java.util.Locale

private val IMG_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "raw", "dng", "svg", "cr2", "cr3", "nef", "arw", "raf")
private val VID_EXTS = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "flv", "wmv", "ts", "3gp", "rmvb")
private val AUD_EXTS = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "opus", "wma", "ape")
private val DOC_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "json", "xml", "epub")
private val ARC_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "apk", "iso")

private suspend fun fallbackStatsViaOpenList(
    client: OpenListClient,
    host: String,
    config: ServerConfig,
    targetPath: String,
    targetName: String,
    isDir: Boolean
): PathStatsResult {
    var totalSize = 0L
    var fileCount = 0
    var dirCount = 0
    var imgC = 0; var imgS = 0L
    var vidC = 0; var vidS = 0L
    var audC = 0; var audS = 0L
    var docC = 0; var docS = 0L
    var arcC = 0; var arcS = 0L
    var othC = 0; var othS = 0L
    val extMap = mutableMapOf<String, Int>()

    suspend fun walk(dir: String, depth: Int) {
        if (depth > 8) return
        val items = client.listDir(host, config.nasPort, config.nasUsername, config.nasPassword, dir).getOrElse { return }
        for (it in items) {
            if (it.isDir) {
                if (dir == "/" && it.name == ".Trash") continue
                dirCount++
                val next = if (dir == "/") "/${it.name}" else "${dir.trimEnd('/')}/${it.name}"
                walk(next, depth + 1)
            } else {
                fileCount++
                totalSize += it.size
                val ext = it.name.substringAfterLast('.', "").lowercase(Locale.US)
                val extKey = ext.ifBlank { "其他" }
                extMap[extKey] = (extMap[extKey] ?: 0) + 1
                when (ext) {
                    in IMG_EXTS -> { imgC++; imgS += it.size }
                    in VID_EXTS -> { vidC++; vidS += it.size }
                    in AUD_EXTS -> { audC++; audS += it.size }
                    in DOC_EXTS -> { docC++; docS += it.size }
                    in ARC_EXTS -> { arcC++; arcS += it.size }
                    else -> { othC++; othS += it.size }
                }
            }
        }
    }

    if (isDir) {
        walk(targetPath, 0)
    }
    val top = extMap.entries.sortedByDescending { it.value }.take(8).map { ExtCount(it.key, it.value) }
    return PathStatsResult(
        path = targetPath,
        name = targetName,
        isDir = isDir,
        totalSize = totalSize,
        fileCount = fileCount,
        dirCount = dirCount,
        modified = "",
        image = CategoryStat(imgC, imgS),
        video = CategoryStat(vidC, vidS),
        audio = CategoryStat(audC, audS),
        doc = CategoryStat(docC, docS),
        archive = CategoryStat(arcC, arcS),
        other = CategoryStat(othC, othS),
        topExts = top
    )
}

/**
 * 文件夹 / 文件属性详情弹窗：展示总大小、文件数、子目录数及图片/视频/音频/文档/压缩包分类统计
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderPropertiesDialog(
    targetPath: String,
    targetName: String,
    isDir: Boolean,
    activeHost: String,
    config: ServerConfig,
    hubClient: HomeHubClient,
    openListClient: OpenListClient,
    allowCopy: Boolean = true,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var stats by remember { mutableStateOf<PathStatsResult?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(targetPath, activeHost) {
        loading = true
        errorMsg = null
        val hubRes = hubClient.fetchPathStats(activeHost, config.hubPort, config.hubToken, targetPath)
        if (hubRes.isSuccess) {
            stats = hubRes.getOrNull()
        } else {
            runCatching {
                fallbackStatsViaOpenList(openListClient, activeHost, config, targetPath, targetName, isDir)
            }.onSuccess {
                stats = it
            }.onFailure {
                errorMsg = it.message ?: "属性统计失败"
            }
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = {
            val copyToClip: (String, String) -> Unit = { label, text ->
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText(label, text))
                    Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = if (isDir) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile,
                    contentDescription = null,
                    tint = LiquidPalette.FireflyGold,
                    modifier = Modifier.size(22.dp)
                )
                val titleContent: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = targetName.ifBlank { "NAS 根目录" },
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (allowCopy) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "复制名称",
                                    tint = LiquidPalette.FireflyTeal,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .clickable { copyToClip("名称", targetName.ifBlank { "NAS 根目录" }) }
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = targetPath,
                                color = LiquidPalette.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (allowCopy) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "复制路径",
                                    tint = LiquidPalette.TextSecondary,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(CircleShape)
                                        .clickable { copyToClip("路径", targetPath) }
                                )
                            }
                        }
                    }
                }
                if (allowCopy) {
                    SelectionContainer(modifier = Modifier.weight(1f)) {
                        titleContent()
                    }
                } else {
                    Box(modifier = Modifier.weight(1f)) {
                        titleContent()
                    }
                }
            }
        },
        text = {
            when {
                loading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal, modifier = Modifier.size(28.dp))
                        Text("正在统计大小与文件分类...", color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                    }
                }
                errorMsg != null -> {
                    Text(errorMsg.orEmpty(), color = LiquidPalette.DangerCoral, fontSize = 13.sp)
                }
                stats != null -> {
                    val s = stats!!
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 总览卡片
                        LiquidGlassCard(cornerRadius = AppleButtonRadius, contentPadding = 12.dp, tintColor = LiquidPalette.FireflyTeal.copy(alpha = 0.10f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("总占用空间", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                                    Text(
                                        TransferService.formatBytes(s.totalSize),
                                        color = LiquidPalette.TextPrimary,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("共 ${s.fileCount} 个文件", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    if (s.isDir) {
                                        Text("${s.dirCount} 个子文件夹", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                                    }
                                }
                            }
                            if (s.modified.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("最近修改：${s.modified}", color = LiquidPalette.TextMuted, fontSize = 11.sp)
                            }
                        }

                        // 重点高亮：图片 & 视频数量卡片
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MediaHighlightBox(
                                icon = Icons.Rounded.Image,
                                title = "图片",
                                countText = "${s.image.count} 张",
                                sizeText = TransferService.formatBytes(s.image.size),
                                accent = Color(0xFF38BDF8),
                                modifier = Modifier.weight(1f)
                            )
                            MediaHighlightBox(
                                icon = Icons.Rounded.Movie,
                                title = "视频",
                                countText = "${s.video.count} 个",
                                sizeText = TransferService.formatBytes(s.video.size),
                                accent = Color(0xFF2DD4BF),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // 完整文件类型分布
                        LiquidGlassCard(cornerRadius = AppleButtonRadius, contentPadding = 12.dp) {
                            Text("文件类型分布", color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            val totalBytesSafe = s.totalSize.coerceAtLeast(1L)
                            val rows = listOf(
                                Triple("图片", Icons.Rounded.Image to Color(0xFF38BDF8), s.image),
                                Triple("视频", Icons.Rounded.Movie to Color(0xFF2DD4BF), s.video),
                                Triple("音频", Icons.Rounded.AudioFile to Color(0xFFA78BFA), s.audio),
                                Triple("文档", Icons.Rounded.Description to Color(0xFFFBBF24), s.doc),
                                Triple("压缩包/安装包", Icons.Rounded.Archive to Color(0xFFF97316), s.archive),
                                Triple("其他文件", Icons.Rounded.InsertDriveFile to Color(0xFF94A3B8), s.other)
                            ).filter { it.third.count > 0 }

                            if (rows.isEmpty()) {
                                Text("该文件夹暂无文件", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rows.forEach { (label, iconTint, stat) ->
                                        val unit = when (label) {
                                            "图片" -> "张"
                                            "音频" -> "首"
                                            else -> "个"
                                        }
                                        val ratio = (stat.size.toFloat() / totalBytesSafe.toFloat()).coerceIn(0f, 1f)
                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Icon(iconTint.first, contentDescription = null, tint = iconTint.second, modifier = Modifier.size(16.dp))
                                                    Text("$label · ${stat.count} $unit", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                                                }
                                                Text(TransferService.formatBytes(stat.size), color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                                            }
                                            LiquidProgressBar(progress = ratio)
                                        }
                                    }
                                }
                            }
                        }

                        // 常见格式标签
                        if (s.topExts.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("主要文件格式", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    s.topExts.forEach { e ->
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(Color(0x22FFFFFF))
                                                .border(1.dp, Color(0x28FFFFFF), CircleShape)
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = ".${e.ext} × ${e.count}",
                                                color = LiquidPalette.TextPrimary,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(shape = CircleShape, onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.FireflyTeal)
            }
        }
    )
}

@Composable
private fun MediaHighlightBox(
    icon: ImageVector,
    title: String,
    countText: String,
    sizeText: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(AppleButtonRadius))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(AppleButtonRadius))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Text(title, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
        }
        Text(countText, color = LiquidPalette.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(sizeText, color = LiquidPalette.TextSecondary, fontSize = 11.sp)
    }
}
