package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.data.HubClockConfig
import io.github.auconputer.app.ui.components.iosPressScale
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// 导出符号：WorldCityPreset / WORLD_CITY_PRESETS / cityDisplayName
//          parseHexColorSafe / HubClockAppearanceDialog / HubWorldClockDialog
// ---------------------------------------------------------------------------

data class WorldCityPreset(
    val id: String,
    val displayName: String,
    val timeZoneId: String,
)

val WORLD_CITY_PRESETS: List<WorldCityPreset> = listOf(
    WorldCityPreset("beijing",       "北京 / 上海", "Asia/Shanghai"),
    WorldCityPreset("hongkong",      "香港",       "Asia/Hong_Kong"),
    WorldCityPreset("tokyo",         "东京",       "Asia/Tokyo"),
    WorldCityPreset("seoul",         "首尔",       "Asia/Seoul"),
    WorldCityPreset("singapore",     "新加坡",     "Asia/Singapore"),
    WorldCityPreset("bangkok",       "曼谷",       "Asia/Bangkok"),
    WorldCityPreset("mumbai",        "孟买",       "Asia/Kolkata"),
    WorldCityPreset("dubai",         "迪拜",       "Asia/Dubai"),
    WorldCityPreset("moscow",        "莫斯科",     "Europe/Moscow"),
    WorldCityPreset("istanbul",      "伊斯坦布尔", "Europe/Istanbul"),
    WorldCityPreset("cairo",         "开罗",       "Africa/Cairo"),
    WorldCityPreset("berlin",        "柏林",       "Europe/Berlin"),
    WorldCityPreset("paris",         "巴黎",       "Europe/Paris"),
    WorldCityPreset("london",        "伦敦",       "Europe/London"),
    WorldCityPreset("amsterdam",     "阿姆斯特丹", "Europe/Amsterdam"),
    WorldCityPreset("zurich",        "苏黎世",     "Europe/Zurich"),
    WorldCityPreset("stockholm",     "斯德哥尔摩", "Europe/Stockholm"),
    WorldCityPreset("newyork",       "纽约",       "America/New_York"),
    WorldCityPreset("chicago",       "芝加哥",     "America/Chicago"),
    WorldCityPreset("losangeles",    "洛杉矶",     "America/Los_Angeles"),
    WorldCityPreset("toronto",       "多伦多",     "America/Toronto"),
    WorldCityPreset("mexicocity",    "墨西哥城",   "America/Mexico_City"),
    WorldCityPreset("saopaulo",      "圣保罗",     "America/Sao_Paulo"),
    WorldCityPreset("sydney",        "悉尼",       "Australia/Sydney"),
    WorldCityPreset("auckland",      "奥克兰",     "Pacific/Auckland"),
)

fun cityDisplayName(id: String): String =
    WORLD_CITY_PRESETS.firstOrNull { it.id == id || it.timeZoneId == id }?.displayName ?: id

fun parseHexColorSafe(hex: String): Color? {
    var s = hex.trim().removePrefix("#")
    if (s.isEmpty()) return null
    if (s.length == 3) {
        s = buildString { for (c in s) { append(c); append(c) } }
    }
    if (s.length == 6) s = "FF$s"
    if (s.length != 8) return null
    return try {
        Color(s.toLong(16).toInt())
    } catch (_: NumberFormatException) {
        null
    }
}

// ---------------------------------------------------------------------------
// 内部常量 / 选项
// ---------------------------------------------------------------------------

private const val MAX_WORLD_CLOCK_CITIES = 6

private val DIGIT_COLOR_SWATCHES = listOf(
    Color(0xFFF5F5F7),
    Color(0xFFFFFFFF),
    Color(0xFFB4B4B8),
    Color(0xFF0A84FF),
    Color(0xFF30D158),
    Color(0xFFFF9F0A),
    Color(0xFFFF453A),
    Color(0xFFBF5AF2),
    Color(0xFFFFD60A),
    Color(0xFF64D2FF),
)

private val CARD_COLOR_SWATCHES = listOf(
    Color(0xFF1C1C1E),
    Color(0xFF131418),
    Color(0xFF0F1013),
    Color(0xFF2C3E50),
    Color(0xFF3B1F2A),
    Color(0xFF233B2F),
    Color(0xFF2A2438),
    Color(0xFF1E2E3D),
)

private data class PetSkinOption(val id: String, val label: String)

private val CHIBI_SKINS = listOf(
    PetSkinOption("classic", "经典猫耳"),
    PetSkinOption("jk", "青春 JK"),
    PetSkinOption("summer", "夏日海滩"),
)

private val PET_MODES = listOf(
    "chibi"   to "Q版流萤",
    "model3d" to "3D 模型",
)

private fun argbToHex(argb: Int): String =
    "#${(argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()}"

// ---------------------------------------------------------------------------
// 共享外观：iOS 26 深色磨砂弹窗容器 / 标题栏 / 组件
// ---------------------------------------------------------------------------

private val ModalSurfaceColor  = Color(0xFF1C1C1E)
private val ModalBorderColor   = Color(0x14FFFFFF)
private val ModalShape         = RoundedCornerShape(20.dp)
private val ScrimBackdrop      = Color(0xB805070C)
private val HairlineTextDim    = Color(0xFFA1A1A6)
private val PillDim            = Color(0x1AFFFFFF)
private val PillActive         = Color(0x33FFFFFF)
private val PillBorderIdle     = Color(0x1AFFFFFF)
private val PillBorderActive   = Color(0x66FFFFFF)
private val TnumTextStyle = TextStyle(
    fontFeatureSettings = "tnum"
)

@Composable
private fun GlassModal(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ScrimBackdrop)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .liquidGlassSurface(
                        shape = ModalShape,
                        isLight = false,
                        baseAlpha = 0.78f,
                        borderWidth = 0.75.dp
                    )
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ModalHeader(title: String, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
    ) {
        Text(
            text = title,
            modifier = Modifier.align(Alignment.Center),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(0x2CFFFFFF))
                .iosPressScale(0.92f) { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun GlassSliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    onValueFinished: () -> Unit,
    showDivider: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = Color.White, fontSize = 15.sp)
            Text(valueText, color = HairlineTextDim, fontSize = 13.sp, style = TnumTextStyle)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueFinished,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color(0xFF0A84FF),
                inactiveTrackColor = Color(0x33FFFFFF),
            ),
            modifier = Modifier.padding(top = 2.dp),
        )
    }
    if (showDivider) IosHairlineDivider()
}

@Composable
private fun SwatchCircle(
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Color.White else Color(0x33FFFFFF),
                shape = CircleShape,
            )
            .iosPressScale(0.9f) { onClick() },
    )
}

@Composable
private fun PillButton(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) PillActive else PillDim)
            .border(0.5.dp, if (active) PillBorderActive else PillBorderIdle, RoundedCornerShape(12.dp))
            .iosPressScale(0.96f) { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    textAlign: TextAlign = TextAlign.Start,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(PillDim)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = Color(0xFF636366), fontSize = 14.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp, textAlign = textAlign),
            cursorBrush = SolidColor(Color.White),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------------------
// HubClockAppearanceDialog
// ---------------------------------------------------------------------------

@Composable
fun HubClockAppearanceDialog(
    config: HubClockConfig,
    onUpdate: (HubClockConfig) -> Unit,
    onRequestPickBackground: () -> Unit,
    onClearBackground: () -> Unit,
    onImportPetModel: () -> Unit,
    onResetPetModel: () -> Unit,
    onDismiss: () -> Unit,
) {
    var dimDraft by remember { mutableStateOf(config.bgScrimAlpha) }
    var fontDraft by remember { mutableStateOf(config.clockFontWeight.toFloat()) }
    var petScaleDraft by remember { mutableStateOf(config.petScale) }
    var hexDraft by remember { mutableStateOf(config.clockTextColorHex) }

    LaunchedEffect(config.bgScrimAlpha) { dimDraft = config.bgScrimAlpha }
    LaunchedEffect(config.clockFontWeight) { fontDraft = config.clockFontWeight.toFloat() }
    LaunchedEffect(config.petScale) { petScaleDraft = config.petScale }
    LaunchedEffect(config.clockTextColorHex) { hexDraft = config.clockTextColorHex }

    GlassModal(onDismiss = onDismiss) {
        ModalHeader(title = "时钟外观", onDismiss = onDismiss)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            // ---------------- 外观与背景 ----------------
            IosGroupedSection(title = "外观与背景") {
                IosGroupedRow(
                    title = "背景图片",
                    subtitle = if (config.bgImagePath.isBlank()) "未设置" else "已设置",
                    showDivider = true,
                    trailing = {
                        Text(
                            text = "从相册选图",
                            color = Color(0xFF0A84FF),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .iosPressScale(0.94f) { onRequestPickBackground() }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    },
                )
                if (config.bgImagePath.isNotBlank()) {
                    IosGroupedRow(
                        title = "清除背景",
                        showDivider = true,
                        trailing = {
                            Text(
                                text = "清除",
                                color = Color(0xFFFF453A),
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .iosPressScale(0.94f) { onClearBackground() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        },
                    )
                }
                GlassSliderRow(
                    title = "暗度遮罩",
                    value = dimDraft,
                    valueRange = 0f..0.92f,
                    valueText = "${(dimDraft * 100).roundToInt()}%",
                    onValueChange = { dimDraft = it },
                    onValueFinished = { onUpdate(config.copy(bgScrimAlpha = dimDraft)) },
                )
                GlassSliderRow(
                    title = "字体粗细",
                    value = fontDraft,
                    valueRange = 300f..900f,
                    valueText = fontDraft.roundToInt().toString(),
                    onValueChange = { fontDraft = it },
                    onValueFinished = { onUpdate(config.copy(clockFontWeight = fontDraft.roundToInt())) },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("字体颜色", color = Color.White, fontSize = 15.sp)
                        GlassTextField(
                            value = hexDraft,
                            onValueChange = { input ->
                                hexDraft = input
                                parseHexColorSafe(input)?.let { c ->
                                    onUpdate(config.copy(clockTextColorHex = argbToHex(c.toArgb())))
                                }
                            },
                            placeholder = "#RRGGBB",
                            modifier = Modifier.widthIn(min = 96.dp, max = 120.dp),
                            keyboardType = KeyboardType.Ascii,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val currentDigitColor = parseHexColorSafe(config.clockTextColorHex)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DIGIT_COLOR_SWATCHES.forEach { c ->
                            SwatchCircle(
                                color = c,
                                selected = currentDigitColor == c,
                                onClick = { onUpdate(config.copy(clockTextColorHex = argbToHex(c.toArgb()))) },
                            )
                        }
                    }
                }
                IosHairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("翻页卡底色", color = Color.White, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    val currentCardColor = parseHexColorSafe(config.cardTintColorHex)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CARD_COLOR_SWATCHES.forEach { c ->
                            SwatchCircle(
                                color = c,
                                selected = currentCardColor == c,
                                onClick = { onUpdate(config.copy(cardTintColorHex = argbToHex(c.toArgb()))) },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ---------------- 桌面伙伴（流萤） ----------------
            IosGroupedSection(title = "桌面伙伴") {
                IosGroupedRow(
                    title = "启用桌宠",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.petEnabled,
                            onCheckedChange = { onUpdate(config.copy(petEnabled = it)) },
                        )
                    },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("桌宠模式", color = Color.White, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PET_MODES.forEach { (id, label) ->
                            PillButton(
                                label = label,
                                active = config.petMode == id,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onUpdate(config.copy(petMode = id))
                                },
                            )
                        }
                    }
                    if (config.petMode == "chibi" && config.petEnabled) {
                        Spacer(Modifier.height(10.dp))
                        Text("Q版皮肤", color = Color.White, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CHIBI_SKINS.forEach { skin ->
                                PillButton(
                                    label = skin.label,
                                    active = config.petSkin == skin.id,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        onUpdate(
                                            config.copy(
                                                petMode = "chibi",
                                                petSkin = skin.id,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                IosHairlineDivider()
                IosGroupedRow(
                    title = "30min 喝水提醒",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.waterRemindEnabled,
                            onCheckedChange = { onUpdate(config.copy(waterRemindEnabled = it)) },
                        )
                    },
                )
                GlassSliderRow(
                    title = "缩放",
                    value = petScaleDraft,
                    valueRange = 0.65f..1.45f,
                    valueText = "%.2f×".format(petScaleDraft),
                    onValueChange = { petScaleDraft = it },
                    onValueFinished = { onUpdate(config.copy(petScale = petScaleDraft)) },
                )
                IosGroupedRow(
                    title = "导入 3D 模型",
                    subtitle = config.petModelName.ifBlank { ".vrm / .glb" },
                    showDivider = true,
                    trailing = {
                        Text(
                            text = "选择文件",
                            color = Color(0xFF0A84FF),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .iosPressScale(0.94f) { onImportPetModel() }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    },
                )
                IosGroupedRow(
                    title = "还原默认 Q 版流萤",
                    showDivider = false,
                    trailing = {
                        Text(
                            text = "还原",
                            color = Color(0xFFFF9F0A),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .iosPressScale(0.94f) {
                                    onResetPetModel()
                                    onUpdate(config.copy(petMode = "chibi", petSkin = "classic"))
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    },
                )
            }

            Spacer(Modifier.height(16.dp))

            // ---------------- 时钟与 OLED 护屏 ----------------
            IosGroupedSection(title = "时钟与 OLED 护屏") {
                IosGroupedRow(
                    title = "默认启动时钟",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.defaultLaunchClock,
                            onCheckedChange = { onUpdate(config.copy(defaultLaunchClock = it)) },
                        )
                    },
                )
                IosGroupedRow(
                    title = "24 小时制",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.use24Hour,
                            onCheckedChange = { onUpdate(config.copy(use24Hour = it)) },
                        )
                    },
                )
                IosGroupedRow(
                    title = "OLED 像素微移",
                    subtitle = "每 60s ±10dp 平滑漂移",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.oledPixelShiftEnabled,
                            onCheckedChange = { onUpdate(config.copy(oledPixelShiftEnabled = it)) },
                        )
                    },
                )
                IosGroupedRow(
                    title = "环境光自适应亮度",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.autoAmbientBrightness,
                            onCheckedChange = { onUpdate(config.copy(autoAmbientBrightness = it)) },
                        )
                    },
                )
                IosGroupedRow(
                    title = "温控保护",
                    subtitle = "≥ 38.5℃ 自动降帧降温",
                    showDivider = false,
                    trailing = {
                        IosSwitch(
                            checked = config.thermalGuardEnabled,
                            onCheckedChange = { onUpdate(config.copy(thermalGuardEnabled = it)) },
                        )
                    },
                )
            }

            Spacer(Modifier.height(16.dp))

            // ---------------- AI 通知 ----------------
            IosGroupedSection(title = "AI 通知") {
                IosGroupedRow(
                    title = "在时钟屏幕显示 AI 通知",
                    subtitle = "默认关闭，改由 K80U 接收",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.aiOverlayEnabled,
                            onCheckedChange = { onUpdate(config.copy(aiOverlayEnabled = it)) },
                        )
                    },
                )
                IosGroupedRow(
                    title = "提示音",
                    showDivider = true,
                    trailing = {
                        IosSwitch(
                            checked = config.aiChimeEnabled,
                            onCheckedChange = { onUpdate(config.copy(aiChimeEnabled = it)) },
                        )
                    },
                )
                IosGroupedRow(
                    title = "夜间静音",
                    subtitle = "23:00 – 07:00",
                    showDivider = false,
                    trailing = {
                        IosSwitch(
                            checked = config.aiNightMuteEnabled,
                            onCheckedChange = { onUpdate(config.copy(aiNightMuteEnabled = it)) },
                        )
                    },
                )
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// HubWorldClockDialog
// ---------------------------------------------------------------------------

@Composable
fun HubWorldClockDialog(
    config: HubClockConfig,
    onUpdate: (HubClockConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val selected: List<String> = config.worldZoneIds
    val filtered: List<WorldCityPreset> = remember(query) {
        if (query.isBlank()) WORLD_CITY_PRESETS
        else WORLD_CITY_PRESETS.filter {
            it.displayName.contains(query, ignoreCase = true) ||
                it.id.contains(query, ignoreCase = true) ||
                it.timeZoneId.contains(query, ignoreCase = true)
        }
    }

    GlassModal(onDismiss = onDismiss) {
        ModalHeader(title = "全球时间", onDismiss = onDismiss)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        ) {
            GlassTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索城市",
                modifier = Modifier.fillMaxWidth(),
                keyboardType = KeyboardType.Text,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            IosGroupedSection(title = "城市 (${selected.size}/$MAX_WORLD_CLOCK_CITIES)") {
                if (filtered.isEmpty()) {
                    IosGroupedRow(
                        title = "无匹配城市",
                        showDivider = false,
                        trailing = { Spacer(Modifier.width(0.dp)) },
                    )
                } else {
                    val effectivePrimary = config.primaryZoneId.ifBlank { selected.firstOrNull().orEmpty() }
                    filtered.forEachIndexed { index, city ->
                        val isSelected = city.timeZoneId in selected
                        val isPrimary = isSelected && city.timeZoneId == effectivePrimary
                        IosGroupedRow(
                            title = city.displayName,
                            showDivider = index < filtered.lastIndex,
                            trailing = {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = if (isPrimary) Color(0xFF0A84FF) else Color(0xFF8E8E93),
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = null,
                                        tint = Color(0xFF0A84FF),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            onClick = {
                                val current = config.worldZoneIds
                                val updated: List<String> = if (city.timeZoneId in current) {
                                    current - city.timeZoneId
                                } else if (current.size >= MAX_WORLD_CLOCK_CITIES) {
                                    current
                                } else {
                                    current + city.timeZoneId
                                }
                                if (updated != current) {
                                    val nextPrimary = if (config.primaryZoneId.isNotBlank() && config.primaryZoneId !in updated) {
                                        ""
                                    } else {
                                        config.primaryZoneId
                                    }
                                    onUpdate(config.copy(worldZoneIds = updated, primaryZoneId = nextPrimary))
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
