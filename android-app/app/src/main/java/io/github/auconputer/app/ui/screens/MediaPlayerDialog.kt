package io.github.auconputer.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import io.github.auconputer.app.R
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import kotlin.math.abs

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 内置液态玻璃音视频播放器
 * 支持：重力感应自动横竖屏、一键手动切换横屏/竖屏、横屏沉浸式全屏、左右滑动手势调节进度、倍速切换、长时间后台与锁屏播放
 */
@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerDialog(
    title: String,
    isVideo: Boolean,
    queueIndex: Int = 0,
    queueSize: Int = 1,
    resumedFromMs: Long = 0L,
    onPrev: () -> Unit = {},
    onNext: () -> Unit = {},
    onMinimizeToBackground: () -> Unit,
    onStopAndClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    var speed by remember { mutableFloatStateOf(1.0f) }
    val speeds = remember { listOf(1.0f, 1.25f, 1.5f, 2.0f) }
    var landscapeOverlayVisible by remember { mutableStateOf(true) }

    // 水平手势滑动调节进度状态
    var isGestureSeeking by remember { mutableStateOf(false) }
    var seekStartPosMs by remember { mutableLongStateOf(0L) }
    var seekTargetPosMs by remember { mutableLongStateOf(0L) }
    var seekDurationMs by remember { mutableLongStateOf(0L) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }

    // 打开播放器时允许跟随传感器自由横竖屏；关闭/切后台时恢复默认方向
    DisposableEffect(activity) {
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        onDispose {
            activity?.requestedOrientation = prevOrientation
            activity?.window?.let { win ->
                WindowCompat.getInsetsController(win, win.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val toggleOrientation: () -> Unit = {
        activity?.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    val playerView = remember {
        PlayerView(context).apply {
            useController = true
            controllerShowTimeoutMs = if (isVideo) 3500 else 0
            controllerHideOnTouch = isVideo
            setControllerVisibilityListener(
                PlayerView.ControllerVisibilityListener { visibility ->
                    landscapeOverlayVisible = (visibility == android.view.View.VISIBLE)
                }
            )
        }
    }

    DisposableEffect(Unit) {
        playerView.player = MediaPlaybackService.sharedPlayer
        onDispose {
            // 只解绑画面视图，绝不停止 ExoPlayer，确保后台与锁屏继续流畅播放
            playerView.player = null
        }
    }

    val gestureSeekModifier = Modifier.pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragStart = {
                val p = MediaPlaybackService.sharedPlayer ?: return@detectHorizontalDragGestures
                val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return@detectHorizontalDragGestures
                seekStartPosMs = p.currentPosition.coerceAtLeast(0L)
                seekTargetPosMs = seekStartPosMs
                seekDurationMs = dur
                dragAccumPx = 0f
                isGestureSeeking = true
            },
            onHorizontalDrag = { change, dragAmount ->
                if (!isGestureSeeking || seekDurationMs <= 0L) return@detectHorizontalDragGestures
                change.consume()
                dragAccumPx += dragAmount
                val widthPx = size.width.coerceAtLeast(1).toFloat()
                // 横向划满整个视频宽度最多映射 120 秒（短视频则按总时长比例），手感线性顺滑
                val fullSpanMs = minOf(seekDurationMs, 120_000L).coerceAtLeast(15_000L)
                val deltaMs = ((dragAccumPx / widthPx) * fullSpanMs).toLong()
                seekTargetPosMs = (seekStartPosMs + deltaMs).coerceIn(0L, seekDurationMs)
            },
            onDragEnd = {
                if (isGestureSeeking) {
                    MediaPlaybackService.sharedPlayer?.seekTo(seekTargetPosMs)
                    isGestureSeeking = false
                }
            },
            onDragCancel = {
                isGestureSeeking = false
            }
        )
    }

    @Composable
    fun GestureSeekHud(modifier: Modifier = Modifier) {
        AnimatedVisibility(
            visible = isGestureSeeking && seekDurationMs > 0L,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = modifier
        ) {
            val deltaSec = (seekTargetPosMs - seekStartPosMs) / 1000L
            val deltaLabel = when {
                deltaSec > 0 -> "+${deltaSec}s"
                deltaSec < 0 -> "-${abs(deltaSec)}s"
                else -> "0s"
            }
            val ratio = (seekTargetPosMs.toFloat() / seekDurationMs.toFloat()).coerceIn(0f, 1f)
            Column(
                modifier = Modifier
                    .widthIn(min = 190.dp, max = 250.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xD80A1224))
                    .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${MediaPlaybackService.formatTime(seekTargetPosMs)} / ${MediaPlaybackService.formatTime(seekDurationMs)}",
                    color = LiquidPalette.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "松手跳转 ($deltaLabel)",
                    color = LiquidPalette.FireflyTeal,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                LiquidProgressBar(progress = ratio)
            }
        }
    }

    Dialog(
        onDismissRequest = onMinimizeToBackground,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window

        // 横屏看视频时隐藏状态栏与导航栏，进入沉浸式全屏；竖屏时恢复显示
        LaunchedEffect(isLandscape, isVideo, dialogWindow) {
            val hideBars = isVideo && isLandscape
            listOfNotNull(dialogWindow, activity?.window).forEach { win ->
                val controller = WindowCompat.getInsetsController(win, win.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (hideBars) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        if (isVideo && isLandscape) {
            // 横屏沉浸式全屏视频模式
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .then(gestureSeekModifier)
            ) {
                AndroidView(
                    factory = { playerView },
                    update = { view ->
                        if (view.player == null) {
                            view.player = MediaPlaybackService.sharedPlayer
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                GestureSeekHud(modifier = Modifier.align(Alignment.Center))

                // 顶部轻量悬浮操作栏（与底部 ExoPlayer 进度条同步显隐）
                AnimatedVisibility(
                    visible = landscapeOverlayVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xCC050914), Color(0x00050914))
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                color = LiquidPalette.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val queueTip = if (queueSize > 1) " · 第 ${queueIndex + 1}/$queueSize 项" else ""
                            val resumeTip = if (resumedFromMs > 3_000L) " · 续播 ${MediaPlaybackService.formatTime(resumedFromMs)}" else ""
                            Text(
                                text = "左右滑动调进度$queueTip$resumeTip",
                                color = LiquidPalette.FireflyTeal,
                                fontSize = 11.sp
                            )
                        }

                        if (queueSize > 1) {
                            IconButton(onClick = onPrev) {
                                Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一集", tint = LiquidPalette.TextPrimary)
                            }
                            IconButton(onClick = onNext) {
                                Icon(Icons.Rounded.SkipNext, contentDescription = "下一集", tint = LiquidPalette.TextPrimary)
                            }
                        }

                        LiquidGlassButton(
                            text = "${speed}x",
                            icon = Icons.Rounded.Speed,
                            accentStart = Color(0xFF334155),
                            accentEnd = Color(0xFF475569),
                            onClick = {
                                val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                                speed = next
                                MediaPlaybackService.sharedPlayer?.setPlaybackSpeed(next)
                            }
                        )

                        LiquidGlassButton(
                            text = "竖屏",
                            icon = Icons.Rounded.FullscreenExit,
                            accentStart = Color(0xFF1E3A5F),
                            accentEnd = Color(0xFF2563EB),
                            onClick = toggleOrientation
                        )

                        LiquidGlassButton(
                            text = "后台",
                            icon = Icons.Rounded.Headphones,
                            accentStart = Color(0xFF0EA5E9),
                            accentEnd = LiquidPalette.FireflyTeal,
                            onClick = onMinimizeToBackground
                        )

                        IconButton(onClick = onStopAndClose) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "停止并关闭",
                                tint = LiquidPalette.TextPrimary
                            )
                        }
                    }
                }
            }
        } else {
            // 竖屏视频 / 竖屏与横屏音频模式
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF0050914))
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val queueTip = if (queueSize > 1) " (${queueIndex + 1}/$queueSize)" else ""
                            val resumeTip = if (resumedFromMs > 3_000L) " · 续播 ${MediaPlaybackService.formatTime(resumedFromMs)}" else ""
                            Text(
                                text = if (isVideo) "🎬 在线视频$queueTip$resumeTip" else "🎵 在线音频$queueTip$resumeTip",
                                color = LiquidPalette.FireflyTeal,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = title,
                                color = LiquidPalette.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = toggleOrientation) {
                            Icon(
                                imageVector = if (isLandscape) Icons.Rounded.FullscreenExit else Icons.Rounded.ScreenRotation,
                                contentDescription = if (isLandscape) "切换竖屏" else "切换横屏",
                                tint = LiquidPalette.FireflyTeal
                            )
                        }
                        IconButton(onClick = onStopAndClose) {
                            Icon(Icons.Rounded.Close, contentDescription = "停止并关闭", tint = LiquidPalette.TextPrimary)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    if (!isVideo && isLandscape) {
                        // 横屏音频：左右分栏布局，防溢出
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_launcher_foreground_img),
                                    contentDescription = "cover",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(124.dp)
                                        .clip(CircleShape)
                                        .border(2.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.8f), CircleShape)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(100.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.Black)
                                        .then(gestureSeekModifier)
                                ) {
                                    AndroidView(
                                        factory = { playerView },
                                        update = { view ->
                                            if (view.player == null) {
                                                view.player = MediaPlaybackService.sharedPlayer
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    GestureSeekHud(modifier = Modifier.align(Alignment.Center))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    LiquidGlassButton(
                                        text = "${speed}x",
                                        icon = Icons.Rounded.Speed,
                                        accentStart = Color(0xFF334155),
                                        accentEnd = Color(0xFF475569),
                                        modifier = Modifier.weight(0.8f),
                                        onClick = {
                                            val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                                            speed = next
                                            MediaPlaybackService.sharedPlayer?.setPlaybackSpeed(next)
                                        }
                                    )
                                    LiquidGlassButton(
                                        text = "竖屏",
                                        icon = Icons.Rounded.FullscreenExit,
                                        accentStart = Color(0xFF1E3A5F),
                                        accentEnd = Color(0xFF2563EB),
                                        modifier = Modifier.weight(0.9f),
                                        onClick = toggleOrientation
                                    )
                                    LiquidGlassButton(
                                        text = "后台播放",
                                        icon = Icons.Rounded.Headphones,
                                        accentStart = Color(0xFF0EA5E9),
                                        accentEnd = LiquidPalette.FireflyTeal,
                                        modifier = Modifier.weight(1.2f),
                                        onClick = onMinimizeToBackground
                                    )
                                }
                            }
                        }
                    } else {
                        // 竖屏视频 或 竖屏音频
                        if (!isVideo) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_launcher_foreground_img),
                                    contentDescription = "cover",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(150.dp)
                                        .clip(CircleShape)
                                        .border(2.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.8f), CircleShape)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isVideo) Modifier.aspectRatio(16f / 9f)
                                    else Modifier.height(110.dp)
                                )
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.Black)
                                .then(gestureSeekModifier)
                        ) {
                            AndroidView(
                                factory = { playerView },
                                update = { view ->
                                    if (view.player == null) {
                                        view.player = MediaPlaybackService.sharedPlayer
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            GestureSeekHud(modifier = Modifier.align(Alignment.Center))
                        }

                        if (queueSize > 1) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LiquidGlassButton(
                                    text = "上一集",
                                    icon = Icons.Rounded.SkipPrevious,
                                    accentStart = Color(0xFF1E293B),
                                    accentEnd = Color(0xFF334155),
                                    modifier = Modifier.weight(1f),
                                    onClick = onPrev
                                )
                                LiquidGlassButton(
                                    text = "下一集 (${queueIndex + 1}/$queueSize)",
                                    icon = Icons.Rounded.SkipNext,
                                    accentStart = Color(0xFF1E293B),
                                    accentEnd = Color(0xFF334155),
                                    modifier = Modifier.weight(1f),
                                    onClick = onNext
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidGlassButton(
                                text = "${speed}x",
                                icon = Icons.Rounded.Speed,
                                accentStart = Color(0xFF334155),
                                accentEnd = Color(0xFF475569),
                                modifier = Modifier.weight(0.85f),
                                onClick = {
                                    val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                                    speed = next
                                    MediaPlaybackService.sharedPlayer?.setPlaybackSpeed(next)
                                }
                            )
                            LiquidGlassButton(
                                text = "横屏",
                                icon = Icons.Rounded.Fullscreen,
                                accentStart = Color(0xFF1E3A5F),
                                accentEnd = Color(0xFF2563EB),
                                modifier = Modifier.weight(0.95f),
                                onClick = toggleOrientation
                            )
                            LiquidGlassButton(
                                text = "后台播放",
                                icon = Icons.Rounded.Headphones,
                                accentStart = Color(0xFF0EA5E9),
                                accentEnd = LiquidPalette.FireflyTeal,
                                modifier = Modifier.weight(1.25f),
                                onClick = onMinimizeToBackground
                            )
                        }
                    }
                }
            }
        }
    }
}
