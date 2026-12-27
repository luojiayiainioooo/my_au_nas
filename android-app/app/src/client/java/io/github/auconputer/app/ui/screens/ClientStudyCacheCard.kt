package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private fun formatCacheSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

/**
 * 客户端设置页：学习与离线缓存管理卡片
 */
@Composable
fun ClientStudyCacheSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { StudyWorkspaceStore.get(context) }
    val stats by store.cacheStats.collectAsState()
    val pinnedItems by store.pinnedItems.collectAsState()
    val activeScope by store.activeScope.collectAsState()
    var recentRecordingEnabled by remember { mutableStateOf(store.recentRecordingEnabled) }

    LaunchedEffect(activeScope) {
        recentRecordingEnabled = store.recentRecordingEnabled
        withContext(Dispatchers.IO) {
            store.refreshPinnedStates()
            store.getCacheStats()
        }
    }

    val maxBytes = StudyWorkspaceStore.DEFAULT_MAX_CACHE_BYTES
    val ratio = (stats.totalBytes.toDouble() / maxBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    val tempCount = (stats.cachedCount - stats.pinnedCount).coerceAtLeast(0)
    val missingPinnedCount = remember(pinnedItems) { pinnedItems.count { !it.entityExists } }
    val pinnedBudgetThreshold = (maxBytes * 3L) / 4L
    val pinnedNearOrOverBudget = stats.pinnedBytes >= pinnedBudgetThreshold

    IosGroupedSection(
        title = "学习与离线缓存",
        footer = "自动临时缓存上限 2.00 GB；清理临时缓存不会删除常驻离线文件。"
    ) {
        IosGroupedRow(
            title = "缓存占用",
            subtitle = "${formatCacheSize(stats.totalBytes)} / 2.00 GB · ${stats.cachedCount} 个文件",
            icon = Icons.Rounded.Storage,
            iconTint = LiquidPalette.FireflyTeal,
            showDivider = true,
            trailing = {
                Text(
                    text = "${(ratio * 100).toInt()}%",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(start = 10.dp)
                )
            }
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiquidProgressBar(progress = ratio)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "临时缓存",
                        color = LiquidPalette.TextMuted,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "$tempCount 项 · ${formatCacheSize(stats.lruBytes)}",
                        color = LiquidPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "常驻离线",
                        color = LiquidPalette.TextMuted,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "${stats.pinnedCount} 项 · ${formatCacheSize(stats.pinnedBytes)}",
                        color = LiquidPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
            if (pinnedNearOrOverBudget) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = LiquidPalette.SystemOrange,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(15.dp)
                    )
                    Text(
                        text = if (stats.pinnedBytes >= maxBytes) {
                            "常驻离线已超过 2.00 GB 临时缓存预算；常驻离线不受自动清理影响，也不会代替独立备份。"
                        } else {
                            "常驻离线已接近 2.00 GB 临时缓存预算；常驻离线不受自动清理影响，也不会代替独立备份。"
                        },
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            if (missingPinnedCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = LiquidPalette.SystemOrange,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(15.dp)
                    )
                    Text(
                        text = "有 $missingPinnedCount 项常驻离线副本缺失，请在离线列表重新获取",
                        color = LiquidPalette.SystemOrange,
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }
        IosHairlineDivider()
        IosGroupedRow(
            title = "记录最近打开",
            subtitle = "关闭后不再新增记录，不影响已有记录与收藏",
            icon = Icons.Rounded.History,
            iconTint = LiquidPalette.FireflyTeal,
            showDivider = true,
            trailing = {
                IosSwitch(
                    checked = recentRecordingEnabled,
                    onCheckedChange = { enabled ->
                        recentRecordingEnabled = enabled
                        store.recentRecordingEnabled = enabled
                    }
                )
            }
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            LiquidGlassButton(
                text = "清理临时缓存",
                icon = Icons.Rounded.DeleteSweep,
                accentStart = LiquidPalette.SecondarySurface,
                enabled = stats.lruBytes > 0L,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        val freed = withContext(Dispatchers.IO) { store.clearUnpinnedCache() }
                        val msg = if (freed > 0L) {
                            "已清理 ${formatCacheSize(freed)} 临时缓存，离线常驻已保留"
                        } else {
                            "暂无可清理的临时缓存"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
    Spacer(modifier = Modifier.height(14.dp))
    ClientGovernanceSection()
}
