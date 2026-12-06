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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Edit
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
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ResolvedEndpoint
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.data.SuiteStatusResult
import io.github.auconputer.app.data.TerminalStatus
import io.github.auconputer.app.service.PowerActionService
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        hubClient.fetchSuiteStatus(ep.host, config.hubPort, config.hubToken).onSuccess {
            suiteStatus = it
        }
        loading = false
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
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_foreground_img),
                    contentDescription = "avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.75f), CircleShape)
                )
                Column {
                    Text(
                        text = config.terminalName,
                        color = LiquidPalette.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val routeLabel = when (endpoint.routeType) {
                        RouteType.LAN -> "局域网直连 · ${if (endpoint.latencyMs >= 0) "${endpoint.latencyMs}ms" else "已连接"}"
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
