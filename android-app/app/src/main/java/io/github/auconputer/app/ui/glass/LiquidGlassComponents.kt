package io.github.auconputer.app.ui.glass

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.R
import io.github.auconputer.app.data.ThemeImageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 动态液态玻璃背景：
 * - 若用户从相册导入了自定义背景图，则铺满展示并叠加可调遮罩保证文字可读
 * - 否则随当前选择的预设皮肤渲染动态极光散景背景
 */
@Composable
fun AuroraMeshBackground(modifier: Modifier = Modifier) {
    val appearance = LocalThemeAppearance.current
    val preset = appearance.resolvedPreset()
    var customBg by remember(appearance.customBgPath) {
        mutableStateOf<ImageBitmap?>(null)
    }
    LaunchedEffect(appearance.customBgPath) {
        customBg = if (appearance.customBgPath.isNotBlank()) {
            withContext(Dispatchers.IO) { ThemeImageManager.loadImageBitmap(appearance.customBgPath) }
        } else {
            null
        }
    }

    val bgBmp = customBg
    if (bgBmp != null) {
        Box(modifier = modifier.fillMaxSize()) {
            Image(
                bitmap = bgBmp,
                contentDescription = "custom_bg",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            val scrimColor = if (preset.isLight) Color.White else Color.Black
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = appearance.bgScrimAlpha.coerceIn(0f, 0.88f)))
            )
        }
        return
    }

    val inf = rememberInfiniteTransition(label = "aurora")
    val drift1 by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(14000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "d1"
    )
    val drift2 by inf.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(18000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "d2"
    )

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(preset.bgTop),
                        Color(preset.bgMid),
                        Color(preset.bgBottom)
                    )
                )
            )
    ) {
        val w = size.width
        val h = size.height

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(preset.orb1), Color(preset.orb1).copy(alpha = 0f)),
                center = Offset(w * (0.15f + 0.18f * drift1), h * (0.14f + 0.08f * drift2)),
                radius = w * 0.72f
            ),
            radius = w * 0.72f,
            center = Offset(w * (0.15f + 0.18f * drift1), h * (0.14f + 0.08f * drift2))
        )

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(preset.orb2), Color(preset.orb2).copy(alpha = 0f)),
                center = Offset(w * (0.85f - 0.15f * drift2), h * (0.36f + 0.10f * drift1)),
                radius = w * 0.68f
            ),
            radius = w * 0.68f,
            center = Offset(w * (0.85f - 0.15f * drift2), h * (0.36f + 0.10f * drift1))
        )

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(preset.orb3), Color(preset.orb3).copy(alpha = 0f)),
                center = Offset(w * (0.28f + 0.22f * drift2), h * (0.78f - 0.08f * drift1)),
                radius = w * 0.62f
            ),
            radius = w * 0.62f,
            center = Offset(w * (0.28f + 0.22f * drift2), h * (0.78f - 0.08f * drift1))
        )
    }
}

/**
 * 可自定义的主页品牌头像/图标：优先展示用户导入的本地图片，否则显示默认应用图标
 */
@Composable
fun CustomBrandAvatar(
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val appearance = LocalThemeAppearance.current
    var customIcon by remember(appearance.customIconPath) {
        mutableStateOf<ImageBitmap?>(null)
    }
    LaunchedEffect(appearance.customIconPath) {
        customIcon = if (appearance.customIconPath.isNotBlank()) {
            withContext(Dispatchers.IO) { ThemeImageManager.loadImageBitmap(appearance.customIconPath) }
        } else {
            null
        }
    }

    val shape = CircleShape
    val avatarMod = modifier
        .size(size)
        .clip(shape)
        .border(1.5.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.75f), shape)

    val bmp = customIcon
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = "brand_avatar",
            contentScale = ContentScale.Crop,
            modifier = avatarMod
        )
    } else {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground_img),
            contentDescription = "brand_avatar",
            contentScale = ContentScale.Crop,
            modifier = avatarMod
        )
    }
}

/**
 * 仿 iOS 26 Liquid Glass 多层镜面折射卡片
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    tintColor: Color = Color.Transparent,
    contentPadding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .shadow(
                elevation = 16.dp,
                shape = shape,
                ambientColor = Color(0x66000000),
                spotColor = Color(0x88041222)
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        LiquidPalette.GlassFillTop,
                        LiquidPalette.GlassFillMid,
                        LiquidPalette.GlassFillBottom
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(900f, 1100f)
                )
            )
            .background(tintColor)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        LiquidPalette.GlassRimBright,
                        LiquidPalette.GlassRimTint,
                        LiquidPalette.GlassRimDim,
                        Color(0x45FFFFFF)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(750f, 900f)
                ),
                shape = shape
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

/**
 * 液态玻璃物理弹簧阻尼按钮
 */
@Composable
fun LiquidGlassButton(
    text: String,
    icon: ImageVector? = null,
    accentStart: Color = LiquidPalette.FireflyTeal,
    accentEnd: Color = LiquidPalette.SkyCyan,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "btnScale"
    )
    val shape = RoundedCornerShape(18.dp)

    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(
                if (enabled) {
                    Brush.linearGradient(
                        colors = listOf(accentStart.copy(alpha = 0.85f), accentEnd.copy(alpha = 0.78f))
                    )
                } else {
                    Brush.linearGradient(listOf(Color(0x28FFFFFF), Color(0x16FFFFFF)))
                }
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x88FFFFFF), Color(0x18FFFFFF))
                ),
                shape = shape
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) Color.White else LiquidPalette.TextMuted,
                    modifier = Modifier.size(19.dp)
                )
            }
            Text(
                text = text,
                color = if (enabled) Color.White else LiquidPalette.TextMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * 液态胶囊徽章（用于状态灯 / 路由延迟）
 */
@Composable
fun LiquidPillBadge(
    modifier: Modifier = Modifier,
    tint: Color = Color(0x24FFFFFF),
    borderTint: Color = Color(0x40FFFFFF),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(tint)
            .border(0.8.dp, borderTint, CircleShape)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * 液态流光进度条
 */
@Composable
fun LiquidProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    startColor: Color = LiquidPalette.FireflyTeal,
    endColor: Color = LiquidPalette.SkyCyan
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "prog"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(CircleShape)
            .background(Color(0x1FFFFFFF))
            .border(0.6.dp, Color(0x28FFFFFF), CircleShape)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .height(9.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(startColor, endColor)))
        )
    }
}

data class DockTabItem(
    val title: String,
    val icon: ImageVector
)

/**
 * 仿 iOS 悬浮液态玻璃胶囊底部导航栏
 */
@Composable
fun LiquidGlassDock(
    items: List<DockTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val dockShape = RoundedCornerShape(32.dp)
    Box(
        modifier = modifier
            .shadow(22.dp, dockShape, ambientColor = Color(0x99000000), spotColor = Color(0xAA000000))
            .clip(dockShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0x3815233D), Color(0xCC0A1324))
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0x70FFFFFF), Color(0x302DD4BF), Color(0x22FFFFFF))
                ),
                shape = dockShape
            )
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val pillShape = RoundedCornerShape(24.dp)
                Box(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(
                            if (selected) {
                                Brush.linearGradient(
                                    listOf(Color(0x442DD4BF), Color(0x3038BDF8))
                                )
                            } else {
                                Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                            }
                        )
                        .then(
                            if (selected) Modifier.border(0.8.dp, Color(0x55FFFFFF), pillShape)
                            else Modifier
                        )
                        .clickable { onSelect(idx) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.title,
                            tint = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = item.title,
                            color = if (selected) Color.White else LiquidPalette.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
