package io.github.auconputer.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.AiAssistantEvent
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/* ----------------------------------------------------------------------------
 *  设计令牌
 * ------------------------------------------------------------------------- */

private val AppleRed = Color(0xFFFF453A)
private val AppleGreen = Color(0xFF30D158)
private val AppleOrange = Color(0xFFFF9F0A)
private val AppleBlue = Color(0xFF0A84FF)

private val ScrimBackdrop = Color(0xB805070C)

private val GlassFillTop = Color(0xD916171C)
private val GlassFillBottom = Color(0xE8101115)
private val GlassSpecularTop = Color(0x47FFFFFF)
private val GlassSpecularBottom = Color(0x14FFFFFF)

private val FlipCardEasing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/* ----------------------------------------------------------------------------
 *  通用按压反馈（即时缩放）
 * ------------------------------------------------------------------------- */

fun Modifier.iosPressScale(
    pressedScale: Float = 0.96f,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "iosPressScale"
    )

    if (onClick != null) {
        this
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    } else {
        var isTouching by remember { mutableStateOf(false) }
        val touchScale by animateFloatAsState(
            targetValue = if (isTouching) pressedScale else 1f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
            label = "iosPressScaleTouch"
        )
        this
            .graphicsLayer {
                scaleX = touchScale
                scaleY = touchScale
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        isTouching = event.changes.any { it.pressed }
                    }
                }
            }
    }
}

/* ----------------------------------------------------------------------------
 *  AI 灵动岛胶囊
 * ------------------------------------------------------------------------- */

@Composable
fun IosAiDynamicIslandPill(
    active: AiAssistantEvent,
    unreadCount: Int,
    onExpand: () -> Unit,
    onSwipeDelete: (AiAssistantEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val swipeOffset = remember(active.id) { Animatable(0f) }
    val swipeFade = remember(active.id) { Animatable(1f) }
    var isDragging by remember(active.id) { mutableStateOf(false) }
    var dragDeltaPx by remember(active.id) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val thresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    val currentActive by androidx.compose.runtime.rememberUpdatedState(active)
    val currentOnSwipeDelete by androidx.compose.runtime.rememberUpdatedState(onSwipeDelete)

    val dotAlpha: Float = if (active.isApproval) {
        val transition = rememberInfiniteTransition(label = "approvalPulse")
        val v by transition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = androidx.compose.animation.core.LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "approvalPulseValue"
        )
        v
    } else {
        1f
    }

    val dotColor = if (active.isApproval) AppleRed else AppleGreen
    val shape = RoundedCornerShape(18.dp)
    val visualOffsetX = if (isDragging) dragDeltaPx else swipeOffset.value
    val visualAlpha = if (isDragging) {
        (1f - (dragDeltaPx / (thresholdPx * 2.6f)).coerceIn(0f, 0.72f))
    } else {
        swipeFade.value
    }

    Row(
        modifier = modifier
            .height(36.dp)
            .widthIn(min = 160.dp, max = 240.dp)
            .offset { IntOffset(visualOffsetX.roundToInt(), 0) }
            .graphicsLayer { alpha = visualAlpha }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(GlassFillTop, GlassFillBottom)))
            .border(
                width = 0.55.dp,
                brush = Brush.verticalGradient(listOf(GlassSpecularTop, GlassSpecularBottom)),
                shape = shape
            )
            .pointerInput(active.id) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        dragDeltaPx = swipeOffset.value
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragDeltaPx = (dragDeltaPx + dragAmount).coerceIn(-36f, 420f)
                    },
                    onDragEnd = {
                        val finalX = dragDeltaPx
                        isDragging = false
                        if (finalX >= thresholdPx) {
                            scope.launch {
                                swipeOffset.snapTo(finalX)
                                launch { swipeFade.animateTo(0f, tween(140, easing = FlipCardEasing)) }
                                swipeOffset.animateTo(finalX + 220f, tween(160, easing = FlipCardEasing))
                                currentOnSwipeDelete(currentActive)
                            }
                        } else {
                            scope.launch {
                                swipeOffset.snapTo(finalX)
                                swipeOffset.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 480f)
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        val finalX = dragDeltaPx
                        isDragging = false
                        scope.launch {
                            swipeOffset.snapTo(finalX)
                            swipeOffset.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 480f)
                            )
                        }
                    }
                )
            }
            .clickable { onExpand() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .graphicsLayer { alpha = dotAlpha }
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = active.title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xE6FFFFFF),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (unreadCount > 0) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .height(18.dp)
                    .widthIn(min = 18.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0x24FFFFFF))
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xE6FFFFFF),
                    maxLines = 1
                )
            }
        }
    }
}

/* ----------------------------------------------------------------------------
 *  AI 全屏弹窗（从右上角灵动岛连续展开 / 收回）
 * ------------------------------------------------------------------------- */

@Composable
fun IosAiFullscreenAlertModal(
    event: AiAssistantEvent?,
    remainingSeconds: Int,
    progress: Float,
    onDismissToPill: () -> Unit,
    onMarkHandled: (AiAssistantEvent) -> Unit
) {
    var lastEvent by remember { mutableStateOf<AiAssistantEvent?>(event) }
    LaunchedEffect(event) {
        if (event != null) lastEvent = event
    }
    val display = event ?: lastEvent
    val origin = TransformOrigin(0.88f, 0.06f)

    AnimatedVisibility(
        visible = event != null,
        enter = fadeIn(animationSpec = tween(220)) +
            scaleIn(
                initialScale = 0.84f,
                transformOrigin = origin,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)
            ),
        exit = fadeOut(animationSpec = tween(180)) +
            scaleOut(
                targetScale = 0.84f,
                transformOrigin = origin,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f)
            )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ScrimBackdrop)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismissToPill() }
            )
            if (display != null) {
                val isApproval = display.isApproval
                val shape = RoundedCornerShape(28.dp)
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 78.dp, start = 22.dp, end = 22.dp)
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .clip(shape)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xEC1B1D22), Color(0xF5121318))
                            )
                        )
                        .border(
                            width = 0.6.dp,
                            brush = Brush.verticalGradient(
                                listOf(Color(0x59FFFFFF), Color(0x14FFFFFF))
                            ),
                            shape = shape
                        )
                        .padding(horizontal = 22.dp, vertical = 20.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x1FFFFFFF))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isApproval) AppleOrange else AppleGreen)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isApproval) "需要审批" else "已完成",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xD9FFFFFF)
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = display.title,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 28.sp,
                        color = Color.White
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = display.summary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = Color(0xB3FFFFFF)
                    )

                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${remainingSeconds.coerceAtLeast(0)}s",
                            fontSize = 12.sp,
                            color = Color(0xB3FFFFFF),
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(2.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(Color(0x1AFFFFFF))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                                    .background(AppleBlue)
                            )
                        }
                    }

                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassActionPill(
                            text = "暂不处理",
                            primary = false,
                            onClick = onDismissToPill
                        )
                        GlassActionPill(
                            text = if (isApproval) "允许" else "知道了",
                            primary = true,
                            onClick = { onMarkHandled(display) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.GlassActionPill(
    text: String,
    primary: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .weight(1f)
            .height(40.dp)
            .clip(shape)
            .background(if (primary) Color(0x2EFFFFFF) else Color(0x14FFFFFF))
            .border(
                width = 0.5.dp,
                brush = Brush.verticalGradient(
                    listOf(Color(0x33FFFFFF), Color(0x0AFFFFFF))
                ),
                shape = shape
            )
            .iosPressScale()
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) Color.White else Color(0xB3FFFFFF)
        )
    }
}

/* ----------------------------------------------------------------------------
 *  AI 通知列表抽屉
 * ------------------------------------------------------------------------- */

@Composable
fun IosAiNotificationSheet(
    visible: Boolean,
    events: List<AiAssistantEvent>,
    onDismiss: () -> Unit,
    onAck: (AiAssistantEvent) -> Unit,
    onDelete: (AiAssistantEvent) -> Unit,
    onClearAll: () -> Unit
) {
    val origin = TransformOrigin(0.88f, 0.06f)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(220)) +
            scaleIn(
                initialScale = 0.94f,
                transformOrigin = origin,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)
            ),
        exit = fadeOut(animationSpec = tween(180)) +
            scaleOut(
                targetScale = 0.94f,
                transformOrigin = origin,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f)
            )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ScrimBackdrop)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() }
            )
            val shape = RoundedCornerShape(26.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 20.dp, vertical = 24.dp)
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .clip(shape)
                    .background(Color(0xF216171B))
                    .border(
                        width = 0.5.dp,
                        brush = Brush.verticalGradient(
                            listOf(Color(0x40FFFFFF), Color(0x0FFFFFFF))
                        ),
                        shape = shape
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "AI 通知",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    if (events.isNotEmpty()) {
                        GlassMiniPill(text = "全部清空", onClick = onClearAll)
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0x1FFFFFFF))
                            .iosPressScale()
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "✕",
                            fontSize = 14.sp,
                            color = Color(0xB3FFFFFF),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                SheetHairline()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    if (events.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 42.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "暂无通知",
                                fontSize = 14.sp,
                                color = Color(0x73FFFFFF)
                            )
                        }
                    } else {
                        events.forEachIndexed { index, item ->
                            AiNotificationRow(
                                event = item,
                                onAck = onAck,
                                onDelete = onDelete
                            )
                            if (index != events.lastIndex) {
                                SheetHairline()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiNotificationRow(
    event: AiAssistantEvent,
    onAck: (AiAssistantEvent) -> Unit,
    onDelete: (AiAssistantEvent) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (event.isApproval) AppleOrange else AppleGreen)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = event.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xF2FFFFFF),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        if (event.summary.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = event.summary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = Color(0x99FFFFFF),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!event.acked) {
                GlassMiniPill(
                    text = "已处理",
                    onClick = { onAck(event) }
                )
            } else {
                Text(
                    text = "✓ 已完成",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0x8030D158),
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            GlassMiniPill(
                text = "删除",
                onClick = { onDelete(event) }
            )
        }
    }
}

@Composable
private fun GlassMiniPill(
    text: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(17.dp)
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(Color(0x24FFFFFF))
            .border(
                width = 0.5.dp,
                brush = Brush.verticalGradient(
                    listOf(Color(0x38FFFFFF), Color(0x0FFFFFFF))
                ),
                shape = shape
            )
            .iosPressScale(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xF0FFFFFF)
        )
    }
}

@Composable
private fun SheetHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(Color(0x1FFFFFFF))
    )
}
