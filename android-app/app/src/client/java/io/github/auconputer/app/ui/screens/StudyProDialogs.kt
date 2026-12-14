package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.FileVersionEntry
import io.github.auconputer.app.data.FileVersionListResult
import io.github.auconputer.app.data.FtsStatusResult
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatStudyTime(ms: Long): String {
    if (ms <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))
}

private fun formatStudySize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

@Composable
fun FileVersionsDialog(
    fileName: String,
    loading: Boolean,
    result: FileVersionListResult?,
    errorMsg: String?,
    busyVersionId: String?,
    onRefresh: () -> Unit,
    onDownloadVersion: (FileVersionEntry) -> Unit = {},
    onRestoreCopy: (FileVersionEntry) -> Unit,
    onDeleteVersion: (FileVersionEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        textContentColor = LiquidPalette.TextSecondary,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = LiquidPalette.FireflyTeal)
                Text(
                    text = "历史版本 · $fileName",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, enabled = !loading, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = LiquidPalette.TextSecondary)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "仅记录本应用覆盖保存产生的历史版本，恢复时生成同目录新副本，不覆盖当前原件。",
                    fontSize = 12.sp,
                    color = LiquidPalette.TextMuted
                )
                if (result != null) {
                    val usageText = "版本库总占用 ${formatStudySize(result.totalVersionBytes)} / ${formatStudySize(result.budgetBytes)}，单文件最多保留 ${result.maxPerFile} 版"
                    Text(
                        text = if (result.overBudgetWarning) "$usageText（已超建议上限，可按需清理旧版）" else usageText,
                        fontSize = 12.sp,
                        color = if (result.overBudgetWarning) Color(0xFFF59E0B) else LiquidPalette.TextSecondary
                    )
                }
                when {
                    loading -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                    }
                    errorMsg != null -> Text(errorMsg, color = LiquidPalette.DangerCoral, fontSize = 13.sp)
                    result == null || result.versions.isEmpty() -> Box(
                        Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("暂无历史版本记录", color = LiquidPalette.TextMuted, fontSize = 13.sp)
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(result.versions, key = { it.versionId }) { entry ->
                            val isBusy = busyVersionId == entry.versionId
                            LiquidGlassCard(cornerRadius = 18.dp, contentPadding = 10.dp) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = formatStudyTime(entry.createdAtMs),
                                            color = LiquidPalette.TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = formatStudySize(entry.size),
                                            color = LiquidPalette.TextMuted,
                                            fontSize = 12.sp
                                        )
                                    }
                                    val meta = buildString {
                                        if (entry.deviceName.isNotBlank()) append("来源：${entry.deviceName}")
                                        if (entry.sha256.length >= 8) {
                                            if (isNotEmpty()) append(" · ")
                                            append("摘要 ${entry.sha256.take(8)}")
                                        }
                                    }
                                    if (meta.isNotBlank()) {
                                        Text(meta, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                                    }
                                    if (entry.note.isNotBlank()) {
                                        Text(entry.note, color = LiquidPalette.TextMuted, fontSize = 12.sp)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = { onDownloadVersion(entry) }
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("下载", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                                        }
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = { onRestoreCopy(entry) }
                                        ) {
                                            Icon(Icons.Rounded.Restore, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("恢复副本", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                                        }
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = { onDeleteVersion(entry) }
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = LiquidPalette.DangerCoral, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("删除", color = LiquidPalette.DangerCoral, fontSize = 12.sp)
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
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextPrimary)
            }
        }
    )
}

@Composable
fun FtsIndexManagerDialog(
    currentDir: String,
    status: FtsStatusResult?,
    loading: Boolean,
    rebuilding: Boolean,
    errorMsg: String?,
    onAddCurrentDir: () -> Unit,
    onRemoveDir: (String) -> Unit,
    onRebuild: (forceFull: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val dirs = status?.dirs.orEmpty()
    val canAddCurrent = currentDir != "/" && currentDir !in dirs && !currentDir.startsWith("/.Trash")

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        textContentColor = LiquidPalette.TextSecondary,
        title = {
            Text("学习资料全文索引管理", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "仅索引你勾选的普通学习目录（支持 MD / TXT 与带文字层 PDF），自动跳过隐私目录、回收站与保险箱。",
                    fontSize = 12.sp,
                    color = LiquidPalette.TextMuted
                )
                if (status != null) {
                    Text(
                        text = "已索引 ${status.indexedDocs} 篇 · 跳过扫描 PDF ${status.skippedScannedPdf} 篇 · 索引体积 ${formatStudySize(status.indexBytes)}",
                        fontSize = 12.sp,
                        color = LiquidPalette.TextSecondary
                    )
                    if (status.updatedAtMs > 0L) {
                        Text(
                            text = "上次更新：${formatStudyTime(status.updatedAtMs)}",
                            fontSize = 12.sp,
                            color = LiquidPalette.TextMuted
                        )
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg, color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                }

                if (canAddCurrent) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                            .clickable(enabled = !loading && !rebuilding, onClick = onAddCurrentDir)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                        Text(
                            text = "加入当前目录：$currentDir",
                            color = LiquidPalette.FireflyTeal,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (loading) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                    }
                } else if (dirs.isEmpty()) {
                    Text("尚未勾选任何索引目录，请先进入你的学习资料目录再点击加入。", fontSize = 13.sp, color = LiquidPalette.TextMuted)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(dirs, key = { it }) { dir ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = dir,
                                    color = LiquidPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(enabled = !rebuilding) { onRemoveDir(dir) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text("移除", color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                if (rebuilding) {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = LiquidPalette.FireflyTeal)
                        Text("正在增量扫描更新索引...", fontSize = 12.sp, color = LiquidPalette.FireflyTeal)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !rebuilding && dirs.isNotEmpty(),
                onClick = { onRebuild(false) }
            ) {
                Text("增量刷新索引", color = LiquidPalette.FireflyTeal, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextMuted)
            }
        }
    )
}
