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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
 * iOS 26 悬浮液态玻璃胶囊底部导航栏（深/浅双模自适应 + 镜面高光描边 + Apple 玻璃选中胶囊）
 */
@Composable
fun LiquidGlassDock(
    items: List<DockTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isLight = LiquidPalette.IsLightTheme
    val dockShape = RoundedCornerShape(32.dp)
    val dockBg = if (isLight) {
        Brush.verticalGradient(listOf(Color(0xE8FFFFFF), Color(0xD8F2F2F7)))
    } else {
        Brush.verticalGradient(listOf(Color(0xD91C1C1E), Color(0xEA121215)))
    }
    val dockBorder = if (isLight) {
        Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0x28000000), Color(0x99FFFFFF)))
    } else {
        Brush.linearGradient(listOf(Color(0x66FFFFFF), LiquidPalette.FireflyTeal.copy(alpha = 0.28f), Color(0x22FFFFFF)))
    }
    Box(
        modifier = modifier
            .shadow(
                elevation = if (isLight) 16.dp else 24.dp,
                shape = dockShape,
                ambientColor = Color(0x66000000),
                spotColor = Color(0x88000000)
            )
            .clip(dockShape)
            .background(dockBg)
            .border(width = 0.85.dp, brush = dockBorder, shape = dockShape)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val pillShape = RoundedCornerShape(24.dp)
                val pillFill = if (selected) {
                    if (isLight) LiquidPalette.FireflyTeal.copy(alpha = 0.14f)
                    else Color(0x24FFFFFF)
                } else {
                    Color.Transparent
                }
                Box(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(pillFill)
                        .then(
                            if (selected) Modifier.border(
                                0.75.dp,
                                if (isLight) LiquidPalette.FireflyTeal.copy(alpha = 0.28f) else Color(0x4DFFFFFF),
                                pillShape
                            ) else Modifier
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
                            color = if (selected) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

/**
 * iOS 18 / 26 Inset Grouped 液态玻璃分组容器
 */
@Composable
fun IosGroupedSection(
    title: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val isLight = LiquidPalette.IsLightTheme
    val cardShape = RoundedCornerShape(20.dp)
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                color = LiquidPalette.TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(LiquidPalette.GroupedSurface)
                .border(
                    width = 0.75.dp,
                    brush = Brush.verticalGradient(
                        if (isLight) listOf(Color(0xFFFFFFFF), Color(0x18000000))
                        else listOf(Color(0x38FFFFFF), Color(0x0DFFFFFF))
                    ),
                    shape = cardShape
                ),
            content = content
        )
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                color = LiquidPalette.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 16.dp, top = 6.dp)
            )
        }
    }
}

/**
 * iOS 标准 0.5dp 发丝分割线
 */
@Composable
fun IosHairlineDivider(startIndent: Dp = 16.dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = startIndent)
            .height(0.5.dp)
            .background(LiquidPalette.Separator)
    )
}

/**
 * iOS 18 / 26 分组行项（支持彩色圆角方标 + 标题/副标题 + 右侧控件）
 */
@Composable
fun IosGroupedRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = LiquidPalette.FireflyTeal,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(iconTint),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = LiquidPalette.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        if (showDivider) {
            IosHairlineDivider(startIndent = if (icon != null) 58.dp else 16.dp)
        }
    }
}

/**
 * 原生感 iOS 苹果绿开关（#34C759 / #30D158 + 弹簧滑块）
 */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val thumbOffset by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
        ),
        label = "iosSwitchThumb"
    )
    val trackColor = when {
        checked -> LiquidPalette.SystemGreen
        LiquidPalette.IsLightTheme -> Color(0x29787880)
        else -> Color(0x52787880)
    }
    Box(
        modifier = Modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) trackColor else trackColor.copy(alpha = 0.45f))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(27.dp)
                .shadow(2.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
        )
    }
}

/**
 * iOS 18 / 26 大标题顶部导航栏
 */
@Composable
fun IosLargeHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = LiquidPalette.TextPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}
