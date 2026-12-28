package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.*
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 户外边缘连接网关（Edge Gateway）可视化管理弹窗：
 * 支持动态管理 TCP 零知识隧道（/edge-relay/v1/dial）与 HTTP 子路径反代（/edge-proxy/<id>/），
 * 可用于自有安卓 App 后端业务、PC 服务与局域网 Web 工具的公网 5G 安全直连。
 */
@Composable
fun EdgeGatewayDialog(
    config: ServerConfig,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { HomeHubClient() }

    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf<EdgeGatewayState?>(null) }
    var resolvedEp by remember { mutableStateOf<ResolvedEndpoint?>(null) }

    var showCreateDialog by remember { mutableStateOf(false) }
    var secretBanner by remember { mutableStateOf<EdgeCreateResult?>(null) }
    var pendingDelete by remember { mutableStateOf<EdgeAppItem?>(null) }

    fun copyText(label: String, text: String, sensitive: Boolean = false) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= 24) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        cm.setPrimaryClip(clip)
        Toast.makeText(context, "已复制 $label", Toast.LENGTH_SHORT).show()
    }

    fun resolvePort(ep: ResolvedEndpoint): Int = ep.hubPort

    suspend fun reload() {
        loading = true
        errorMsg = null
        val ep = SmartEndpointResolver.resolve(config, forceRefresh = false)
        resolvedEp = ep
        if (ep.host.isBlank()) {
            errorMsg = "当前无法连接到家庭 Hub，请检查网络配置"
            loading = false
            return
        }
        client.fetchEdgeApps(ep.host, resolvePort(ep), config.hubToken)
            .onSuccess { state = it }
            .onFailure { errorMsg = it.message ?: "加载户外连接网关失败" }
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("户外连接网关", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "TCP 隧道 · HTTP 反代 · 安卓业务底座",
                        fontSize = 12.sp,
                        color = LiquidPalette.TextSecondary
                    )
                }
                IconButton(onClick = { scope.launch { reload() } }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = LiquidPalette.FireflyTeal)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                state?.let { st ->
                    // 网关摘要卡：域名、证书指纹与本机安全业务端口段
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(AppleInputRadius))
                            .background(LiquidPalette.SecondarySurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val endpointText = if (st.ddnsHost.isNotBlank()) "${st.ddnsHost}:${st.tlsPort}" else "未配置公网域名（仅局域网）"
                        Text("公网入口：$endpointText", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = LiquidPalette.TextPrimary)
                        Text(
                            "本机业务段：127.0.0.1:${st.localBizPortRange}（可挂 PocketBase / 自研后端）",
                            fontSize = 11.sp,
                            color = LiquidPalette.TextSecondary
                        )
                        if (st.certPin.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "TLS 指纹：${st.certPin.take(16)}…",
                                    fontSize = 11.sp,
                                    color = LiquidPalette.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                TextButton(
                                    onClick = { copyText("TLS 证书指纹", st.certPin) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text("复制指纹", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), color = LiquidPalette.FireflyTeal)
                        }
                    }
                    errorMsg != null -> {
                        Text(errorMsg.orEmpty(), color = Color(0xFFFF6B6B), fontSize = 13.sp)
                    }
                    state?.apps.isNullOrEmpty() -> {
                        Text(
                            "暂无动态接入应用。点击下方「新建应用」即可为自有软件或局域网服务生成公网加密入口。",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state!!.apps, key = { it.id }) { app ->
                                EdgeAppRowCard(
                                    app = app,
                                    onCopyUrl = {
                                        if (app.publicUrl.isNotBlank()) copyText("公网地址", app.publicUrl)
                                    },
                                    onToggle = { next ->
                                        val ep = resolvedEp ?: return@EdgeAppRowCard
                                        scope.launch {
                                            client.toggleEdgeApp(ep.host, resolvePort(ep), config.hubToken, app.id, next)
                                                .onSuccess { reload() }
                                                .onFailure { Toast.makeText(context, it.message ?: "操作失败", Toast.LENGTH_SHORT).show() }
                                        }
                                    },
                                    onRotate = {
                                        val ep = resolvedEp ?: return@EdgeAppRowCard
                                        scope.launch {
                                            client.rotateEdgeAppToken(ep.host, resolvePort(ep), config.hubToken, app.id)
                                                .onSuccess { newTok ->
                                                    secretBanner = EdgeCreateResult(
                                                        id = app.id,
                                                        kind = app.kind,
                                                        upstream = app.upstream,
                                                        publicMode = app.publicMode,
                                                        token = newTok,
                                                        publicUrl = app.publicUrl,
                                                        certPin = state?.certPin.orEmpty()
                                                    )
                                                }
                                                .onFailure { Toast.makeText(context, it.message ?: "轮换失败", Toast.LENGTH_SHORT).show() }
                                        }
                                    },
                                    onDelete = { pendingDelete = app }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { showCreateDialog = true }) {
                Text("新建应用", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )

    if (showCreateDialog) {
        CreateEdgeAppDialog(
            onDismiss = { showCreateDialog = false },
            onSubmit = { id, name, kind, upstream, publicMode, maxConns ->
                val ep = resolvedEp ?: return@CreateEdgeAppDialog
                scope.launch {
                    client.createEdgeApp(ep.host, resolvePort(ep), config.hubToken, id, name, kind, upstream, publicMode, maxConns)
                        .onSuccess { res ->
                            showCreateDialog = false
                            secretBanner = res
                            reload()
                        }
                        .onFailure {
                            Toast.makeText(context, it.message ?: "创建失败", Toast.LENGTH_LONG).show()
                        }
                }
            }
        )
    }

    secretBanner?.let { res ->
        val jsonSnippet = remember(res) {
            JSONObject()
                .put("id", res.id)
                .put("kind", res.kind)
                .put("public_url", res.publicUrl)
                .put("token", res.token)
                .put("cert_pin_sha256", res.certPin)
                .toString(2)
        }
        AlertDialog(
            onDismissRequest = { secretBanner = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("应用凭据（仅展示一次）", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "服务端账本仅存 SHA-256 哈希，关闭后无法再次查看明文令牌（丢失可随时轮换）。",
                        fontSize = 12.sp,
                        color = LiquidPalette.TextSecondary
                    )
                    Text("应用 ID：${res.id}", fontSize = 12.sp, color = LiquidPalette.TextPrimary)
                    if (res.publicUrl.isNotBlank()) {
                        Text("接入地址：${res.publicUrl}", fontSize = 12.sp, color = LiquidPalette.TextPrimary)
                    }
                    Text("独立令牌：${res.token}", fontSize = 11.sp, color = LiquidPalette.FireflyTeal)
                }
            },
            confirmButton = {
                TextButton(onClick = { copyText("接入配置 JSON", jsonSnippet, sensitive = true) }) {
                    Text("复制 JSON")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { copyText("独立令牌", res.token, sensitive = true) }) { Text("复制令牌") }
                    TextButton(onClick = { secretBanner = null }) { Text("我已保存") }
                }
            }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("删除接入应用？") },
            text = { Text("将永久删除「${target.name}（${target.id}）」，其令牌与公网映射立即失效。") },
            confirmButton = {
                TextButton(onClick = {
                    val ep = resolvedEp
                    pendingDelete = null
                    if (ep != null) {
                        scope.launch {
                            client.deleteEdgeApp(ep.host, resolvePort(ep), config.hubToken, target.id)
                                .onSuccess { reload() }
                                .onFailure { Toast.makeText(context, it.message ?: "删除失败", Toast.LENGTH_SHORT).show() }
                        }
                    }
                }) { Text("删除", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EdgeAppRowCard(
    app: EdgeAppItem,
    onCopyUrl: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit
) {
    val kindLabel = if (app.kind == "tcp_tunnel") "TCP 隧道" else if (app.publicMode) "HTTP 反代 · 公开业务" else "HTTP 反代 · 私有"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AppleInputRadius))
            .background(LiquidPalette.SecondarySurface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(app.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LiquidPalette.TextPrimary)
                Text("${app.id} · $kindLabel", fontSize = 11.sp, color = LiquidPalette.FireflyTeal)
            }
            Switch(checked = app.enabled, onCheckedChange = onToggle)
        }
        Text("上游：${app.upstream}", fontSize = 12.sp, color = LiquidPalette.TextSecondary)
        Text(
            "活跃 ${app.activeConns}/${app.maxConns} · 请求 ${app.totalRequests} · ↑${formatCompactBytes(app.bytesIn)} ↓${formatCompactBytes(app.bytesOut)}",
            fontSize = 11.sp,
            color = LiquidPalette.TextSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            if (app.publicUrl.isNotBlank()) {
                TextButton(onClick = onCopyUrl, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("复制地址", fontSize = 12.sp)
                }
            }
            TextButton(onClick = onRotate, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("轮换令牌", fontSize = 12.sp)
            }
            TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("删除", fontSize = 12.sp, color = Color(0xFFFF6B6B))
            }
        }
    }
}

@Composable
private fun CreateEdgeAppDialog(
    onDismiss: () -> Unit,
    onSubmit: (id: String, name: String, kind: String, upstream: String, publicMode: Boolean, maxConns: Int) -> Unit
) {
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("http_proxy") }
    var upstream by remember { mutableStateOf("127.0.0.1:18080") }
    var publicMode by remember { mutableStateOf(false) }
    var maxConns by remember { mutableStateOf("4") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        title = { Text("新建户外接入应用", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = kind == "http_proxy",
                        onClick = { kind = "http_proxy" },
                        label = { Text("HTTP 反代") }
                    )
                    FilterChip(
                        selected = kind == "tcp_tunnel",
                        onClick = { kind = "tcp_tunnel"; publicMode = false },
                        label = { Text("TCP 隧道") }
                    )
                }
                OutlinedTextField(
                    value = id,
                    onValueChange = { id = it },
                    label = { Text("应用 ID（3-64位英文/数字/-/_）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("显示名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = upstream,
                    onValueChange = { upstream = it },
                    label = { Text("上游 IP:端口（私网或 127.0.0.1:18000-19999）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = maxConns,
                    onValueChange = { maxConns = it.filter(Char::isDigit).take(2) },
                    label = { Text("最大并发数（1-16，默认 4）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (kind == "http_proxy") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("公开业务模式", fontSize = 13.sp, color = LiquidPalette.TextPrimary)
                            Text("由安卓 App 后端自行校验用户登录", fontSize = 11.sp, color = LiquidPalette.TextSecondary)
                        }
                        Switch(checked = publicMode, onCheckedChange = { publicMode = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = id.trim().length >= 3 && name.isNotBlank() && upstream.contains(':'),
                onClick = {
                    onSubmit(id, name, kind, upstream, publicMode, maxConns.toIntOrNull()?.coerceIn(1, 16) ?: 4)
                }
            ) { Text("创建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatCompactBytes(bytes: Long): String {
    if (bytes < 1024L) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1fKB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1fMB", mb)
    return String.format("%.2fGB", mb / 1024.0)
}
