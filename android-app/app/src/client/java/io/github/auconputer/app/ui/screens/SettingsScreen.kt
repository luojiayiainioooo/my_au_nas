package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.rounded.Public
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ConfigBackupCodec
import io.github.auconputer.app.data.ConfigBackupException
import io.github.auconputer.app.data.DiscoveredNas
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.LatestReleaseResult
import io.github.auconputer.app.data.NasDiscovery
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
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 客户端设置页。表单是可编辑草稿，保存和导入都通过上层的 onSave 写入同一个配置仓库。
 * 备份导出读取点击时的草稿，不为导出隐式写盘；检查版本与连接测速互相独立。
 */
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
    var showDiscovery by remember { mutableStateOf(false) }
    var discoveryDraft by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var showThemeStudio by remember { mutableStateOf(false) }
    val currentAppearance = LocalThemeAppearance.current

    // 即便导入值和已保存值相同，也要把未保存的草稿恢复为导入内容。
    fun applyConfig(config: ServerConfig) {
        discoveryDraft = false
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

    LaunchedEffect(config) { applyConfig(config) }

    // 在原配置上复制表单字段，保留其他设置卡片管理的开关。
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
                LiquidGlassButton(
                    text = "扫描局域网 NAS",
                    icon = Icons.Rounded.NetworkCheck,
                    accentStart = LiquidPalette.SecondarySurface,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showDiscovery = true }
                )
                if (discoveryDraft) {
                    Text(
                        "发现的设备未经验证。保存或测试连接前，请核对地址、控制端口和凭据。",
                        color = LiquidPalette.TextSecondary, fontSize = 13.sp
                    )
                }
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

        if (showDiscovery) {
            NasDiscoveryDialog(
                onDismiss = { showDiscovery = false },
                onSelect = { nas ->
                    // 发现不是配对：仅填草稿，不调用保存、测速或证书信任逻辑。
                    lanHost = nas.host
                    hubPort = nas.port.toString()
                    testResult = null
                    discoveryDraft = true
                    showDiscovery = false
                    Toast.makeText(context, "已填入地址和控制端口，请核对设备与凭据后再保存", Toast.LENGTH_LONG).show()
                }
            )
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

        ViewerTokenCard()

        if (showAppPicker) {
            RemoteAppPickerDialog(
                currentPkg = autoPkg,
                onSelect = { pkg ->
                    autoPkg = pkg
                    showAppPicker = false
                    // 远控选择器原本会连同所有草稿一起保存，不能借此隐式启用刚发现的设备。
                    if (discoveryDraft) {
                        Toast.makeText(context, "已选择，请核对 NAS 后一起保存", Toast.LENGTH_SHORT).show()
                        return@RemoteAppPickerDialog
                    }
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
                        if (discoveryDraft) {
                            Toast.makeText(context, "已清空，请核对 NAS 后一起保存", Toast.LENGTH_SHORT).show()
                        } else scope.launch {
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

        // 客户端专属：户外边缘连接网关（TCP 隧道 / HTTP 反代 / 安卓业务底座）
        var showEdgeGateway by remember { mutableStateOf(false) }
        IosGroupedSection(title = "户外连接网关") {
            IosGroupedRow(
                title = "Edge Gateway（TCP 隧道 / HTTP 反代）",
                subtitle = "管理自有软件与安卓业务后端公网入口",
                icon = Icons.Rounded.Public,
                iconTint = LiquidPalette.FireflyTeal,
                showDivider = false,
                onClick = { showEdgeGateway = true },
                trailing = { SettingsChevron() }
            )
        }
        if (showEdgeGateway) {
            EdgeGatewayDialog(
                config = config,
                onDismiss = { showEdgeGateway = false }
            )
        }

        ConfigBackupSection(edited = { buildEdited() }) { imported ->
            onSave(imported)
            applyConfig(imported)
            showSecrets = false
            testResult = null
        }
        ManualReleaseSection()
    }
}

/** 扫描任务与弹窗同寿命。退出、选中候选或重新扫描时，旧协程会释放系统监听器。 */
@Composable
private fun NasDiscoveryDialog(onDismiss: () -> Unit, onSelect: (DiscoveredNas) -> Unit) {
    val context = LocalContext.current
    var round by remember { mutableStateOf(0) }
    var scanning by remember { mutableStateOf(true) }
    var devices by remember { mutableStateOf(emptyList<DiscoveredNas>()) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(round) {
        devices = emptyList()
        failure = null
        scanning = true
        try {
            devices = NasDiscovery.scan(context) { devices = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            failure = "系统未允许局域网发现，请检查网络权限。"
        } catch (_: Exception) {
            failure = "无法扫描，请检查局域网连接后重试。"
        }
        scanning = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface,
        titleContentColor = LiquidPalette.TextPrimary,
        title = { Text("扫描局域网 NAS") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val hint = when {
                    scanning -> "正在查找同一网络中的设备，最多 8 秒…"
                    devices.isEmpty() -> "未发现设备。请确认已连接同一网络，且 NAS 已开启服务发现。"
                    else -> "找到 ${devices.size} 台设备。选择后仅填入地址，不会自动连接。"
                }
                Text(failure ?: hint, color = LiquidPalette.TextSecondary, fontSize = 14.sp)
                if (devices.isNotEmpty()) {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 300.dp)
                            .clip(RoundedCornerShape(AppleInputRadius)).background(LiquidPalette.SecondarySurface)
                    ) {
                        itemsIndexed(devices, key = { _, nas -> "${nas.host}:${nas.port}" }) { index, nas ->
                            val address = if (':' in nas.host) "[${nas.host}]" else nas.host
                            IosGroupedRow(
                                title = nas.serviceName, subtitle = "$address:${nas.port}",
                                showDivider = index < devices.lastIndex, onClick = { onSelect(nas) },
                                trailing = { SettingsChevron() }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!scanning) TextButton(onClick = { round++ }) { Text("重新扫描") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (scanning) "停止扫描" else "关闭") } }
    )
}

// SAF 的文档提供方可能不报告长度。按实际读入的字节数限流，避免误选大文件耗尽内存。
private const val MAX_BACKUP_BYTES = 1024 * 1024

private fun readBackup(context: Context, uri: Uri): ByteArray {
    require(uri.scheme == "content")
    val input = context.contentResolver.openInputStream(uri) ?: error("无法打开备份")
    return input.use { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            if (count == 0 || count > MAX_BACKUP_BYTES - output.size()) {
                throw ConfigBackupException("无法读取备份或文件超过 1 MiB")
            }
            output.write(buffer, 0, count)
        }
        val bytes = output.toByteArray()
        // 扩展名及 MIME 都可能被改写；魔数只用于筛选，真正的完整性检查交给 decrypt。
        if (!ConfigBackupCodec.isBackupBlob(bytes)) {
            throw ConfigBackupException("请选择有效的 ${ConfigBackupCodec.FILE_EXTENSION} 备份文件")
        }
        bytes
    }
}

/** 公共解析器允许旧版缺省字段；先排除无关 JSON，防止空对象把已有连接重置为默认值。 */
private fun parseConfigImport(raw: String): ServerConfig {
    require(raw.length in 1..MAX_BACKUP_BYTES)
    val json = JSONObject(raw)
    require(listOf("lanHost", "directHost", "tailscaleHost").any { json.opt(it) is String })
    for (key in listOf("hubPort", "nasPort", "directTlsPort")) {
        if (json.has(key)) require(json.get(key).toString().toIntOrNull()?.let { it in 1..65535 } == true)
    }
    return ServerConfig.fromJsonString(raw)
}

/**
 * 导出：输入口令 → 后台加密 → 系统选址 → 只写密文。导入：系统选文件 → 限量读取 →
 * 校验并解密 → 用户确认覆盖 → 交给设置页保存。取消选择或口令错误都不会触发保存。
 * 口令、文件内容和待确认配置只留在本次组合中，不放入 rememberSaveable、日志或临时文件。
 */
@Composable
private fun ConfigBackupSection(
    edited: () -> ServerConfig,
    onImport: suspend (ServerConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var importBlob by remember { mutableStateOf<ByteArray?>(null) }
    var exportBlob by remember { mutableStateOf<ByteArray?>(null) }
    var candidate by remember { mutableStateOf<ServerConfig?>(null) }
    var warnPlain by remember { mutableStateOf(false) }

    fun notifyUser(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    // 同一时间只接受一次操作。只展示受控文案，不把含路径或密钥的解析异常带到界面。
    fun perform(failure: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: ConfigBackupException) {
                notifyUser(e.message ?: failure)
            } catch (_: Exception) {
                notifyUser(failure)
            } finally {
                busy = false
            }
        }
    }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ConfigBackupCodec.MIME_TYPE)
    ) { uri ->
        val bytes = exportBlob
        exportBlob = null
        if (uri != null && bytes != null) {
            perform("写入失败，请检查目标位置并重新导出") {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入")
                    stream.use { it.write(bytes) }
                }
                notifyUser("已导出加密配置")
            }
        } else if (uri != null) {
            notifyUser("导出已中断，请重新导出")
        }
    }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            perform("无法读取文件，请检查权限和备份格式") {
                importBlob = withContext(Dispatchers.IO) { readBackup(context, uri) }
                showPassword = true
            }
        }
    }

    IosGroupedSection(
        title = "配置备份与恢复",
        footer = if (busy) "正在处理配置…" else "备份包含当前表单中的凭据。请单独保管口令，遗失后无法恢复。"
    ) {
        IosGroupedRow(
            title = "导出加密备份", subtitle = ConfigBackupCodec.FILE_EXTENSION,
            icon = Icons.Rounded.Save, iconTint = LiquidPalette.FireflyTeal,
            showDivider = true, onClick = { if (!busy) showPassword = true },
            trailing = { SettingsChevron() }
        )
        IosGroupedRow(
            title = "导入加密备份", subtitle = "从系统文件选择器打开",
            icon = Icons.Rounded.ContentPaste, iconTint = LiquidPalette.FireflyTeal,
            showDivider = false, onClick = {
                if (!busy) runCatching { openDocument.launch(arrayOf("*/*")) }
                    .onFailure { notifyUser("无法打开系统文件选择器") }
            },
            trailing = { SettingsChevron() }
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LiquidGlassButton(
            text = "导出 JSON", icon = Icons.Rounded.ContentCopy,
            accentStart = LiquidPalette.SecondarySurface, modifier = Modifier.weight(1f),
            onClick = { if (!busy) warnPlain = true }
        )
        LiquidGlassButton(
            text = "粘贴导入", icon = Icons.Rounded.ContentPaste,
            accentStart = LiquidPalette.SecondarySurface, modifier = Modifier.weight(1f),
            onClick = {
                perform("剪贴板不是有效的配置 JSON") {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val raw = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    candidate = withContext(Dispatchers.Default) { parseConfigImport(raw) }
                }
            }
        )
    }

    if (showPassword) {
        val source = importBlob
        BackupPasswordDialog(
            exporting = source == null,
            onDismiss = { showPassword = false; importBlob = null },
            onConfirm = { password ->
                showPassword = false
                importBlob = null
                perform(if (source == null) "加密或创建备份失败" else "口令错误或备份内容无效") {
                    // 在协程内部创建可擦除副本；派生密钥和加解密不占用主线程。
                    val chars = password.toCharArray()
                    try {
                        if (source == null) {
                            val snapshot = edited()
                            val encrypted = withContext(Dispatchers.Default) {
                                ConfigBackupCodec.encrypt(snapshot.toJsonString(), chars)
                            }
                            if (encrypted.size > MAX_BACKUP_BYTES) throw ConfigBackupException("配置超过 1 MiB")
                            exportBlob = encrypted
                            try {
                                createDocument.launch(ConfigBackupCodec.suggestedFileName())
                            } catch (e: Exception) {
                                exportBlob = null
                                throw e
                            }
                        } else {
                            candidate = withContext(Dispatchers.Default) {
                                parseConfigImport(ConfigBackupCodec.decrypt(source, chars))
                            }
                        }
                    } finally {
                        chars.fill('\u0000')
                    }
                }
            }
        )
    }
    if (warnPlain) {
        ConfigConfirmation(
            title = "复制明文配置？",
            message = "JSON 包含网盘密码、控制令牌、HMAC 密钥和服务器地址。剪贴板历史、输入法或跨设备同步可能保留这些内容。建议改用加密备份。",
            action = "仍要复制", onDismiss = { warnPlain = false }
        ) {
            warnPlain = false
            perform("系统未允许复制配置") {
                val clip = ClipData.newPlainText("config", edited().toJsonString())
                // 敏感标记只提示系统隐藏预览，不能阻止其他已获权限的应用读取剪贴板。
                if (Build.VERSION.SDK_INT >= 24) {
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                }
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(clip)
                notifyUser("明文配置已复制，请在使用后清除剪贴板")
            }
        }
    }
    candidate?.let { imported ->
        ConfigConfirmation(
            title = "覆盖当前配置？",
            message = "将替换本机的服务器地址、凭据和联动设置，未保存的修改也会被覆盖。仅导入来自可信设备的配置。",
            action = "确认导入", onDismiss = { candidate = null }
        ) {
            candidate = null
            perform("保存配置失败，请重试") {
                onImport(imported)
                SmartEndpointResolver.invalidate()
                notifyUser("已导入配置")
            }
        }
    }
}

@Composable
private fun BackupPasswordDialog(exporting: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeatPassword by remember { mutableStateOf("") }
    val min = ConfigBackupCodec.MIN_PASSWORD_LEN
    val matches = !exporting || password == repeatPassword
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface, titleContentColor = LiquidPalette.TextPrimary,
        title = { Text(if (exporting) "设置备份口令" else "输入备份口令") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassInput("备份口令", password, { password = it }, "至少 $min 位", isSecret = true)
                if (exporting) {
                    GlassInput("确认口令", repeatPassword, { repeatPassword = it }, "请再次输入", isSecret = true)
                    if (!matches && repeatPassword.isNotEmpty()) {
                        Text("两次口令不一致", color = LiquidPalette.DangerCoral)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = password.length >= min && matches, onClick = { onConfirm(password) }) {
                Text(if (exporting) "选择保存位置" else "解密")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun ConfigConfirmation(
    title: String, message: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface, titleContentColor = LiquidPalette.TextPrimary,
        title = { Text(title) }, text = { Text(message, color = LiquidPalette.TextSecondary) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action, color = LiquidPalette.DangerCoral) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun SettingsChevron() {
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = LiquidPalette.TextMuted)
}

/** 只说明服务端的权限边界，不在客户端模拟授权，也不根据令牌字符串猜测访客身份。 */
@Composable
private fun ViewerTokenCard() {
    LiquidGlassCard(contentPadding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("只读访客 Token", color = LiquidPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(
                "在服务端配置 HUB_VIEWER_TOKEN 后，可将访客令牌单独发给家人，填入「控制令牌」。支持访客模式的服务端会自动过滤隐私目录并禁止写入。不要分享管理令牌或整份配置。",
                color = LiquidPalette.TextSecondary, fontSize = 14.sp, lineHeight = 21.sp
            )
        }
    }
}

private const val RELEASES_URL = "https://github.com/luojiayiainioooo/my_au_nas/releases"
private const val MIRROR_HINT = "国内访问较慢时，可在可信的国内镜像中按同一版本标签查找，安装前请核对来源。"

/**
 * 按数字段比较而非按字符串排序（6.10 高于 6.9）。缺少的末段补零，忽略构建元数据；
 * 正式版高于同号预发布版，非标准标签只展示原值，不能误报“已是最新”。
 */
private fun compareReleaseVersions(latest: String, installed: String): Int? {
    val pattern = Regex("""[vV]?([0-9]+(?:\.[0-9]+)*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z.-]+)?""")
    val left = pattern.matchEntire(latest.trim()) ?: return null
    val right = pattern.matchEntire(installed.trim()) ?: return null
    val a = left.groupValues[1].split('.')
    val b = right.groupValues[1].split('.')
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { "0" }.toLongOrNull() ?: return null
        val y = b.getOrElse(i) { "0" }.toLongOrNull() ?: return null
        if (x != y) return x.compareTo(y)
    }
    val preA = left.groupValues[2]
    val preB = right.groupValues[2]
    if (preA == preB) return 0
    if (preA.isEmpty()) return 1
    if (preB.isEmpty()) return -1
    val idsA = preA.split('.')
    val idsB = preB.split('.')
    for (i in 0 until minOf(idsA.size, idsB.size)) {
        val x = idsA[i].toLongOrNull()
        val y = idsB[i].toLongOrNull()
        val result = when {
            x != null && y != null -> x.compareTo(y)
            x != null -> -1
            y != null -> 1
            else -> idsA[i].compareTo(idsB[i])
        }
        if (result != 0) return result
    }
    return idsA.size.compareTo(idsB.size)
}

/** 结果中的链接属于外部输入。只允许本仓库的 HTTPS 标签页，其他值回退到固定发布列表。 */
private fun releasePage(url: String?): String {
    if (url == null) return RELEASES_URL
    val tag = url.removePrefix("$RELEASES_URL/tag/")
    return if (url.startsWith("$RELEASES_URL/tag/") && tag.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]*"))) {
        url
    } else RELEASES_URL
}

@Composable
private fun ManualReleaseSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty().ifBlank { "未知" }
    }
    var checking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<LatestReleaseResult?>(null) }
    var failed by remember { mutableStateOf(false) }

    // 唯一联网入口是下方点击事件。页面重组、进入设置、切换账号都不会触发检查。
    IosGroupedSection(title = "关于", footer = "仅手动检查时访问 GitHub，不在后台检查更新。") {
        IosGroupedRow(
            title = if (checking) "正在检查…" else "检查新版本",
            subtitle = "当前版本 $installed", icon = Icons.Rounded.NetworkCheck,
            iconTint = LiquidPalette.FireflyTeal, showDivider = false,
            onClick = {
                if (!checking) {
                    checking = true
                    scope.launch {
                        try {
                            val latest = HomeHubClient().checkLatestRelease().getOrThrow()
                            release = latest.takeIf { it.tag.isNotBlank() }
                            failed = release == null
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            checking = false
                        }
                    }
                }
            },
            trailing = { SettingsChevron() }
        )
    }
    val latest = release
    if (latest == null && !failed) return
    val url = releasePage(latest?.htmlUrl)
    val comparison = latest?.let { compareReleaseVersions(it.tag, installed) }
    val title = when {
        latest == null -> "检查更新失败"
        comparison == null -> "请核对版本号"
        comparison > 0 -> "发现新版本"
        comparison == 0 -> "已是最新版本"
        else -> "当前版本高于发布版"
    }
    fun close() {
        release = null
        failed = false
    }
    AlertDialog(
        onDismissRequest = { close() }, shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface, titleContentColor = LiquidPalette.TextPrimary,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("当前版本：$installed", color = LiquidPalette.TextSecondary)
                if (latest != null) {
                    Text("发布版本：${latest.tag}", color = LiquidPalette.TextPrimary)
                    if (latest.name.isNotBlank() && latest.name != latest.tag) {
                        Text(latest.name.take(120), color = LiquidPalette.TextPrimary)
                    }
                    if (latest.body.isNotBlank()) Text(latest.body.take(600), color = LiquidPalette.TextSecondary)
                } else {
                    Text("请检查网络，或直接打开发布页。", color = LiquidPalette.TextSecondary)
                }
                Text(url, color = LiquidPalette.FireflyTeal, fontSize = 13.sp)
                Text(MIRROR_HINT, color = LiquidPalette.TextSecondary, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { Toast.makeText(context, "没有可打开链接的浏览器", Toast.LENGTH_SHORT).show() }
            }) { Text("打开 Release") }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text("关闭") } }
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
