package io.github.auconputer.app.ui.glass

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.R
import io.github.auconputer.app.data.ThemeImageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 苹果 iOS 26 严格同心圆角体系：
 * 外层卡片 26.dp - 内边距 14.dp = 内嵌磁贴 12.dp（inner = outer - inset）
 */
val AppleDockRadius = 32.dp
val AppleDockSliderRadius = 26.dp
val AppleCardRadius = 26.dp
val AppleCardInset = 14.dp
val AppleInnerTileRadius = 12.dp
val AppleButtonRadius = 22.dp
val AppleInputRadius = 16.dp

/**
 * Apple 强减速非线性缓动曲线与临界阻尼物理弹簧
 */
val AppleEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

fun <T> appleTween(durationMs: Int = 240): TweenSpec<T> =
    tween(durationMillis = durationMs, easing = AppleEaseOut)

fun <T> appleSpring(stiffness: Float = 420f, dampingRatio: Float = 0.86f): SpringSpec<T> =
    spring(dampingRatio = dampingRatio, stiffness = stiffness)

/**
 * iOS Q 弹物理弹簧规范（舒展从容的苹果果冻阻尼，用于页面切换、弹窗入退场与可预测返回回弹）
 */
fun <T> iosBouncySpring(stiffness: Float = 195f, dampingRatio: Float = 0.76f): SpringSpec<T> =
    spring(dampingRatio = dampingRatio, stiffness = stiffness)

fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

/**
 * 可预测返回手势实时微缩、顺手位移动画与圆角变换
 */
fun Modifier.predictiveBackGraphicsLayer(
    progress: Float,
    swipeEdge: Int,
    maxCornerDp: Float = 28f,
    minScale: Float = 0.91f,
    maxShiftDp: Float = 44f
): Modifier = graphicsLayer {
    val p = progress.coerceIn(0f, 1f)
    if (p > 0.001f) {
        val scale = lerpFloat(1f, minScale, p)
        val dir = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
        scaleX = scale
        scaleY = scale
        translationX = dir * p * maxShiftDp.dp.toPx()
        shape = RoundedCornerShape((p * maxCornerDp).dp)
        clip = true
    }
}

/**
 * 统一承载网盘全屏预览弹窗的 iOS Q 弹入退场动画与原生可预测返回手势
 */
@Composable
fun <T> AnimatedPreviewDialogHost(
    targetState: T?,
    onDismissRequest: () -> Unit,
    decorFitsSystemWindows: Boolean = false,
    content: @Composable (state: T, requestClose: () -> Unit) -> Unit
) {
    var cachedState by remember { mutableStateOf<T?>(null) }
    val visibleState = remember { MutableTransitionState(false) }

    LaunchedEffect(targetState) {
        if (targetState != null) {
            cachedState = targetState
            visibleState.targetState = true
        } else {
            visibleState.targetState = false
        }
    }

    LaunchedEffect(visibleState.currentState, visibleState.targetState, visibleState.isIdle, targetState) {
        if (visibleState.isIdle && !visibleState.currentState && targetState == null) {
            cachedState = null
        }
    }

    val active = targetState ?: cachedState
    if (active != null) {
        val scope = rememberCoroutineScope()
        val backProgress = remember { Animatable(0f) }
        var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

        LaunchedEffect(active) {
            backProgress.snapTo(0f)
        }

        val triggerClose: () -> Unit = {
            visibleState.targetState = false
            onDismissRequest()
        }

        Dialog(
            onDismissRequest = triggerClose,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = decorFitsSystemWindows,
                dismissOnBackPress = false
            )
        ) {
            PredictiveBackHandler(enabled = visibleState.targetState) { progressFlow ->
                try {
                    progressFlow.collect { event ->
                        swipeEdge = event.swipeEdge
                        backProgress.snapTo(event.progress.coerceIn(0f, 1f))
                    }
                    triggerClose()
                } catch (e: CancellationException) {
                    scope.launch {
                        backProgress.animateTo(0f, animationSpec = iosBouncySpring())
                    }
                }
            }

            AnimatedVisibility(
                visibleState = visibleState,
                enter = scaleIn(
                    initialScale = 0.92f,
                    animationSpec = iosBouncySpring()
                ) + fadeIn(animationSpec = appleTween(240)),
                exit = scaleOut(
                    targetScale = 0.92f,
                    animationSpec = iosBouncySpring()
                ) + fadeOut(animationSpec = appleTween(200))
            ) {
                val dynamicCornerDp = (backProgress.value * 28f).coerceAtLeast(0f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .predictiveBackGraphicsLayer(
                            progress = backProgress.value,
                            swipeEdge = swipeEdge,
                            maxCornerDp = 28f
                        )
                        .then(
                            if (dynamicCornerDp > 0.5f) {
                                Modifier.appleLiquidGlassOverlay(
                                    cornerRadius = dynamicCornerDp.dp,
                                    lightX = (0.25f + backProgress.value * 0.45f).coerceIn(0f, 1f),
                                    intensity = 1.35f,
                                    isDark = !LiquidPalette.IsLightTheme,
                                    drawOverContent = true
                                )
                            } else {
                                Modifier
                            }
                        )
                ) {
                    content(active, triggerClose)
                }
            }
        }
    }
}

/**
 * 苹果临界阻尼按压缩放反馈（0.97f，零廉价回弹）
 */
fun Modifier.iosPressScale(
    pressedScale: Float = 0.97f,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    if (onClick != null) {
        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (isPressed && enabled) pressedScale else 1f,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
            label = "applePressScale"
        )
        this
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
    } else {
        var isTouching by remember { mutableStateOf(false) }
        val scale by animateFloatAsState(
            targetValue = if (isTouching && enabled) pressedScale else 1f,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
            label = "applePressTouchScale"
        )
        this
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(enabled) {
                if (!enabled) {
                    isTouching = false
                    return@pointerInput
                }
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        isTouching = event.changes.any { it.pressed }
                    }
                }
            }
    }
}

/**
 * 画布背景：
 * - 若用户导入了自定义背景图，则清晰展示并叠加柔和遮罩，让上层液态玻璃清晰透出壁纸色彩
 * - 否则绘制 Apple 深空/冰川液态丝绸静态光影底图（非晃动光球、非廉价霓虹），经硬件 48.dp 高斯模糊融化成丝绸光学底色，
 *   确保上层每张液态玻璃卡片与悬浮栏都能呈现真实通透折射与层次对比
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

    val isLight = preset.isLight
    val baseCanvasBrush = if (isLight) {
        Brush.verticalGradient(listOf(Color(0xFFF2F4F7), Color(0xFFF6F7FA), Color(0xFFECEFF4)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF07080B), Color(0xFF0B0D11), Color(0xFF07080B)))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseCanvasBrush)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .blur(52.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@drawBehind
                    if (isLight) {
                        // Air 极淡微光画布：纯净浅灰，零廉价彩色大光斑
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.White.copy(alpha = 0.85f), Color.Transparent),
                                center = Offset(w * 0.22f, h * 0.14f),
                                radius = w * 0.72f
                            ),
                            center = Offset(w * 0.22f, h * 0.14f),
                            radius = w * 0.72f
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF1A9E6F).copy(alpha = 0.06f), Color.Transparent),
                                center = Offset(w * 0.86f, h * 0.80f),
                                radius = w * 0.65f
                            ),
                            center = Offset(w * 0.86f, h * 0.80f),
                            radius = w * 0.65f
                        )
                    } else {
                        // 曜石黑极简微光画布：深炭底 + 极克制钛灰/翡翠微弱漫射
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF1B1F27).copy(alpha = 0.65f), Color.Transparent),
                                center = Offset(w * 0.18f, h * 0.12f),
                                radius = w * 0.72f
                            ),
                            center = Offset(w * 0.18f, h * 0.12f),
                            radius = w * 0.72f
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF1A9E6F).copy(alpha = 0.09f), Color.Transparent),
                                center = Offset(w * 0.84f, h * 0.82f),
                                radius = w * 0.64f
                            ),
                            center = Offset(w * 0.84f, h * 0.82f),
                            radius = w * 0.64f
                        )
                    }
                }
        )
    }
}

/**
 * 纯净 Apple iOS 26 液态玻璃修饰器：
 * 高通透玻璃基底 + AGSL 光学折射/双极镜面高光/克制微色散/内凹暗影/顶部穹顶反光（不模糊前景文字）
 */
fun Modifier.liquidGlassSurface(
    shape: Shape = RoundedCornerShape(AppleCardRadius),
    isLight: Boolean = LiquidPalette.IsLightTheme,
    baseAlpha: Float? = null,
    tintColor: Color = Color.Transparent,
    borderWidth: Dp = 0.75.dp,
    rimAlphaScale: Float = 1f,
    lightX: Float = 0.25f,
    glassIntensity: Float = 1.05f
): Modifier {
    val opacityScale = LiquidPalette.GlassOpacityScale
    val resolvedAlpha = baseAlpha ?: if (isLight) {
        (0.56f * opacityScale).coerceIn(0.30f, 0.88f)
    } else {
        (0.42f * opacityScale).coerceIn(0.24f, 0.82f)
    }
    val baseColor = if (isLight) {
        Color.White.copy(alpha = resolvedAlpha)
    } else {
        Color(0xFF161A22).copy(alpha = resolvedAlpha)
    }
    val sheenBrush = if (isLight) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.28f),
                Color.White.copy(alpha = 0.06f),
                Color.Transparent
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.06f),
                Color.White.copy(alpha = 0.015f),
                Color.Transparent
            )
        )
    }
    return this
        .clip(shape)
        .background(baseColor)
        .background(sheenBrush)
        .then(if (tintColor != Color.Transparent) Modifier.background(tintColor) else Modifier)
        .then(
            if (borderWidth > 0.dp) {
                Modifier.appleLiquidGlassOverlay(
                    shape = shape,
                    lightX = lightX,
                    intensity = (glassIntensity * rimAlphaScale).coerceIn(0.5f, 2.2f),
                    isDark = !isLight
                )
            } else {
                Modifier
            }
        )
}

/**
 * 品牌头像/图标：优先展示用户导入的本地图片，否则显示默认应用图标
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
        .border(0.5.dp, LiquidPalette.CardBorder, shape)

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
 * iOS 26 44dp 圆形液态玻璃按钮（用于顶栏与悬浮工具栏簇）
 */
@Composable
fun IosGlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    tint: Color = LiquidPalette.TextPrimary,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val isLight = LiquidPalette.IsLightTheme
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = if (isLight) 6.dp else 10.dp,
                shape = CircleShape,
                ambientColor = Color.Black.copy(alpha = if (isLight) 0.08f else 0.28f),
                spotColor = Color.Black.copy(alpha = if (isLight) 0.10f else 0.32f),
                clip = false
            )
            .liquidGlassSurface(
                shape = CircleShape,
                isLight = isLight,
                baseAlpha = if (isLight) 0.72f else 0.52f,
                borderWidth = 0.75.dp,
                glassIntensity = 1.25f
            )
            .iosPressScale(pressedScale = 0.94f, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else LiquidPalette.TextMuted.copy(alpha = 0.45f),
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Apple iOS 26 实体内容卡片（Plinth 双层分离法则）：
 * 卡片回归 0.94 不透明高可读实体白/曜石面 + 顶部 0.5dp 高光描边，
 * 严禁将大面积内容区做成透底浑浊毛玻璃；默认 26dp 外圆角 + 14dp 内边距。
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = AppleCardRadius,
    tintColor: Color = Color.Transparent,
    contentPadding: Dp = AppleCardInset,
    baseAlpha: Float? = null,
    lightX: Float = 0.25f,
    intensity: Float = 1.05f,
    content: @Composable ColumnScope.() -> Unit
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedLightX = lightX
    @Suppress("UNUSED_VARIABLE")
    val unusedIntensity = intensity
    val isLight = LiquidPalette.IsLightTheme
    val shape = RoundedCornerShape(cornerRadius)
    val surfaceColor = if (baseAlpha != null) {
        LiquidPalette.PlinthSurface.copy(alpha = baseAlpha.coerceIn(0.14f, 0.85f))
    } else {
        LiquidPalette.PlinthSurface
    }
    val sheenBrush = Brush.verticalGradient(
        listOf(
            LiquidPalette.GlassSheenTop,
            LiquidPalette.GlassSheenMid,
            LiquidPalette.GlassSheenBottom
        )
    )
    val topEdgeBrush = Brush.verticalGradient(
        listOf(
            LiquidPalette.PlinthTopHighlight,
            LiquidPalette.CardBorder,
            LiquidPalette.CardBorder.copy(alpha = if (isLight) 0.20f else 0.10f)
        )
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(surfaceColor)
            .background(sheenBrush)
            .then(if (tintColor != Color.Transparent) Modifier.background(tintColor.copy(alpha = tintColor.alpha.coerceAtMost(0.18f))) else Modifier)
            .border(0.85.dp, topEdgeBrush, shape)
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
 * iOS 26 墨色烟熏玻璃主胶囊按钮（去廉价大蓝块：默认墨色烟熏玻璃，仅正向绿/危险红保留克制语义色）
 */
@Composable
fun LiquidGlassButton(
    text: String,
    icon: ImageVector? = null,
    accentStart: Color = LiquidPalette.InkGlassFill,
    accentEnd: Color = LiquidPalette.InkGlassFill,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(AppleButtonRadius),
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedAccentEnd = accentEnd
    val isLight = LiquidPalette.IsLightTheme
    // 拦截旧式高饱和大蓝/大绿块，统一转为通透烟熏玻璃胶囊 + 精致状态图标着色
    val isLegacyAccentBlock = accentStart == LiquidPalette.AppleBlue ||
        accentStart == LiquidPalette.FireflyTeal ||
        accentStart == Color(0xFF0A84FF) ||
        accentStart == Color(0xFF007AFF) ||
        accentStart == Color(0xFF38BDF8)
    val effectiveFill = if (isLegacyAccentBlock) LiquidPalette.InkGlassFill else accentStart
    val bgColor = if (enabled) {
        effectiveFill
    } else {
        if (isLight) Color(0xFFE5E7EC) else Color(0xFF1F2229)
    }
    val isInkCapsule = effectiveFill == LiquidPalette.InkGlassFill || isLegacyAccentBlock
    val fgColor = when {
        !enabled -> LiquidPalette.TextMuted
        isInkCapsule -> Color.White
        bgColor.alpha < 0.4f -> if (isLight) LiquidPalette.TextPrimary else Color.White
        bgColor.luminance() > 0.65f -> Color(0xFF111114)
        else -> Color.White
    }
    val iconTint = when {
        !enabled -> LiquidPalette.TextMuted
        isLegacyAccentBlock && accentStart == LiquidPalette.FireflyTeal -> LiquidPalette.SystemGreen
        else -> fgColor
    }
    val rimBrush = if (enabled && isLegacyAccentBlock && accentStart == LiquidPalette.FireflyTeal) {
        Brush.verticalGradient(
            listOf(LiquidPalette.SystemGreen.copy(alpha = 0.55f), Color.White.copy(alpha = 0.12f))
        )
    } else if (enabled && isInkCapsule) {
        Brush.verticalGradient(
            listOf(LiquidPalette.InkGlassBorder, Color.White.copy(alpha = 0.08f))
        )
    } else {
        Brush.verticalGradient(listOf(LiquidPalette.CardBorder, Color.Transparent))
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(0.85.dp, rimBrush, shape)
            .iosPressScale(pressedScale = 0.97f, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = text,
                color = fgColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 轻量扁平状态胶囊
 */
@Composable
fun LiquidPillBadge(
    modifier: Modifier = Modifier,
    tint: Color = LiquidPalette.SecondarySurface,
    borderTint: Color = LiquidPalette.CardBorder,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(tint)
            .border(0.5.dp, borderTint, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * 苹果非线性进度条
 */
@Composable
fun LiquidProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    startColor: Color = LiquidPalette.FireflyTeal,
    endColor: Color = LiquidPalette.SkyCyan
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedEnd = endColor
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = appleTween(240),
        label = "prog"
    )
    val trackColor = if (LiquidPalette.IsLightTheme) Color(0x1F787880) else Color(0xFF2C2C2E)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(trackColor)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .height(6.dp)
                .clip(CircleShape)
                .background(startColor)
        )
    }
}

data class DockTabItem(
    val title: String,
    val icon: ImageVector
)

/**
 * 悬浮强液态玻璃底部导航胶囊（外框通透折射 + 极柔暗影分离背景 + 内部水滴折射滑块）
 */
@Composable
fun LiquidGlassDock(
    items: List<DockTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    pagePosition: Float = selectedIndex.toFloat(),
    onDragOffset: ((Float) -> Unit)? = null,
    onDragEnd: ((Int) -> Unit)? = null
) {
    val isLight = LiquidPalette.IsLightTheme
    val dockShape = RoundedCornerShape(AppleDockRadius)
    val accent = LiquidPalette.FireflyTeal
    val density = LocalDensity.current

    val maxIdx = (items.size - 1).coerceAtLeast(0)
    val tabBounds = remember(items.size) {
        mutableStateListOf<Pair<Float, Float>>().apply {
            repeat(items.size) { add(0f to 0f) }
        }
    }
    var rowHeightPx by remember { mutableIntStateOf(0) }
    var dockWidthPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var localDragPos by remember { mutableFloatStateOf(selectedIndex.toFloat()) }

    val latestPagePos by rememberUpdatedState(pagePosition)
    val latestOnDragOffset by rememberUpdatedState(onDragOffset)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestOnSelect by rememberUpdatedState(onSelect)

    val effectivePos = if (isDragging && onDragOffset == null) {
        localDragPos
    } else {
        pagePosition
    }.coerceIn(0f, maxIdx.toFloat())

    val floorIdx = floor(effectivePos).toInt().coerceIn(0, maxIdx)
    val ceilIdx = ceil(effectivePos).toInt().coerceIn(0, maxIdx)
    val frac = (effectivePos - floorIdx).coerceIn(0f, 1f)
    val midTransition = (1f - abs(frac - 0.5f) * 2f).coerceIn(0f, 1f)

    val floorBound = tabBounds.getOrElse(floorIdx) { 0f to 0f }
    val ceilBound = tabBounds.getOrElse(ceilIdx) { 0f to 0f }
    val pillLeftPx = lerpFloat(floorBound.first, ceilBound.first, frac)
    val pillWidthPx = lerpFloat(floorBound.second, ceilBound.second, frac)
    val normalizedLightX = if (dockWidthPx > 1f && pillWidthPx > 0f) {
        ((pillLeftPx + pillWidthPx * 0.5f) / dockWidthPx).coerceIn(0.08f, 0.92f)
    } else if (maxIdx > 0) {
        lerpFloat(0.16f, 0.84f, (effectivePos / maxIdx.toFloat()).coerceIn(0f, 1f))
    } else {
        0.5f
    }

    val dragScaleX by animateFloatAsState(
        targetValue = if (isDragging) 1.06f else 1f,
        animationSpec = iosBouncySpring(195f, 0.76f),
        label = "dockPillScaleX"
    )
    val dragScaleY by animateFloatAsState(
        targetValue = if (isDragging) 0.94f else 1f,
        animationSpec = iosBouncySpring(195f, 0.76f),
        label = "dockPillScaleY"
    )
    val dragLift by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = iosBouncySpring(195f, 0.76f),
        label = "dockPillDragLift"
    )

    Box(
        modifier = modifier
            .onSizeChanged { dockWidthPx = it.width.toFloat() }
            .shadow(
                elevation = if (isLight) 12.dp else 16.dp,
                shape = dockShape,
                ambientColor = Color.Black.copy(alpha = if (isLight) 0.14f else 0.28f),
                spotColor = Color.Black.copy(alpha = if (isLight) 0.18f else 0.34f),
                clip = false
            )
            .liquidGlassSurface(
                shape = dockShape,
                isLight = isLight,
                baseAlpha = if (isLight) 0.78f else 0.68f,
                borderWidth = 0.85.dp,
                rimAlphaScale = 1.0f,
                lightX = normalizedLightX,
                glassIntensity = 1.4f
            )
            .pointerInput(items.size) {
                if (items.size <= 1) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val velocityTracker = VelocityTracker()
                    var dragStarted = false
                    val dragResult = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        dragStarted = true
                        isDragging = true
                        localDragPos = latestPagePos.coerceIn(0f, maxIdx.toFloat())
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val firstLeft = tabBounds.firstOrNull()?.first ?: 0f
                        val lastLeft = tabBounds.lastOrNull()?.first ?: 0f
                        val firstWidth = tabBounds.firstOrNull()?.second ?: 0f
                        val stepPx = when {
                            lastLeft > firstLeft -> (lastLeft - firstLeft) / maxIdx.toFloat()
                            firstWidth > 0f -> firstWidth
                            else -> (size.width.toFloat() / items.size.coerceAtLeast(1)).coerceAtLeast(1f)
                        }
                        val deltaPages = over / stepPx
                        localDragPos = (localDragPos + deltaPages).coerceIn(0f, maxIdx.toFloat())
                        latestOnDragOffset?.invoke(deltaPages)
                    }
                    if (dragResult != null || dragStarted) {
                        val completed = horizontalDrag(down.id) { change ->
                            val deltaX = change.positionChange().x
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val firstLeft = tabBounds.firstOrNull()?.first ?: 0f
                            val lastLeft = tabBounds.lastOrNull()?.first ?: 0f
                            val firstWidth = tabBounds.firstOrNull()?.second ?: 0f
                            val stepPx = when {
                                lastLeft > firstLeft -> (lastLeft - firstLeft) / maxIdx.toFloat()
                                firstWidth > 0f -> firstWidth
                                else -> (size.width.toFloat() / items.size.coerceAtLeast(1)).coerceAtLeast(1f)
                            }
                            val deltaPages = deltaX / stepPx
                            localDragPos = (localDragPos + deltaPages).coerceIn(0f, maxIdx.toFloat())
                            latestOnDragOffset?.invoke(deltaPages)
                        }
                        isDragging = false
                        val velocityX = velocityTracker.calculateVelocity().x
                        val currentPos = if (latestOnDragOffset != null) latestPagePos else localDragPos
                        val target = if (completed) {
                            when {
                                velocityX > 480f -> ceil(currentPos).toInt()
                                velocityX < -480f -> floor(currentPos).toInt()
                                else -> currentPos.roundToInt()
                            }.coerceIn(0, maxIdx)
                        } else {
                            currentPos.roundToInt().coerceIn(0, maxIdx)
                        }
                        latestOnDragEnd?.invoke(target) ?: latestOnSelect(target)
                    }
                }
            }
            .padding(horizontal = 6.dp, vertical = 5.dp)
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            if (items.isNotEmpty() && rowHeightPx > 0) {
                if (pillWidthPx > 0f) {
                    val pillShape = RoundedCornerShape(AppleDockSliderRadius)
                    val pillBaseColor = if (isLight) {
                        Color.White.copy(alpha = lerpFloat(0.68f, 0.86f, dragLift))
                    } else {
                        Color.White.copy(alpha = lerpFloat(0.11f, 0.20f, dragLift))
                    }
                    val pillSheenBrush = if (isLight) {
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = lerpFloat(0.45f, 0.64f, dragLift)),
                                Color.Transparent
                            )
                        )
                    } else {
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = lerpFloat(0.18f, 0.30f, dragLift)),
                                Color.White.copy(alpha = 0.03f),
                                Color.Transparent
                            )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(pillLeftPx.roundToInt(), 0) }
                            .width(with(density) { pillWidthPx.toDp() })
                            .height(with(density) { rowHeightPx.toDp() })
                            .graphicsLayer {
                                scaleX = dragScaleX + midTransition * 0.06f
                                scaleY = dragScaleY - midTransition * 0.03f
                            }
                            .shadow(
                                elevation = lerpFloat(2f, 7f, dragLift).dp,
                                shape = pillShape,
                                ambientColor = Color.Black.copy(alpha = if (isLight) 0.08f else 0.22f),
                                spotColor = Color.Black.copy(alpha = if (isLight) 0.12f else 0.28f),
                                clip = false
                            )
                            .clip(pillShape)
                            .background(pillBaseColor)
                            .background(pillSheenBrush)
                            .appleLiquidGlassOverlay(
                                cornerRadius = AppleDockSliderRadius,
                                lightX = normalizedLightX,
                                intensity = lerpFloat(1.6f, 1.85f, dragLift),
                                isDark = !isLight
                            )
                    )
                }
            }

            Row(
                modifier = Modifier.onSizeChanged { rowHeightPx = it.height },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { idx, item ->
                    val focusWeight = (1f - abs(effectivePos - idx)).coerceIn(0f, 1f)
                    val isNearSelected = focusWeight >= 0.5f
                    val fgColor = lerp(LiquidPalette.TextSecondary, accent, focusWeight)
                    val pillShape = RoundedCornerShape(AppleDockSliderRadius)
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                val left = coords.positionInParent().x
                                val width = coords.size.width.toFloat()
                                if (idx < tabBounds.size && (tabBounds[idx].first != left || tabBounds[idx].second != width)) {
                                    tabBounds[idx] = left to width
                                }
                            }
                            .clip(pillShape)
                            .iosPressScale(pressedScale = 0.97f, enabled = !isDragging) {
                                if (!isDragging) onSelect(idx)
                            }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.title,
                                tint = fgColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = item.title,
                                color = fgColor,
                                fontSize = 14.sp,
                                fontWeight = if (isNearSelected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * iOS Inset Grouped 液态玻璃分组容器
 */
@Composable
fun IosGroupedSection(
    title: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val cardShape = RoundedCornerShape(AppleCardRadius)

    val isLight = LiquidPalette.IsLightTheme
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            // 为分组标题提供轻量毛玻璃胶囊底衬，确保在任意亮/暗自定义壁纸背景上都具备高对比度。
            Box(
                modifier = Modifier
                    .padding(start = 10.dp, bottom = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (isLight) Color.White.copy(alpha = 0.62f)
                        else Color.Black.copy(alpha = 0.42f)
                    )
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = title,
                    color = LiquidPalette.TextPrimary.copy(alpha = 0.86f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        val sheenBrush = Brush.verticalGradient(
            listOf(
                LiquidPalette.GlassSheenTop,
                LiquidPalette.GlassSheenMid,
                LiquidPalette.GlassSheenBottom
            )
        )
        val topEdgeBrush = Brush.verticalGradient(
            listOf(
                LiquidPalette.PlinthTopHighlight,
                LiquidPalette.CardBorder,
                LiquidPalette.CardBorder.copy(alpha = if (isLight) 0.20f else 0.10f)
            )
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(LiquidPalette.PlinthSurface)
                .background(sheenBrush)
                .border(0.85.dp, topEdgeBrush, cardShape),
            content = content
        )
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                color = LiquidPalette.TextSecondary,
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
 * iOS 分组行项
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
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(iconTint),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = LiquidPalette.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Normal
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = LiquidPalette.TextSecondary,
                        fontSize = 14.sp
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        if (showDivider) {
            IosHairlineDivider(startIndent = if (icon != null) 56.dp else 16.dp)
        }
    }
}

/**
 * 原生感 iOS 开关（临界阻尼物理弹簧滑块）
 */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = appleSpring(stiffness = 420f, dampingRatio = 0.86f),
        label = "iosSwitchThumb"
    )
    val targetTrackColor = when {
        checked -> LiquidPalette.SystemGreen
        LiquidPalette.IsLightTheme -> Color(0x29787880)
        else -> Color(0x52787880)
    }
    val trackColor by animateColorAsState(
        targetValue = if (enabled) targetTrackColor else targetTrackColor.copy(alpha = 0.45f),
        animationSpec = appleTween(220),
        label = "iosSwitchTrack"
    )
    Box(
        modifier = Modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(trackColor)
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
 * iOS 大标题顶部导航栏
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
                    fontSize = 14.sp
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/**
 * 苹果大圆角液态玻璃输入框（20.dp 连续曲率圆角）
 */
@Composable
fun GlassInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isSecret: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, color = LiquidPalette.TextSecondary, fontSize = 12.sp) },
        placeholder = { Text(placeholder, color = LiquidPalette.TextMuted, fontSize = 14.sp) },
        textStyle = TextStyle(color = LiquidPalette.TextPrimary, fontSize = 14.sp),
        singleLine = true,
        visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(AppleInputRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LiquidPalette.TextPrimary,
            unfocusedTextColor = LiquidPalette.TextPrimary,
            focusedBorderColor = LiquidPalette.FireflyTeal,
            unfocusedBorderColor = LiquidPalette.CardBorder,
            focusedContainerColor = LiquidPalette.SecondarySurface,
            unfocusedContainerColor = LiquidPalette.SecondarySurface
        ),
        modifier = modifier.fillMaxWidth()
    )
}
