package io.github.auconputer.app.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.data.ThemeAppearanceConfig
import io.github.auconputer.app.data.ThemeAppearanceStore
import io.github.auconputer.app.data.ThemeImageManager
import io.github.auconputer.app.data.ThemeSkinPresets
import io.github.auconputer.app.data.parseHexColorOrNull
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.CustomBrandAvatar
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ACCENT_SWATCHES = listOf(
    "" to Color(0xFF2DD4BF),
    "#2DD4BF" to Color(0xFF2DD4BF),
    "#38BDF8" to Color(0xFF38BDF8),
    "#A78BFA" to Color(0xFFA78BFA),
    "#F472B6" to Color(0xFFF472B6),
    "#FB923C" to Color(0xFFFB923C),
    "#FBBF24" to Color(0xFFFBBF24),
    "#10B981" to Color(0xFF10B981),
    "#EF4444" to Color(0xFFEF4444)
)

private val TEXT_SWATCHES = listOf(
    "" to Color(0xFFF8FAFC),
    "#FFFFFF" to Color(0xFFFFFFFF),
    "#E2E8F0" to Color(0xFFE2E8F0),
    "#FEF3C7" to Color(0xFFFEF3C7),
    "#CCFBF1" to Color(0xFFCCFBF1),
    "#FCE7F3" to Color(0xFFFCE7F3),
    "#0F172A" to Color(0xFF0F172A),
    "#334155" to Color(0xFF334155),
    "#1E293B" to Color(0xFF1E293B)
)

/**
 * 首次启动皮肤欢迎向导 & 设置页「外观与皮肤自定义工作室」
 * 支持：5 套精选皮肤切换、相册导入自定义背景图与主页图标、强调色/主次字体颜色自由定制、背景遮罩与毛玻璃浓度微调
 */
@Composable
fun ThemeStudioDialog(
    current: ThemeAppearanceConfig,
    isFirstLaunch: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { ThemeAppearanceStore(context) }

    var accentHexInput by remember(current.customAccentHex) { mutableStateOf(current.customAccentHex) }
    var textPriHexInput by remember(current.customTextPrimaryHex) { mutableStateOf(current.customTextPrimaryHex) }
    var textSecHexInput by remember(current.customTextSecondaryHex) { mutableStateOf(current.customTextSecondaryHex) }
    var importing by remember { mutableStateOf(false) }

    fun update(transform: (ThemeAppearanceConfig) -> ThemeAppearanceConfig) {
        scope.launch {
            store.save(transform(current).copy(hasPickedInitialSkin = true))
        }
    }

    val bgPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                ThemeImageManager.importImageToPrivateStorage(context, uri, "bg", maxDimension = 1440, jpegQuality = 88)
            }
            importing = false
            if (savedPath != null) {
                store.save(current.copy(hasPickedInitialSkin = true, customBgPath = savedPath))
                Toast.makeText(context, "已替换自定义背景图", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "背景图片导入失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                ThemeImageManager.importImageToPrivateStorage(context, uri, "icon", maxDimension = 384)
            }
            importing = false
            if (savedPath != null) {
                store.save(current.copy(hasPickedInitialSkin = true, customIconPath = savedPath))
                Toast.makeText(context, "已替换自定义主页图标", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "图标导入失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Dialog(
        onDismissRequest = {
            scope.launch {
                if (isFirstLaunch) store.markInitialPicked()
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 22.dp)
        ) {
            LiquidGlassCard(
                cornerRadius = AppleCardRadius,
                contentPadding = 16.dp,
                tintColor = Color.Transparent,
                baseAlpha = if (LiquidPalette.IsLightTheme) 0.84f else 0.64f,
                intensity = 1.25f,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 720.dp)
            ) {
                // 标题栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = LiquidPalette.FireflyTeal)
                        Column {
                            Text(
                                text = if (isFirstLaunch) "欢迎使用 · 选择你的专属皮肤" else "外观与皮肤自定义工作室",
                                color = LiquidPalette.TextPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "支持预设皮肤、相册导入背景/图标、自由修改字体颜色",
                                color = LiquidPalette.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    IconButton(onClick = {
                        scope.launch {
                            if (isFirstLaunch) store.markInitialPicked()
                            onDismiss()
                        }
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextSecondary)
                    }
                }

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 实时效果预览条
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(AppleButtonRadius))
                            .background(LiquidPalette.GlassFillTop)
                            .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.5f), RoundedCornerShape(AppleButtonRadius))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CustomBrandAvatar(size = 44.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("实时预览 · my_au_nas", color = LiquidPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("次级文字与强调色实时生效", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(LiquidPalette.FireflyTeal.copy(alpha = 0.22f))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("强调色", color = LiquidPalette.FireflyTeal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // 1. 预设皮肤选择
                    Text("1. 选择内置预设皮肤", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeSkinPresets.all.forEach { preset ->
                            val selected = current.presetId == preset.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(AppleButtonRadius))
                                    .background(if (selected) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else LiquidPalette.GlassFillMid)
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.GlassRimDim,
                                        shape = RoundedCornerShape(AppleButtonRadius)
                                    )
                                    .clickable {
                                        accentHexInput = ""
                                        textPriHexInput = ""
                                        textSecHexInput = ""
                                        update {
                                            it.copy(
                                                presetId = preset.id,
                                                customAccentHex = "",
                                                customTextPrimaryHex = "",
                                                customTextSecondaryHex = ""
                                            )
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(
                                                listOf(Color(preset.bgTop), Color(preset.accent), Color(preset.secondary))
                                            )
                                        )
                                        .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(preset.name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text(preset.subtitle, color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                                }
                                if (selected) {
                                    Icon(Icons.Rounded.Check, contentDescription = "已选", tint = LiquidPalette.FireflyTeal)
                                }
                            }
                        }
                    }

                    // 2. 自定义背景图与主页图标
                    Text("2. 导入自定义背景图与主页图标", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiquidGlassButton(
                            text = if (importing) "导入中..." else "导入背景图",
                            icon = Icons.Rounded.Image,
                            modifier = Modifier.weight(1f),
                            enabled = !importing,
                            onClick = { bgPicker.launch("image/*") }
                        )
                        if (current.customBgPath.isNotBlank()) {
                            IconButton(onClick = {
                                ThemeImageManager.clearCustomImage(context, "bg")
                                update { it.copy(customBgPath = "") }
                            }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "清除背景", tint = LiquidPalette.DangerCoral)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiquidGlassButton(
                            text = if (importing) "导入中..." else "导入主页图标",
                            icon = Icons.Rounded.AccountCircle,
                            modifier = Modifier.weight(1f),
                            enabled = !importing,
                            onClick = { iconPicker.launch("image/*") }
                        )
                        if (current.customIconPath.isNotBlank()) {
                            IconButton(onClick = {
                                ThemeImageManager.clearCustomImage(context, "icon")
                                update { it.copy(customIconPath = "") }
                            }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "恢复默认图标", tint = LiquidPalette.DangerCoral)
                            }
                        }
                    }

                    if (current.customBgPath.isNotBlank()) {
                        Column {
                            Text(
                                "背景遮罩强度：${(current.bgScrimAlpha * 100).toInt()}%（保证文字清晰可读）",
                                color = LiquidPalette.TextSecondary,
                                fontSize = 12.sp
                            )
                            Slider(
                                value = current.bgScrimAlpha,
                                onValueChange = { v -> update { it.copy(bgScrimAlpha = v) } },
                                valueRange = 0f..0.85f,
                                colors = SliderDefaults.colors(
                                    thumbColor = LiquidPalette.FireflyTeal,
                                    activeTrackColor = LiquidPalette.FireflyTeal
                                )
                            )
                        }
                    }

                    Column {
                        Text(
                            "卡片毛玻璃浓度：${(current.glassOpacity * 100).toInt()}%",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp
                        )
                        Slider(
                            value = current.glassOpacity,
                            onValueChange = { v -> update { it.copy(glassOpacity = v) } },
                            valueRange = 0.4f..1.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = LiquidPalette.FireflyTeal,
                                activeTrackColor = LiquidPalette.FireflyTeal
                            )
                        )
                    }

                    // 3. 自由定制强调色与主/次字体颜色
                    Text("3. 自定义强调色与字体颜色（支持任意 #RRGGBB）", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

                    ColorPickerSection(
                        title = "主题强调色",
                        hexValue = accentHexInput,
                        swatches = ACCENT_SWATCHES,
                        onHexChange = { hex ->
                            accentHexInput = hex
                            if (hex.isBlank() || parseHexColorOrNull(hex) != null) {
                                update { it.copy(customAccentHex = hex) }
                            }
                        }
                    )

                    ColorPickerSection(
                        title = "主字体颜色",
                        hexValue = textPriHexInput,
                        swatches = TEXT_SWATCHES,
                        onHexChange = { hex ->
                            textPriHexInput = hex
                            if (hex.isBlank() || parseHexColorOrNull(hex) != null) {
                                update { it.copy(customTextPrimaryHex = hex) }
                            }
                        }
                    )

                    ColorPickerSection(
                        title = "次字体颜色",
                        hexValue = textSecHexInput,
                        swatches = TEXT_SWATCHES,
                        onHexChange = { hex ->
                            textSecHexInput = hex
                            if (hex.isBlank() || parseHexColorOrNull(hex) != null) {
                                update { it.copy(customTextSecondaryHex = hex) }
                            }
                        }
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 底部按钮栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        shape = CircleShape,
                        onClick = {
                            ThemeImageManager.clearCustomImage(context, "bg")
                        ThemeImageManager.clearCustomImage(context, "icon")
                        accentHexInput = ""
                        textPriHexInput = ""
                        textSecHexInput = ""
                        scope.launch {
                            store.save(ThemeAppearanceConfig(hasPickedInitialSkin = true))
                            Toast.makeText(context, "已恢复默认皮肤", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = LiquidPalette.TextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重置默认", color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                    }

                    LiquidGlassButton(
                        text = if (isFirstLaunch) "开始使用" else "完成",
                        icon = Icons.Rounded.Check,
                        onClick = {
                            scope.launch {
                                store.markInitialPicked()
                                onDismiss()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorPickerSection(
    title: String,
    hexValue: String,
    swatches: List<Pair<String, Color>>,
    onHexChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            swatches.forEach { (hex, color) ->
                val isSelected = hexValue.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (hex.isEmpty()) LiquidPalette.GlassFillTop else color)
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) LiquidPalette.FireflyTeal else LiquidPalette.GlassRimBright,
                            shape = CircleShape
                        )
                        .clickable { onHexChange(hex) },
                    contentAlignment = Alignment.Center
                ) {
                    if (hex.isEmpty()) {
                        Text("默", color = LiquidPalette.TextPrimary, fontSize = 10.sp)
                    }
                }
            }
        }
        OutlinedTextField(
            value = hexValue,
            onValueChange = { raw ->
                val filtered = raw.filter { it == '#' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.take(9)
                onHexChange(filtered)
            },
            placeholder = { Text("留空跟随皮肤，或输入 #RRGGBB", color = LiquidPalette.TextMuted, fontSize = 12.sp) },
            singleLine = true,
            shape = RoundedCornerShape(AppleInputRadius),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LiquidPalette.FireflyTeal,
                unfocusedBorderColor = LiquidPalette.GlassRimDim,
                focusedTextColor = LiquidPalette.TextPrimary,
                unfocusedTextColor = LiquidPalette.TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
