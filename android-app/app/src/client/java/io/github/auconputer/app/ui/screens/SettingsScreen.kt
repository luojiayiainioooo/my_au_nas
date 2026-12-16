package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.edition.EditionRuntime
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.GlassInput
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.IosLargeHeader
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LocalThemeAppearance
import io.github.auconputer.app.ui.glass.appleSpring
import io.github.auconputer.app.ui.glass.appleTween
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
    var showSecurityAdvanced by remember {
        mutableStateOf(config.directTlsPinSha256.isNotBlank() || config.hmacSecret.isNotBlank())
    }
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
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        IosLargeHeader(title = "设置")

        // 外观分组
        IosGroupedSection(title = "外观") {
            IosGroupedRow(
                title = "外观与皮肤",
                subtitle = currentAppearance.resolvedPreset().name,
                icon = Icons.Rounded.Palette,
                iconTint = LiquidPalette.FireflyTeal,
                showDivider = false,
                onClick = { showThemeStudio = true },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = LiquidPalette.TextMuted
                    )
                }
            )
        }

        if (showThemeStudio) {
            ThemeStudioDialog(
                current = currentAppearance,
                isFirstLaunch = false,
                onDismiss = { showThemeStudio = false }
            )
        }

        // 服务器与连接分组
        IosGroupedSection(
            title = "服务器与连接",
            footer = "地址与密钥仅保存在本机。"
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("显示敏感字段", color = LiquidPalette.TextSecondary, fontSize = 14.sp)
                IconButton(onClick = { showSecrets = !showSecrets }) {
                    Icon(
                        imageVector = if (showSecrets) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "显示或隐藏敏感信息",
                        tint = LiquidPalette.TextSecondary
                    )
                }
            }
            IosHairlineDivider()
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassInput("终端名称", terminalName, { terminalName = it }, "My Home NAS")
                GlassInput("电脑名称", pcName, { pcName = it }, "桌面主机")
                GlassInput("局域网 IP", lanHost, { lanHost = it }, "192.168.1.100", isSecret = !showSecrets)
                GlassInput("IPv6 直连域名", directHost, { directHost = it }, "your-home.dynv6.net", isSecret = !showSecrets)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassInput("TLS 端口", directTlsPort, { directTlsPort = it }, "29443", Modifier.weight(1f))
                    GlassInput("Tailscale 地址", tailscaleHost, { tailscaleHost = it }, "可选", Modifier.weight(1f), isSecret = !showSecrets)
                }
            }
            IosHairlineDivider()
            val chevronRotation by animateFloatAsState(
                targetValue = if (showSecurityAdvanced) 90f else 0f,
                animationSpec = appleSpring(),
                label = "secChevron"
            )
            IosGroupedRow(
                title = "TLS 指纹与 HMAC 密钥",
                showDivider = showSecurityAdvanced,
                onClick = { showSecurityAdvanced = !showSecurityAdvanced },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = LiquidPalette.TextMuted,
                        modifier = Modifier.rotate(chevronRotation)
                    )
                }
            )
            AnimatedVisibility(
                visible = showSecurityAdvanced,
                enter = expandVertically(appleTween()) + fadeIn(appleTween()),
                exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassInput("TLS 证书指纹", directTlsPin, { directTlsPin = it }, "64 位 SHA-256 十六进制", isSecret = !showSecrets)
                    GlassInput("HMAC 密钥", hmacSecret, { hmacSecret = it }, "服务端 HUB_HMAC_SECRET", isSecret = !showSecrets)
                }
            }
        }

        // 服务与凭据分组
        IosGroupedSection(title = "服务与凭据") {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassInput("控制端口", hubPort, { hubPort = it }, "5245", Modifier.weight(1f))
                    GlassInput("网盘端口", nasPort, { nasPort = it }, "5244", Modifier.weight(1f))
                }
                GlassInput("控制令牌", hubToken, { hubToken = it }, "服务端 HUB_API_TOKEN", isSecret = !showSecrets)
                GlassInput("网盘用户名", nasUser, { nasUser = it }, "admin")
                GlassInput("网盘密码", nasPass, { nasPass = it }, "输入网盘密码", isSecret = !showSecrets)
            }
        }

        if (showAppPicker) {
            RemoteAppPickerDialog(
                currentPkg = autoPkg,
                onSelect = { pkg ->
                    autoPkg = pkg
                    showAppPicker = false
                    scope.launch {
                        onSave(buildEdited().copy(autoLaunchPkg = pkg))
                        val msg = if (pkg.isBlank()) "已取消远控联动" else "已选定远控 App"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { showAppPicker = false }
            )
        }

        // 远程唤醒联动分组
        val currentAppLabel = remember(autoPkg) {
            if (autoPkg.isBlank()) "未选择"
            else runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(autoPkg, 0)).toString()
            }.getOrDefault(autoPkg)
        }
        IosGroupedSection(title = "远程唤醒联动") {
            IosGroupedRow(
                title = "就绪后自动打开远控",
                showDivider = true,
                trailing = {
                    IosSwitch(
                        checked = autoLaunch,
                        onCheckedChange = { autoLaunch = it }
                    )
                }
            )
            IosGroupedRow(
                title = "远控应用",
                subtitle = if (autoPkg.isBlank()) currentAppLabel else "$currentAppLabel · $autoPkg",
                icon = Icons.Rounded.Apps,
                iconTint = LiquidPalette.FireflyTeal,
                showDivider = true,
                onClick = { showAppPicker = true },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = LiquidPalette.TextMuted
                    )
                }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiquidGlassButton(
                    text = "选择应用",
                    icon = Icons.Rounded.Apps,
                    accentStart = LiquidPalette.FireflyTeal,
                    modifier = Modifier.weight(1.2f),
                    onClick = { showAppPicker = true }
                )
                LiquidGlassButton(
                    text = "清空",
                    icon = Icons.Rounded.Close,
                    accentStart = LiquidPalette.SecondarySurface,
                    modifier = Modifier.weight(0.8f),
                    onClick = {
                        autoPkg = ""
                        scope.launch {
                            onSave(buildEdited().copy(autoLaunchPkg = ""))
                            Toast.makeText(context, "已清空远控应用", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }

        // 保存与测速操作
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidGlassButton(
                text = "保存",
                icon = Icons.Rounded.Save,
                accentStart = LiquidPalette.FireflyTeal,
                modifier = Modifier.weight(1f),
                onClick = {
                    scope.launch {
                        onSave(buildEdited())
                        SmartEndpointResolver.invalidate()
                        Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            LiquidGlassButton(
                text = "测试连接",
                icon = Icons.Rounded.NetworkCheck,
                accentStart = LiquidPalette.SecondarySurface,
                modifier = Modifier.weight(1f),
                onClick = {
                    scope.launch {
                        val edited = buildEdited()
                        onSave(edited)
                        testResult = "正在测速..."
                        val ep = SmartEndpointResolver.resolve(edited, forceRefresh = true)
                        if (ep.host.isBlank()) {
                            testResult = "未填写服务器地址"
                            return@launch
                        }
                        val hubRes = HomeHubClient().fetchStatus(ep.host, edited.hubPort, edited.hubToken)
                        val nasRes = OpenListClient().listDir(ep.host, edited.nasPort, edited.nasUsername, edited.nasPassword, "/", false)
                        val routeText = when (ep.routeType) {
                            RouteType.LAN -> "局域网直连"
                            RouteType.DIRECT_IPV6 -> "IPv6 TLS 直连"
                            RouteType.TAILSCALE -> "Tailscale"
                            else -> "未知"
                        }
                        testResult = buildString {
                            append("路由: $routeText (${ep.latencyMs}ms)\n")
                            append("控制中枢: ${if (hubRes.isSuccess) "正常" else hubRes.exceptionOrNull()?.message ?: "异常"}\n")
                            append("网盘服务: ${if (nasRes.isSuccess) "正常 (${nasRes.getOrNull()?.size ?: 0} 项)" else nasRes.exceptionOrNull()?.message ?: "异常"}")
                        }
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = testResult != null,
            enter = expandVertically(appleTween()) + fadeIn(appleTween()),
            exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
        ) {
            LiquidGlassCard(contentPadding = 14.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                    Text(
                        text = testResult.orEmpty(),
                        color = LiquidPalette.TextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        // 客户端专属：AI 助手系统通知后台常驻设置
        EditionRuntime.RenderClientAiPushSettingsCard(
            config = config,
            onConfigChanged = { updated ->
                scope.launch { onSave(updated) }
            }
        )

        // 客户端专属：户外 Tailscale 隧道配置
        EditionRuntime.RenderClientTailscaleSettingsCard(
            config = config,
            onConfigChanged = { updated ->
                scope.launch { onSave(updated) }
            }
        )

        // 客户端专属：学习与离线缓存管理
        EditionRuntime.RenderClientStudyCacheSettingsCard()

        // 备份与导入分组
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidGlassButton(
                text = "导出 JSON",
                icon = Icons.Rounded.ContentCopy,
                accentStart = LiquidPalette.SecondarySurface,
                modifier = Modifier.weight(1f),
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("config", buildEdited().toJsonString()))
                    Toast.makeText(context, "配置已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }
            )
            LiquidGlassButton(
                text = "粘贴导入",
                icon = Icons.Rounded.ContentPaste,
                accentStart = LiquidPalette.SecondarySurface,
                modifier = Modifier.weight(1f),
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val raw = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    runCatching { ServerConfig.fromJsonString(raw) }
                        .onSuccess { imported ->
                            scope.launch {
                                onSave(imported)
                                Toast.makeText(context, "已导入配置", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .onFailure { Toast.makeText(context, "剪贴板不是有效的配置 JSON", Toast.LENGTH_SHORT).show() }
                }
            )
        }
    }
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
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = {
            Text("选择远控应用", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("搜索应用或包名", color = LiquidPalette.TextMuted, fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = LiquidPalette.FireflyTeal) },
                    shape = RoundedCornerShape(AppleInputRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal,
                        unfocusedBorderColor = LiquidPalette.CardBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) {
                        Text("未找到匹配应用", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .clip(RoundedCornerShape(AppleInputRadius))
                            .background(LiquidPalette.SecondarySurface)
                    ) {
                        itemsIndexed(filtered, key = { _, item -> item.pkg }) { idx, app ->
                            val selected = app.pkg == currentPkg
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(app.pkg) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    Text(app.pkg, color = LiquidPalette.TextMuted, fontSize = 12.sp)
                                }
                                if (selected) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = "已选中", tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (idx < filtered.lastIndex) {
                                IosHairlineDivider(startIndent = 12.dp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(shape = CircleShape, onClick = { onSelect("") }) {
                Text("不联动", color = LiquidPalette.SystemRed, fontSize = 14.sp)
            }
        },
        dismissButton = {
            TextButton(shape = CircleShape, onClick = onDismiss) {
                Text("取消", color = LiquidPalette.TextMuted, fontSize = 14.sp)
            }
        }
    )
}
