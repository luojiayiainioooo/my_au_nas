package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import io.github.auconputer.app.data.TrashCleanupPreviewResult
import io.github.auconputer.app.data.VersionUsageResult
import io.github.auconputer.app.ui.glass.LiquidPalette
import java.util.Locale

private fun formatOpsBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    if (gb < 1024.0) return String.format(Locale.US, "%.2f GB", gb)
    return String.format(Locale.US, "%.2f TB", gb / 1024.0)
}

@Composable
fun TrashCleanupPolicyDialog(
    loading: Boolean,
    error: String?,
    preview: TrashCleanupPreviewResult?,
    selectedDays: Int,
    onDismiss: () -> Unit,
    onSelectDays: (Int) -> Unit,
    onToggleAuto: (Boolean) -> Unit,
    onRefreshPreview: () -> Unit,
    onConfirmCleanup: (Int) -> Unit,
) {
    var confirmStep by remember(selectedDays) { mutableStateOf(false) }
    val autoEnabled = preview?.autoCleanupEnabled == true

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(text = "回收站清理", color = LiquidPalette.TextPrimary)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = "保留天数", color = LiquidPalette.TextSecondary)
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(7, 30, 90).forEach { days ->
                        val selected = days == selectedDays
                        TextButton(
                            enabled = !loading,
                            onClick = { onSelectDays(days) },
                        ) {
                            Text(
                                text = "${days} 天",
                                color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextMuted,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "自动清理", color = LiquidPalette.TextPrimary)
                        Text(
                            text = if (autoEnabled) "已开启" else "已关闭（默认关闭）",
                            color = LiquidPalette.TextMuted,
                        )
                    }
                    Switch(
                        checked = autoEnabled,
                        enabled = !loading,
                        onCheckedChange = onToggleAuto,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    enabled = !loading,
                    onClick = onRefreshPreview,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(text = "重新统计")
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider()

                when {
                    loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                        }
                    }

                    error != null -> {
                        Text(
                            text = error,
                            color = Color(0xFFFF453A),
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }

                    preview != null -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "可清理 ${preview.eligibleCount} 项 · ${formatOpsBytes(preview.eligibleBytes)}",
                            color = LiquidPalette.TextPrimary,
                        )
                        Text(
                            text = "跳过 ${preview.skippedCount} 项（未达保留天数）",
                            color = LiquidPalette.TextMuted,
                        )

                        if (confirmStep) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "确认后将永久删除上述 ${preview.eligibleCount} 项，无法恢复。",
                                color = Color(0xFFFF453A),
                            )
                        }

                        if (preview.items.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                                items(preview.items) { item ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = item.trashName.ifBlank { item.originalName },
                                            color = LiquidPalette.TextSecondary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = formatOpsBytes(item.size),
                                            color = LiquidPalette.TextMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Text(
                            text = "暂无预览数据",
                            color = LiquidPalette.TextMuted,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (confirmStep) {
                TextButton(
                    enabled = !loading,
                    onClick = {
                        confirmStep = false
                        onConfirmCleanup(selectedDays)
                    },
                ) {
                    Text(text = "确认清理", color = Color(0xFFFF453A))
                }
            } else {
                TextButton(
                    enabled = !loading && preview != null && preview.eligibleCount > 0,
                    onClick = { confirmStep = true },
                ) {
                    Text(text = "开始清理", color = LiquidPalette.FireflyTeal)
                }
            }
        },
        dismissButton = {
            if (confirmStep) {
                TextButton(onClick = { confirmStep = false }) {
                    Text(text = "取消", color = LiquidPalette.TextSecondary)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text(text = "关闭", color = LiquidPalette.TextSecondary)
                }
            }
        },
    )
}

@Composable
fun VersionUsageDialog(
    loading: Boolean,
    error: String?,
    usage: VersionUsageResult?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(text = "版本占用统计", color = LiquidPalette.TextPrimary)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                when {
                    loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                        }
                    }

                    error != null -> {
                        Text(
                            text = error,
                            color = Color(0xFFFF453A),
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }

                    usage != null -> {
                        Text(text = "版本总占用", color = LiquidPalette.TextSecondary)
                        Text(
                            text = formatOpsBytes(usage.totalBytes),
                            color = LiquidPalette.TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(text = "跟踪文件", color = LiquidPalette.TextSecondary)
                            Spacer(modifier = Modifier.weight(1f))
                            Text(text = "${usage.trackedFiles}", color = LiquidPalette.TextPrimary)
                        }
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(text = "版本数", color = LiquidPalette.TextSecondary)
                            Spacer(modifier = Modifier.weight(1f))
                            Text(text = "${usage.totalVersions}", color = LiquidPalette.TextPrimary)
                        }
                        if (usage.budgetBytes > 0L) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(text = "空间预算", color = LiquidPalette.TextSecondary)
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = formatOpsBytes(usage.budgetBytes),
                                    color = LiquidPalette.TextPrimary,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "仅作空间参考，超额不会自动删除旧版本",
                            color = Color(0xFFFF9F0A),
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = "占用最高的文件", color = LiquidPalette.TextSecondary)

                        if (usage.topFiles.isNotEmpty()) {
                            LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                                items(usage.topFiles) { file ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                    ) {
                                        Text(text = file.relPath, color = LiquidPalette.TextPrimary)
                                        Text(
                                            text = "版本 ${file.versionCount} · ${formatOpsBytes(file.totalBytes)}",
                                            color = LiquidPalette.TextMuted,
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(text = "暂无版本记录", color = LiquidPalette.TextMuted)
                        }
                    }

                    else -> {
                        Text(
                            text = "暂无数据",
                            color = LiquidPalette.TextMuted,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !loading,
                onClick = onRefresh,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = "刷新")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "关闭", color = LiquidPalette.TextSecondary)
            }
        },
    )
}
