package io.github.auconputer.app.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.data.HubClockConfig
import io.github.auconputer.app.data.HubClockStore
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class WorldCityPreset(val zoneId: String, val label: String)

val WORLD_CITY_PRESETS = listOf(
    WorldCityPreset("Asia/Shanghai", "北京 / 上海"),
    WorldCityPreset("Asia/Hong_Kong", "香港 / 台北"),
    WorldCityPreset("Asia/Tokyo", "东京"),
    WorldCityPreset("Asia/Seoul", "首尔"),
    WorldCityPreset("Asia/Singapore", "新加坡"),
    WorldCityPreset("Asia/Dubai", "迪拜"),
    WorldCityPreset("Europe/London", "伦敦"),
    WorldCityPreset("Europe/Paris", "巴黎"),
    WorldCityPreset("Europe/Berlin", "柏林"),
    WorldCityPreset("Europe/Moscow", "莫斯科"),
    WorldCityPreset("America/New_York", "纽约"),
    WorldCityPreset("America/Los_Angeles", "洛杉矶"),
    WorldCityPreset("America/Chicago", "芝加哥"),
    WorldCityPreset("America/Toronto", "多伦多"),
    WorldCityPreset("Australia/Sydney", "悉尼"),
    WorldCityPreset("Pacific/Auckland", "奥克兰")
)

fun cityDisplayName(zoneId: String): String {
    if (zoneId.isBlank()) return "本地时间"
    WORLD_CITY_PRESETS.firstOrNull { it.zoneId == zoneId }?.let { return it.label }
    return zoneId.substringAfterLast("/").replace("_", " ")
}

fun parseHexColorSafe(hex: String, fallback: Color): Color {
    return runCatching {
        val clean = hex.trim().removePrefix("#")
        when (clean.length) {
            6 -> Color(("FF$clean").toLong(16))
            8 -> Color(clean.toLong(16))
            else -> fallback
        }
    }.getOrDefault(fallback)
}

private val CLOCK_TEXT_SWATCHES = listOf("#F8FAFC", "#2DD4BF", "#38BDF8", "#FBBF24", "#FB7185", "#C084FC", "#A7F3D0")
private val CLOCK_CARD_SWATCHES = listOf("#141B2D", "#0B0F19", "#000000", "#1E1B4B", "#0F2928", "#2B1926")

@Composable
fun HubClockAppearanceDialog(
    config: HubClockConfig,
    store: HubClockStore,
    onUpdate: (HubClockConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var customHexInput by remember(config.clockTextColorHex) { mutableStateOf(config.clockTextColorHex) }
    var draftScrim by remember(config.bgScrimAlpha) { mutableStateOf(config.bgScrimAlpha) }
    var draftWeight by remember(config.clockFontWeight) { mutableStateOf(config.clockFontWeight) }
    var draftPetScale by remember(config.petScale) { mutableStateOf(config.petScale) }

    val pickBgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                store.importBackgroundImage(uri)
                    .onSuccess { path ->
                        onUpdate(config.copy(bgImagePath = path))
                        Toast.makeText(context, "✅ 时钟背景图已更新", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { Toast.makeText(context, "导入背景失败: ${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    val pickModelLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            } ?: "custom_pet.glb"
            scope.launch {
                store.importPetModel(uri, name)
                    .onSuccess { (path, label) ->
                        onUpdate(config.copy(petEnabled = true, petModelPath = path, petModelName = label))
                        Toast.makeText(context, "✅ 已导入 3D 小人: $label", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { Toast.makeText(context, "导入 3D 模型失败: ${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp)) {
            LiquidGlassCard(modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp), contentPadding = 16.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("桌面时钟 · 外观 / OLED / 3D 小人", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextSecondary)
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. 大面积自定义背景图
                    Text("大面积自定义背景图", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        LiquidGlassButton(
                            text = "从相册选背景图",
                            icon = Icons.Rounded.Image,
                            modifier = Modifier.weight(1f),
                            onClick = { pickBgLauncher.launch("image/*") }
                        )
                        if (config.bgImagePath.isNotBlank()) {
                            LiquidGlassButton(
                                text = "清除背景",
                                icon = Icons.Rounded.Refresh,
                                accentStart = Color(0x44EF4444),
                                accentEnd = Color(0x44B91C1C),
                                onClick = { onUpdate(config.copy(bgImagePath = "")) }
                            )
                        }
                    }
                    Text("背景暗度遮罩 (${(draftScrim * 100).toInt()}%)", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                    Slider(
                        value = draftScrim,
                        onValueChange = { draftScrim = it },
                        onValueChangeFinished = { onUpdate(config.copy(bgScrimAlpha = draftScrim)) },
                        valueRange = 0f..0.88f,
                        colors = SliderDefaults.colors(thumbColor = LiquidPalette.FireflyTeal, activeTrackColor = LiquidPalette.FireflyTeal)
                    )

                    // 2. 字体颜色、粗细与翻页卡底色
                    Text("时钟字体颜色与粗细", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("字体粗细 ($draftWeight · 细 300 ←→ 特粗 900)", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                    Slider(
                        value = draftWeight.toFloat(),
                        onValueChange = { draftWeight = ((it / 100f).toInt() * 100).coerceIn(300, 900) },
                        onValueChangeFinished = { onUpdate(config.copy(clockFontWeight = draftWeight)) },
                        valueRange = 300f..900f,
                        steps = 5,
                        colors = SliderDefaults.colors(thumbColor = LiquidPalette.FireflyTeal, activeTrackColor = LiquidPalette.FireflyTeal)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CLOCK_TEXT_SWATCHES.forEach { hex ->
                            val c = parseHexColorSafe(hex, Color.White)
                            val sel = config.clockTextColorHex.equals(hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(if (sel) 2.5.dp else 1.dp, if (sel) LiquidPalette.FireflyTeal else Color.White.copy(alpha = 0.35f), CircleShape)
                                    .clickable {
                                        customHexInput = hex
                                        onUpdate(config.copy(clockTextColorHex = hex))
                                    }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customHexInput,
                            onValueChange = { customHexInput = it },
                            label = { Text("自定义字体色 (#RRGGBB)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        LiquidGlassButton(
                            text = "应用",
                            onClick = {
                                val norm = if (customHexInput.startsWith("#")) customHexInput.trim() else "#${customHexInput.trim()}"
                                onUpdate(config.copy(clockTextColorHex = norm))
                            }
                        )
                    }

                    Text("翻页卡片底色", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CLOCK_CARD_SWATCHES.forEach { hex ->
                            val c = parseHexColorSafe(hex, Color(0xFF141B2D))
                            val sel = config.cardTintColorHex.equals(hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(c)
                                    .border(if (sel) 2.5.dp else 1.dp, if (sel) LiquidPalette.FireflyTeal else Color.White.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                    .clickable { onUpdate(config.copy(cardTintColorHex = hex)) }
                            )
                        }
                    }

                    // 3. 左下角半身 60fps 3D 小人与每 30 分钟喝水提醒
                    Text("左下角半身 Q 版 3D 小人", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    SettingSwitchRow("启用左下角半身 3D 小人（会笑 / 摇头 / 点击互动）", config.petEnabled) {
                        onUpdate(config.copy(petEnabled = it))
                    }
                    if (config.petEnabled) {
                        SettingSwitchRow("每 30 分钟主动提醒喝水 & 起来活动一下", config.waterRemindEnabled) {
                            onUpdate(config.copy(waterRemindEnabled = it))
                        }
                        Text("小人半身缩放 (${(draftPetScale * 100).toInt()}%)", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                        Slider(
                            value = draftPetScale,
                            onValueChange = { draftPetScale = it },
                            onValueChangeFinished = { onUpdate(config.copy(petScale = draftPetScale)) },
                            valueRange = 0.65f..1.45f,
                            colors = SliderDefaults.colors(thumbColor = LiquidPalette.FireflyTeal, activeTrackColor = LiquidPalette.FireflyTeal)
                        )
                        Text(
                            text = if (config.petModelPath.isBlank()) "当前模型：内置原创 Q 版「流萤青」半身小人" else "当前模型：${config.petModelName}",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            LiquidGlassButton(
                                text = "导入 3D 文件 (.glb/.gltf/.vrm)",
                                icon = Icons.Rounded.SmartToy,
                                modifier = Modifier.weight(1f),
                                onClick = { pickModelLauncher.launch(arrayOf("*/*")) }
                            )
                            if (config.petModelPath.isNotBlank()) {
                                LiquidGlassButton(
                                    text = "还原默认",
                                    onClick = { onUpdate(config.copy(petModelPath = "", petModelName = "")) }
                                )
                            }
                        }
                    }

                    // 4. OLED 24h 防烧屏与环境光亮度调节
                    Text("OLED 防烧屏与环境光自适应", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    SettingSwitchRow("启动 Hub 默认进入全屏翻页时钟", config.defaultLaunchClock) {
                        onUpdate(config.copy(defaultLaunchClock = it))
                    }
                    SettingSwitchRow("24 小时制（关闭则切 12 小时 AM/PM）", config.use24Hour) {
                        onUpdate(config.copy(use24Hour = it))
                    }
                    SettingSwitchRow("OLED 防烧屏：每 60 秒平滑像素微移", config.oledPixelShiftEnabled) {
                        onUpdate(config.copy(oledPixelShiftEnabled = it))
                    }
                    SettingSwitchRow("根据环境光传感器自动调节屏幕亮度（告别过暗）", config.autoAmbientBrightness) {
                        onUpdate(config.copy(autoAmbientBrightness = it))
                    }
                    SettingSwitchRow("高温保护 (电池 ≥38.5°C 自动降频降温)", config.thermalGuardEnabled) {
                        onUpdate(config.copy(thermalGuardEnabled = it))
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = LiquidPalette.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LiquidPalette.FireflyTeal)
        )
    }
}

@Composable
fun HubWorldClockDialog(
    config: HubClockConfig,
    onUpdate: (HubClockConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val allZones = remember {
        val presetIds = WORLD_CITY_PRESETS.map { it.zoneId }.toSet()
        val extras = ZoneId.getAvailableZoneIds().sorted().filter { it !in presetIds && it.contains("/") }
            .map { WorldCityPreset(it, it.substringAfterLast("/").replace("_", " ")) }
        WORLD_CITY_PRESETS + extras
    }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) WORLD_CITY_PRESETS
        else allZones.filter { it.label.lowercase().contains(q) || it.zoneId.lowercase().contains(q) }.take(40)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp)) {
            LiquidGlassCard(modifier = Modifier.fillMaxWidth().heightIn(max = 580.dp), contentPadding = 16.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Public, contentDescription = null, tint = LiquidPalette.FireflyTeal)
                        Text("全球世界时间管理", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextSecondary)
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索全球城市或时区 (如 Tokyo / London / New_York)", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("主时钟：${cityDisplayName(config.primaryZoneId)}", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                    if (config.primaryZoneId.isNotBlank()) {
                        Text(
                            text = "切回本地时间",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable { onUpdate(config.copy(primaryZoneId = "")) }
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filtered.forEach { city ->
                        val isInBar = city.zoneId in config.worldZoneIds
                        val isPrimary = config.primaryZoneId == city.zoneId
                        val nowStr = runCatching { ZonedDateTime.now(ZoneId.of(city.zoneId)).format(fmt) }.getOrDefault("--:--")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isPrimary) Color(0x332DD4BF) else Color(0x18FFFFFF))
                                .clickable { onUpdate(config.copy(primaryZoneId = city.zoneId)) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${city.label}${if (isPrimary) " · 主时钟" else ""}",
                                    color = LiquidPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(city.zoneId, color = LiquidPalette.TextMuted, fontSize = 10.sp)
                            }
                            Text(nowStr, color = LiquidPalette.FireflyTeal, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 10.dp))
                            IconButton(
                                onClick = {
                                    val next = if (isInBar) config.worldZoneIds - city.zoneId else (config.worldZoneIds + city.zoneId).take(6)
                                    onUpdate(config.copy(worldZoneIds = next))
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = if (isInBar) Icons.Rounded.Check else Icons.Rounded.Add,
                                    contentDescription = if (isInBar) "移除世界条" else "加入世界条",
                                    tint = if (isInBar) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
