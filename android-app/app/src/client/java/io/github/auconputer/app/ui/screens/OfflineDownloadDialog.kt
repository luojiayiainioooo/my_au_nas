package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.OfflineTaskItem
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * OPPO 服务端 24h 离线下载面板（支持 HTTP/HTTPS 直链与 aria2 磁力链接）
 */
@Composable
fun OfflineDownloadDialog(
    config: ServerConfig,
    defaultTargetDir: String = "/Inbox/Downloads",
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hubClient = remember { HomeHubClient() }

    var urlInput by remember { mutableStateOf("") }
    var targetDir by remember { mutableStateOf(defaultTargetDir) }
    var tasks by remember { mutableStateOf<List<OfflineTaskItem>>(emptyList()) }
    var aria2Ready by remember { mutableStateOf(false) }
    var ytdlpReady by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }

    suspend fun refreshTasks(): Boolean {
        val ep = SmartEndpointResolver.resolve(config)
        if (ep.host.isBlank()) {
            errorMsg = "无法连接服务器"
            return false
        }
        var shouldContinue = true
        hubClient.listOfflineTasks(ep.host, config.hubPort, config.hubToken)
            .onSuccess {
                aria2Ready = it.aria2Available
                ytdlpReady = it.ytdlpAvailable
                tasks = it.tasks
                errorMsg = null
            }
            .onFailure {
                val msg = it.message ?: "获取任务列表失败"
                errorMsg = msg
                if (msg.contains("401") || msg.contains("404") || msg.contains("429") || msg.contains("HMAC") || msg.contains("防爆破") || msg.contains("令牌") || msg.contains("Token")) {
                    shouldContinue = false
                }
            }
        return shouldContinue
    }

    LaunchedEffect(config) {
        while (true) {
            val ok = refreshTasks()
            if (!ok) break
            delay(2000L)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = {
            Column {
                Text("云端离线下载（24h 后台代下）", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    text = when {
                        aria2Ready && ytdlpReady -> "引擎：Aria2 + yt-dlp 已就绪（直链 / 磁力 / B站·YouTube·抖音视频）"
                        aria2Ready -> "引擎：Aria2 已就绪（支持直链 + 磁力 Magnet）"
                        else -> "引擎：HTTP 直链离线下载"
                    },
                    color = LiquidPalette.FireflyTeal,
                    fontSize = 11.sp
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = { Text("粘贴直链、magnet:? 或 B站/YouTube/抖音分享链接", color = LiquidPalette.TextMuted, fontSize = 12.sp) },
                    maxLines = 3,
                    shape = RoundedCornerShape(AppleInputRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal,
                        unfocusedBorderColor = Color(0x38FFFFFF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetDir,
                    onValueChange = { targetDir = it },
                    label = { Text("保存到 NAS 目录", color = LiquidPalette.TextSecondary, fontSize = 11.sp) },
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
                LiquidGlassButton(
                    text = if (submitting) "提交中..." else "提交到终端离线下载",
                    icon = Icons.Rounded.CloudDownload,
                    enabled = !submitting && urlInput.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        submitting = true
                        scope.launch {
                            val ep = SmartEndpointResolver.resolve(config)
                            hubClient.addOfflineTask(ep.host, config.hubPort, config.hubToken, urlInput.trim(), targetDir.trim())
                                .onSuccess {
                                    urlInput = ""
                                    Toast.makeText(context, "✅ 已加入离线下载队列，手机可随时关闭", Toast.LENGTH_SHORT).show()
                                    refreshTasks()
                                }
                                .onFailure {
                                    Toast.makeText(context, "提交失败: ${it.message}", Toast.LENGTH_LONG).show()
                                }
                            submitting = false
                        }
                    }
                )

                if (errorMsg != null) {
                    Text("⚠️ $errorMsg", color = Color(0xFFFDA4AF), fontSize = 12.sp)
                }

                Spacer(Modifier.height(2.dp))
                Text("离线任务列表 (${tasks.size})", color = LiquidPalette.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

                if (tasks.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                        Text("暂无离线下载任务", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(tasks, key = { it.id }) { t ->
                            LiquidGlassCard(cornerRadius = AppleInputRadius, contentPadding = 10.dp) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t.name, color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val stText = when (t.status) {
                                            "downloading" -> "下载中 ${(t.progress * 100).toInt()}% · ${TransferService.formatSpeed(t.speedBps.toDouble())}"
                                            "completed" -> "✅ 已完成 -> ${t.targetDir}"
                                            "canceled" -> "已取消"
                                            "failed" -> "❌ 失败: ${t.error}"
                                            else -> t.status
                                        }
                                        Text(stText, color = if (t.status == "failed") Color(0xFFFDA4AF) else LiquidPalette.FireflyTeal, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val ep = SmartEndpointResolver.resolve(config)
                                                hubClient.cancelOfflineTask(ep.host, config.hubPort, config.hubToken, t.id)
                                                refreshTasks()
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Rounded.Cancel, contentDescription = "取消或清除", tint = LiquidPalette.DangerCoral, modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (t.status == "downloading") {
                                    Spacer(Modifier.height(6.dp))
                                    LiquidProgressBar(progress = t.progress)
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
