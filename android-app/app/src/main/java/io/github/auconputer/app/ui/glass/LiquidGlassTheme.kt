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
        TextSecondary = textSec
        TextMuted = if (config.customTextSecondaryHex.isNotBlank()) {
            textSec.copy(alpha = 0.72f)
        } else {
            Color(preset.textMuted)
        }

        GlassFillTop = scaleAlpha(preset.glassFillTop)
        GlassFillMid = scaleAlpha(preset.glassFillMid)
        GlassFillBottom = scaleAlpha(preset.glassFillBottom)
        GlassRimBright = Color(preset.glassRimBright)
        GlassRimTint = accent.copy(alpha = 0.28f)
        GlassRimDim = Color(preset.glassRimDim)

        GlassOpacityScale = glassScale

        if (preset.isLight) {
            CardSurface = Color(0xF2FFFFFF)
            PlinthSurface = Color(0xF2FFFFFF)
            PlinthTopHighlight = Color.White.copy(alpha = 0.92f)
            InkGlassFill = Color(0xF0111114)
            InkGlassBorder = Color.White.copy(alpha = 0.24f)
            SecondarySurface = Color(0xFFEEF0F4)
            CardBorder = Color.Black.copy(alpha = 0.06f)
            GroupedSurface = Color(0xF2FFFFFF)
            Separator = Color.Black.copy(alpha = 0.06f)
            SystemGreen = EmeraldPositive
            SystemOrange = Color(0xFFD97706)
            SystemRed = Color(0xFFFF3B30)
            GlassSurface = Color.White.copy(alpha = (0.62f * glassScale).coerceIn(0.36f, 0.90f))
            GlassSheenTop = Color.White.copy(alpha = 0.36f)
            GlassSheenMid = Color.White.copy(alpha = 0.08f)
            GlassSheenBottom = Color.Transparent
            GlassRimColors = listOf(
                Color.White.copy(alpha = 0.85f),
                Color.Black.copy(alpha = 0.08f)
            )
            DialogSurface = Color(0xF2FFFFFF)
        } else {
            CardSurface = Color(0xF014161A)
            PlinthSurface = Color(0xF014161A)
            PlinthTopHighlight = Color.White.copy(alpha = 0.14f)
            InkGlassFill = Color(0xEB1E2128)
            InkGlassBorder = Color.White.copy(alpha = 0.20f)
            SecondarySurface = Color(0xFF1D2026)
            CardBorder = Color.White.copy(alpha = 0.08f)
            GroupedSurface = Color(0xF014161A)
            Separator = Color.White.copy(alpha = 0.08f)
            SystemGreen = EmeraldPositive
            SystemOrange = Color(0xFFFF9F0A)
            SystemRed = Color(0xFFFF453A)
            GlassSurface = Color(0xFF12141A).copy(alpha = (0.52f * glassScale).coerceIn(0.28f, 0.84f))
            GlassSheenTop = Color.White.copy(alpha = 0.10f)
            GlassSheenMid = Color.White.copy(alpha = 0.02f)
            GlassSheenBottom = Color.Transparent
            GlassRimColors = listOf(
                Color.White.copy(alpha = 0.32f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.18f)
            )
            DialogSurface = Color(0xEB14161A)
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
