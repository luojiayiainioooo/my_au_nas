package io.github.auconputer.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.R
import io.github.auconputer.app.data.AiAssistantEvent
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.RemoteBleState
import io.github.auconputer.app.data.ResolvedEndpoint
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.data.SuiteStatusResult
import io.github.auconputer.app.data.TerminalStatus
import io.github.auconputer.app.service.PowerActionService
import io.github.auconputer.app.ui.glass.CustomBrandAvatar
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import io.github.auconputer.app.ui.glass.LiquidProgressBar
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
    var aiEvents by remember { mutableStateOf<List<AiAssistantEvent>>(emptyList()) }
    var bleBusy by remember { mutableStateOf(false) }
    var bleNotice by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var showSleepConfirm by remember { mutableStateOf(false) }
    var showRenamePcDialog by remember { mutableStateOf(false) }
    var editingPcName by remember { mutableStateOf(config.pcName) }

    suspend fun refreshOnce() {
        if (!config.isConfigured) {
            errorMsg = "尚未配置服务器 IP，请先前往「设置」填写"
            return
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
            return
        }
        val res = hubClient.fetchStatus(ep.host, config.hubPort, config.hubToken)
        res.onSuccess {
            status = it
            errorMsg = null
        }.onFailure {
            errorMsg = it.message ?: "连接终端超时"
        }
        hubClient.fetchAiEvents(ep.host, config.hubPort, config.hubToken).onSuccess {
            aiEvents = it.events
        }
        hubClient.fetchSuiteStatus(ep.host, config.hubPort, config.hubToken).onSuccess {
            suiteStatus = it
        }
        hubClient.fetchBleState(ep.host, config.hubPort, config.hubToken).onSuccess {
            bleState = it
        }
        loading = false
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
            refreshOnce()
            delay(5000)
        }
    }

    if (showSleepConfirm) {
        AlertDialog(
            onDismissRequest = { showSleepConfirm = false },
            containerColor = Color(0xEE0F1B33),
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text("确认让「${config.pcName}」睡眠？", fontWeight = FontWeight.Bold) },
            text = { Text("将通过 ${config.terminalName} 下发睡眠指令，并持续监测直到确认电脑网卡彻底下线。") },
            confirmButton = {
                TextButton(onClick = {
                    showSleepConfirm = false
                    PowerActionService.start(context, "sleep-wait")
                }) { Text("确认睡眠", color = LiquidPalette.FireflyTeal, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showSleepConfirm = false }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    if (showRenamePcDialog) {
        AlertDialog(
            onDismissRequest = { showRenamePcDialog = false },
            containerColor = Color(0xEE0F1B33),
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text("修改电脑显示名称", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editingPcName,
                    onValueChange = { editingPcName = it },
                    singleLine = true,
                    placeholder = { Text("例如：我的游戏主机", color = LiquidPalette.TextMuted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = editingPcName.trim()
                    showRenamePcDialog = false
                    if (trimmed.isNotBlank()) {
                        onUpdatePcName(trimmed)
                    }
                }) { Text("保存", color = LiquidPalette.FireflyTeal, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showRenamePcDialog = false }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 顶部流萤头像与路由状态抬头
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CustomBrandAvatar(size = 48.dp)
                Column {
                    Text(
                        text = config.terminalName,
                        color = LiquidPalette.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val routeLabel = when (endpoint.routeType) {
                        RouteType.LAN -> "局域网直连 · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "已连接"}"
                        RouteType.DIRECT_IPV6 -> "🔒 IPv6 TLS 直连 · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "已连接"}"
                        RouteType.TAILSCALE -> "Tailscale 加密 · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "已连接"}"
                        RouteType.NONE -> "未配置终端地址"
                    }
                    Text(text = routeLabel, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                }
            }
            IconButton(onClick = { scope.launch { refreshOnce() } }) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新",
                    tint = if (loading) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary
                )
            }
        }

        if (!config.isConfigured) {
            LiquidGlassCard(tintColor = Color(0x22FBBF24)) {
                Text("欢迎使用 my au_conputer", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "本应用为开源架构，首次使用请在「设置」页填入你的家庭终端 IP、控制令牌与网盘账号即可开始使用。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                LiquidGlassButton(
                    text = "前往配置连接",
                    icon = Icons.Rounded.Settings,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenSettings
                )
            }
        }

        if (errorMsg != null && config.isConfigured) {
            LiquidGlassCard(tintColor = Color(0x26FB7185), contentPadding = 14.dp) {
                Text("⚠️ $errorMsg", color = Color(0xFFFDA4AF), fontSize = 13.sp)
            }
        }

        // iOS 26 分组卡片：四大 AI 助手实时动态（Codex / Antigravity / Claude Code / dsh）
        if (config.isConfigured) {
            val pendingApproval = aiEvents.count { !it.acked && it.isApproval }
            val unreadTotal = aiEvents.count { !it.acked }
            IosGroupedSection(
                title = "AI 助手动态" + when {
                    pendingApproval > 0 -> " · $pendingApproval 项待审批"
                    unreadTotal > 0 -> " · $unreadTotal 条未读"
                    else -> " · 全部已处理"
                }
            ) {
                if (aiEvents.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "暂无新动态（Codex / Antigravity / Claude Code / dsh）",
                            color = LiquidPalette.TextMuted,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    val visible = aiEvents.take(4)
                    visible.forEachIndexed { idx, ev ->
                        val statusColor = when {
                            ev.acked -> LiquidPalette.TextMuted
                            ev.isApproval -> LiquidPalette.SystemRed
                            else -> LiquidPalette.SystemGreen
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(statusColor)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${ev.sourceLabel} · ${ev.title}",
                                    color = if (ev.acked) LiquidPalette.TextSecondary else LiquidPalette.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (ev.acked) FontWeight.Normal else FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                if (ev.summary.isNotBlank()) {
                                    Text(
                                        text = ev.summary,
                                        color = LiquidPalette.TextMuted,
                                        fontSize = 12.sp,
                                        maxLines = 2
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            if (!ev.acked) {
                                Text(
                                    text = "已处理",
                                    color = LiquidPalette.FireflyTeal,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                        .clickable {
                                            aiEvents = aiEvents.map { if (it.id == ev.id) it.copy(acked = true) else it }
                                            scope.launch {
                                                hubClient.ackAiEvent(endpoint.host, config.hubPort, config.hubToken, id = ev.id)
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            } else {
                                Text(
                                    text = "删除",
                                    color = LiquidPalette.TextMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clickable {
                                            aiEvents = aiEvents.filterNot { it.id == ev.id }
                                            scope.launch {
                                                hubClient.deleteAiEvent(endpoint.host, config.hubPort, config.hubToken, id = ev.id)
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (idx < visible.lastIndex) {
                            IosHairlineDivider(startIndent = 38.dp)
                        }
                    }
                }
            }
        }

        // 主控大卡：Windows 电脑在线状态 + 一键闭环唤醒/睡眠
        val pcState = status?.pcState ?: "OFFLINE"
        val pcLabel = config.pcName.ifBlank { "Windows 电脑" }
        val (dotColor, stateTitle) = when (pcState) {
            "ONLINE" -> LiquidPalette.FireflyEmerald to "$pcLabel 已就绪"
            "BOOTING" -> LiquidPalette.FireflyGold to "$pcLabel 引导中..."
            else -> Color(0xFF64748B) to "$pcLabel 睡眠 / 离线"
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
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Column {
                        Text(stateTitle, color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        val meta = status?.let {
                            if (it.pingOk) {
                                it.pingMs?.let { m -> "已在线 · 局域网延迟 ${m.toInt()} ms" } ?: "已在线 · 远程就绪"
                            } else {
                                "当前已睡眠 / 离线"
                            }
                        } ?: "等待同步状态..."
                        Text(meta, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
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
                        Icon(Icons.Rounded.Edit, contentDescription = "修改电脑名称", tint = LiquidPalette.TextSecondary, modifier = Modifier.size(18.dp))
                    }
                    Icon(Icons.Rounded.Computer, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(24.dp))
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "唤醒电脑",
                    icon = Icons.Rounded.Bolt,
                    accentStart = Color(0xFF0EA5E9),
                    accentEnd = LiquidPalette.FireflyTeal,
                    enabled = !livePower.running && config.isConfigured,
                    modifier = Modifier.weight(1f),
                    onClick = { PowerActionService.start(context, "wake-wait") }
                )
                LiquidGlassButton(
                    text = "睡眠电脑",
                    icon = Icons.Rounded.Bedtime,
                    accentStart = Color(0xFF475569),
                    accentEnd = Color(0xFF334155),
                    enabled = !livePower.running && config.isConfigured,
                    modifier = Modifier.weight(1f),
                    onClick = { showSleepConfirm = true }
                )
            }

            // 实况三段式唤醒/休眠进度条
            if (livePower.running || livePower.title.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                        .background(Color(0x36000000))
                        .border(0.8.dp, Color(0x28FFFFFF), androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                        .padding(12.dp)
                ) {
                    Text(livePower.title, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(3.dp))
                    Text(livePower.detail, color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(9.dp))
                    LiquidProgressBar(
                        progress = livePower.progress,
                        startColor = if (livePower.finishedSuccess == false) LiquidPalette.DangerCoral else LiquidPalette.SkyCyan,
                        endColor = if (livePower.finishedSuccess == false) LiquidPalette.DangerCoral else LiquidPalette.FireflyTeal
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
                        if (config.autoLaunchPkg.contains("uuremote")) "网易 UU 远程" else config.autoLaunchPkg
                    }
                }
                Spacer(Modifier.height(10.dp))
                LiquidGlassButton(
                    text = "立即打开远控 App ($remoteAppLabel)",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    accentStart = Color(0x3338BDF8),
                    accentEnd = Color(0x332DD4BF),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { PowerActionService.launchRemoteApp(context, config.autoLaunchPkg) }
                )
            }
        }

        // 双小卡：手机服务器电池停充保护 + 轻 NAS 存储空间
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val bat = status?.battery
            LiquidGlassCard(modifier = Modifier.weight(1f), contentPadding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = LiquidPalette.FireflyGold, modifier = Modifier.size(18.dp))
                    Text("终端电池", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (bat != null && bat.capacity > 0) "${bat.capacity}%" else "--%",
                    color = LiquidPalette.TextPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                val guardTxt = when (bat?.guardAction) {
                    "paused_limit" -> "🛡️ 停充保护 ${bat.minCap}-${bat.maxCap}%"
                    "paused_overheat" -> "🔥 高温断充保护"
                    "charging" -> "⚡ 补电中 ${bat.minCap}-${bat.maxCap}%"
                    else -> bat?.status ?: "监测中"
                }
                Text(guardTxt, color = LiquidPalette.FireflyTeal, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Text("${bat?.tempC ?: "--"}°C · 电流 ${bat?.currentNow ?: 0}", color = LiquidPalette.TextMuted, fontSize = 11.sp)
            }

            val st = status?.storage
            LiquidGlassCard(modifier = Modifier.weight(1f), contentPadding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Storage, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                    Text("轻 NAS 容量", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (st != null && st.totalGb > 0) "${st.freeGb} GB" else "-- GB",
                    color = LiquidPalette.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                LiquidProgressBar(progress = ((st?.percent ?: 0.0) / 100.0).toFloat())
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "已用 ${st?.usedGb ?: 0} / ${st?.totalGb ?: 0} GB",
                    color = LiquidPalette.TextMuted,
                    fontSize = 11.sp
                )
            }
        }

        // 家庭灯光控制卡（通过服务端 OPPO 蓝牙桥接中继，客户端零蓝牙权限，外网 Tailscale 亦可控）
        val ble = bleState
        LiquidGlassCard(contentPadding = 15.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(19.dp))
                    Text("家庭灯光控制", color = LiquidPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    LiquidPillBadge(
                        tint = if (ble?.running == true) Color(0x2210B981) else Color(0x22FB7185),
                        borderTint = if (ble?.running == true) Color(0x552DD4BF) else Color(0x55FB7185)
                    ) {
                        Text(
                            text = if (ble?.running == true) "服务端中继在线" else "桥接未启动",
                            color = if (ble?.running == true) Color(0xFF86EFAC) else Color(0xFFFDA4AF),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LiquidPalette.SkyCyan.copy(alpha = 0.2f))
                        .clickable(enabled = !bleBusy && endpoint.host.isNotBlank()) {
                            scope.launch {
                                bleBusy = true
                                bleNotice = "正在让服务端扫描附近蓝牙设备..."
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
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(14.dp))
                        Text(
                            text = if (ble?.scanning == true) "扫描中..." else "扫设备",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = when {
                    ble == null -> "正在探测服务端蓝牙中继..."
                    !ble.running -> ble.error.ifBlank { "服务端 :5248 蓝牙桥接未启动，请先在服务端 Hub App 开启" }
                    ble.boundName.isNotBlank() -> "服务端已绑定：${ble.boundName} (${ble.boundAddress})"
                    else -> "服务端将自动匹配附近 ELK / BLEDOM / 宝莲灯"
                },
                color = if (ble?.running == false) LiquidPalette.DangerCoral else LiquidPalette.TextSecondary,
                fontSize = 12.sp
            )
            val feedbackText = bleNotice.ifBlank { ble?.lastResult.orEmpty() }
            if (feedbackText.isNotBlank() && ble?.running == true) {
                Text(
                    text = feedbackText,
                    color = LiquidPalette.FireflyTeal,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "开灯",
                    icon = Icons.Rounded.Lightbulb,
                    accentStart = LiquidPalette.FireflyGold,
                    accentEnd = LiquidPalette.FireflyTeal,
                    enabled = !bleBusy && ble?.running == true,
                    modifier = Modifier.weight(1f),
                    onClick = { sendRemoteLight(power = true) }
                )
                LiquidGlassButton(
                    text = "关灯",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = Color(0xFF475569),
                    accentEnd = Color(0xFF1E293B),
                    enabled = !bleBusy && ble?.running == true,
                    modifier = Modifier.weight(1f),
                    onClick = { sendRemoteLight(power = false) }
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CLIENT_LED_PRESETS.forEach { preset ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !bleBusy && ble?.running == true) {
                                sendRemoteLight(power = true, rgb = preset.rgb)
                            }
                            .padding(horizontal = 3.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(preset.swatch)
                                .border(1.5.dp, Color.White.copy(alpha = 0.72f), CircleShape)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(preset.label, color = LiquidPalette.TextSecondary, fontSize = 10.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(25 to "25%", 60 to "60%", 100 to "100%").forEach { (bri, label) ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color.White.copy(alpha = 0.09f))
                            .clickable(enabled = !bleBusy && ble?.running == true) {
                                sendRemoteLight(power = true, brightness = bri)
                            }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("亮度 $label", color = LiquidPalette.TextPrimary, fontSize = 11.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .background(LiquidPalette.SoftViolet.copy(alpha = 0.24f))
                        .clickable(enabled = !bleBusy && ble?.running == true) {
                            sendRemoteLight(power = true, modeCode = 0x8B)
                        }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("流萤呼吸", color = LiquidPalette.TextPrimary, fontSize = 11.sp)
                }
            }

            val discovered = ble?.discovered.orEmpty()
            if (discovered.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("服务端附近蓝牙设备（点击远程切换绑定）", color = LiquidPalette.TextMuted, fontSize = 11.sp)
                Spacer(Modifier.height(5.dp))
                discovered.take(5).forEach { dev ->
                    val selected = dev.address == ble?.boundAddress
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) LiquidPalette.FireflyTeal.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f))
                            .clickable(enabled = !bleBusy && endpoint.host.isNotBlank()) {
                                scope.launch {
                                    bleBusy = true
                                    hubClient.bindBleDevice(endpoint.host, config.hubPort, config.hubToken, dev.address, dev.name)
                                        .onSuccess {
                                            bleNotice = "已远程绑定：${dev.name}"
                                            hubClient.fetchBleState(endpoint.host, config.hubPort, config.hubToken).onSuccess { bleState = it }
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(context, err.message ?: "绑定失败", Toast.LENGTH_SHORT).show()
                                        }
                                    bleBusy = false
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (dev.isLedLikely) "★ ${dev.name}" else dev.name,
                                color = LiquidPalette.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                            Text(dev.address, color = LiquidPalette.TextMuted, fontSize = 10.sp)
                        }
                        Text(
                            text = if (selected) "已绑定" else "${dev.rssi} dBm",
                            color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // 手机服务器后台服务健康状态卡
        val svcs = status?.services
        LiquidGlassCard(contentPadding = 15.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(19.dp))
                    Text("手机服务器微内核状态", color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onOpenFiles) {
                    Text("进入网盘 →", color = LiquidPalette.FireflyTeal, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServicePill("WoL :8022", svcs?.wolSshd8022 == true, Modifier.weight(1f))
                ServicePill("SFTP :8023", svcs?.sftpSshd8023 == true, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServicePill("OpenList :5244", svcs?.openlist5244 == true, Modifier.weight(1f))
                ServicePill("Hub :5245", svcs?.homeHub5245 == true, Modifier.weight(1f))
            }
        }

        // 家庭全能微服生态快捷卡（AdGuard 去广告 / Navidrome 无损音乐 / Memos 笔记 / Syncthing 同步）
        val suite = suiteStatus
        if (suite != null && suite.items.isNotEmpty()) {
            LiquidGlassCard(contentPadding = 15.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("家庭全能服务生态", color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Rust 托管 · ${suite.totalRssMb.toInt()} MB",
                        color = LiquidPalette.FireflyTeal,
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suite.items.forEach { item ->
                        val canOpen = item.webPort > 0 && endpoint.host.isNotBlank()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(
                                    1.dp,
                                    if (item.running) Color(0x442DD4BF) else Color(0x28FFFFFF),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable(enabled = canOpen) {
                                    runCatching {
                                        val url = "http://${endpoint.host}:${item.webPort}"
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }.onFailure {
                                        Toast.makeText(context, "打开失败：${it.message}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (item.running) LiquidPalette.FireflyEmerald else LiquidPalette.TextMuted)
                                    )
                                    Text(item.name, color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(":${item.port}", color = LiquidPalette.TextMuted, fontSize = 11.sp)
                                }
                                Text(item.desc, color = LiquidPalette.TextSecondary, fontSize = 11.sp)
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
                                    if (item.running) "运行中" else "已停",
                                    color = if (item.running) LiquidPalette.FireflyEmerald else LiquidPalette.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServicePill(label: String, ok: Boolean, modifier: Modifier = Modifier) {
    LiquidPillBadge(
        modifier = modifier,
        tint = if (ok) Color(0x2210B981) else Color(0x22FB7185),
        borderTint = if (ok) Color(0x552DD4BF) else Color(0x55FB7185)
    ) {
        Text(
            text = "${if (ok) "●" else "○"} $label",
            color = if (ok) Color(0xFF86EFAC) else Color(0xFFFDA4AF),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
