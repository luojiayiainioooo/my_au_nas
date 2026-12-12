package io.github.auconputer.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

enum class ChibiPetState(val fileName: String) {
    IDLE("idle.png"),
    WAVE("wave.png"),
    SMILE("smile.png"),
    TILT("tilt.png"),
    WATER("water.png"),
    AI_ALERT("alert.png")
}

@Composable
fun HubChibiPetStage(
    skin: String,
    scale: Float,
    remindTriggerTick: Int,
    aiAlertTriggerTick: Int,
    onPetTapped: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var state by remember { mutableStateOf(ChibiPetState.IDLE) }
    var nonce by remember { mutableStateOf(0) }
    val bounce = remember { Animatable(1f) }

    val basePackDir = remember(context) { File(context.filesDir, "hub_clock_pet/chibi_pack") }
    val safeSkin = remember(skin) {
        if (skin in setOf("classic", "jk", "summer")) skin else "classic"
    }
    val packDir = remember(safeSkin) { File(basePackDir, safeSkin) }
    val bitmaps = remember(safeSkin) { mutableStateOf<Map<ChibiPetState, ImageBitmap>>(emptyMap()) }

    LaunchedEffect(safeSkin) {
        val loaded = withContext(Dispatchers.IO) {
            val map = mutableMapOf<ChibiPetState, ImageBitmap>()
            val baseCanon = runCatching { basePackDir.canonicalPath }.getOrNull() ?: return@withContext emptyMap()
            val dirCanon = runCatching { packDir.canonicalPath }.getOrNull() ?: return@withContext emptyMap()
            if (!dirCanon.startsWith(baseCanon + File.separator)) return@withContext emptyMap()
            ChibiPetState.values().forEach { s ->
                val f = File(packDir, s.fileName)
                val fCanon = runCatching { f.canonicalPath }.getOrNull()
                if (f.isFile && fCanon != null && fCanon.startsWith(dirCanon + File.separator)) {
                    runCatching { BitmapFactory.decodeFile(f.absolutePath) }
                        .getOrNull()
                        ?.let { map[s] = it.asImageBitmap() }
                }
            }
            map.toMap()
        }
        val idle = loaded[ChibiPetState.IDLE]
        bitmaps.value = if (idle != null) {
            ChibiPetState.values().associateWith { s -> loaded[s] ?: idle }
        } else {
            emptyMap()
        }
    }

    fun triggerBounce(peak: Float = 1.07f) {
        scope.launch {
            bounce.animateTo(
                targetValue = peak,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = 380f)
            )
            bounce.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = 380f)
            )
        }
    }

    var lastRemind by remember { mutableStateOf(remindTriggerTick) }
    LaunchedEffect(remindTriggerTick) {
        if (remindTriggerTick != lastRemind) {
            lastRemind = remindTriggerTick
            if (remindTriggerTick > 0) {
                state = ChibiPetState.WATER
                nonce += 1
            }
        }
    }

    var lastAiAlert by remember { mutableStateOf(aiAlertTriggerTick) }
    LaunchedEffect(aiAlertTriggerTick) {
        if (aiAlertTriggerTick != lastAiAlert) {
            lastAiAlert = aiAlertTriggerTick
            if (aiAlertTriggerTick > 0) {
                state = ChibiPetState.AI_ALERT
                nonce += 1
                triggerBounce(1.09f)
            }
        }
    }

    LaunchedEffect(state, nonce) {
        when (state) {
            ChibiPetState.IDLE -> {
                delay(Random.nextLong(3500L, 6001L))
                state = if (Random.nextBoolean()) ChibiPetState.SMILE else ChibiPetState.TILT
                nonce += 1
            }
            ChibiPetState.SMILE, ChibiPetState.TILT, ChibiPetState.WAVE -> {
                delay(2800L)
                state = ChibiPetState.IDLE
                nonce += 1
            }
            ChibiPetState.WATER -> {
                delay(12000L)
                state = ChibiPetState.IDLE
                nonce += 1
            }
            ChibiPetState.AI_ALERT -> {
                delay(5000L)
                state = ChibiPetState.IDLE
                nonce += 1
            }
        }
    }

    val infinite = rememberInfiniteTransition(label = "chibiPetMotion")

    val breath: State<Float> = infinite.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "chibiBreath"
    )

    val wave: State<Float> = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "chibiWave"
    )

    val particle: State<Float> = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 11000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "chibiParticles"
    )

    val breathAmpPx = with(density) { 3.dp.toPx() }
    val shakeAmpPx = with(density) { 2.dp.toPx() }
    val boxSize = (200f * scale.coerceIn(0.3f, 3f)).dp
    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(boxSize)
            .clickable(
                interactionSource = interaction,
                indication = null
            ) {
                onPetTapped()
                state = if (Random.nextBoolean()) ChibiPetState.WAVE else ChibiPetState.SMILE
                nonce += 1
                triggerBounce()
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawMintFireflies(particle.value)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val b = breath.value
                    val wv = wave.value
                    translationY = b * breathAmpPx
                    translationX = when (state) {
                        ChibiPetState.WATER -> (wv * 2f - 1f) * shakeAmpPx
                        else -> 0f
                    }
                    rotationZ = when (state) {
                        ChibiPetState.WAVE -> (wv * 2f - 1f) * 8f
                        ChibiPetState.TILT -> 11f
                        ChibiPetState.WATER -> (wv * 2f - 1f) * 3.5f
                        else -> 0f
                    }
                    val sc = bounce.value
                    scaleX = sc
                    scaleY = sc
                    transformOrigin = TransformOrigin(0.5f, 0.86f)
                }
        ) {
            Crossfade(
                targetState = state,
                animationSpec = tween(durationMillis = 220),
                label = "chibiPetStateCrossfade"
            ) { s ->
                val bmp = bitmaps.value[s]
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ChibiFireflyCanvas(
                        state = s,
                        wavePhase = wave,
                        breathe = breath,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawMintFireflies(progress: Float) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val base = Color(0xFF2DD4BF)
    repeat(6) { i ->
        val phase = (progress + i * 0.167f + 0.04f) % 1f
        val angle = phase * (2f * PI.toFloat())
        val swayX = sin(angle * 1.35f + i * 1.7f)
        val x = w * 0.5f + swayX * w * 0.34f
        val y = h * 0.82f - phase * h * 0.62f
        val flick = (sin(angle * 2.1f + i * 0.9f) + 1f) * 0.5f
        val alpha = 0.25f + flick * 0.45f
        val radius = w * (0.010f + (i % 3) * 0.0045f)
        drawCircle(
            color = base.copy(alpha = alpha * 0.24f),
            radius = radius * 4.4f,
            center = Offset(x, y)
        )
        drawCircle(
            color = base.copy(alpha = alpha * 0.65f),
            radius = radius * 1.7f,
            center = Offset(x, y)
        )
        drawCircle(
            color = base.copy(alpha = alpha),
            radius = radius,
            center = Offset(x, y)
        )
        drawCircle(
            color = Color.White.copy(alpha = alpha * 0.6f),
            radius = radius * 0.34f,
            center = Offset(x, y)
        )
    }
}

@Composable
private fun ChibiFireflyCanvas(
    state: ChibiPetState,
    wavePhase: State<Float>,
    breathe: State<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val unit = if (w < h) w else h
        val cx = w * 0.5f
        val cy = h * 0.56f
        val headR = unit * 0.26f
        val b = breathe.value

        drawCircle(
            color = Color(0x2E2DD4BF),
            radius = headR * 2.15f + b * unit * 0.012f,
            center = Offset(cx, cy - headR * 0.15f)
        )

        drawRoundRect(
            color = Color(0xFF232833),
            topLeft = Offset(cx - headR * 0.8f, cy + headR * 0.58f),
            size = Size(headR * 1.6f, headR * 1.32f),
            cornerRadius = CornerRadius(headR * 0.7f, headR * 0.62f)
        )

        drawRoundRect(
            color = Color(0xFF2DD4BF).copy(alpha = 0.55f),
            topLeft = Offset(cx - headR * 0.34f, cy + headR * 0.55f),
            size = Size(headR * 0.68f, headR * 0.14f),
            cornerRadius = CornerRadius(headR * 0.07f)
        )
        drawCircle(
            color = Color(0xFF6FE7DB),
            radius = headR * 0.09f,
            center = Offset(cx, cy + headR * 0.74f)
        )

        val earShift = headR * 0.6f
        val leftEar = Path().apply {
            moveTo(cx - earShift - headR * 0.2f, cy - headR * 0.22f)
            lineTo(cx - earShift - headR * 0.12f, cy - headR * 1.32f)
            lineTo(cx - earShift + headR * 0.34f, cy - headR * 0.6f)
            close()
        }
        val rightEar = Path().apply {
            moveTo(cx + earShift + headR * 0.2f, cy - headR * 0.22f)
            lineTo(cx + earShift + headR * 0.12f, cy - headR * 1.32f)
            lineTo(cx + earShift - headR * 0.34f, cy - headR * 0.6f)
            close()
        }
        drawPath(leftEar, Color(0xFFE7F0F8))
        drawPath(rightEar, Color(0xFFE7F0F8))

        val leftInner = Path().apply {
            moveTo(cx - earShift - headR * 0.08f, cy - headR * 0.36f)
            lineTo(cx - earShift - headR * 0.02f, cy - headR * 1.08f)
            lineTo(cx - earShift + headR * 0.22f, cy - headR * 0.62f)
            close()
        }
        val rightInner = Path().apply {
            moveTo(cx + earShift + headR * 0.08f, cy - headR * 0.36f)
            lineTo(cx + earShift + headR * 0.02f, cy - headR * 1.08f)
            lineTo(cx + earShift - headR * 0.22f, cy - headR * 0.62f)
            close()
        }
        drawPath(leftInner, Color(0xFFB9E9E4))
        drawPath(rightInner, Color(0xFFB9E9E4))

        drawOval(
            color = Color(0xFFECF5FB),
            topLeft = Offset(cx - headR, cy - headR * 0.96f),
            size = Size(headR * 2f, headR * 1.92f)
        )

        drawArc(
            color = Color(0xFFD3E2EC),
            startAngle = 178f,
            sweepAngle = 184f,
            useCenter = false,
            topLeft = Offset(cx - headR * 0.96f, cy - headR * 0.94f),
            size = Size(headR * 1.92f, headR * 1.62f),
            style = Stroke(width = headR * 0.32f, cap = StrokeCap.Round)
        )

        drawArc(
            color = Color(0xFF2DD4BF).copy(alpha = 0.6f),
            startAngle = 208f,
            sweepAngle = 124f,
            useCenter = false,
            topLeft = Offset(cx - headR * 0.95f, cy - headR * 0.88f),
            size = Size(headR * 1.9f, headR * 1.34f),
            style = Stroke(width = headR * 0.12f, cap = StrokeCap.Round)
        )
        drawCircle(
            color = Color(0xFF2DD4BF).copy(alpha = 0.86f),
            radius = headR * 0.12f,
            center = Offset(cx - headR * 0.92f, cy - headR * 0.42f)
        )
        drawCircle(
            color = Color(0xFF6FE7DB),
            radius = headR * 0.06f,
            center = Offset(cx - headR * 0.92f, cy - headR * 0.42f)
        )

        val eyeY = cy + headR * 0.16f
        val eyeDx = headR * 0.44f
        val eyeRx = headR * 0.16f
        val eyeRy = headR * 0.21f
        val ink = Color(0xFF25324A)
        val iris = Color(0xFF2DD4BF)

        fun drawOpenEye(ex: Float) {
            drawOval(
                color = ink,
                topLeft = Offset(ex - eyeRx, eyeY - eyeRy),
                size = Size(eyeRx * 2f, eyeRy * 2f)
            )
            drawOval(
                color = iris.copy(alpha = 0.9f),
                topLeft = Offset(ex - eyeRx * 0.66f, eyeY - eyeRy * 0.6f),
                size = Size(eyeRx * 1.32f, eyeRy * 1.34f)
            )
            drawCircle(
                color = Color.White,
                radius = eyeRx * 0.32f,
                center = Offset(ex - eyeRx * 0.28f, eyeY - eyeRy * 0.46f)
            )
        }

        fun drawSmileEye(ex: Float) {
            drawArc(
                color = ink,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(ex - eyeRx * 1.25f, eyeY - eyeRy * 0.85f),
                size = Size(eyeRx * 2.5f, eyeRy * 1.9f),
                style = Stroke(width = headR * 0.086f, cap = StrokeCap.Round)
            )
        }

        when (state) {
            ChibiPetState.IDLE, ChibiPetState.WATER, ChibiPetState.AI_ALERT -> {
                drawOpenEye(cx - eyeDx)
                drawOpenEye(cx + eyeDx)
            }
            ChibiPetState.WAVE, ChibiPetState.SMILE -> {
                drawSmileEye(cx - eyeDx)
                drawSmileEye(cx + eyeDx)
            }
            ChibiPetState.TILT -> {
                drawOpenEye(cx - eyeDx)
                drawSmileEye(cx + eyeDx)
            }
        }

        val mouthY = eyeY + headR * 0.44f
        if (state == ChibiPetState.WAVE || state == ChibiPetState.AI_ALERT) {
            drawCircle(
                color = Color(0xFFB45A6A),
                radius = headR * 0.11f,
                center = Offset(cx, mouthY + headR * 0.02f)
            )
        } else {
            drawArc(
                color = Color(0xFF8A97AB),
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(cx - headR * 0.16f, mouthY - headR * 0.1f),
                size = Size(headR * 0.32f, headR * 0.24f),
                style = Stroke(width = headR * 0.05f, cap = StrokeCap.Round)
            )
        }

        val blushColor = Color(0x38FF9AA6)
        val blushW = headR * 0.3f
        val blushH = headR * 0.16f
        drawOval(
            color = blushColor,
            topLeft = Offset(cx - eyeDx - eyeRx - headR * 0.05f, eyeY + headR * 0.3f),
            size = Size(blushW, blushH)
        )
        drawOval(
            color = blushColor,
            topLeft = Offset(cx + eyeDx - eyeRx + headR * 0.25f, eyeY + headR * 0.3f),
            size = Size(blushW, blushH)
        )

        if (state == ChibiPetState.WATER) {
            val cupCx = cx + headR * 1.05f
            val cupCy = cy + headR * 1.0f
            val cupW = headR * 0.6f
            val cupH = headR * 0.75f
            drawRoundRect(
                color = Color.White.copy(alpha = 0.35f),
                topLeft = Offset(cupCx - cupW * 0.5f, cupCy - cupH * 0.5f),
                size = Size(cupW, cupH),
                cornerRadius = CornerRadius(headR * 0.12f),
                style = Stroke(width = headR * 0.06f)
            )
            drawRoundRect(
                color = Color(0xFF7FE5DC).copy(alpha = 0.72f),
                topLeft = Offset(cupCx - cupW * 0.42f, cupCy + cupH * 0.02f),
                size = Size(cupW * 0.84f, cupH * 0.36f),
                cornerRadius = CornerRadius(headR * 0.06f)
            )
            val wob = sin(wavePhase.value * 6.28f) * 0.5f + 0.5f
            drawCircle(
                color = Color(0xFFB7F4EE).copy(alpha = 0.6f + 0.25f * wob),
                radius = headR * 0.07f,
                center = Offset(cupCx - headR * 0.12f, cupCy - headR * 0.7f - wob * headR * 0.1f)
            )
            drawCircle(
                color = Color(0xFFB7F4EE).copy(alpha = 0.5f),
                radius = headR * 0.05f,
                center = Offset(cupCx + headR * 0.08f, cupCy - headR * 0.55f - wob * headR * 0.08f)
            )
        }

        if (state == ChibiPetState.AI_ALERT) {
            val bounceT = sin(wavePhase.value * 6.28f) * 0.5f + 0.5f
            val bangCx = cx + headR * 1.15f
            val bangCy = cy - headR * 1.1f - bounceT * headR * 0.12f
            drawCircle(
                color = Color(0xFFFF9F0A).copy(alpha = 0.22f),
                radius = headR * 0.46f,
                center = Offset(bangCx, bangCy)
            )
            drawCircle(
                color = Color(0xFFFF9F0A),
                radius = headR * 0.3f,
                center = Offset(bangCx, bangCy)
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(bangCx - headR * 0.05f, bangCy - headR * 0.17f),
                size = Size(headR * 0.1f, headR * 0.2f),
                cornerRadius = CornerRadius(headR * 0.05f)
            )
            drawCircle(
                color = Color.White,
                radius = headR * 0.05f,
                center = Offset(bangCx, bangCy + headR * 0.13f)
            )
        }
    }
}
