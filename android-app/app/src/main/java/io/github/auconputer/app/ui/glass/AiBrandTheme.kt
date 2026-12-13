package io.github.auconputer.app.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 统一的 AI 助手品牌 Liquid Glass 视觉主题（Hub 与 Client 共用）
 */
data class AiBrandTheme(
    val id: String,
    val displayLabel: String,
    val gradientColors: List<Color>,
    val tintWashColors: List<Color>,
    val accentColor: Color,
    val isBranded: Boolean
) {
    fun borderBrush(): Brush = Brush.linearGradient(colors = gradientColors)
    fun verticalAccentBrush(): Brush = Brush.verticalGradient(colors = gradientColors)
    fun horizontalAccentBrush(): Brush = Brush.horizontalGradient(colors = gradientColors)
    fun tintWashBrush(): Brush = Brush.linearGradient(colors = tintWashColors)
}

private val DshGradient = listOf(
    Color(0xFF0A84FF),
    Color(0xFF38BDF8),
    Color(0xFF60A5FA)
)

private val CodexGradient = listOf(
    Color(0xFFF8FAFC),
    Color(0xFFD1D5DB),
    Color(0xFF8E8E93)
)

private val AntigravityGradient = listOf(
    Color(0xFF4285F4),
    Color(0xFFEA4335),
    Color(0xFFFBBC05),
    Color(0xFF34A853)
)

private val NeutralFallbackGradient = listOf(
    Color(0x66FFFFFF),
    Color(0x33CBD5E1),
    Color(0x1894A3B8)
)

fun aiBrandThemeFor(source: String, fallbackLabel: String = ""): AiBrandTheme {
    val key = source.trim().lowercase()
    return when (key) {
        "dsh" -> AiBrandTheme(
            id = "dsh",
            displayLabel = "dsh",
            gradientColors = DshGradient,
            tintWashColors = listOf(Color(0x240A84FF), Color(0x0A38BDF8)),
            accentColor = Color(0xFF38BDF8),
            isBranded = true
        )
        "codex" -> AiBrandTheme(
            id = "codex",
            displayLabel = "Codex",
            gradientColors = CodexGradient,
            tintWashColors = listOf(Color(0x22F5F5F7), Color(0x0A8E8E93)),
            accentColor = Color(0xFFE5E7EB),
            isBranded = true
        )
        "antigravity" -> AiBrandTheme(
            id = "antigravity",
            displayLabel = "Antigravity",
            gradientColors = AntigravityGradient,
            tintWashColors = AntigravityGradient.map { it.copy(alpha = 0.14f) },
            accentColor = Color(0xFF4285F4),
            isBranded = true
        )
        else -> AiBrandTheme(
            id = key.ifBlank { "custom" },
            displayLabel = when (key) {
                "claude_code" -> "Claude Code"
                else -> fallbackLabel.ifBlank { source.ifBlank { "AI 助手" } }
            },
            gradientColors = NeutralFallbackGradient,
            tintWashColors = listOf(Color(0x12FFFFFF), Color(0x04FFFFFF)),
            accentColor = Color(0xFFD1D5DB),
            isBranded = false
        )
    }
}

@Composable
fun AiBrandBadgePill(
    brand: AiBrandTheme,
    modifier: Modifier = Modifier,
    dotAlpha: Float = 1f,
    textColor: Color = Color(0xF5FFFFFF),
    compact: Boolean = false
) {
    val shape = RoundedCornerShape(if (compact) 10.dp else 12.dp)
    val bgAlpha = if (brand.isBranded) 0.16f else 0.10f
    val borderWidth = if (compact) 0.75.dp else 1.0.dp
    Row(
        modifier = modifier
            .clip(shape)
            .background(brand.accentColor.copy(alpha = bgAlpha))
            .border(width = borderWidth, brush = brand.borderBrush(), shape = shape)
            .padding(
                horizontal = if (compact) 7.dp else 10.dp,
                vertical = if (compact) 2.dp else 4.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 5.5.dp else 6.dp)
                .graphicsLayer { alpha = dotAlpha }
                .clip(CircleShape)
                .background(brand.borderBrush())
        )
        Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
        Text(
            text = brand.displayLabel,
            fontSize = if (compact) 10.sp else 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1
        )
    }
}
