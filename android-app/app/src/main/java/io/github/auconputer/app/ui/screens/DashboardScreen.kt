package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.RemoteBleState
import io.github.auconputer.app.data.ResolvedEndpoint
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.data.SuiteStatusResult
import io.github.auconputer.app.data.TerminalStatus
import io.github.auconputer.app.service.PowerActionService
import io.github.auconputer.app.ui.glass.AnimatedPreviewDialogHost
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.CustomBrandAvatar
import io.github.auconputer.app.ui.glass.IosGlassCircleButton
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.iosPressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class ClientLedPreset(
    val label: String,
    val swatch: Color,
    val rgb: Triple<Int, Int, Int>
)

private val CLIENT_LED_PRESETS = listOf(
    ClientLedPreset("暖白", Color(0xFFFFE4B5), Triple(255, 196, 118)),
    ClientLedPreset("冷白", Color(0xFFE2F1FF), Triple(225, 242, 255)),
    ClientLedPreset("流萤青", Color(0xFF2DD4BF), Triple(45, 212, 191)),
    ClientLedPreset("琥珀金", Color(0xFFFBBF24), Triple(255, 168, 24)),
    ClientLedPreset("冰湖蓝", Color(0xFF38BDF8), Triple(56, 189, 248)),
    ClientLedPreset("柔紫", Color(0xFFA78BFA), Triple(167, 108, 255)),
    ClientLedPreset("绯红", Color(0xFFFB7185), Triple(255, 64, 96))
)

private val TnumStyle = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun DashboardScreen(
    config: ServerConfig,
    onOpenSettings: () -> Unit,
    onOpenFiles: () -> Unit,
    onUpdatePcName: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hubClient = remember { HomeHubClient() }
    val livePower by PowerActionService.liveState.collectAsState()

    var endpoint by remember { mutableStateOf(ResolvedEndpoint("", RouteType.NONE, -1)) }
    var status by remember { mutableStateOf<TerminalStatus?>(null) }
    var suiteStatus by remember { mutableStateOf<SuiteStatusResult?>(null) }
    var bleState by remember { mutableStateOf<RemoteBleState?>(null) }
    var bleBusy by remember { mutableStateOf(false) }
    var bleNotice by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var showSleepConfirm by remember { mutableStateOf(false) }
    var showRenamePcDialog by remember { mutableStateOf(false) }
    var editingPcName by remember { mutableStateOf(config.pcName) }
    var inAppWebTarget by remember { mutableStateOf<InAppWebTarget?>(null) }

    val trustedWebHosts = remember(config.lanHost, config.directHost, config.tailscaleHost, endpoint.host) {
        listOf(config.lanHost, config.directHost, config.tailscaleHost, endpoint.host)
            .map { it.trim().trim('[', ']') }
            .filter { it.isNotBlank() }
            .toSet()
    }
    val strictHttpsHosts = remember(config.directHost, config.directUseHttps) {
        val cleanDirect = config.directHost.trim().trim('[', ']')
        if (config.directUseHttps && cleanDirect.isNotBlank()) setOf(cleanDirect) else emptySet()
    }

    AnimatedPreviewDialogHost(
        targetState = inAppWebTarget,
        onDismissRequest = { inAppWebTarget = null }
    ) { target, requestClose ->
        InAppWebSheet(
            initialUrl = target.url,
            title = target.title,
            trustedHosts = trustedWebHosts,
            strictHttpsHosts = strictHttpsHosts,
            hubCookieToken = target.hubCookieToken,
            onDismiss = requestClose
        )
    }

    suspend fun refreshOnce(): Boolean {
        if (!config.isConfigured) {
            errorMsg = "尚未配置服务器地址，请前往「设置」填写"
            return false
        }
        if (errorMsg?.startsWith("尚未配置") == true) {
            errorMsg = null
        }
        loading = true
        val ep = SmartEndpointResolver.resolve(config)
        endpoint = ep
        if (ep.host.isBlank()) {
            errorMsg = "未配置可用地址"
            loading = false
            return false
        }
        val res = hubClient.fetchStatus(ep.host, config.hubPort, config.hubToken)
        var authBlocked = false
        res.onSuccess {
            status = it
            errorMsg = null
        }.onFailure {
            val msg = it.message ?: "连接终端超时"
            errorMsg = msg
            if (msg.contains("401") || msg.contains("404") || msg.contains("429") || msg.contains("HMAC") || msg.contains("防爆破") || msg.contains("令牌") || msg.contains("Token")) {
                authBlocked = true
            }
        }
        if (authBlocked) {
            loading = false
            return false
        }
        hubClient.fetchSuiteStatus(ep.host, config.hubPort, config.hubToken).onSuccess {
            suiteStatus = it
        }
        hubClient.fetchBleState(ep.host, config.hubPort, config.hubToken).onSuccess {
            bleState = it
        }
        loading = false
        return true
    }

    fun sendRemoteLight(
        power: Boolean? = null,
        rgb: Triple<Int, Int, Int>? = null,
        brightness: Int? = null,
        modeCode: Int? = null
    ) {
        if (endpoint.host.isBlank()) {
            Toast.makeText(context, "尚未连接到服务端", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val res = hubClient.controlBleLight(
                host = endpoint.host,
                port = config.hubPort,
                token = config.hubToken,
                power = power,
                rgb = rgb,
                brightness = brightness,
                modeCode = modeCode
            )
            res.onSuccess { detail ->
                bleNotice = detail
            }.onFailure { err ->
                bleNotice = err.message ?: "控灯失败"
                Toast.makeText(context, bleNotice, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(config) {
        while (true) {
            val keepPolling = refreshOnce()
            if (!keepPolling) break
            delay(5000)
        }
    }

    if (showSleepConfirm) {
        AlertDialog(
            onDismissRequest = { showSleepConfirm = false },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text("确认让「${config.pcName}」睡眠？", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("将下发睡眠指令并监测直到电脑网卡离线。", fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    shape = CircleShape,
                    onClick = {
                        showSleepConfirm = false
                        PowerActionService.start(context, "sleep-wait")
                    }
                ) { Text("睡眠", color = LiquidPalette.FireflyTeal, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(
                    shape = CircleShape,
                    onClick = { showSleepConfirm = false }
                ) { Text("取消", color = LiquidPalette.TextMuted, fontSize = 14.sp) }
            }
        )
    }

    if (showRenamePcDialog) {
        AlertDialog(
            onDismissRequest = { showRenamePcDialog = false },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text("修改电脑名称", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = editingPcName,
                    onValueChange = { editingPcName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(AppleInputRadius),
                    placeholder = { Text("例如：桌面主机", color = LiquidPalette.TextMuted, fontSize = 14.sp) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal,
                        unfocusedBorderColor = LiquidPalette.CardBorder
                    )
                )
            },
            confirmButton = {
                TextButton(
                    shape = CircleShape,
                    onClick = {
                        val trimmed = editingPcName.trim()
                        showRenamePcDialog = false
                        if (trimmed.isNotBlank()) {
                            onUpdatePcName(trimmed)
                        }
                    }
                ) { Text("保存", color = LiquidPalette.FireflyTeal, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(
                    shape = CircleShape,
                    onClick = { showRenamePcDialog = false }
                ) { Text("取消", color = LiquidPalette.TextMuted, fontSize = 14.sp) }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 顶部终端抬头与路由状态
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                CustomBrandAvatar(size = 44.dp)
                Column {
                    Text(
                        text = config.terminalName,
                        color = LiquidPalette.TextPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val (routeIcon, routeLabel) = when (endpoint.routeType) {
                        RouteType.LAN -> Icons.Rounded.Wifi to "局域网直连 · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "在线"}"
                        RouteType.DIRECT_IPV6 -> Icons.Rounded.Lock to "IPv6 TLS 直连 · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "在线"}"
                        RouteType.TAILSCALE -> Icons.Rounded.VpnKey to "Tailscale · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "在线"}"
                        RouteType.NONE -> null to "未配置终端地址"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (routeIcon != null) {
                            Icon(
                                imageVector = routeIcon,
                                contentDescription = null,
                                tint = LiquidPalette.TextSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = routeLabel,
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp,
                            style = TnumStyle
                        )
                    }
                }
            }
            IosGlassCircleButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "刷新",
                tint = if (loading) LiquidPalette.EmeraldPositive else LiquidPalette.TextPrimary,
                onClick = { scope.launch { refreshOnce() } }
            )
        }

        if (!config.isConfigured) {
            LiquidGlassCard {
                Text("未配置服务器", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "前往「设置」填入家庭终端地址与控制令牌。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(12.dp))
                LiquidGlassButton(
                    text = "前往设置",
                    icon = Icons.Rounded.Settings,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenSettings
                )
            }
        }

        AnimatedVisibility(
            visible = errorMsg != null && config.isConfigured,
            enter = expandVertically(appleTween()) + fadeIn(appleTween()),
            exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
        ) {
            LiquidGlassCard(contentPadding = 14.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = LiquidPalette.SystemRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = errorMsg.orEmpty(),
                        color = LiquidPalette.SystemRed,
                        fontSize = 14.sp
                    )
                }
            }
        }

        // 主控卡：Windows 电脑状态与唤醒/睡眠
        val pcState = status?.pcState ?: "OFFLINE"
        val pcLabel = config.pcName.ifBlank { "Windows 电脑" }
        val targetDotColor = when (pcState) {
            "ONLINE" -> LiquidPalette.SystemGreen
            "BOOTING" -> LiquidPalette.SystemOrange
            else -> LiquidPalette.TextMuted
        }
        val dotColor by animateColorAsState(
            targetValue = targetDotColor,
            animationSpec = appleTween(),
            label = "pcDotColor"
        )
        val stateTitle = when (pcState) {
            "ONLINE" -> "$pcLabel 已就绪"
            "BOOTING" -> "$pcLabel 启动中"
            else -> "$pcLabel 离线"
        }

        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Column {
                        Text(stateTitle, color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        val meta = status?.let {
                            if (it.pingOk) {
                                it.pingMs?.let { m -> "延迟 ${m.toInt()} ms" } ?: "在线"
                            } else {
                                "等待唤醒"
                            }
                        } ?: "等待同步"
                        Text(meta, color = LiquidPalette.TextSecondary, fontSize = 12.sp, style = TnumStyle)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            editingPcName = pcLabel
                            showRenamePcDialog = true
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "修改名称", tint = LiquidPalette.TextSecondary, modifier = Modifier.size(18.dp))
                    }
                    Icon(Icons.Rounded.Computer, contentDescription = null, tint = LiquidPalette.TextSecondary, modifier = Modifier.size(22.dp))
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiquidGlassButton(
                    text = "唤醒",
                    icon = Icons.Rounded.Bolt,
                    accentStart = LiquidPalette.FireflyTeal,
                    enabled = !livePower.running && config.isConfigured,
                    modifier = Modifier.weight(1f),
                    onClick = { PowerActionService.start(context, "wake-wait") }
                )
                LiquidGlassButton(
                    text = "睡眠",
                    icon = Icons.Rounded.Bedtime,
                    accentStart = LiquidPalette.SecondarySurface,
                    enabled = !livePower.running && config.isConfigured,
                    modifier = Modifier.weight(1f),
                    onClick = { showSleepConfirm = true }
                )
            }

            AnimatedVisibility(
                visible = livePower.running || livePower.title.isNotBlank(),
                enter = expandVertically(appleTween()) + fadeIn(appleTween()),
                exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(14.dp))
                    IosHairlineDivider(startIndent = 0.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(livePower.title, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (livePower.detail.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(livePower.detail, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    LiquidProgressBar(
                        progress = livePower.progress,
                        startColor = if (livePower.finishedSuccess == false) LiquidPalette.SystemRed else LiquidPalette.FireflyTeal
                    )
                }
            }

            if (config.autoLaunchPkg.isNotBlank()) {
                val remoteAppLabel = remember(config.autoLaunchPkg) {
                    runCatching {
                        val pm = context.packageManager
                        val info = pm.getApplicationInfo(config.autoLaunchPkg, 0)
                        pm.getApplicationLabel(info).toString()
                    }.getOrElse {
                        if (config.autoLaunchPkg.contains("uuremote")) "UU 远程" else config.autoLaunchPkg
                    }
                }
                Spacer(Modifier.height(8.dp))
                LiquidGlassButton(
                    text = "打开 $remoteAppLabel",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    accentStart = LiquidPalette.SecondarySurface,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { PowerActionService.launchRemoteApp(context, config.autoLaunchPkg) }
                )
            }
        }

        // 双小卡：终端电池 + 轻 NAS 容量
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val bat = status?.battery
            LiquidGlassCard(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = LiquidPalette.SystemGreen, modifier = Modifier.size(16.dp))
                    Text("终端电池", color = LiquidPalette.TextSecondary, fontSize = 14.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (bat != null && bat.capacity > 0) "${bat.capacity}%" else "--%",
                    color = LiquidPalette.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    style = TnumStyle
                )
                Spacer(Modifier.height(6.dp))
                // v6.0：服务端检测到「停充掉电」异常时优先红橙警示，避免误显示「补电中」
                val anomaly = bat?.chargeAnomaly.orEmpty().isNotBlank()
                val (guardIcon, guardColor, guardTxt) = if (anomaly) {
                    Triple(Icons.Rounded.Thermostat, LiquidPalette.SystemRed, "充电异常 ${bat?.stalledMinutes ?: 0} 分钟，请重插线")
                } else when (bat?.guardAction) {
                    "paused_limit" -> Triple(Icons.Rounded.Shield, LiquidPalette.SystemGreen, "停充 ${bat.minCap}-${bat.maxCap}%")
                    "paused_overheat" -> Triple(Icons.Rounded.Thermostat, LiquidPalette.SystemRed, "高温断充")
                    "charging" -> Triple(Icons.Rounded.Bolt, LiquidPalette.SystemOrange, "补电 ${bat.minCap}-${bat.maxCap}%")
                    else -> Triple(Icons.Rounded.Shield, LiquidPalette.TextSecondary, bat?.status ?: "监测中")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(guardIcon, contentDescription = null, tint = guardColor, modifier = Modifier.size(13.dp))
                    Text(guardTxt, color = guardColor, fontSize = 12.sp, fontWeight = FontWeight.Medium, style = TnumStyle)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${bat?.tempC ?: "--"}°C · ${bat?.currentNow ?: 0} mA",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp,
                    style = TnumStyle
                )
            }

            val st = status?.storage
            LiquidGlassCard(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Storage, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(16.dp))
                    Text("可用存储", color = LiquidPalette.TextSecondary, fontSize = 14.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (st != null && st.totalGb > 0) "${st.freeGb} GB" else "-- GB",
                    color = LiquidPalette.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    style = TnumStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                LiquidProgressBar(progress = ((st?.percent ?: 0.0) / 100.0).toFloat())
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "已用 ${st?.usedGb ?: 0} / ${st?.totalGb ?: 0} GB",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp,
                    style = TnumStyle
                )
            }
        }

        // 家庭灯光控制卡
        val ble = bleState
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                    Text("家庭灯光", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(LiquidPalette.SecondarySurface)
                        .iosPressScale(pressedScale = 0.97f, enabled = !bleBusy && endpoint.host.isNotBlank()) {
                            scope.launch {
                                bleBusy = true
                                bleNotice = "正在扫描附近蓝牙设备..."
                                val r = hubClient.scanBleDevices(endpoint.host, config.hubPort, config.hubToken, 3500L)
                                r.onSuccess {
                                    delay(2200)
                                    hubClient.fetchBleState(endpoint.host, config.hubPort, config.hubToken).onSuccess { bleState = it }
                                    delay(2200)
                                    hubClient.fetchBleState(endpoint.host, config.hubPort, config.hubToken).onSuccess {
                                        bleState = it
                                        bleNotice = it.lastResult
                                    }
                                }.onFailure { err ->
                                    bleNotice = err.message ?: "扫描失败"
                                    Toast.makeText(context, bleNotice, Toast.LENGTH_SHORT).show()
                                }
                                bleBusy = false
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(14.dp))
                    Text(
                        text = if (ble?.scanning == true) "扫描中" else "扫描",
                        color = LiquidPalette.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (ble?.running == true) LiquidPalette.SystemGreen else LiquidPalette.SystemRed)
                )
                Text(
                    text = when {
                        ble == null -> "探测蓝牙中继..."
                        !ble.running -> ble.error.ifBlank { "中继未启动" }
                        ble.boundName.isNotBlank() -> "${ble.boundName} · ${ble.boundAddress}"
                        else -> "自动匹配附近灯带"
                    },
                    color = if (ble?.running == false) LiquidPalette.SystemRed else LiquidPalette.TextSecondary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val rawFeedback = bleNotice.ifBlank { ble?.lastResult.orEmpty() }
            val feedbackText = remember(rawFeedback) {
                rawFeedback
                    .replace("⚡", "")
                    .replace("极速直控", "已响应")
                    .replace(Regex("·\\s*热连接[^）)]*"), "")
                    .replace(Regex("·\\s*已建立热连接"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            AnimatedVisibility(
                visible = feedbackText.isNotBlank() && ble?.running == true,
                enter = expandVertically(appleTween()) + fadeIn(appleTween()),
                exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
            ) {
                Text(
                    text = feedbackText,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiquidGlassButton(
                    text = "开灯",
                    icon = Icons.Rounded.Lightbulb,
                    accentStart = LiquidPalette.FireflyTeal,
                    enabled = !bleBusy && ble?.running == true,
                    modifier = Modifier.weight(1f),
                    onClick = { sendRemoteLight(power = true) }
                )
                LiquidGlassButton(
                    text = "关灯",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = LiquidPalette.SecondarySurface,
                    enabled = !bleBusy && ble?.running == true,
                    modifier = Modifier.weight(1f),
                    onClick = { sendRemoteLight(power = false) }
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CLIENT_LED_PRESETS.forEach { preset ->
                    val enabled = !bleBusy && ble?.running == true
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(AppleInputRadius))
                            .iosPressScale(pressedScale = 0.97f, enabled = enabled) {
                                sendRemoteLight(power = true, rgb = preset.rgb)
                            }
                            .padding(horizontal = 2.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(preset.swatch)
                                .border(1.dp, LiquidPalette.TextPrimary.copy(alpha = 0.22f), CircleShape)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(preset.label, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(25 to "25%", 60 to "60%", 100 to "100%").forEach { (bri, label) ->
                    val enabled = !bleBusy && ble?.running == true
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(LiquidPalette.SecondarySurface)
                            .iosPressScale(pressedScale = 0.97f, enabled = enabled) {
                                sendRemoteLight(power = true, brightness = bri)
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, style = TnumStyle)
                    }
                }
                val enabledBreath = !bleBusy && ble?.running == true
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(LiquidPalette.SecondarySurface)
                        .iosPressScale(pressedScale = 0.97f, enabled = enabledBreath) {
                            sendRemoteLight(power = true, modeCode = 0x8B)
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("呼吸", color = LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            val discovered = ble?.discovered.orEmpty()
            AnimatedVisibility(
                visible = discovered.isNotEmpty(),
                enter = expandVertically(appleTween()) + fadeIn(appleTween()),
                exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(12.dp))
                    IosHairlineDivider(startIndent = 0.dp)
                    Spacer(Modifier.height(8.dp))
                    discovered.take(5).forEachIndexed { idx, dev ->
                        val selected = dev.address == ble?.boundAddress
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(AppleInputRadius))
                                .background(if (selected) LiquidPalette.FireflyTeal.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable(enabled = !bleBusy && endpoint.host.isNotBlank()) {
                                    scope.launch {
                                        bleBusy = true
                                        hubClient.bindBleDevice(endpoint.host, config.hubPort, config.hubToken, dev.address, dev.name)
                                            .onSuccess {
                                                bleNotice = "已绑定 ${dev.name}"
                                                hubClient.fetchBleState(endpoint.host, config.hubPort, config.hubToken).onSuccess { bleState = it }
                                            }
                                            .onFailure { err ->
                                                Toast.makeText(context, err.message ?: "绑定失败", Toast.LENGTH_SHORT).show()
                                            }
                                        bleBusy = false
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dev.name,
                                    color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(dev.address, color = LiquidPalette.TextMuted, fontSize = 12.sp, style = TnumStyle)
                            }
                            Text(
                                text = if (selected) "已绑定" else "${dev.rssi} dBm",
                                color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                                fontSize = 12.sp,
                                style = TnumStyle
                            )
                        }
                        if (idx < minOf(discovered.size, 5) - 1) {
                            IosHairlineDivider(startIndent = 8.dp)
                        }
                    }
                }
            }
        }

        // 终端服务状态卡
        val svcs = status?.services
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                    Text("终端服务", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .iosPressScale(pressedScale = 0.97f, onClick = onOpenFiles)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("网盘", color = LiquidPalette.FireflyTeal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = LiquidPalette.FireflyTeal,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServiceStatusItem("WoL :8022", svcs?.wolSshd8022 == true, Modifier.weight(1f))
                ServiceStatusItem("SFTP :8023", svcs?.sftpSshd8023 == true, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 禁止在无 Token/HMAC 头的内置 WebView 中打开公网网关或强鉴权 /nas 反代，防连续触发 404/401 自封 IP
                val isDirectRoute = endpoint.routeType == RouteType.DIRECT_IPV6 || SmartEndpointResolver.isEnterpriseDirectHost(endpoint.host, config)
                val canOpenOpenListWeb = svcs?.openlist5244 == true && endpoint.host.isNotBlank() && !isDirectRoute && config.hubToken.isBlank()
                ServiceStatusItem(
                    label = "OpenList :5244",
                    ok = svcs?.openlist5244 == true,
                    modifier = Modifier.weight(1f),
                    onClick = if (svcs?.openlist5244 == true && endpoint.host.isNotBlank()) {
                        {
                            if (canOpenOpenListWeb) {
                                val nasUrl = SmartEndpointResolver.buildNasBaseUrl(endpoint.host, config.nasPort, config)
                                inAppWebTarget = InAppWebTarget("OpenList 网盘", nasUrl)
                            } else {
                                onOpenFiles()
                            }
                        }
                    } else null
                )
                ServiceStatusItem("Hub :5245", svcs?.homeHub5245 == true, Modifier.weight(1f))
            }
        }

        // 微服生态卡
        val suite = suiteStatus
        if (suite != null && suite.items.isNotEmpty()) {
            LiquidGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("微服套件", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${suite.totalRssMb.toInt()} MB",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp,
                        style = TnumStyle
                    )
                }
                Spacer(Modifier.height(8.dp))
                suite.items.forEachIndexed { idx, item ->
                    val isDirectRoute = endpoint.routeType == RouteType.DIRECT_IPV6 || SmartEndpointResolver.isEnterpriseDirectHost(endpoint.host, config)
                    val canOpen = item.webPort > 0 && endpoint.host.isNotBlank() && !isDirectRoute
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(AppleInputRadius))
                            .clickable(enabled = item.webPort > 0 && endpoint.host.isNotBlank()) {
                                if (!canOpen) {
                                    Toast.makeText(context, "微服管理页仅限家庭局域网或 Tailscale 内网访问", Toast.LENGTH_SHORT).show()
                                    return@clickable
                                }
                                val formattedHost = SmartEndpointResolver.formatHostForUrl(endpoint.host)
                                // AdGuard 优先走 Hub 鉴权反代 /suite/adguard/（不暴露 3000 裸端口，经一次性路径受限 Cookie 鉴权）
                                val isAdGuard = item.id == "adguard"
                                val url = if (isAdGuard) "http://$formattedHost:${config.hubPort}/suite/adguard/"
                                else "http://$formattedHost:${item.webPort}"
                                inAppWebTarget = InAppWebTarget(
                                    title = item.name,
                                    url = url,
                                    hubCookieToken = if (isAdGuard) config.hubToken else ""
                                )
                            }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (item.running) LiquidPalette.SystemGreen else LiquidPalette.TextMuted)
                                )
                                Text(item.name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(":${item.port}", color = LiquidPalette.TextMuted, fontSize = 12.sp, style = TnumStyle)
                            }
                            if (item.desc.isNotBlank()) {
                                Text(
                                    text = item.desc,
                                    color = LiquidPalette.TextSecondary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(start = 15.dp, top = 2.dp)
                                )
                            }
                        }
                        if (canOpen) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = "打开",
                                tint = if (item.running) LiquidPalette.FireflyTeal else LiquidPalette.TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Text(
                                text = if (item.running) "运行中" else "已停",
                                color = if (item.running) LiquidPalette.SystemGreen else LiquidPalette.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    if (idx < suite.items.lastIndex) {
                        IosHairlineDivider(startIndent = 15.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceStatusItem(
    label: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(AppleButtonRadius))
            .background(LiquidPalette.SecondarySurface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (ok) LiquidPalette.SystemGreen else LiquidPalette.SystemRed)
        )
        Text(
            text = label,
            color = LiquidPalette.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = TnumStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
