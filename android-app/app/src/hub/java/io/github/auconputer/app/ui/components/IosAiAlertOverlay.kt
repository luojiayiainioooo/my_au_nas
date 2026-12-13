package io.github.auconputer.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import io.github.auconputer.app.ui.glass.AppleEaseOut
import io.github.auconputer.app.ui.glass.appleSpring
import io.github.auconputer.app.ui.glass.appleTween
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
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.AiAssistantEvent
import io.github.auconputer.app.ui.glass.AiBrandBadgePill
import io.github.auconputer.app.ui.glass.aiBrandThemeFor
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

private val GlassFillTop = Color(0xFF1C1C1E)
private val GlassFillBottom = Color(0xFF1C1C1E)
private val GlassSpecularTop = Color(0x14FFFFFF)
private val GlassSpecularBottom = Color(0x14FFFFFF)

private val FlipCardEasing = AppleEaseOut

/* ----------------------------------------------------------------------------
 *  通用按压反馈（苹果阻尼缩放）
 * ------------------------------------------------------------------------- */

fun Modifier.iosPressScale(
    pressedScale: Float = 0.97f,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = appleSpring(stiffness = 380f, dampingRatio = 0.78f),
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
            animationSpec = appleSpring(stiffness = 380f, dampingRatio = 0.78f),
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
                animation = appleTween(1600),
                repeatMode = RepeatMode.Reverse
            ),
            label = "approvalPulseValue"
        )
        v
    } else {
        1f
    }

    val brand = aiBrandThemeFor(active.source, active.sourceLabel)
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
            .widthIn(min = 160.dp, max = 264.dp)
            .offset { IntOffset(visualOffsetX.roundToInt(), 0) }
            .graphicsLayer { alpha = visualAlpha }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(GlassFillTop, GlassFillBottom)))
            .background(brand.tintWashBrush())
            .border(
                width = if (brand.isBranded) 1.1.dp else 0.65.dp,
                brush = brand.borderBrush(),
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
                                launch { swipeFade.animateTo(0f, appleTween(160)) }
                                swipeOffset.animateTo(finalX + 220f, appleTween(200))
                                currentOnSwipeDelete(currentActive)
                            }
                        } else {
                            scope.launch {
                                swipeOffset.snapTo(finalX)
                                swipeOffset.animateTo(
                                    targetValue = 0f,
                                    animationSpec = appleSpring()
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
                                animationSpec = appleSpring()
                            )
                        }
                    }
                )
            }
            .clickable { onExpand() }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AiBrandBadgePill(
            brand = brand,
            dotAlpha = dotAlpha,
            compact = true
        )
        Spacer(Modifier.width(7.dp))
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
    onDismissToPill: () -> Unit,
    onMarkHandled: (AiAssistantEvent) -> Unit,
    onDecide: (AiAssistantEvent, String) -> Unit
) {
    var lastEvent by remember { mutableStateOf<AiAssistantEvent?>(event) }
    LaunchedEffect(event) {
        if (event != null) lastEvent = event
    }
    val display = event ?: lastEvent
    val origin = TransformOrigin(0.88f, 0.06f)

    AnimatedVisibility(
        visible = event != null,
        enter = fadeIn(animationSpec = appleTween(220)) +
            scaleIn(
                initialScale = 0.90f,
                transformOrigin = origin,
                animationSpec = appleSpring()
            ),
        exit = fadeOut(animationSpec = appleTween(200)) +
            scaleOut(
                targetScale = 0.90f,
                transformOrigin = origin,
                animationSpec = appleTween(200)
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
                val brand = aiBrandThemeFor(display.source, display.sourceLabel)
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
                        .background(brand.tintWashBrush())
                        .border(
                            width = if (brand.isBranded) 1.3.dp else 0.65.dp,
                            brush = brand.borderBrush(),
                            shape = shape
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(brand.horizontalAccentBrush())
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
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
                                    text = if (isApproval) "等待处理" else "新通知",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xD9FFFFFF)
                                )
                            }
                            AiBrandBadgePill(
                                brand = brand,
                                compact = false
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
                    if (display.summary.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = display.summary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = Color(0xB3FFFFFF)
                        )
                    }

                    Spacer(Modifier.height(22.dp))
                    if (isApproval) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassActionPill(
                                text = "批准",
                                backgroundColor = AppleGreen,
                                textColor = Color(0xFF041C0A),
                                borderTopColor = Color(0x66FFFFFF),
                                onClick = { onDecide(display, "approve") }
                            )
                            GlassActionPill(
                                text = "拒绝",
                                backgroundColor = AppleRed,
                                textColor = Color.White,
                                borderTopColor = Color(0x55FFFFFF),
                                onClick = { onDecide(display, "deny") }
                            )
                            GlassActionPill(
                                text = "跳过",
                                backgroundColor = Color(0x1CFFFFFF),
                                textColor = Color(0xE6FFFFFF),
                                onClick = { onDecide(display, "skip") }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        val collapseShape = RoundedCornerShape(18.dp)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(collapseShape)
                                .background(Color(0x12FFFFFF))
                                .border(
                                    width = 0.5.dp,
                                    brush = Brush.verticalGradient(
                                        listOf(Color(0x28FFFFFF), Color(0x08FFFFFF))
                                    ),
                                    shape = collapseShape
                                )
                                .iosPressScale(onClick = onDismissToPill),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "收起至灵动岛",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xB3FFFFFF)
                            )
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassActionPill(
                                text = "收起",
                                backgroundColor = Color(0x14FFFFFF),
                                textColor = Color(0xB3FFFFFF),
                                onClick = onDismissToPill
                            )
                            GlassActionPill(
                                text = "已处理",
                                backgroundColor = Color(0x2EFFFFFF),
                                textColor = Color.White,
                                onClick = { onMarkHandled(display) }
                            )
                        }
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.GlassActionPill(
    text: String,
    backgroundColor: Color,
    textColor: Color,
    borderTopColor: Color = Color(0x33FFFFFF),
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .weight(1f)
            .height(40.dp)
            .clip(shape)
            .background(backgroundColor)
            .border(
                width = 0.5.dp,
                brush = Brush.verticalGradient(
                    listOf(borderTopColor, Color(0x0AFFFFFF))
                ),
                shape = shape
            )
            .iosPressScale(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor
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
    onDecide: (AiAssistantEvent, String) -> Unit,
    onDelete: (AiAssistantEvent) -> Unit,
    onClearAll: () -> Unit
) {
    val origin = TransformOrigin(0.88f, 0.06f)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = appleTween(220)) +
            scaleIn(
                initialScale = 0.94f,
                transformOrigin = origin,
                animationSpec = appleSpring()
            ),
        exit = fadeOut(animationSpec = appleTween(200)) +
            scaleOut(
                targetScale = 0.94f,
                transformOrigin = origin,
                animationSpec = appleTween(200)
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
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        events.forEach { item ->
                            key(item.id) {
                                AiNotificationRow(
                                    event = item,
                                    onAck = onAck,
                                    onDecide = onDecide,
                                    onDelete = onDelete
                                )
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
    onDecide: (AiAssistantEvent, String) -> Unit,
    onDelete: (AiAssistantEvent) -> Unit
) {
    val swipeOffset = remember(event.id) { Animatable(0f) }
    val swipeFade = remember(event.id) { Animatable(1f) }
    var isDragging by remember(event.id) { mutableStateOf(false) }
    var dragDeltaPx by remember(event.id) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val thresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    val currentEvent by rememberUpdatedState(event)
    val currentOnDelete by rememberUpdatedState(onDelete)

    val brand = aiBrandThemeFor(event.source, event.sourceLabel)
    val cardShape = RoundedCornerShape(18.dp)

    val visualOffsetX = if (isDragging) dragDeltaPx else swipeOffset.value
    val visualAlpha = if (isDragging) {
        (1f - (dragDeltaPx / (thresholdPx * 2.6f)).coerceIn(0f, 0.72f))
    } else {
        swipeFade.value
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .offset { IntOffset(visualOffsetX.roundToInt(), 0) }
            .graphicsLayer { alpha = visualAlpha }
            .clip(cardShape)
            .background(Color(0xAD1D1F25))
            .background(brand.tintWashBrush())
            .border(
                width = if (brand.isBranded) 1.2.dp else 0.6.dp,
                brush = brand.borderBrush(),
                shape = cardShape
            )
            .pointerInput(event.id) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        dragDeltaPx = swipeOffset.value
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragDeltaPx = (dragDeltaPx + dragAmount).coerceIn(-36f, 520f)
                    },
                    onDragEnd = {
                        val finalX = dragDeltaPx
                        isDragging = false
                        if (finalX >= thresholdPx) {
                            scope.launch {
                                swipeOffset.snapTo(finalX)
                                launch { swipeFade.animateTo(0f, appleTween(160)) }
                                swipeOffset.animateTo(finalX + 260f, appleTween(200))
                                currentOnDelete(currentEvent)
                            }
                        } else {
                            scope.launch {
                                swipeOffset.snapTo(finalX)
                                swipeOffset.animateTo(
                                    targetValue = 0f,
                                    animationSpec = appleSpring()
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
                                animationSpec = appleSpring()
                            )
                        }
                    }
                )
            }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(brand.verticalAccentBrush())
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (event.isApproval) AppleOrange else AppleGreen)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = event.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xF2FFFFFF),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                AiBrandBadgePill(
                    brand = brand,
                    compact = true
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
            if (!event.acked && event.isApproval) {
                GlassMiniPill(
                    text = "批准",
                    backgroundColor = AppleGreen,
                    textColor = Color(0xFF041C0A),
                    borderTopColor = Color(0x66FFFFFF),
                    horizontalPadding = 13.dp,
                    onClick = { onDecide(event, "approve") }
                )
                GlassMiniPill(
                    text = "拒绝",
                    backgroundColor = AppleRed,
                    textColor = Color.White,
                    borderTopColor = Color(0x55FFFFFF),
                    horizontalPadding = 13.dp,
                    onClick = { onDecide(event, "deny") }
                )
                GlassMiniPill(
                    text = "跳过",
                    horizontalPadding = 13.dp,
                    onClick = { onDecide(event, "skip") }
                )
            } else if (!event.acked) {
                GlassMiniPill(
                    text = "已处理",
                    onClick = { onAck(event) }
                )
            } else {
                val (badgeText, badgeColor) = when (event.decision.lowercase()) {
                    "approve" -> "✓ 已批准" to Color(0xCC30D158)
                    "deny" -> "✕ 已拒绝" to Color(0xCCFF453A)
                    "skip" -> "↷ 已跳过" to Color(0x99FFFFFF)
                    else -> "✓ 已完成" to Color(0x8030D158)
                }
                Text(
                    text = badgeText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            GlassMiniPill(
                text = "删除",
                horizontalPadding = if (!event.acked && event.isApproval) 12.dp else 16.dp,
                onClick = { onDelete(event) }
            )
        }
        }
    }
}

@Composable
private fun GlassMiniPill(
    text: String,
    backgroundColor: Color = Color(0x24FFFFFF),
    textColor: Color = Color(0xF0FFFFFF),
    borderTopColor: Color = Color(0x38FFFFFF),
    horizontalPadding: Dp = 16.dp,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(17.dp)
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(backgroundColor)
            .border(
                width = 0.5.dp,
                brush = Brush.verticalGradient(
                    listOf(borderTopColor, Color(0x0FFFFFFF))
                ),
                shape = shape
            )
            .iosPressScale(onClick = onClick)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor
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
