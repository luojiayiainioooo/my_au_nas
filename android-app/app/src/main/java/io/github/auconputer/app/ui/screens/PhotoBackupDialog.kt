package io.github.auconputer.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.service.PhotoBackupService
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 手机相册自动增量备份面板（支持图片/视频分类筛选、按中文子目录「图片」「视频」归档、增量去重）
 */
@Composable
fun PhotoBackupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { NasExtrasStore(context) }
    val liveState by PhotoBackupService.state.collectAsState()

    var autoEnabled by remember { mutableStateOf(store.photoAutoBackupEnabled) }
    var wifiOnly by remember { mutableStateOf(store.photoWifiOnly) }
    var backupDir by remember { mutableStateOf(store.photoBackupDir) }
    var backupFilter by remember { mutableStateOf(store.photoBackupFilter) }
    var splitByType by remember { mutableStateOf(store.photoSplitByType) }
    var excludeScreenshots by remember { mutableStateOf(store.photoExcludeScreenshots) }
    var chargingOnly by remember { mutableStateOf(store.photoChargingOnly) }
    var albumWhitelist by remember { mutableStateOf(store.photoAlbumWhitelist) }
    var scheduleWindow by remember { mutableStateOf(store.photoScheduleWindow) }
    var localCounts by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val backedCount = remember(liveState.running, liveState.doneCount) { store.getBackedUpCount() }
    val lastTimeLabel = remember(liveState.running) {
        val ts = store.lastBackupTimeMs
        if (ts <= 0L) "尚未备份"
        else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
    }

    val mediaPerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun hasMediaPerm(): Boolean = mediaPerms.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    LaunchedEffect(Unit) {
        if (hasMediaPerm()) {
            localCounts = withContext(Dispatchers.IO) { PhotoBackupService.countLocalMedia(context) }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) {
            store.photoBackupDir = backupDir.trim().ifBlank { "/Backups/Photos" }
            PhotoBackupService.startBackup(context, forceRun = true)
            Toast.makeText(context, "已开始后台增量备份相册", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "需要相册读取权限才能备份照片和视频", Toast.LENGTH_LONG).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = {
            Column {
                Text("手机相册自动备份", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("支持图片/视频分类归档，增量去重不重复上传", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassCard(cornerRadius = AppleButtonRadius, contentPadding = 12.dp) {
                    Text("已安全备份：$backedCount 个照片/视频", color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    localCounts?.let { (imgs, vids) ->
                        Text("本机相册统计：图片 $imgs 张 · 视频 $vids 个", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                    }
                    Text("上次同步：$lastTimeLabel", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                }

                // 备份类型筛选（全部 / 仅图片 / 仅视频）
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("备份内容分类", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val options = listOf("all" to "全部", "image" to "仅图片", "video" to "仅视频")
                        options.forEach { (key, label) ->
                            val selected = backupFilter == key
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) LiquidPalette.FireflyTeal.copy(alpha = 0.28f) else Color(0x18FFFFFF))
                                    .border(
                                        1.dp,
                                        if (selected) LiquidPalette.FireflyTeal else Color(0x28FFFFFF),
                                        CircleShape
                                    )
                                    .clickable {
                                        backupFilter = key
                                        store.photoBackupFilter = key
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) Color.White else LiquidPalette.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("按「图片 / 视频」分目录归档", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                        val cleanRoot = backupDir.trimEnd('/').ifBlank { "/Backups/Photos" }
                        Text(
                            if (splitByType) "归档至 $cleanRoot/图片/年/月 与 视频/年/月"
                            else "统一归档至 $cleanRoot/年/月",
                            color = LiquidPalette.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = splitByType,
                        onCheckedChange = {
                            splitByType = it
                            store.photoSplitByType = it
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("打开应用时自动增量备份", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                        Text("自动检测新照片/视频并后台同步", color = LiquidPalette.TextMuted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = autoEnabled,
                        onCheckedChange = {
                            autoEnabled = it
                            store.photoAutoBackupEnabled = it
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("仅在 Wi-Fi 下自动备份", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = wifiOnly,
                        onCheckedChange = {
                            wifiOnly = it
                            store.photoWifiOnly = it
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("仅在充电时自动备份", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = chargingOnly,
                        onCheckedChange = {
                            chargingOnly = it
                            store.photoChargingOnly = it
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("排除手机截图目录", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = excludeScreenshots,
                        onCheckedChange = {
                            excludeScreenshots = it
                            store.photoExcludeScreenshots = it
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
                    )
                }

                OutlinedTextField(
                    value = albumWhitelist,
                    onValueChange = {
                        albumWhitelist = it
                        store.photoAlbumWhitelist = it
                    },
                    label = { Text("相册白名单（逗号分隔，留空全部）", color = LiquidPalette.TextSecondary, fontSize = 12.sp) },
                    placeholder = { Text("例如：Camera, DCIM", color = LiquidPalette.TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(AppleInputRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = scheduleWindow,
                    onValueChange = {
                        scheduleWindow = it
                        store.photoScheduleWindow = it
                    },
                    label = { Text("计划备份时段（留空不限）", color = LiquidPalette.TextSecondary, fontSize = 12.sp) },
                    placeholder = { Text("例如：23:00-07:00", color = LiquidPalette.TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(AppleInputRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = backupDir,
                    onValueChange = {
                        backupDir = it
                        store.photoBackupDir = it.trim().ifBlank { "/Backups/Photos" }
                    },
                    label = { Text("NAS 备份根目录", color = LiquidPalette.TextSecondary, fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(AppleInputRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal,
                        unfocusedBorderColor = Color(0x38FFFFFF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (liveState.running) {
                    val ratio = if (liveState.totalPending > 0) {
                        (liveState.doneCount.toFloat() / liveState.totalPending.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Text(
                        "待同步：图片 ${liveState.pendingImages} 张 · 视频 ${liveState.pendingVideos} 个",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 11.sp
                    )
                    Text(liveState.summary, color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                    LiquidProgressBar(progress = ratio)
                    LiquidGlassButton(
                        text = "取消当前备份",
                        icon = Icons.Rounded.Cancel,
                        accentStart = Color(0xFFBE123C),
                        accentEnd = Color(0xFF9F1239),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { PhotoBackupService.cancelBackup(context) }
                    )
                } else {
                    if (liveState.summary.isNotBlank()) {
                        Text(liveState.summary, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                    LiquidGlassButton(
                        text = "立即增量备份相册",
                        icon = Icons.Rounded.Backup,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            store.photoBackupDir = backupDir.trim().ifBlank { "/Backups/Photos" }
                            if (hasMediaPerm()) {
                                PhotoBackupService.startBackup(context, forceRun = true)
                                Toast.makeText(context, "已转入后台增量备份相册", Toast.LENGTH_SHORT).show()
                            } else {
                                permLauncher.launch(mediaPerms)
                            }
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(shape = CircleShape, onClick = onDismiss) {
                Text("完成", color = LiquidPalette.FireflyTeal)
            }
        }
    )
}
