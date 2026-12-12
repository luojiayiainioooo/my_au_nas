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
    var DeepSpace by mutableStateOf(Color(0xFF060A14))
    var MidnightNavy by mutableStateOf(Color(0xFF0C1528))
    var FireflyTeal by mutableStateOf(Color(0xFF2DD4BF))
    var FireflyEmerald by mutableStateOf(Color(0xFF10B981))
    var SkyCyan by mutableStateOf(Color(0xFF38BDF8))
    var FireflyGold by mutableStateOf(Color(0xFFFBBF24))
    var SoftViolet by mutableStateOf(Color(0xFFA78BFA))
    var DangerCoral by mutableStateOf(Color(0xFFFB7185))

    var TextPrimary by mutableStateOf(Color(0xFFF8FAFC))
    var TextSecondary by mutableStateOf(Color(0xFFB4C2D9))
    var TextMuted by mutableStateOf(Color(0xFF7B8CA8))

    var GlassFillTop by mutableStateOf(Color(0x2EFFFFFF))
    var GlassFillMid by mutableStateOf(Color(0x16FFFFFF))
    var GlassFillBottom by mutableStateOf(Color(0x0CFFFFFF))
    var GlassRimBright by mutableStateOf(Color(0x66FFFFFF))
    var GlassRimTint by mutableStateOf(Color(0x402DD4BF))
    var GlassRimDim by mutableStateOf(Color(0x12FFFFFF))

    // iOS 18 / iOS 26 语义分组色板
    var GroupedSurface by mutableStateOf(Color(0xCC1C1C1E))
    var Separator by mutableStateOf(Color(0x38545458))
    var SystemGreen by mutableStateOf(Color(0xFF30D158))
    var SystemOrange by mutableStateOf(Color(0xFFFF9F0A))
    var SystemRed by mutableStateOf(Color(0xFFFF453A))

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

        if (preset.isLight) {
            GroupedSurface = Color(0xE8FFFFFF)
            Separator = Color(0x2E3C3C43)
            SystemGreen = Color(0xFF34C759)
            SystemOrange = Color(0xFFFF9500)
            SystemRed = Color(0xFFFF3B30)
        } else {
            GroupedSurface = Color(0xCC1C1C1E)
            Separator = Color(0x38545458)
            SystemGreen = Color(0xFF30D158)
            SystemOrange = Color(0xFFFF9F0A)
            SystemRed = Color(0xFFFF453A)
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
