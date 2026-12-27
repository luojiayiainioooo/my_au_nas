package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.DropBoxItem
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ShareLinkItem
import io.github.auconputer.app.ui.glass.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 临时外链分享与匿名收件箱（Drop-box）液态玻璃管理弹窗。
 *
 * 设计要点：
 * - 分享短链（`/s/:id`）仅允许分享单个普通非隐私文件，支持有效期、最大下载次数与可选口令；
 * - 匿名收件箱（`/d/:id`）仅单向投递到服务端隔离暂存区，对方无法列举已有文件；
 * - 所有完整链接默认优先拼接用户配置的公网直连入口，未配置时回退至当前活跃局域网地址；
 * - 所有管理操作均经现有 Hub Token 鉴权，绝不泄露管理员凭据到外部链接中。
 */

private fun buildPublicShareUrl(config: ServerConfig, activeHost: String, pathUrl: String): String {
    val cleanPath = if (pathUrl.startsWith("/")) pathUrl else "/$pathUrl"
    val directHost = config.directHost.trim()
    return if (directHost.isNotBlank() && config.directTlsPort > 0) {
        val hostPart = if (directHost.contains(":") && !directHost.startsWith("[")) "[$directHost]" else directHost
        "https://$hostPart:${config.directTlsPort}$cleanPath"
    } else {
        val hostPart = if (activeHost.contains(":") && !activeHost.startsWith("[")) "[$activeHost]" else activeHost
        "http://$hostPart:${config.hubPort}$cleanPath"
    }
}

private fun formatEpoch(sec: Long): String {
    if (sec <= 0L) return "--"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(sec * 1000L))
}

@Composable
internal fun FilesSession.ShareLinkDialog(
    filePath: String,
    onDismiss: () -> Unit
) {
    var selectedTtlSec by remember { mutableLongStateOf(24L * 3600L) }
    var selectedMaxDl by remember { mutableIntStateOf(5) }
    var password by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var latestUrl by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<ShareLinkItem>>(emptyList()) }
    var loadingList by remember { mutableStateOf(true) }

    fun refreshList() {
        loadingList = true
        scope.launch {
            hubClient.listShareLinks(activeHost, config.hubPort, config.hubToken)
                .onSuccess { items = it.filter { s -> !s.revoked } }
            loadingList = false
        }
    }

    LaunchedEffect(filePath) { refreshList() }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = { Text("临时外链分享", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "目标文件：$filePath",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text("有效期", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("10分" to 600L, "1小时" to 3600L, "1天" to 86400L, "7天" to 604800L).forEach { (label, sec) ->
                        FilterChip(
                            selected = selectedTtlSec == sec,
                            onClick = { selectedTtlSec = sec },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }

                Text("最大下载次数", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(1, 5, 20, 100).forEach { cnt ->
                        FilterChip(
                            selected = selectedMaxDl == cnt,
                            onClick = { selectedMaxDl = cnt },
                            label = { Text("${cnt}次", fontSize = 11.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(64) },
                    singleLine = true,
                    label = { Text("提取口令（留空则免口令）", fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(AppleInputRadius),
                    modifier = Modifier.fillMaxWidth()
                )

                latestUrl?.let { url ->
                    Surface(
                        color = LiquidPalette.SecondarySurface,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("新链接已生成（原始凭据仅展示这一次）：", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                            Text(url, color = LiquidPalette.TextPrimary, fontSize = 11.sp, maxLines = 3)
                            LiquidGlassButton(
                                text = "复制分享链接",
                                icon = Icons.Rounded.ContentCopy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                copyToClipboardSafe("share_url", url, "临时分享链接已复制")
                            }
                        }
                    }
                }

                IosHairlineDivider()
                Text(
                    text = if (loadingList) "加载有效分享中..." else "当前有效分享（${items.size}）",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp
                )
                if (items.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 150.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(items, key = { it.ref }) { s ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        s.relPath.substringAfterLast('/'),
                                        color = LiquidPalette.TextPrimary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "已用 ${s.used}/${s.maxDownloads} · 截止 ${formatEpoch(s.expiresAt)}${if (s.hasPassword) " · 需口令" else ""}",
                                        color = LiquidPalette.TextMuted,
                                        fontSize = 10.sp
                                    )
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        hubClient.revokeShareLink(activeHost, config.hubPort, config.hubToken, s.ref)
                                            .onSuccess {
                                                Toast.makeText(context, "已撤销该分享链接", Toast.LENGTH_SHORT).show()
                                                refreshList()
                                            }
                                            .onFailure { Toast.makeText(context, "撤销失败: ${it.message}", Toast.LENGTH_SHORT).show() }
                                    }
                                }) {
                                    Text("撤销", color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !creating,
                onClick = {
                    creating = true
                    scope.launch {
                        hubClient.createShareLink(
                            host = activeHost,
                            port = config.hubPort,
                            token = config.hubToken,
                            path = filePath,
                            ttlSec = selectedTtlSec,
                            maxDownloads = selectedMaxDl,
                            password = password.trim().ifEmpty { null }
                        ).onSuccess { res ->
                            val full = buildPublicShareUrl(config, activeHost, res.pathUrl)
                            latestUrl = full
                            copyToClipboardSafe("share_url", full, "已生成并复制临时分享链接")
                            refreshList()
                        }.onFailure {
                            Toast.makeText(context, "生成失败：${it.message}", Toast.LENGTH_SHORT).show()
                        }
                        creating = false
                    }
                }
            ) {
                Text(if (creating) "生成中..." else "生成短链", color = LiquidPalette.FireflyTeal, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextMuted)
            }
        }
    )
}

@Composable
internal fun FilesSession.DropBoxDialog(
    onDismiss: () -> Unit
) {
    var ttlSec by remember { mutableLongStateOf(24L * 3600L) }
    var maxFiles by remember { mutableIntStateOf(20) }
    var maxFileMb by remember { mutableIntStateOf(128) }
    var creating by remember { mutableStateOf(false) }
    var latestUrl by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<DropBoxItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    fun refreshList() {
        loading = true
        scope.launch {
            hubClient.listDropBoxes(activeHost, config.hubPort, config.hubToken)
                .onSuccess { items = it.filter { d -> !d.revoked } }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refreshList() }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = { Text("临时匿名收件箱", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "发送链接给朋友或同学，对方可直接在浏览器上传文件到独立隔离暂存区，无法查看你的任何已有文件。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp
                )

                Text("有效期", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("1小时" to 3600L, "1天" to 86400L, "3天" to 259200L).forEach { (label, sec) ->
                        FilterChip(selected = ttlSec == sec, onClick = { ttlSec = sec }, label = { Text(label, fontSize = 11.sp) })
                    }
                }

                Text("最多接收文件数 / 单文件上限", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 20, 50).forEach { cnt ->
                        FilterChip(selected = maxFiles == cnt, onClick = { maxFiles = cnt }, label = { Text("${cnt}个", fontSize = 11.sp) })
                    }
                    listOf(64, 128, 256).forEach { mb ->
                        FilterChip(selected = maxFileMb == mb, onClick = { maxFileMb = mb }, label = { Text("${mb}M", fontSize = 11.sp) })
                    }
                }

                latestUrl?.let { url ->
                    Surface(
                        color = LiquidPalette.SecondarySurface,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("新收件箱链接已生成：", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                            Text(url, color = LiquidPalette.TextPrimary, fontSize = 11.sp, maxLines = 3)
                            LiquidGlassButton("复制投递链接", Icons.Rounded.ContentCopy, modifier = Modifier.fillMaxWidth()) {
                                copyToClipboardSafe("drop_url", url, "临时收件箱链接已复制")
                            }
                        }
                    }
                }

                IosHairlineDivider()
                Text(
                    if (loading) "加载收件箱列表中..." else "当前有效收件箱（${items.size}）",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp
                )
                if (items.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.heightIn(max = 150.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(items, key = { it.ref }) { d ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("编号 ${d.ref}", color = LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        "已收 ${d.acceptedFiles}/${d.maxFiles} 文件 · ${d.committedBytes / (1024 * 1024)}/${d.maxTotalBytes / (1024 * 1024)} MB · 截止 ${formatEpoch(d.expiresAt)}",
                                        color = LiquidPalette.TextMuted,
                                        fontSize = 10.sp
                                    )
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        hubClient.revokeDropBox(activeHost, config.hubPort, config.hubToken, d.ref)
                                            .onSuccess {
                                                Toast.makeText(context, "已撤销该收件箱", Toast.LENGTH_SHORT).show()
                                                refreshList()
                                            }
                                            .onFailure { Toast.makeText(context, "撤销失败: ${it.message}", Toast.LENGTH_SHORT).show() }
                                    }
                                }) {
                                    Text("撤销", color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !creating,
                onClick = {
                    creating = true
                    scope.launch {
                        val totalMb = (maxFileMb * 4).coerceIn(maxFileMb, 1024)
                        hubClient.createDropBox(
                            host = activeHost,
                            port = config.hubPort,
                            token = config.hubToken,
                            ttlSec = ttlSec,
                            maxFiles = maxFiles,
                            maxFileMb = maxFileMb,
                            maxTotalMb = totalMb
                        ).onSuccess { res ->
                            val full = buildPublicShareUrl(config, activeHost, res.pathUrl)
                            latestUrl = full
                            copyToClipboardSafe("drop_url", full, "已创建并复制收件箱链接")
                            refreshList()
                        }.onFailure {
                            Toast.makeText(context, "创建失败：${it.message}", Toast.LENGTH_SHORT).show()
                        }
                        creating = false
                    }
                }
            ) {
                Text(if (creating) "创建中..." else "新建收件箱", color = LiquidPalette.FireflyTeal, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextMuted)
            }
        }
    )
}
