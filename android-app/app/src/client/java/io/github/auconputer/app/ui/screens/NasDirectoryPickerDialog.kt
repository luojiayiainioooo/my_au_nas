package io.github.auconputer.app.ui.screens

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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.NasFileItem
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette

/**
 * 通用 NAS 目录选择弹窗（用于「移动文件到其他目录」与「其他 App 分享文件上传选目录」）
 */
@Composable
fun NasDirectoryPickerDialog(
    title: String,
    subtitle: String,
    confirmText: String,
    initialPath: String = "/",
    config: ServerConfig,
    onConfirm: (selectedDir: String) -> Unit,
    onDismiss: () -> Unit
) {
    val client = remember { OpenListClient() }
    var browsePath by remember { mutableStateOf(initialPath.ifBlank { "/" }) }
    var folders by remember { mutableStateOf<List<NasFileItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(browsePath, config) {
        if (!config.isConfigured) {
            err = "尚未配置服务器，请先在设置页填写"
            return@LaunchedEffect
        }
        loading = true
        err = null
        val ep = SmartEndpointResolver.resolve(config)
        if (ep.host.isBlank()) {
            err = "无法连接服务器"
            loading = false
            return@LaunchedEffect
        }
        client.listDir(ep.host, config.nasPort, config.nasUsername, config.nasPassword, browsePath, false)
            .onSuccess { list ->
                folders = list.filter { it.isDir }
            }
            .onFailure {
                // 如果默认 /Inbox 不存在，自动回退根目录
                if (browsePath != "/") {
                    browsePath = "/"
                } else {
                    err = it.message ?: "读取目录失败"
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
            Column {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = LiquidPalette.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (browsePath != "/") {
                        IconButton(
                            onClick = {
                                browsePath = browsePath.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回上级", tint = LiquidPalette.FireflyTeal)
                        }
                    }
                    Text(
                        text = "当前目标：$browsePath",
                        color = LiquidPalette.FireflyTeal,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(8.dp))

                when {
                    loading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = LiquidPalette.FireflyTeal, modifier = Modifier.size(28.dp))
                        }
                    }
                    err != null -> {
                        Text("⚠️ $err", color = Color(0xFFFDA4AF), fontSize = 13.sp)
                    }
                    folders.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(88.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("此目录下无子文件夹，可直接选择当前目录", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(folders, key = { it.name }) { dir ->
                                LiquidGlassCard(
                                    cornerRadius = AppleInputRadius,
                                    contentPadding = 10.dp,
                                    modifier = Modifier.clickable {
                                        browsePath = if (browsePath == "/") "/${dir.name}" else "${browsePath.trimEnd('/')}/${dir.name}"
                                    }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = LiquidPalette.FireflyGold, modifier = Modifier.size(22.dp))
                                        Text(
                                            text = dir.name,
                                            color = LiquidPalette.TextPrimary,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(shape = CircleShape, onClick = { onConfirm(browsePath) }) {
                Text(confirmText, color = LiquidPalette.FireflyTeal, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(shape = CircleShape, onClick = onDismiss) {
                Text("取消", color = LiquidPalette.TextMuted)
            }
        }
    )
}
