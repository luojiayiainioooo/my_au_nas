package io.github.auconputer.app.ui.glass

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import io.github.auconputer.app.data.ThemeAppearanceConfig
import io.github.auconputer.app.data.ThemeSkinPresets
import io.github.auconputer.app.data.parseHexColorOrNull

val LocalThemeAppearance = compositionLocalOf { ThemeAppearanceConfig() }

/**
 * 响应式液态玻璃调色板：支持内置多套皮肤 + 用户自定义强调色/主次字体颜色/毛玻璃浓度实时全局生效
 */
object LiquidPalette {
    var IsLightTheme by mutableStateOf(false)
    val AppleBlue = Color(0xFF0A84FF)
    var DeepSpace by mutableStateOf(Color(0xFF000000))
    var MidnightNavy by mutableStateOf(Color(0xFF1C1C1E))
    var FireflyTeal by mutableStateOf(Color(0xFF0A84FF))
    var FireflyEmerald by mutableStateOf(Color(0xFF30D158))
    var SkyCyan by mutableStateOf(Color(0xFF64D2FF))
    var FireflyGold by mutableStateOf(Color(0xFFFF9F0A))
    var SoftViolet by mutableStateOf(Color(0xFFA78BFA))
    var DangerCoral by mutableStateOf(Color(0xFFFF453A))

    var TextPrimary by mutableStateOf(Color(0xFFFFFFFF))
    var TextSecondary by mutableStateOf(Color(0x99EBEBF5))
    var TextMuted by mutableStateOf(Color(0xFF8E8E93))

    var GlassFillTop by mutableStateOf(Color(0xFF1C1C1E))
    var GlassFillMid by mutableStateOf(Color(0xFF1C1C1E))
    var GlassFillBottom by mutableStateOf(Color(0xFF1C1C1E))
    var GlassRimBright by mutableStateOf(Color(0x14FFFFFF))
    var GlassRimTint by mutableStateOf(Color(0x14FFFFFF))
    var GlassRimDim by mutableStateOf(Color(0x14FFFFFF))

    // Apple 原生扁平分组与语义色板
    var CardSurface by mutableStateOf(Color(0xFF1C1C1E))
    var SecondarySurface by mutableStateOf(Color(0xFF282C36))
    var CardBorder by mutableStateOf(Color(0x14FFFFFF))
    var GroupedSurface by mutableStateOf(Color(0xFF1C1C1E))
    var Separator by mutableStateOf(Color(0x14FFFFFF))
    var SystemGreen by mutableStateOf(Color(0xFF30D158))
    var SystemOrange by mutableStateOf(Color(0xFFFF9F0A))
    var SystemRed by mutableStateOf(Color(0xFFFF453A))

    // Apple iOS 26 Liquid Glass 双层分离材质令牌（实体内容卡片 Plinth + 悬浮墨色烟熏玻璃控栏）
    val EmeraldPositive = Color(0xFF1A9E6F)
    var PlinthSurface by mutableStateOf(Color(0xF014161A))
    var PlinthTopHighlight by mutableStateOf(Color.White.copy(alpha = 0.14f))
    var InkGlassFill by mutableStateOf(Color(0xEB1E2128))
    var InkGlassBorder by mutableStateOf(Color.White.copy(alpha = 0.22f))
    var GlassOpacityScale by mutableStateOf(1.0f)
    var GlassSurface by mutableStateOf(Color(0xFF161A22).copy(alpha = 0.42f))
    var GlassSheenTop by mutableStateOf(Color.White.copy(alpha = 0.11f))
    var GlassSheenMid by mutableStateOf(Color.White.copy(alpha = 0.03f))
    var GlassSheenBottom by mutableStateOf(Color.Transparent)
    var GlassRimColors by mutableStateOf(
        listOf(
            Color.White.copy(alpha = 0.34f),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.20f)
        )
    )
    var DialogSurface by mutableStateOf(Color(0xDB161A22))

    fun applyAppearance(config: ThemeAppearanceConfig) {
        val preset = config.resolvedPreset()
        val accent = parseHexColorOrNull(config.customAccentHex) ?: Color(preset.accent)
        val textPri = parseHexColorOrNull(config.customTextPrimaryHex) ?: Color(preset.textPrimary)
        val textSec = parseHexColorOrNull(config.customTextSecondaryHex) ?: Color(preset.textSecondary)
        val glassScale = config.glassOpacity.coerceIn(0.35f, 1.6f)

        fun scaleAlpha(argb: Long): Color {
            val base = Color(argb)
            return base.copy(alpha = (base.alpha * glassScale).coerceIn(0.04f, 0.96f))
        }

        IsLightTheme = preset.isLight
        DeepSpace = Color(preset.deepSpace)
        MidnightNavy = Color(preset.midnightNavy)
        FireflyTeal = accent
        SkyCyan = Color(preset.secondary)
        FireflyGold = Color(preset.tertiary)
        TextPrimary = textPri
        TextSecondary = if (config.customTextSecondaryHex.isNotBlank()) {
            textSec
        } else if (preset.isLight) {
            textSec
        } else {
            Color(0xEBFFFFFF)
        }
        TextMuted = if (config.customTextSecondaryHex.isNotBlank()) {
            textSec.copy(alpha = 0.88f)
        } else if (preset.isLight) {
            Color(preset.textMuted)
        } else {
            Color(0xCCFFFFFF)
        }

        GlassFillTop = scaleAlpha(preset.glassFillTop)
        GlassFillMid = scaleAlpha(preset.glassFillMid)
        GlassFillBottom = scaleAlpha(preset.glassFillBottom)
        GlassRimBright = Color(preset.glassRimBright)
        GlassRimTint = accent.copy(alpha = 0.28f)
        GlassRimDim = Color(preset.glassRimDim)

        GlassOpacityScale = glassScale

        if (preset.isLight) {
            val cardAlpha = (0.42f * glassScale).coerceIn(0.18f, 0.78f)
            val secAlpha = (0.32f * glassScale).coerceIn(0.14f, 0.68f)
            CardSurface = Color.White.copy(alpha = cardAlpha)
            PlinthSurface = Color.White.copy(alpha = cardAlpha)
            PlinthTopHighlight = Color.White.copy(alpha = 0.85f)
            InkGlassFill = Color(0xCC111114)
            InkGlassBorder = Color.White.copy(alpha = 0.34f)
            SecondarySurface = Color.White.copy(alpha = secAlpha)
            CardBorder = Color.White.copy(alpha = 0.50f)
            GroupedSurface = Color.White.copy(alpha = cardAlpha)
            Separator = Color.Black.copy(alpha = 0.08f)
            SystemGreen = EmeraldPositive
            SystemOrange = Color(0xFFD97706)
            SystemRed = Color(0xFFFF3B30)
            GlassSurface = Color.White.copy(alpha = (0.46f * glassScale).coerceIn(0.22f, 0.82f))
            GlassSheenTop = Color.White.copy(alpha = 0.32f)
            GlassSheenMid = Color.White.copy(alpha = 0.08f)
            GlassSheenBottom = Color.Transparent
            GlassRimColors = listOf(
                Color.White.copy(alpha = 0.85f),
                Color.White.copy(alpha = 0.25f)
            )
            DialogSurface = Color.White.copy(alpha = (0.78f * glassScale).coerceIn(0.58f, 0.92f))
        } else {
            val cardAlpha = (0.36f * glassScale).coerceIn(0.14f, 0.74f)
            val secAlpha = (0.30f * glassScale).coerceIn(0.12f, 0.68f)
            CardSurface = Color(0xFF141822).copy(alpha = cardAlpha)
            PlinthSurface = Color(0xFF141822).copy(alpha = cardAlpha)
            PlinthTopHighlight = Color.White.copy(alpha = 0.32f)
            InkGlassFill = Color(0xB8181C26)
            InkGlassBorder = Color.White.copy(alpha = 0.26f)
            SecondarySurface = Color(0xFF1E2432).copy(alpha = secAlpha)
            CardBorder = Color.White.copy(alpha = 0.16f)
            GroupedSurface = Color(0xFF141822).copy(alpha = cardAlpha)
            Separator = Color.White.copy(alpha = 0.14f)
            SystemGreen = Color(0xFF4ADE80)
            SystemOrange = Color(0xFFFFB020)
            SystemRed = Color(0xFFFF5C54)
            GlassSurface = Color(0xFF121620).copy(alpha = (0.40f * glassScale).coerceIn(0.18f, 0.78f))
            GlassSheenTop = Color.White.copy(alpha = 0.14f)
            GlassSheenMid = Color.White.copy(alpha = 0.04f)
            GlassSheenBottom = Color.Transparent
            GlassRimColors = listOf(
                Color.White.copy(alpha = 0.36f),
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.22f)
            )
            DialogSurface = Color(0xFF141822).copy(alpha = (0.76f * glassScale).coerceIn(0.54f, 0.92f))
        }
    }
}

@Composable
fun MyAuConputerTheme(
    appearance: ThemeAppearanceConfig = ThemeAppearanceConfig(),
    content: @Composable () -> Unit
) {
    LiquidPalette.applyAppearance(appearance)
    val preset = ThemeSkinPresets.findById(appearance.presetId)
    val scheme = if (preset.isLight) {
        lightColorScheme(
            primary = LiquidPalette.FireflyTeal,
            secondary = LiquidPalette.SkyCyan,
            tertiary = LiquidPalette.FireflyGold,
            background = LiquidPalette.DeepSpace,
            surface = LiquidPalette.MidnightNavy,
            onPrimary = Color.White,
            onSecondary = Color.White,
            onBackground = LiquidPalette.TextPrimary,
            onSurface = LiquidPalette.TextPrimary,
            error = LiquidPalette.DangerCoral
        )
    } else {
        darkColorScheme(
            primary = LiquidPalette.FireflyTeal,
            secondary = LiquidPalette.SkyCyan,
            tertiary = LiquidPalette.FireflyGold,
            background = LiquidPalette.DeepSpace,
            surface = LiquidPalette.MidnightNavy,
            onPrimary = Color(0xFF042F2E),
            onSecondary = Color(0xFF082F49),
            onBackground = LiquidPalette.TextPrimary,
            onSurface = LiquidPalette.TextPrimary,
            error = LiquidPalette.DangerCoral
        )
    }

    CompositionLocalProvider(LocalThemeAppearance provides appearance) {
        MaterialTheme(
            colorScheme = scheme,
            content = content
        )
    }
}
