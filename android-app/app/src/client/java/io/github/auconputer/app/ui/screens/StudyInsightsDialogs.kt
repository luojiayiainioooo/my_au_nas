package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.HealthAlertItem
import io.github.auconputer.app.data.HealthHistoryResult
import io.github.auconputer.app.data.SpaceAnalysisResult
import io.github.auconputer.app.data.SpaceDuplicateGroupItem
import io.github.auconputer.app.data.SpaceLargeFileItem
import io.github.auconputer.app.ui.glass.LiquidPalette
import java.util.Locale

@Composable
fun SpaceAnalyzerDialog(
    loading: Boolean,
    error: String?,
    report: SpaceAnalysisResult?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    val tabs = listOf("大文件", "重复候选", "空目录")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("空间分析", color = LiquidPalette.TextPrimary) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "只读分析，仅展示候选，不自动删除",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tabs.forEachIndexed { index, label ->
                        TextButton(onClick = { tab = index }) {
                            Text(
                                label,
                                color = if (tab == index) LiquidPalette.FireflyTeal
                                else LiquidPalette.TextSecondary,
                                fontWeight = if (tab == index) FontWeight.SemiBold
                                else FontWeight.Normal,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                when {
                    loading -> Box(
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(color = LiquidPalette.FireflyTeal) }
                    error != null -> Text(error, color = Color(0xFFFF453A), fontSize = 12.sp)
                    report == null -> Text("暂无数据", color = LiquidPalette.TextMuted)
                    else -> when (tab) {
                        0 -> LargestFilesList(report.largestFiles)
                        1 -> DuplicateGroupsList(report.duplicateGroups)
                        else -> EmptyDirsList(report.emptyDirs)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh) {
                Text("刷新", color = LiquidPalette.FireflyTeal)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextSecondary)
            }
        },
    )
}

@Composable
private fun LargestFilesList(files: List<SpaceLargeFileItem>) {
    if (files.isEmpty()) {
        Text("无大文件记录", color = LiquidPalette.TextMuted)
        return
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
        items(files) { file ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    file.relPath,
                    color = LiquidPalette.TextPrimary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.height(0.dp).padding(start = 8.dp))
                Text(
                    formatInsightBytes(file.size),
                    color = LiquidPalette.FireflyTeal,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun DuplicateGroupsList(groups: List<SpaceDuplicateGroupItem>) {
    if (groups.isEmpty()) {
        Text("无重复候选", color = LiquidPalette.TextMuted)
        return
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
        items(groups) { group ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${group.paths.size} 个副本 · ${formatInsightBytes(group.size)}",
                        color = LiquidPalette.TextPrimary,
                        fontSize = 13.sp,
                    )
                    Text(
                        "可回收 ${formatInsightBytes(group.reclaimableBytes)}",
                        color = Color(0xFFFF9F0A),
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(2.dp))
                group.paths.forEach { path ->
                    Text(
                        path,
                        color = LiquidPalette.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyDirsList(dirs: List<String>) {
    if (dirs.isEmpty()) {
        Text("无空目录", color = LiquidPalette.TextMuted)
        return
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
        items(dirs) { dir ->
            Text(
                dir,
                color = LiquidPalette.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 5.dp),
            )
        }
    }
}

@Composable
fun HealthTrendDialog(
    loading: Boolean,
    error: String?,
    selectedDays: Int,
    history: HealthHistoryResult?,
    onSelectDays: (Int) -> Unit,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("健康趋势", color = LiquidPalette.TextPrimary) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(7, 30, 90).forEach { days ->
                        TextButton(onClick = { onSelectDays(days) }) {
                            Text(
                                "$days 天",
                                color = if (selectedDays == days) LiquidPalette.FireflyTeal
                                else LiquidPalette.TextSecondary,
                                fontWeight = if (selectedDays == days) FontWeight.SemiBold
                                else FontWeight.Normal,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    loading -> Box(
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(color = LiquidPalette.FireflyTeal) }
                    error != null -> Text(error, color = Color(0xFFFF453A), fontSize = 12.sp)
                    history == null -> Text("暂无数据", color = LiquidPalette.TextMuted)
                    else -> {
                        val dedupedAlerts = history.alerts
                            .groupBy { it.code }
                            .mapNotNull { (_, list) -> list.maxByOrNull { it.tsMs } }
                        dedupedAlerts.forEach { AlertBanner(it) }
                        if (dedupedAlerts.isNotEmpty()) Spacer(Modifier.height(6.dp))

                        val temps = history.samples.map { it.tempC }
                        Text("温度 (°C)", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        MiniLineChart(temps, LiquidPalette.FireflyTeal)

                        Spacer(Modifier.height(10.dp))

                        val freeGb = history.samples.map { (it.freeBytes / (1024.0 * 1024.0 * 1024.0)).toFloat() }
                        Text("空闲空间 (GB)", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        MiniLineChart(freeGb, Color(0xFF30D158))

                        Spacer(Modifier.height(10.dp))

                        val latest = history.latest
                        if (latest != null) {
                            Text("最新快照", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "空闲 ${formatInsightBytes(latest.freeBytes)} · 总 ${formatInsightBytes(latest.totalBytes)}",
                                color = LiquidPalette.TextPrimary,
                                fontSize = 12.sp,
                            )
                            Text(
                                "温度 ${String.format(Locale.US, "%.1f", latest.tempC)}°C · 电量 ${latest.batteryPct}% · 采样 ${history.sampleCount} 条",
                                color = LiquidPalette.TextPrimary,
                                fontSize = 12.sp,
                            )
                            if (history.gapCount > 0) {
                                Text(
                                    "检测到 ${history.gapCount} 处采样缺口（>3 小时）",
                                    color = Color(0xFFFF9F0A),
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh) {
                Text("刷新", color = LiquidPalette.FireflyTeal)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextSecondary)
            }
        },
    )
}

@Composable
private fun AlertBanner(alert: HealthAlertItem) {
    val accent = when (alert.level.lowercase()) {
        "critical", "error", "danger" -> Color(0xFFFF453A)
        "warning", "warn" -> Color(0xFFFF9F0A)
        else -> LiquidPalette.TextSecondary
    }
    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(accent.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            "${alert.code} · ${alert.level}",
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(alert.message, color = LiquidPalette.TextPrimary, fontSize = 11.sp)
    }
}

@Composable
private fun MiniLineChart(points: List<Float>, color: Color) {
    if (points.isEmpty()) {
        Text("暂无采样点", color = LiquidPalette.TextMuted, fontSize = 11.sp)
        return
    }
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        if (points.size == 1) {
            drawCircle(color = color, radius = 4.dp.toPx(), center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f))
            return@Canvas
        }
        val minV = points.minOrNull() ?: 0f
        val maxV = points.maxOrNull() ?: 0f
        val range = (maxV - minV).takeIf { it > 0f } ?: 1f
        val step = size.width / (points.size - 1)
        val path = Path()
        points.forEachIndexed { index, value ->
            val x = index * step
            val y = size.height - ((value - minV) / range) * size.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

private fun formatInsightBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    if (gb < 1024.0) return String.format(Locale.US, "%.1f GB", gb)
    return String.format(Locale.US, "%.1f TB", gb / 1024.0)
}
