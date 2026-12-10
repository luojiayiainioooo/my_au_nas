package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LocalThemeAppearance
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    config: ServerConfig,
    onSave: suspend (ServerConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var terminalName by remember { mutableStateOf(config.terminalName) }
    var pcName by remember { mutableStateOf(config.pcName) }
    var lanHost by remember { mutableStateOf(config.lanHost) }
    var directHost by remember { mutableStateOf(config.directHost) }
    var directTlsPort by remember { mutableStateOf(config.directTlsPort.toString()) }
    var directTlsPin by remember { mutableStateOf(config.directTlsPinSha256) }
    var hmacSecret by remember { mutableStateOf(config.hmacSecret) }
    var tailscaleHost by remember { mutableStateOf(config.tailscaleHost) }
    var hubPort by remember { mutableStateOf(config.hubPort.toString()) }
    var hubToken by remember { mutableStateOf(config.hubToken) }
    var nasPort by remember { mutableStateOf(config.nasPort.toString()) }
    var nasUser by remember { mutableStateOf(config.nasUsername) }
    var nasPass by remember { mutableStateOf(config.nasPassword) }
    var autoPkg by remember { mutableStateOf(config.autoLaunchPkg) }
    var autoLaunch by remember { mutableStateOf(config.autoLaunchOnReady) }
    var showSecrets by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var showThemeStudio by remember { mutableStateOf(false) }
    val currentAppearance = LocalThemeAppearance.current

    LaunchedEffect(config) {
        terminalName = config.terminalName
        pcName = config.pcName
        lanHost = config.lanHost
        directHost = config.directHost
        directTlsPort = config.directTlsPort.toString()
        directTlsPin = config.directTlsPinSha256
        hmacSecret = config.hmacSecret
        tailscaleHost = config.tailscaleHost
        hubPort = config.hubPort.toString()
        hubToken = config.hubToken
        nasPort = config.nasPort.toString()
        nasUser = config.nasUsername
        nasPass = config.nasPassword
        autoPkg = config.autoLaunchPkg
        autoLaunch = config.autoLaunchOnReady
    }

    fun buildEdited() = config.copy(
        terminalName = terminalName.trim().ifBlank { "My Home Terminal" },
        pcName = pcName.trim().ifBlank { "Windows 电脑" },
        lanHost = lanHost.trim(),
        directHost = directHost.trim(),
        directTlsPort = directTlsPort.toIntOrNull() ?: 29443,
        directTlsPinSha256 = directTlsPin.trim().lowercase().replace(":", ""),
        hmacSecret = hmacSecret.trim(),
        tailscaleHost = tailscaleHost.trim(),
        hubPort = hubPort.toIntOrNull() ?: 5245,
        hubToken = hubToken.trim(),
        nasPort = nasPort.toIntOrNull() ?: 5244,
        nasUsername = nasUser.trim().ifBlank { "admin" },
        nasPassword = nasPass,
        autoLaunchPkg = autoPkg.trim(),
        autoLaunchOnReady = autoLaunch
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("连接与开源自配中心", color = LiquidPalette.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Text(
            "所有地址与密钥仅加密保存在本机，应用源码不含任何个人凭据，可直接开源分享。",
            color = LiquidPalette.TextSecondary,
            fontSize = 12.sp
        )

        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("外观与皮肤自定义", color = LiquidPalette.FireflyTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "当前皮肤：${currentAppearance.resolvedPreset().name} · 可导入背景图、图标并自由调整字体颜色",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                LiquidGlassButton(
                    text = "自定义",
                    icon = Icons.Rounded.Palette,
                    onClick = { showThemeStudio = true }
                )
            }
        }

        if (showThemeStudio) {
            ThemeStudioDialog(
                current = currentAppearance,
                isFirstLaunch = false,
                onDismiss = { showThemeStudio = false }
            )
        }

        LiquidGlassCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("名称与服务器地址（IP 默认隐藏）", color = LiquidPalette.FireflyTeal, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { showSecrets = !showSecrets }) {
                    Icon(
                        imageVector = if (showSecrets) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "显示或隐藏敏感信息",
                        tint = LiquidPalette.TextSecondary
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            GlassInput("终端显示名称", terminalName, { terminalName = it }, "例如：My Home NAS")
            Spacer(Modifier.height(8.dp))
            GlassInput("电脑显示名称", pcName, { pcName = it }, "例如：我的游戏主机")
            Spacer(Modifier.height(8.dp))
            GlassInput("家庭局域网 IP（在家优先直连）", lanHost, { lanHost = it }, "例如：192.168.1.100", isSecret = !showSecrets)
            Spacer(Modifier.height(8.dp))
            GlassInput("⚡ 企业级 IPv6 / Dynv6 直连域名（免 Tailscale）", directHost, { directHost = it }, "例如：your-home.dynv6.net", isSecret = !showSecrets)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassInput("TLS 安全网关端口", directTlsPort, { directTlsPort = it }, "29443", Modifier.weight(1f))
                GlassInput("Tailscale 兜底（可选）", tailscaleHost, { tailscaleHost = it }, "留空即完全弃用", Modifier.weight(1f), isSecret = !showSecrets)
            }
            Spacer(Modifier.height(8.dp))
            GlassInput("TLS 证书 SHA-256 指纹（防中间人钉扎）", directTlsPin, { directTlsPin = it }, "64 位小写十六进制指纹", isSecret = !showSecrets)
            Spacer(Modifier.height(8.dp))
            GlassInput("HMAC 防重放密钥（留空复用 Hub Token）", hmacSecret, { hmacSecret = it }, "建议 32+ 字符随机密钥", isSecret = !showSecrets)
        }

        LiquidGlassCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("控制中枢与 OpenList 凭据", color = LiquidPalette.SkyCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { showSecrets = !showSecrets }) {
                    Icon(
                        imageVector = if (showSecrets) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "显示或隐藏密码",
                        tint = LiquidPalette.TextSecondary
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassInput("控制端口", hubPort, { hubPort = it }, "5245", Modifier.weight(1f))
                GlassInput("网盘端口", nasPort, { nasPort = it }, "5244", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            GlassInput("控制令牌 (Hub Token，可选)", hubToken, { hubToken = it }, "服务端 HUB_API_TOKEN", isSecret = !showSecrets)
            Spacer(Modifier.height(8.dp))
            GlassInput("OpenList 用户名", nasUser, { nasUser = it }, "admin")
            Spacer(Modifier.height(8.dp))
            GlassInput("OpenList 密码 / 密钥", nasPass, { nasPass = it }, "输入网盘密码", isSecret = !showSecrets)
        }

        if (showAppPicker) {
            RemoteAppPickerDialog(
                currentPkg = autoPkg,
                onSelect = { pkg ->
                    autoPkg = pkg
                    showAppPicker = false
                    scope.launch {
                        onSave(buildEdited().copy(autoLaunchPkg = pkg))
                        val msg = if (pkg.isBlank()) "已取消远控 App 联动" else "✅ 已选定远控 App"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { showAppPicker = false }
            )
        }

        LiquidGlassCard {
            Text("远程唤醒联动（免 Root）", color = LiquidPalette.FireflyGold, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("电脑就绪后自动打开远控 App", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                Switch(
                    checked = autoLaunch,
                    onCheckedChange = { autoLaunch = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
                )
            }
            Spacer(Modifier.height(10.dp))
            val currentAppLabel = remember(autoPkg) {
                if (autoPkg.isBlank()) "未选择（不联动）"
                else runCatching {
                    val pm = context.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(autoPkg, 0)).toString()
                }.getOrDefault(autoPkg)
            }
            Text("当前远控 App：$currentAppLabel", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (autoPkg.isNotBlank()) {
                Text("包名：$autoPkg", color = LiquidPalette.TextMuted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidGlassButton(
                    text = "选择本机 App",
                    icon = Icons.Rounded.Apps,
                    accentStart = Color(0xFF0EA5E9),
                    accentEnd = LiquidPalette.FireflyTeal,
                    modifier = Modifier.weight(1.3f),
                    onClick = { showAppPicker = true }
                )
                LiquidGlassButton(
                    text = "清空",
                    icon = Icons.Rounded.Close,
                    accentStart = Color(0xFF334155),
                    accentEnd = Color(0xFF475569),
                    modifier = Modifier.weight(0.8f),
                    onClick = {
                        autoPkg = ""
                        scope.launch {
                            onSave(buildEdited().copy(autoLaunchPkg = ""))
                            Toast.makeText(context, "已清空远控 App", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidGlassButton(
                text = "保存配置",
                icon = Icons.Rounded.Save,
                modifier = Modifier.weight(1f),
                onClick = {
                    scope.launch {
                        onSave(buildEdited())
                        Toast.makeText(context, "✅ 配置已保存", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            LiquidGlassButton(
                text = "测试连通",
                icon = Icons.Rounded.NetworkCheck,
                accentStart = Color(0xFF0EA5E9),
                accentEnd = Color(0xFF6366F1),
                modifier = Modifier.weight(1f),
                onClick = {
                    scope.launch {
                        val edited = buildEdited()
                        onSave(edited)
                        testResult = "正在测速..."
                        val ep = SmartEndpointResolver.resolve(edited)
                        if (ep.host.isBlank()) {
                            testResult = "❌ 未填写任何 IP"
                            return@launch
                        }
                        val hubRes = HomeHubClient().fetchStatus(ep.host, edited.hubPort, edited.hubToken)
                        val nasRes = OpenListClient().listDir(ep.host, edited.nasPort, edited.nasUsername, edited.nasPassword, "/", false)
                        val routeText = when (ep.routeType) {
                            io.github.auconputer.app.data.RouteType.LAN -> "局域网直连"
                            io.github.auconputer.app.data.RouteType.TAILSCALE -> "Tailscale 加密"
                            else -> "未知"
                        }
                        testResult = buildString {
                            append("路由: $routeText (${ep.latencyMs}ms)\n")
                            append("控制中枢: ${if (hubRes.isSuccess) "✅ 正常" else "❌ ${hubRes.exceptionOrNull()?.message}"}\n")
                            append("轻 NAS 网盘: ${if (nasRes.isSuccess) "✅ 正常 (${nasRes.getOrNull()?.size ?: 0} 项)" else "❌ ${nasRes.exceptionOrNull()?.message}"}")
                        }
                    }
                }
            )
        }

        if (testResult != null) {
            LiquidGlassCard(contentPadding = 14.dp, tintColor = Color(0x222DD4BF)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LiquidPalette.FireflyTeal)
                    Text(testResult ?: "", color = LiquidPalette.TextPrimary, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
        }

        // 客户端专属：户外非家庭 Wi-Fi 自动 Tailscale 隧道配置卡片
        io.github.auconputer.app.edition.EditionRuntime.RenderClientTailscaleSettingsCard(
            config = config,
            onConfigChanged = { updated ->
                scope.launch { onSave(updated) }
            }
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidGlassButton(
                text = "导出 JSON",
                icon = Icons.Rounded.ContentCopy,
                accentStart = Color(0x33475569),
                accentEnd = Color(0x33334155),
                modifier = Modifier.weight(1f),
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("config", buildEdited().toJsonString()))
                    Toast.makeText(context, "✅ 配置 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }
            )
            LiquidGlassButton(
                text = "粘贴导入",
                icon = Icons.Rounded.ContentPaste,
                accentStart = Color(0x33475569),
                accentEnd = Color(0x33334155),
                modifier = Modifier.weight(1f),
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val raw = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    runCatching { ServerConfig.fromJsonString(raw) }
                        .onSuccess { imported ->
                            scope.launch {
                                onSave(imported)
                                Toast.makeText(context, "✅ 已导入配置并生效", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .onFailure { Toast.makeText(context, "剪贴板不是有效的配置 JSON", Toast.LENGTH_SHORT).show() }
                }
            )
        }
    }
}

@Composable
private fun GlassInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isSecret: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, color = LiquidPalette.TextSecondary, fontSize = 12.sp) },
        placeholder = { Text(placeholder, color = LiquidPalette.TextMuted, fontSize = 13.sp) },
        singleLine = true,
        visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LiquidPalette.TextPrimary,
            unfocusedTextColor = LiquidPalette.TextPrimary,
            focusedBorderColor = LiquidPalette.FireflyTeal,
            unfocusedBorderColor = Color(0x38FFFFFF),
            focusedContainerColor = Color(0x20000000),
            unfocusedContainerColor = Color(0x16000000)
        ),
        modifier = modifier.fillMaxWidth()
    )
}

private data class InstalledAppEntry(
    val label: String,
    val pkg: String,
    val isCommonRemote: Boolean
)

@Composable
private fun RemoteAppPickerDialog(
    currentPkg: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }

    val allApps = remember(context) {
        val remoteKeywords = listOf(
            "uuremote", "gameviewer", "todesk", "sunlogin", "oray",
            "limelight", "moonlight", "parsec", "rustdesk", "flutter_hbb",
            "rdc", "anydesk", "teamviewer", "steamlink", "raylink", "desk"
        )
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val selfPkg = context.packageName
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == selfPkg) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                val lower = "$label $pkg".lowercase()
                val isRemote = remoteKeywords.any { lower.contains(it) }
                InstalledAppEntry(label, pkg, isRemote)
            }
            .distinctBy { it.pkg }
            .sortedWith(
                compareByDescending<InstalledAppEntry> { it.pkg == currentPkg }
                    .thenByDescending { it.isCommonRemote }
                    .thenBy { it.label.lowercase() }
            )
    }

    val filtered = remember(query, allApps) {
        val q = query.trim().lowercase()
        if (q.isBlank()) allApps
        else allApps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF20F1B33),
        titleContentColor = LiquidPalette.TextPrimary,
        title = {
            Column {
                Text("选择远控 App", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("常见远控应用已置顶，支持搜索本机任意应用", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("搜索应用名称或包名", color = LiquidPalette.TextMuted, fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = LiquidPalette.FireflyTeal) },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal,
                        unfocusedBorderColor = Color(0x38FFFFFF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) {
                        Text("未找到匹配的应用", color = LiquidPalette.TextMuted, fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.pkg }) { app ->
                            val selected = app.pkg == currentPkg
                            LiquidGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = 10.dp,
                                tintColor = if (selected) Color(0x332DD4BF) else Color(0x18FFFFFF),
                                modifier = Modifier.clickable { onSelect(app.pkg) }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (app.isCommonRemote) "⭐ ${app.label}" else app.label,
                                            color = LiquidPalette.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                        Text(app.pkg, color = LiquidPalette.TextMuted, fontSize = 11.sp)
                                    }
                                    if (selected) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = "已选中", tint = LiquidPalette.FireflyTeal)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect("") }) {
                Text("不联动", color = LiquidPalette.DangerCoral)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = LiquidPalette.TextMuted)
            }
        }
    )
}
