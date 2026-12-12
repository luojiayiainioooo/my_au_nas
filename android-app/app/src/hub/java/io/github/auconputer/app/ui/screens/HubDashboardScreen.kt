package io.github.auconputer.app.ui.screens

import android.widget.Toast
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
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.BatteryPolicyResult
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SuiteStatusResult
import io.github.auconputer.app.data.TerminalStatus
import io.github.auconputer.app.service.BleBridgeClient
import io.github.auconputer.app.service.PowerActionService
import io.github.auconputer.app.ui.glass.CustomBrandAvatar
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class LedPresetColor(val label: String, val rgb: Triple<Int, Int, Int>, val swatch: Color)

private val HUB_LED_PRESETS = listOf(
    LedPresetColor("流萤绿", Triple(45, 232, 184), Color(0xFF2DE8B8)),
    LedPresetColor("暖白", Triple(255, 214, 148), Color(0xFFFFD694)),
    LedPresetColor("冰蓝", Triple(80, 200, 255), Color(0xFF50C8FF)),
    LedPresetColor("绯红", Triple(255, 36, 72), Color(0xFFFF2448)),
    LedPresetColor("樱花粉", Triple(255, 130, 185), Color(0xFFFF82B9)),
    LedPresetColor("纯白", Triple(255, 255, 255), Color(0xFFFFFFFF))
)

/**
 * 服务端专属中枢看板（专供家里常驻主机：闲置安卓主机 或任意旧安卓机）
 * - 本地固定直连 127.0.0.1:5245，免去局域网配置烦恼
 * - 内置本地 BLE 蓝牙设备扫描/绑定/直控灯带面板
 * - 内置可选 Root 充电保护面板（有 Root 就生效、无 Root 自动降级隐藏控制）
 */
@Composable
fun HubDashboardScreen(
    config: ServerConfig,
    onOpenSettings: () -> Unit,
    onOpenClock: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hubClient = remember { HomeHubClient() }
    val bleBridge = remember { BleBridgeClient.getInstance(context) }
    val bleState by bleBridge.state.collectAsState()

    var status by remember { mutableStateOf<TerminalStatus?>(null) }
    var batteryPolicy by remember { mutableStateOf<BatteryPolicyResult?>(null) }
    var suiteStatus by remember { mutableStateOf<SuiteStatusResult?>(null) }
    var togglingSuiteId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var savingPolicy by remember { mutableStateOf(false) }
    var editMinCap by remember { mutableIntStateOf(45) }
    var editMaxCap by remember { mutableIntStateOf(60) }
    var hubError by remember { mutableStateOf<String?>(null) }

    val localHost = "127.0.0.1"

    suspend fun refreshAll() {
        loading = true
        hubClient.fetchStatus(localHost, config.hubPort, config.hubToken).onSuccess {
            status = it
            hubError = null
        }.onFailure {
            hubError = it.message
        }
        hubClient.fetchBatteryPolicy(localHost, config.hubPort, config.hubToken).onSuccess { pol ->
            batteryPolicy = pol
            editMinCap = pol.minCap
            editMaxCap = pol.maxCap
        }
        hubClient.fetchSuiteStatus(localHost, config.hubPort, config.hubToken).onSuccess {
            suiteStatus = it
        }
        bleBridge.refreshState()
        loading = false
    }

    LaunchedEffect(config.hubPort, config.hubToken) {
        // 服务端打开看板时确保本地 BLE 桥接服务处于就绪状态
        bleBridge.start()
        refreshAll()
        while (true) {
            delay(15_000L)
            refreshAll()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 顶部中枢标题栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CustomBrandAvatar(size = 42.dp)
                Column {
                    Text(
                        text = "my_au_nas · Hub",
                        color = LiquidPalette.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "本机 127.0.0.1:${config.hubPort} · 家庭轻 NAS 与蓝牙灯带中枢",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenClock) {
                    Icon(Icons.Rounded.AccessTime, contentDescription = "桌面翻页时钟", tint = LiquidPalette.FireflyGold)
                }
                IconButton(onClick = { scope.launch { refreshAll() } }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = LiquidPalette.FireflyTeal)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Rounded.Settings, contentDescription = "服务端配置", tint = LiquidPalette.TextSecondary)
                }
            }
        }

        // 1. 中枢服务健康状态 + PC 远控快捷卡
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("中枢运行状态", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                HubStatusPill(
                    text = if (status != null) "本机在线" else if (loading) "探测中..." else "待连接",
                    dotColor = if (status != null) LiquidPalette.FireflyEmerald else LiquidPalette.FireflyGold
                )
            }
            Spacer(Modifier.height(10.dp))
            if (hubError != null) {
                Text(
                    text = "本机 Home Hub 未响应：$hubError（请确认 Termux 守护已启动或核对 Token）",
                    color = LiquidPalette.DangerCoral,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
            }
            val st = status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HubStatusPill(
                    text = "OpenList ${if (st?.services?.openlist5244 == true) "正常" else "--"}",
                    dotColor = if (st?.services?.openlist5244 == true) LiquidPalette.FireflyEmerald else LiquidPalette.TextMuted
                )
                HubStatusPill(
                    text = "BLE 桥接 ${if (bleState.running) ":5248" else "停止"}",
                    dotColor = if (bleState.running) LiquidPalette.SkyCyan else LiquidPalette.DangerCoral
                )
            }
            if (st != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "电脑状态：${st.pcState} · 电池 ${st.battery.capacity}% (${st.battery.tempC}°C) · 剩余空间 ${st.storage.freeGb} GB",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "唤醒家里电脑",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = LiquidPalette.FireflyTeal,
                    accentEnd = LiquidPalette.SkyCyan,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        PowerActionService.start(context, "wake")
                        Toast.makeText(context, "已发送 WOL 唤醒指令", Toast.LENGTH_SHORT).show()
                    }
                )
                LiquidGlassButton(
                    text = "休眠电脑",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = Color(0xFF475569),
                    accentEnd = Color(0xFF334155),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        PowerActionService.start(context, "sleep")
                        Toast.makeText(context, "已通知电脑进入休眠", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }

        // 2. 本地蓝牙设备控制中心
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(20.dp))
                    Text("本地蓝牙设备控制", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LiquidPalette.SkyCyan.copy(alpha = 0.2f))
                        .clickable { bleBridge.scanNearby(3500L) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(15.dp))
                        Text(
                            text = if (bleState.scanning) "扫描中..." else "扫描设备",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = if (bleState.boundName.isNotBlank()) {
                    "当前目标：${bleState.boundName} (${bleState.boundAddress})"
                } else {
                    "当前目标：自动匹配附近 ELK / BLEDOM / 宝莲灯"
                },
                color = LiquidPalette.TextSecondary,
                fontSize = 12.sp
            )
            if (bleState.lastResult.isNotBlank()) {
                Text(
                    text = bleState.lastResult,
                    color = LiquidPalette.FireflyTeal,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "开灯",
                    icon = Icons.Rounded.Lightbulb,
                    accentStart = LiquidPalette.FireflyGold,
                    accentEnd = LiquidPalette.FireflyTeal,
                    modifier = Modifier.weight(1f),
                    onClick = { bleBridge.sendLedControl(power = true) }
                )
                LiquidGlassButton(
                    text = "关灯",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = Color(0xFF475569),
                    accentEnd = Color(0xFF1E293B),
                    modifier = Modifier.weight(1f),
                    onClick = { bleBridge.sendLedControl(power = false) }
                )
            }

            Spacer(Modifier.height(12.dp))
            Text("氛围颜色直控", color = LiquidPalette.TextMuted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                HUB_LED_PRESETS.forEach { preset ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { bleBridge.sendLedControl(power = true, rgb = preset.rgb) }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(preset.swatch)
                                .border(1.5.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(preset.label, color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(25 to "25%", 60 to "60%", 100 to "100%").forEach { (bri, label) ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                            .clickable { bleBridge.sendLedControl(power = true, brightness = bri) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("亮度 $label", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(LiquidPalette.SoftViolet.copy(alpha = 0.25f))
                        .clickable { bleBridge.sendLedControl(power = true, modeCode = 0x8B) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("流萤呼吸", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                }
            }

            if (bleState.discovered.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("附近蓝牙设备（点击绑定为控制目标）", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                bleState.discovered.take(6).forEach { dev ->
                    val selected = dev.address == bleState.boundAddress
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LiquidPalette.FireflyTeal.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f))
                            .clickable { bleBridge.bindDevice(dev.address, dev.name) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (dev.isLedLikely) "★ ${dev.name}" else dev.name,
                                color = LiquidPalette.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                            Text(dev.address, color = LiquidPalette.TextMuted, fontSize = 11.sp)
                        }
                        Text(
                            text = if (selected) "已绑定" else "${dev.rssi} dBm",
                            color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // 3. 可选 Root 硬件充电保护卡（有 Root 用，无 Root 自动跳过不报错）
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = LiquidPalette.FireflyEmerald, modifier = Modifier.size(20.dp))
                    Text("电池充电保护 (可选 Root)", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                val pol = batteryPolicy
                HubStatusPill(
                    text = when {
                        pol == null -> "探测中"
                        !config.hubUseRootFeatures -> "已关闭 Root"
                        pol.rootSupported -> "Root 可用"
                        else -> "无 Root 降级"
                    },
                    dotColor = when {
                        pol == null -> LiquidPalette.TextMuted
                        !config.hubUseRootFeatures -> LiquidPalette.FireflyGold
                        pol.rootSupported -> LiquidPalette.FireflyEmerald
                        else -> LiquidPalette.TextMuted
                    }
                )
            }

            Spacer(Modifier.height(10.dp))
            val pol = batteryPolicy
            if (!config.hubUseRootFeatures) {
                Text(
                    text = "你在「服务端配置」中关闭了 Root 硬件能力，充电保护与后台强跳已停用（随时可重新开启）。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
            } else if (pol != null && !pol.rootSupported) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = LiquidPalette.TextMuted, modifier = Modifier.size(18.dp))
                    Text(
                        text = "本机未检测到可用 Root 充电节点，已自动跳过充电阈值干预，蓝牙与语音中枢完全正常使用。",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            } else if (pol != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (pol.enabled) "充电区间保护已开启 (${pol.minCap}% ~ ${pol.maxCap}%)" else "充电保护已暂停（允许正常充满 100%）",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "实时电量 ${pol.liveCapacity}% · ${pol.liveTempC}°C · 电路：${if (pol.chargingEnabled) "导通充电" else "已停充保护"}",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    IosSwitch(
                        checked = pol.enabled,
                        enabled = !savingPolicy,
                        onCheckedChange = { checked ->
                            scope.launch {
                                savingPolicy = true
                                hubClient.saveBatteryPolicy(
                                    localHost, config.hubPort, config.hubToken,
                                    enabled = checked,
                                    minCap = editMinCap,
                                    maxCap = editMaxCap,
                                    maxTempC = pol.maxTempC
                                ).onSuccess { updated ->
                                    batteryPolicy = updated
                                    Toast.makeText(
                                        context,
                                        if (checked) "已开启充电保护 (${updated.minCap}%-${updated.maxCap}%)" else "已暂停限制，允许正常充满",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }.onFailure { err ->
                                    Toast.makeText(context, "更新失败：${err.message}", Toast.LENGTH_SHORT).show()
                                }
                                savingPolicy = false
                            }
                        }
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text("快速切换保护档位（即时生效）", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Triple("长寿 45-60%", 45, 60),
                        Triple("均衡 55-80%", 55, 80),
                        Triple("高电 75-95%", 75, 95)
                    ).forEach { (label, minV, maxV) ->
                        val active = pol.enabled && pol.minCap == minV && pol.maxCap == maxV
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) LiquidPalette.FireflyEmerald.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f))
                                .border(
                                    width = 1.dp,
                                    color = if (active) LiquidPalette.FireflyEmerald else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable(enabled = !savingPolicy) {
                                    editMinCap = minV
                                    editMaxCap = maxV
                                    scope.launch {
                                        savingPolicy = true
                                        hubClient.saveBatteryPolicy(
                                            localHost, config.hubPort, config.hubToken,
                                            enabled = true,
                                            minCap = minV,
                                            maxCap = maxV,
                                            maxTempC = pol.maxTempC
                                        ).onSuccess { updated ->
                                            batteryPolicy = updated
                                            Toast.makeText(context, "已切换为 $label", Toast.LENGTH_SHORT).show()
                                        }.onFailure { err ->
                                            Toast.makeText(context, "切换失败：${err.message}", Toast.LENGTH_SHORT).show()
                                        }
                                        savingPolicy = false
                                    }
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }

        // 4. 家庭微服套件总控（Rust 原生托管：AdGuard / Navidrome / Memos / Syncthing / MQTT）
        val suite = suiteStatus
        if (suite != null && suite.items.isNotEmpty()) {
            LiquidGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("家庭微服套件（Rust 托管）", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "套件合计内存 ${suite.totalRssMb} MB · yt-dlp ${if (suite.ytdlpAvailable) "已就绪" else "未装"}",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suite.items.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${item.name}  :${item.port}",
                                    color = LiquidPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "${if (item.running) "运行中 · ${item.rssMb} MB" else if (item.installed) "已停止" else "未安装"} · ${item.desc}",
                                    color = if (item.running) LiquidPalette.FireflyEmerald else LiquidPalette.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            IosSwitch(
                                checked = item.enabled,
                                enabled = item.installed && togglingSuiteId == null,
                                onCheckedChange = { want ->
                                    togglingSuiteId = item.id
                                    scope.launch {
                                        hubClient.toggleSuiteService(localHost, config.hubPort, config.hubToken, item.id, want)
                                            .onSuccess {
                                                Toast.makeText(context, "${item.name} 已${if (want) "启动" else "停止"}", Toast.LENGTH_SHORT).show()
                                                refreshAll()
                                            }
                                            .onFailure { err ->
                                                Toast.makeText(context, "操作失败：${err.message}", Toast.LENGTH_SHORT).show()
                                            }
                                        togglingSuiteId = null
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(92.dp))
    }
}

@Composable
private fun HubStatusPill(text: String, dotColor: Color) {
    LiquidPillBadge(tint = dotColor.copy(alpha = 0.16f), borderTint = dotColor.copy(alpha = 0.48f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Text(text = text, color = LiquidPalette.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}
