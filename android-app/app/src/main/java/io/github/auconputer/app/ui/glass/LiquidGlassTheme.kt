package io.github.auconputer.app.ui.glass

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object LiquidPalette {
    val DeepSpace = Color(0xFF060A14)
    val MidnightNavy = Color(0xFF0C1528)
    val FireflyTeal = Color(0xFF2DD4BF)
    val FireflyEmerald = Color(0xFF10B981)
    val SkyCyan = Color(0xFF38BDF8)
    val FireflyGold = Color(0xFFFBBF24)
    val SoftViolet = Color(0xFFA78BFA)
    val DangerCoral = Color(0xFFFB7185)

    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFFB4C2D9)
    val TextMuted = Color(0xFF7B8CA8)

    val GlassFillTop = Color(0x2EFFFFFF)
    val GlassFillMid = Color(0x16FFFFFF)
    val GlassFillBottom = Color(0x0CFFFFFF)
    val GlassRimBright = Color(0x66FFFFFF)
    val GlassRimTint = Color(0x402DD4BF)
    val GlassRimDim = Color(0x12FFFFFF)
}

private val LiquidDarkScheme = darkColorScheme(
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

@Composable
fun MyAuConputerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LiquidDarkScheme,
        content = content
    )
}
