package io.github.auconputer.app.ui.screens

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import io.github.auconputer.app.ui.glass.iosBouncySpring
import io.github.auconputer.app.ui.glass.predictiveBackGraphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun playbackFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

@Composable
internal fun PlayerSeekTrack(fraction: Float, height: Dp, background: Color, fill: Color) {
    Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(background)) {
        Box(Modifier.fillMaxWidth(fraction).height(height).clip(CircleShape).background(fill))
    }
}

@Composable
internal fun PlayPauseIcon(playing: Boolean, tint: Color, modifier: Modifier) {
    Icon(
        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
        if (playing) "暂停" else "播放", modifier, tint
    )
}

@Composable
internal fun Modifier.playerTap(onClick: () -> Unit = {}): Modifier =
    clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)

@Composable
internal fun Modifier.playerBackGesture(enabled: Boolean, maxCornerDp: Float, onBack: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var edge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    PredictiveBackHandler(enabled = enabled) { events ->
        try {
            events.collect { event ->
                edge = event.swipeEdge
                progress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            onBack()
        } catch (_: CancellationException) {
            scope.launch { progress.animateTo(0f, animationSpec = iosBouncySpring()) }
        }
    }
    return playerTap().predictiveBackGraphicsLayer(progress.value, edge, maxCornerDp)
}
