package io.github.auconputer.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.ui.components.iosPressScale
import io.github.auconputer.app.ui.glass.appleLiquidGlassOverlay
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.liquidGlassSurface

private val StandBySeam = Color(0xCC06070A)
private val StandBySeamHighlight = Color(0x14FFFFFF)

/** 时钟与外观编辑器共用同一规则：RGB、RRGGBB、AARRGGBB；非法值由调用方回退。 */
fun parseHexColorSafe(hex: String): Color? {
    var s = hex.trim().removePrefix("#")
    if (s.isEmpty()) return null
    if (s.length == 3) {
        s = buildString { for (c in s) { append(c); append(c) } }
    }
    if (s.length == 6) s = "FF$s"
    if (s.length != 8 || s.any { it !in "0123456789abcdefABCDEF" }) return null
    return try {
        Color(s.toLong(16).toInt())
    } catch (_: NumberFormatException) {
        null
    }
}

// ---------- LiquidGlassPill (iOS 26 36dp 液态玻璃控制胶囊) ----------
@Composable
internal fun LiquidGlassPill(
    height: Dp = 36.dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(height / 2)
    Row(
        modifier = modifier
            .height(height)
            .liquidGlassSurface(
                shape = shape,
                isLight = false,
                baseAlpha = 0.44f,
                borderWidth = 0.75.dp
            )
            .then(if (onClick != null) Modifier.iosPressScale(0.97f, onClick) else Modifier)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

// ---------- StandByFlipCard (Apple StandBy × 透明液态玻璃 3D 翻页大卡) ----------
@Composable
internal fun StandByFlipCard(
    value: String,
    cardWidth: Dp,
    cardHeight: Dp,
    cardColor: Color,
    digitColor: Color,
    fontWeight: FontWeight,
    topLeftLabel: String? = null,
    topCenterLabel: String? = null,
    bottomRightLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    var currentVal by remember { mutableStateOf(value) }
    var previousVal by remember { mutableStateOf(value) }
    val flipAnim = remember { Animatable(1f) }

    // 值变化才启动动画；快速校时会取消上一轮，不向主线程排队积压过期翻页。
    LaunchedEffect(value) {
        if (value != currentVal) {
            previousVal = currentVal
            currentVal = value
            flipAnim.snapTo(0f)
            flipAnim.animateTo(
                targetValue = 1f,
                animationSpec = appleTween(durationMs = 260)
            )
        }
    }

    val corner = (minOf(cardWidth.value, cardHeight.value) * 0.12f).coerceIn(18f, 30f).dp
    val shape = RoundedCornerShape(corner)
    val halfHeight = cardHeight / 2f
    val digitSp = minOf(cardWidth.value * 0.72f, cardHeight.value * 0.70f).sp
    val labelSp = if (cardWidth >= 220.dp) 13.sp else 12.sp
    val secondsSp = if (cardWidth >= 220.dp) 22.sp else 16.sp

    // 透明液态玻璃基底：透出背后壁纸，同时翻转瞬态折页微提不透明度防止文字透底重影
    val topBg = remember(cardColor) { cardColor.copy(alpha = 0.44f) }
    val bottomBg = remember(cardColor) {
        Color(
            red = (cardColor.red * 0.86f).coerceIn(0f, 1f),
            green = (cardColor.green * 0.86f).coerceIn(0f, 1f),
            blue = (cardColor.blue * 0.86f).coerceIn(0f, 1f),
            alpha = 0.38f
        )
    }
    val flapTopBg = remember(cardColor) { cardColor.copy(alpha = 0.68f) }
    val flapBottomBg = remember(cardColor) {
        Color(
            red = (cardColor.red * 0.86f).coerceIn(0f, 1f),
            green = (cardColor.green * 0.86f).coerceIn(0f, 1f),
            blue = (cardColor.blue * 0.86f).coerceIn(0f, 1f),
            alpha = 0.62f
        )
    }

    val progress = flipAnim.value
    val isFlipping = progress < 0.999f
    // 透明玻璃翻页去重影：前半段新顶字随折页揭开渐显，后半段旧底字随折页落下迅速隐去
    val staticTopDigitAlpha = if (isFlipping && progress < 0.5f) {
        ((progress * 2f - 0.15f) / 0.85f).coerceIn(0f, 1f)
    } else {
        1f
    }
    val staticBottomDigitAlpha = if (isFlipping && progress >= 0.5f) {
        (1f - ((progress - 0.5f) * 2f) * 2.2f).coerceIn(0f, 1f)
    } else {
        1f
    }

    Box(
        modifier = modifier
            .size(cardWidth, cardHeight)
            .clip(shape)
    ) {
        // 静态上半页：翻起时露出新数字
        FlipCardHalf(
            text = currentVal,
            isTop = true,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            halfHeight = halfHeight,
            backgroundColor = topBg,
            digitColor = digitColor.copy(alpha = digitColor.alpha * staticTopDigitAlpha),
            fontWeight = fontWeight,
            digitSp = digitSp,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // 静态下半页：保留旧数字，直到新页落下
        FlipCardHalf(
            text = if (isFlipping) previousVal else currentVal,
            isTop = false,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            halfHeight = halfHeight,
            backgroundColor = bottomBg,
            digitColor = digitColor.copy(alpha = digitColor.alpha * staticBottomDigitAlpha),
            fontWeight = fontWeight,
            digitSp = digitSp,
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // 折页前后半程分别绕下边、上边旋转，不能把两层同时绘制成完整数字
        if (isFlipping) {
            if (progress < 0.5f) {
                val p = (progress * 2f).coerceIn(0f, 1f)
                FlipCardHalf(
                    text = previousVal,
                    isTop = true,
                    cardWidth = cardWidth,
                    cardHeight = cardHeight,
                    halfHeight = halfHeight,
                    backgroundColor = flapTopBg,
                    digitColor = digitColor,
                    fontWeight = fontWeight,
                    digitSp = digitSp,
                    shadowAlpha = p * 0.28f,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            rotationX = -p * 90f
                            cameraDistance = 12f * density
                        }
                )
            } else {
                val p = ((progress - 0.5f) * 2f).coerceIn(0f, 1f)
                FlipCardHalf(
                    text = currentVal,
                    isTop = false,
                    cardWidth = cardWidth,
                    cardHeight = cardHeight,
                    halfHeight = halfHeight,
                    backgroundColor = flapBottomBg,
                    digitColor = digitColor,
                    fontWeight = fontWeight,
                    digitSp = digitSp,
                    shadowAlpha = (1f - p) * 0.28f,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            rotationX = (1f - p) * 90f
                            cameraDistance = 12f * density
                        }
                )
            }
        }

        // iOS 26 液态玻璃顶部穹顶镜面光泽 + AGSL 光学折射高光边（无彩色霓虹）
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.10f),
                            Color.White.copy(alpha = 0.025f),
                            Color.Transparent
                        )
                    )
                )
                .appleLiquidGlassOverlay(
                    shape = shape,
                    lightX = 0.25f,
                    intensity = 1.12f,
                    isDark = true
                )
        )

        // 中心铰链与细高光
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(1.dp)
                .background(StandBySeam)
        )
        Box(
            Modifier
                .align(Alignment.Center)
                .offset(y = 0.75.dp)
                .fillMaxWidth()
                .height(0.5.dp)
                .background(StandBySeamHighlight)
        )

        // 角标与顶部日期独立绘制，不参与数字旋转
        if (!topLeftLabel.isNullOrBlank()) {
            Text(
                text = topLeftLabel,
                color = digitColor.copy(alpha = 0.72f),
                fontSize = labelSp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 12.dp)
            )
        }
        if (!topCenterLabel.isNullOrBlank()) {
            Text(
                text = topCenterLabel,
                color = digitColor.copy(alpha = 0.66f),
                fontSize = labelSp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        if (!bottomRightLabel.isNullOrBlank()) {
            Text(
                text = bottomRightLabel,
                color = digitColor.copy(alpha = 0.78f),
                fontSize = secondsSp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 12.dp)
            )
        }
    }
}

@Composable
private fun FlipCardHalf(
    text: String,
    isTop: Boolean,
    cardWidth: Dp,
    cardHeight: Dp,
    halfHeight: Dp,
    backgroundColor: Color,
    digitColor: Color,
    fontWeight: FontWeight,
    digitSp: androidx.compose.ui.unit.TextUnit,
    shadowAlpha: Float = 0f,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(cardWidth)
            .height(halfHeight)
            .clipToBounds()
            .background(backgroundColor),
        contentAlignment = if (isTop) Alignment.TopCenter else Alignment.BottomCenter
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .wrapContentHeight(
                    align = if (isTop) Alignment.Top else Alignment.Bottom,
                    unbounded = true
                )
                .height(cardHeight),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = digitColor,
                fontWeight = fontWeight,
                fontSize = digitSp,
                lineHeight = digitSp,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    fontFeatureSettings = "tnum",
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                )
            )
        }
        if (shadowAlpha > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = shadowAlpha))
            )
        }
    }
}

// ---------- 电池图标：服务端异常优先于本地广播中的充电状态 ----------
@Composable
internal fun BatteryGlyph(level: Int, charging: Boolean, anomaly: Boolean = false) {
    val fillColor = when {
        anomaly -> AppleRed
        charging -> AppleGreen
        level <= 20 -> AppleRed
        else -> Color.White
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(22.dp)
                .height(11.dp)
                .border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(3.dp))
        ) {
            Box(
                Modifier
                    .padding(1.dp)
                    .fillMaxHeight()
                    .fillMaxWidth((level.coerceIn(0, 100) / 100f).coerceAtLeast(0.02f))
                    .background(fillColor, RoundedCornerShape(2.dp))
            )
        }
        Box(
            Modifier
                .offset(x = 1.dp)
                .size(2.dp, 5.dp)
                .background(Color(0x99FFFFFF), RoundedCornerShape(1.dp))
        )
    }
}
