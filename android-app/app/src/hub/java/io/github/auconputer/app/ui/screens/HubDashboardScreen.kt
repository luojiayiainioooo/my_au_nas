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
import io.github.auconputer.app.service.HubEngineService
import io.github.auconputer.app.service.HubNsdPublisher
import io.github.auconputer.app.service.NsdBroadcastState
import io.github.auconputer.app.service.PowerActionService
import io.github.auconputer.app.ui.glass.CustomBrandAvatar
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import io.github.auconputer.app.ui.glass.iosPressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class LedPresetColor(val label: String, val rgb: Triple<Int, Int, Int>, val swatch: Color)

internal val HUB_LED_PRESETS = listOf(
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
    val engine by HubEngineService.status.collectAsState()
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
        // DataStore 首帧可能还没有交付凭据。空令牌不向外部生产守护连续发送匿名请求。
        if (config.hubToken.isBlank()) {
            status = null
            batteryPolicy = null
            suiteStatus = null
            hubError = "请先设置 Hub Token"
            loading = false
            return
        }
        loading = true
        hubClient.fetchStatus(localHost, config.hubPort, config.hubToken).onSuccess {
            status = it
            hubError = null
        }.onFailure {
            status = null
            hubError = it.message ?: "暂时无法连接"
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
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "127.0.0.1:${config.hubPort}",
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

        // 区分进程归属与 API 可用性：外部守护在线也可能因 Token 不匹配而无法读取状态。
        LiquidGlassCard {
            Text("服务引擎状态", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(engine, color = LiquidPalette.TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            IosHairlineDivider(startIndent = 0.dp)
            Spacer(Modifier.height(12.dp))
            HubDiscoveryControl(config, "局域网自动发现（mDNS）")
        }

        // 1. 中枢服务健康状态 + PC 远控快捷卡
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("中枢运行状态", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                HubStatusPill(
                    text = if (status != null) "本机在线" else if (loading) "探测中..." else "待连接",
                    dotColor = if (status != null) LiquidPalette.FireflyEmerald else LiquidPalette.FireflyGold
                )
            }
            Spacer(Modifier.height(10.dp))
            if (hubError != null) {
                Text(
                    text = if (config.hubToken.isBlank()) "请先设置 Hub Token" else "本机 Home Hub 未响应：$hubError（请检查引擎状态、端口和 Token）",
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
                    text = "电脑：${st.pcState} · 电池 ${st.battery.capacity}% (${st.battery.tempC}°C) · 可用 ${st.storage.freeGb} GB",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 14.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "唤醒电脑",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = LiquidPalette.FireflyTeal,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        PowerActionService.start(context, "wake-wait")
                        Toast.makeText(context, "已发送唤醒指令", Toast.LENGTH_SHORT).show()
                    }
                )
                LiquidGlassButton(
                    text = "休眠电脑",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = LiquidPalette.SecondarySurface,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        PowerActionService.start(context, "sleep-wait")
                        Toast.makeText(context, "已通知电脑休眠", Toast.LENGTH_SHORT).show()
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
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp))
                    Text("本地蓝牙灯光", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(LiquidPalette.SecondarySurface)
                        .iosPressScale(0.97f) { bleBridge.scanNearby(3500L) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(14.dp))
                        Text(
                            text = if (bleState.scanning) "扫描中" else "扫描",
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
                    accentStart = LiquidPalette.FireflyTeal,
                    modifier = Modifier.weight(1f),
                    onClick = { bleBridge.sendLedControl(power = true) }
                )
                LiquidGlassButton(
                    text = "关灯",
                    icon = Icons.Rounded.PowerSettingsNew,
                    accentStart = LiquidPalette.SecondarySurface,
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
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(LiquidPalette.SecondarySurface)
                            .iosPressScale(0.97f) { bleBridge.sendLedControl(power = true, brightness = bri) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(LiquidPalette.SecondarySurface)
                        .iosPressScale(0.97f) { bleBridge.sendLedControl(power = true, modeCode = 0x8B) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("呼吸", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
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
                                text = dev.name,
                                color = LiquidPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(dev.address, color = LiquidPalette.TextMuted, fontSize = 12.sp)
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
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = LiquidPalette.SystemGreen, modifier = Modifier.size(18.dp))
                    Text("充电保护", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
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
            // 停充掉电是服务端独立判定的异常，不等同于达到上限后的正常保护性停充。
            // 即使用户关闭了 Root 增强，也不能把已有的告警隐藏。
            status?.battery?.takeIf { it.chargeAnomaly.isNotBlank() }?.let { battery ->
                val duration = if (battery.stalledMinutes > 0) " · 持续 ${battery.stalledMinutes} 分钟" else ""
                Text("停充异常$duration", color = LiquidPalette.DangerCoral, fontWeight = FontWeight.Bold)
                Text("请检查电源并重新插拔充电线", color = LiquidPalette.SystemOrange, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
            }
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
                            text = if (pol.enabled) "充电保护已开启 (${pol.minCap}% ~ ${pol.maxCap}%)" else "充电保护已暂停",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${pol.liveCapacity}% · ${pol.liveTempC}°C · ${if (pol.chargingEnabled) "充电中" else "已停充"}",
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
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) LiquidPalette.FireflyTeal.copy(alpha = 0.2f) else LiquidPalette.SecondarySurface)
                                .iosPressScale(pressedScale = 0.97f, enabled = !savingPolicy) {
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

        // 4. 套件名称、可用性及开关状态完全以 /api/suite/status 的实时响应为准。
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
                        text = "${suite.totalRssMb} MB",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(8.dp))
                suite.items.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${item.name}  :${item.port}",
                                color = LiquidPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "${if (item.running) "运行中 · ${item.rssMb} MB" else if (item.installed) "已停止" else "未安装"} · ${item.desc}",
                                color = if (item.running) LiquidPalette.SystemGreen else LiquidPalette.TextMuted,
                                fontSize = 12.sp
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
                    if (idx < suite.items.lastIndex) {
                        IosHairlineDivider(startIndent = 0.dp)
                    }
                }
            }
        }

        Spacer(Modifier.height(92.dp))
    }
}

/**
 * 看板与配置页共用这一行，避免两处各记一份开关，出现“这里已关、那里还在播”。
 * 点击开启后才检查服务，不以看板缓存或 Token 是否匹配判断外部引擎是否在线。
 * 检查和注册期间允许立即取消；只有等待系统确认注销时暂时禁止重复点击。
 */
@Composable
internal fun HubDiscoveryControl(config: ServerConfig, title: String) {
    val context = LocalContext.current
    val broadcast by HubNsdPublisher.state.collectAsState()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                text = broadcast.hint,
                color = when (broadcast) {
                    is NsdBroadcastState.Broadcasting -> LiquidPalette.FireflyEmerald
                    is NsdBroadcastState.Error -> LiquidPalette.DangerCoral
                    else -> LiquidPalette.TextSecondary
                },
                fontSize = 13.sp
            )
        }
        IosSwitch(
            checked = broadcast.checked,
            enabled = broadcast !== NsdBroadcastState.Stopping,
            onCheckedChange = { enabled ->
                if (enabled) {
                    HubNsdPublisher.start(context, config.hubPort, config.directTlsPort)
                } else {
                    HubNsdPublisher.stop(context)
                }
            }
        )
    }
}

@Composable
private fun HubStatusPill(text: String, dotColor: Color) {
    LiquidPillBadge(tint = LiquidPalette.SecondarySurface, borderTint = LiquidPalette.CardBorder) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
            Text(text = text, color = LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
