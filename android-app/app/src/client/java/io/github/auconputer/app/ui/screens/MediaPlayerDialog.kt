package io.github.auconputer.app.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.auconputer.app.R
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.NasFileItem
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.MediaQueueItem
import io.github.auconputer.app.ui.PiPController
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleEaseOut
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.iosBouncySpring
import io.github.auconputer.app.ui.glass.iosPressScale
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import io.github.auconputer.app.ui.glass.predictiveBackGraphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 匹配到的同目录外挂字幕元信息
 */
data class MatchedSubtitleItem(
    val file: NasFileItem,
    val label: String,
    val mimeType: String,
    val language: String?
)

/**
 * 从同目录文件列表中自动匹配外挂字幕（.srt / .ass / .ssa / .vtt）
 * 规则：去后缀精确匹配优先，其次前缀包含匹配
 */
fun matchSiblingSubtitles(
    videoFileName: String,
    siblingFiles: List<NasFileItem>
): List<MatchedSubtitleItem> {
    if (videoFileName.isBlank() || siblingFiles.isEmpty()) return emptyList()
    val videoBase = videoFileName.substringBeforeLast('.').trim()
    if (videoBase.isBlank()) return emptyList()

    data class ScoredSub(val score: Int, val item: MatchedSubtitleItem)

    val matched = mutableListOf<ScoredSub>()
    for (item in siblingFiles) {
        if (item.isDir) continue
        val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mimeType = when (ext) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt" -> MimeTypes.TEXT_VTT
            else -> continue
        }
        val subBase = item.name.substringBeforeLast('.').trim()
        if (subBase.isBlank()) continue

        val score = when {
            subBase.equals(videoBase, ignoreCase = true) -> 0
            subBase.startsWith(videoBase, ignoreCase = true) -> 1
            subBase.contains(videoBase, ignoreCase = true) -> 2
            subBase.length >= 4 && videoBase.startsWith(subBase, ignoreCase = true) -> 3
            else -> continue
        }

        val suffixHint = if (subBase.length > videoBase.length && subBase.startsWith(videoBase, ignoreCase = true)) {
            subBase.substring(videoBase.length).trim('.', '-', '_', ' ')
        } else {
            ""
        }
        val lang = inferSubtitleLanguage(suffixHint)
        val label = if (suffixHint.isNotBlank()) {
            "$suffixHint (${ext.uppercase(Locale.ROOT)})"
        } else {
            item.name
        }
        matched += ScoredSub(
            score = score,
            item = MatchedSubtitleItem(
                file = item,
                label = label,
                mimeType = mimeType,
                language = lang
            )
        )
    }
    return matched.sortedWith(compareBy<ScoredSub> { it.score }.thenBy { it.item.file.name }).map { it.item }
}

private fun inferSubtitleLanguage(hint: String): String? {
    val l = hint.lowercase(Locale.ROOT)
    return when {
        l.contains("chs") || l.contains("sc") || l.contains("zh") || l.contains("cn") || l.contains("简") -> "zh-CN"
        l.contains("cht") || l.contains("tc") || l.contains("tw") || l.contains("hk") || l.contains("繁") -> "zh-TW"
        l.contains("eng") || l == "en" -> "en"
        l.contains("jpn") || l.contains("jap") || l == "ja" || l.contains("日") -> "ja"
        else -> null
    }
}

private enum class VideoResizeOption(val resizeMode: Int, val label: String) {
    FIT(AspectRatioFrameLayout.RESIZE_MODE_FIT, "适应"),
    ZOOM(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "铺满"),
    FILL(AspectRatioFrameLayout.RESIZE_MODE_FILL, "拉伸")
}

private enum class VideoDragMode {
    NONE,
    SEEK,
    BRIGHTNESS,
    VOLUME,
    IGNORED
}

private data class ActiveTextTrack(
    val trackGroup: TrackGroup,
    val trackIndex: Int,
    val label: String
)

private fun joinRemotePath(dirPath: String, fileName: String): String {
    val cleanDir = dirPath.trim().ifBlank { "/" }
    return if (cleanDir == "/") "/$fileName" else "${cleanDir.trimEnd('/')}/$fileName"
}

private fun formatFileSizeCompact(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

/**
 * 内置液态玻璃音视频播放器（Phase 3 完整增强版）
 * 支持：黄金观影手势（左亮/右音/中进/单击显隐/双击播停/长按 2.0x）、锁屏防误触、画面比例切换、
 * 同目录外挂字幕自动挂载与实时切换、选集抽屉、StudyWorkspaceStore 续播记忆、系统 PiP 与后台听课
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
    onStopAndClose: () -> Unit,
    remotePath: String = "",
    siblingFiles: List<NasFileItem> = emptyList(),
    currentDirPath: String = "",
    onResolveUrl: (suspend (NasFileItem) -> String?)? = null,
    onSelectEpisode: ((NasFileItem) -> Unit)? = null,
    onSwitchBackgroundAudio: ((MediaQueueItem) -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val serviceState by MediaPlaybackService.uiState.collectAsState()
    val isInPipMode by PiPController.isInPipMode.collectAsState()
    val scope = rememberCoroutineScope()

    val studyStore = remember(context) { StudyWorkspaceStore.get(context) }
    val extrasStore = remember(context) { NasExtrasStore(context) }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val maxMusicVolume = remember(audioManager) {
        audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
    }

    val activeTitle = serviceState.title.ifBlank { title }
    val activeRemotePath = remember(remotePath, serviceState.remotePath, activeTitle) {
        remotePath.ifBlank { serviceState.remotePath }.ifBlank { activeTitle }
    }
    val resolvedDirPath = remember(currentDirPath, activeRemotePath) {
        currentDirPath.ifBlank {
            val slash = activeRemotePath.lastIndexOf('/')
            if (slash > 0) activeRemotePath.substring(0, slash) else if (slash == 0) "/" else ""
        }
    }

    val videoEpisodes = remember(siblingFiles) {
        siblingFiles.filter { !it.isDir && detectPreviewKind(it.name) == PreviewKind.VIDEO }
    }
    val matchedSubtitles = remember(activeTitle, siblingFiles, isVideo) {
        if (isVideo) matchSiblingSubtitles(activeTitle, siblingFiles) else emptyList()
    }

    // 播放速率与画面比例
    var basePlaybackSpeed by remember { mutableFloatStateOf(1.0f) }
    val speeds = remember { listOf(1.0f, 1.25f, 1.5f, 2.0f) }
    var isSpeedBoostActive by remember { mutableStateOf(false) }
    var resizeOption by remember { mutableStateOf(VideoResizeOption.FIT) }

    // 控制栏、锁屏与选集抽屉状态
    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var lockedUnlockHintTick by remember { mutableIntStateOf(0) }
    var showEpisodeDrawer by remember { mutableStateOf(false) }

    // 实时播放进度与音轨/字幕信息（由 ExoPlayer Listener 驱动，确保与控制条 100% 同步）
    var livePlaying by remember { mutableStateOf(serviceState.isPlaying) }
    var liveBuffering by remember { mutableStateOf(false) }
    var showBufferingSpinner by remember { mutableStateOf(false) }
    var livePositionMs by remember { mutableLongStateOf(serviceState.positionMs) }
    var liveDurationMs by remember { mutableLongStateOf(serviceState.durationMs) }
    var seekLockUntilMs by remember { mutableLongStateOf(0L) }
    var availableTextTracks by remember { mutableStateOf<List<ActiveTextTrack>>(emptyList()) }
    var selectedSubtitleIdx by remember { mutableIntStateOf(0) } // -1 表示关闭

    // 手势 HUD 状态
    var isGestureSeeking by remember { mutableStateOf(false) }
    var seekStartPosMs by remember { mutableLongStateOf(0L) }
    var seekTargetPosMs by remember { mutableLongStateOf(0L) }
    var seekDurationMs by remember { mutableLongStateOf(0L) }

    var isGestureBrightness by remember { mutableStateOf(false) }
    var brightnessHudRatio by remember { mutableFloatStateOf(0.5f) }

    var isGestureVolume by remember { mutableStateOf(false) }
    var volumeHudPercent by remember { mutableIntStateOf(50) }

    var doubleTapFeedbackText by remember { mutableStateOf<String?>(null) }
    var doubleTapFeedbackSeq by remember { mutableIntStateOf(0) }

    var toastHintText by remember { mutableStateOf<String?>(null) }
    var toastHintSeq by remember { mutableIntStateOf(0) }

    val showHint: (String) -> Unit = { msg ->
        toastHintText = msg
        toastHintSeq++
    }
    val canCopyTitle = activeRemotePath.isNotBlank() && !studyStore.isPathProtected(activeRemotePath)
    val copyCurrentFileName: () -> Unit = {
        if (canCopyTitle) {
            val rawName = activeRemotePath.substringAfterLast('/').ifBlank { activeTitle }
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("filename", rawName))
            }
            showHint("已复制文件名")
            Toast.makeText(context, "已复制: $rawName", Toast.LENGTH_SHORT).show()
        }
    }
    val commitVideoSeek: (Long) -> Unit = { targetMs ->
        val sp = MediaPlaybackService.sharedPlayer
        if (sp != null && !sp.isCurrentMediaItemSeekable && sp.duration <= 0L) {
            showHint("该视频文件缺少时间索引，暂不支持拖动进度")
        } else {
            runCatching { sp?.seekTo(targetMs) }
            livePositionMs = targetMs
            seekLockUntilMs = System.currentTimeMillis() + 900L
        }
    }

    LaunchedEffect(toastHintSeq) {
        if (toastHintSeq > 0) {
            delay(2200L)
            toastHintText = null
        }
    }

    // 缓冲防抖：只有持续缓冲超过 800ms 才显示转圈，避免正常起播/切帧时闪现
    LaunchedEffect(liveBuffering) {
        if (liveBuffering) {
            delay(800L)
            showBufferingSpinner = true
        } else {
            showBufferingSpinner = false
        }
    }

    LaunchedEffect(doubleTapFeedbackSeq) {
        if (doubleTapFeedbackSeq > 0) {
            delay(750L)
            doubleTapFeedbackText = null
        }
    }

    // 同步通知 PiP 控制器当前是否允许切后台自动进入画中画
    LaunchedEffect(isVideo, livePlaying, serviceState.isPlaying) {
        PiPController.canAutoEnterPip = isVideo && (livePlaying || serviceState.isPlaying)
    }

    DisposableEffect(Unit) {
        onDispose {
            PiPController.canAutoEnterPip = false
        }
    }

    val dialogView = LocalView.current
    val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window

    // 进入 PiP 模式时立即清除窗口亮度覆写，避免小窗期亮度残留
    LaunchedEffect(isInPipMode, activity) {
        if (isInPipMode) {
            runCatching {
                activity?.window?.let { win ->
                    val lp = win.attributes
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    win.attributes = lp
                }
            }
        }
    }

    // 记录并还原窗口亮度，退出播放器后固定恢复系统默认亮度策略 (-1f)
    DisposableEffect(activity) {
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR }
        onDispose {
            runCatching {
                activity?.requestedOrientation = prevOrientation
                activity?.window?.let { win ->
                    val lp = win.attributes
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    win.attributes = lp
                    WindowCompat.getInsetsController(win, win.decorView).show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    val toggleOrientation: () -> Unit = {
        runCatching {
            activity?.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    val saveCurrentStudyProgress: () -> Unit = {
        val p = MediaPlaybackService.sharedPlayer
        val dur = p?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: liveDurationMs
        val pos = p?.currentPosition?.coerceAtLeast(0L) ?: livePositionMs
        if (activeRemotePath.isNotBlank() && dur > 0L && !studyStore.isPathProtected(activeRemotePath)) {
            studyStore.saveMediaProgress(activeRemotePath, pos, dur)
            extrasStore.savePlaybackPosition(activeRemotePath, pos, dur)
        }
    }

    val playerView = remember {
        PlayerView(context).apply {
            useController = !isVideo
            controllerShowTimeoutMs = if (isVideo) 3500 else 0
            controllerHideOnTouch = isVideo
            resizeMode = VideoResizeOption.FIT.resizeMode
        }
    }

    LaunchedEffect(isVideo, isInPipMode, isLocked) {
        playerView.useController = !isVideo && !isInPipMode && !isLocked
        if (isVideo || isInPipMode || isLocked) {
            playerView.hideController()
        }
    }

    LaunchedEffect(resizeOption) {
        playerView.resizeMode = resizeOption.resizeMode
    }

    DisposableEffect(Unit) {
        runCatching { playerView.player = MediaPlaybackService.sharedPlayer }
        onDispose {
            saveCurrentStudyProgress()
            // 只解绑画面视图，绝不停止 ExoPlayer，确保后台与锁屏继续流畅播放
            runCatching { playerView.player = null }
        }
    }

    // 退出当前集/关闭前持久化最新播放进度，并每 5 秒落盘 StudyWorkspaceStore
    DisposableEffect(activeRemotePath) {
        onDispose {
            saveCurrentStudyProgress()
        }
    }

    LaunchedEffect(activeRemotePath) {
        while (true) {
            delay(5_000L)
            saveCurrentStudyProgress()
        }
    }

    // 服务首次异步启动时短时等待 sharedPlayer 就绪，并持续刷新进度与音轨/字幕列表
    LaunchedEffect(serviceState.url, activeRemotePath) {
        if (playerView.player == null) {
            repeat(60) {
                val sp = MediaPlaybackService.sharedPlayer
                if (sp != null) {
                    runCatching { playerView.player = sp }
                    return@repeat
                }
                delay(50L)
            }
        }
        while (true) {
            val sp = MediaPlaybackService.sharedPlayer
            if (sp != null) {
                if (playerView.player !== sp) {
                    runCatching { playerView.player = sp }
                }
                livePlaying = sp.isPlaying
                liveBuffering = sp.playbackState == Player.STATE_BUFFERING
                val pos = sp.currentPosition.coerceAtLeast(0L)
                val dur = sp.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                    ?: serviceState.durationMs.takeIf { it > 0L }
                    ?: 0L
                val nowMs = System.currentTimeMillis()
                if (!isGestureSeeking && nowMs >= seekLockUntilMs) {
                    livePositionMs = pos
                }
                if (dur > 0L) {
                    liveDurationMs = dur
                }
            } else {
                livePlaying = serviceState.isPlaying
                if (!isGestureSeeking) {
                    livePositionMs = serviceState.positionMs
                }
                liveDurationMs = serviceState.durationMs
            }
            delay(350L)
        }
    }

    // 监听 ExoPlayer 字幕轨道与播放状态变化（通过 StateFlow 避免冷启动竞态漏挂）
    val currentSharedPlayer by MediaPlaybackService.sharedPlayerFlow.collectAsState()
    DisposableEffect(currentSharedPlayer) {
        val p = currentSharedPlayer
        if (p == null) {
            onDispose { }
        } else {
            fun syncTracks(tracks: Tracks) {
                val list = mutableListOf<ActiveTextTrack>()
                val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                textGroups.forEachIndexed { gIdx, group ->
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val lbl = fmt.label?.takeIf { it.isNotBlank() }
                            ?: fmt.language?.takeIf { it.isNotBlank() }
                            ?: "字幕轨道 ${list.size + 1}"
                        list += ActiveTextTrack(group.mediaTrackGroup, tIdx, lbl)
                    }
                }
                availableTextTracks = list
                val disabled = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                if (disabled || list.isEmpty()) {
                    selectedSubtitleIdx = -1
                } else {
                    val activeIdx = textGroups.let {
                        var found = 0
                        var cursor = 0
                        for (group in it) {
                            for (i in 0 until group.length) {
                                if (group.isTrackSelected(i)) {
                                    found = cursor
                                }
                                cursor++
                            }
                        }
                        found
                    }
                    selectedSubtitleIdx = activeIdx.coerceIn(0, list.lastIndex)
                }
            }

            syncTracks(p.currentTracks)
            val listener = object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    syncTracks(tracks)
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    livePlaying = isPlaying
                }
            }
            p.addListener(listener)
            onDispose { p.removeListener(listener) }
        }
    }

    // 自动加载 StudyWorkspaceStore 续播进度（若存在且 < duration - 5s 则自动 seekTo 并轻量提示）
    var lastAutoResumedKey by remember { mutableStateOf("") }
    LaunchedEffect(activeRemotePath, serviceState.url) {
        val key = "$activeRemotePath|${serviceState.url}"
        if (activeRemotePath.isBlank() || lastAutoResumedKey == key) return@LaunchedEffect
        repeat(40) {
            val sp = MediaPlaybackService.sharedPlayer
            val dur = sp?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
            if (sp != null && dur > 0L) {
                lastAutoResumedKey = key
                val savedPos = studyStore.getMediaProgress(activeRemotePath)
                if (savedPos > 3_000L && savedPos < dur - 5_000L) {
                    if (abs(sp.currentPosition - savedPos) > 2_500L) {
                        runCatching { sp.seekTo(savedPos) }
                    }
                    livePositionMs = savedPos
                    showHint("已从 ${MediaPlaybackService.formatTime(savedPos)} 续播")
                } else if (resumedFromMs > 3_000L && resumedFromMs < dur - 5_000L) {
                    showHint("已从 ${MediaPlaybackService.formatTime(resumedFromMs)} 续播")
                }
                return@LaunchedEffect
            }
            delay(150L)
        }
    }

    // 同目录外挂字幕自动挂载（Media3 SubtitleConfiguration）
    var lastAttachedSubKey by remember { mutableStateOf("") }
    LaunchedEffect(isVideo, activeRemotePath, serviceState.url, matchedSubtitles) {
        if (!isVideo || matchedSubtitles.isEmpty() || onResolveUrl == null) return@LaunchedEffect
        val subKey = "$activeRemotePath|${serviceState.url}|${matchedSubtitles.joinToString(",") { it.file.name }}"
        if (lastAttachedSubKey == subKey) return@LaunchedEffect

        val resolvedConfigs = withContext(Dispatchers.IO) {
            matchedSubtitles.mapIndexedNotNull { idx, sub ->
                val subPath = if (resolvedDirPath.isNotBlank()) joinRemotePath(resolvedDirPath, sub.file.name) else sub.file.name
                val cachedSub = studyStore.resolveCachedFile(subPath)
                val url = if (cachedSub != null && cachedSub.length() > 0L) {
                    Uri.fromFile(cachedSub).toString()
                } else {
                    runCatching { onResolveUrl.invoke(sub.file) }.getOrNull()
                }
                if (url.isNullOrBlank()) {
                    null
                } else {
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
                        .setMimeType(sub.mimeType)
                        .setLanguage(sub.language ?: "zh")
                        .setLabel(sub.label)
                        .setSelectionFlags(if (idx == 0) C.SELECTION_FLAG_DEFAULT else 0)
                        .build()
                }
            }
        }
        if (resolvedConfigs.isEmpty()) return@LaunchedEffect

        // 等待 sharedPlayer 与当前 MediaItem 就绪后挂载字幕，并保留播放进度
        repeat(30) {
            val sp = MediaPlaybackService.sharedPlayer
            val curItem = sp?.currentMediaItem
            if (sp != null && curItem != null) {
                val existingUris = curItem.localConfiguration?.subtitleConfigurations?.map { it.uri.toString() }.orEmpty()
                val newUris = resolvedConfigs.map { it.uri.toString() }
                lastAttachedSubKey = subKey
                if (existingUris != newUris) {
                    val curIdx = sp.currentMediaItemIndex.coerceIn(0, (sp.mediaItemCount - 1).coerceAtLeast(0))
                    val curPos = sp.currentPosition.coerceAtLeast(0L)
                    val savedStudy = studyStore.getMediaProgress(activeRemotePath)
                    val resumeAt = maxOf(curPos, if (savedStudy > 3_000L && curPos < 2_500L) savedStudy else 0L)
                    val wasPlayWhenReady = sp.playWhenReady
                    val items = (0 until sp.mediaItemCount).map { i ->
                        val item = sp.getMediaItemAt(i)
                        if (i == curIdx) {
                            item.buildUpon().setSubtitleConfigurations(resolvedConfigs).build()
                        } else {
                            item
                        }
                    }
                    runCatching {
                        sp.trackSelectionParameters = sp.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .build()
                        sp.setMediaItems(items, curIdx, resumeAt)
                        sp.prepare()
                        sp.playWhenReady = wasPlayWhenReady
                    }
                    showHint("已挂载外挂字幕 (${resolvedConfigs.size})")
                }
                return@LaunchedEffect
            }
            delay(100L)
        }
    }

    // 播放时 4 秒自动隐藏上下控制栏（抽屉打开或拖动进度时不自动隐藏）
    LaunchedEffect(controlsVisible, livePlaying, showEpisodeDrawer, isLocked, isInPipMode, isGestureSeeking) {
        if (isVideo && controlsVisible && livePlaying && !showEpisodeDrawer && !isLocked && !isInPipMode && !isGestureSeeking) {
            delay(4_000L)
            controlsVisible = false
        }
    }

    // 横屏看视频时隐藏状态栏与导航栏，进入沉浸式全屏；竖屏/PiP 时保持清晰
    LaunchedEffect(isLandscape, isVideo, isInPipMode, dialogWindow) {
        val hideBars = isVideo && isLandscape && !isInPipMode
        listOfNotNull(dialogWindow, activity?.window).forEach { win ->
            runCatching {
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
    }

    // 控制动作：字幕切换、画面比例切换、PiP、后台听课、选集切换
    val cycleSubtitles: () -> Unit = {
        val sp = MediaPlaybackService.sharedPlayer
        if (sp == null || availableTextTracks.isEmpty()) {
            if (matchedSubtitles.isEmpty()) {
                showHint("同目录无外挂字幕")
            } else {
                showHint("外挂字幕加载中，请稍候")
            }
        } else {
            val nextIdx = if (selectedSubtitleIdx >= availableTextTracks.lastIndex) -1 else selectedSubtitleIdx + 1
            selectedSubtitleIdx = nextIdx
            if (nextIdx == -1) {
                runCatching {
                    sp.trackSelectionParameters = sp.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .build()
                }
                showHint("字幕：已关闭")
            } else {
                val track = availableTextTracks[nextIdx]
                runCatching {
                    sp.trackSelectionParameters = sp.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .addOverride(TrackSelectionOverride(track.trackGroup, track.trackIndex))
                        .build()
                }
                showHint("字幕：${track.label}")
            }
        }
    }

    val cycleResizeMode: () -> Unit = {
        val values = VideoResizeOption.entries
        val next = values[(resizeOption.ordinal + 1) % values.size]
        resizeOption = next
        showHint("画面比例：${next.label}")
    }

    val cyclePlaybackSpeed: () -> Unit = {
        val next = speeds[(speeds.indexOf(basePlaybackSpeed) + 1) % speeds.size]
        basePlaybackSpeed = next
        runCatching { MediaPlaybackService.sharedPlayer?.setPlaybackSpeed(next) }
        showHint("倍速：${next}x")
    }

    val enterPipMode: () -> Unit = {
        showEpisodeDrawer = false
        val sp = MediaPlaybackService.sharedPlayer
        val vs = sp?.videoSize
        val w = vs?.width?.takeIf { it > 0 } ?: 16
        val h = vs?.height?.takeIf { it > 0 } ?: 9
        val entered = activity?.let { PiPController.requestEnterPip(it, w, h) } ?: false
        if (!entered) {
            showHint("当前设备或窗口暂不支持画中画")
        }
    }

    val switchToBackgroundListen: () -> Unit = {
        saveCurrentStudyProgress()
        PiPController.canAutoEnterPip = false
        showEpisodeDrawer = false
        val currentUrl = serviceState.url
        val track = MediaQueueItem(
            remotePath = activeRemotePath,
            title = activeTitle,
            url = currentUrl,
            isVideo = false
        )
        if (onSwitchBackgroundAudio != null) {
            onSwitchBackgroundAudio(track)
        } else if (isVideo && currentUrl.isNotBlank()) {
            val pos = MediaPlaybackService.sharedPlayer?.currentPosition?.coerceAtLeast(0L)
                ?: livePositionMs.coerceAtLeast(serviceState.positionMs)
            MediaPlaybackService.play(
                context = context,
                url = currentUrl,
                title = activeTitle,
                isVideo = false,
                remotePath = activeRemotePath,
                startPositionMs = pos,
                isFromVideoAudio = true
            )
        }
        onMinimizeToBackground()
    }

    val handleStopAndClose: () -> Unit = {
        saveCurrentStudyProgress()
        PiPController.canAutoEnterPip = false
        onStopAndClose()
    }

    val switchToEpisode: (NasFileItem) -> Unit = { ep ->
        saveCurrentStudyProgress()
        showEpisodeDrawer = false
        if (onSelectEpisode != null) {
            onSelectEpisode(ep)
        } else if (onResolveUrl != null) {
            scope.launch {
                val targetList = videoEpisodes.ifEmpty { listOf(ep) }
                val startIdx = targetList.indexOfFirst { it.name == ep.name }.coerceAtLeast(0)
                val queue = mutableListOf<MediaQueueItem>()
                var resolvedStartIdx = 0
                for ((idx, item) in targetList.withIndex()) {
                    val fp = if (resolvedDirPath.isNotBlank()) joinRemotePath(resolvedDirPath, item.name) else item.name
                    val cached = withContext(Dispatchers.IO) { studyStore.resolveCachedFile(fp) }
                    val url = if (cached != null && cached.length() > 0L) {
                        Uri.fromFile(cached).toString()
                    } else {
                        runCatching { onResolveUrl.invoke(item) }.getOrNull()
                    }
                    if (!url.isNullOrBlank()) {
                        if (idx == startIdx) resolvedStartIdx = queue.size
                        queue += MediaQueueItem(remotePath = fp, title = item.name, url = url, isVideo = true)
                    }
                }
                if (queue.isNotEmpty()) {
                    MediaPlaybackService.playQueue(context, queue, resolvedStartIdx.coerceIn(0, queue.lastIndex))
                } else {
                    showHint("获取该集播放链接失败")
                }
            }
        }
    }

    // 黄金观影手势修饰器（仅用于视频渲染区；锁屏或 PiP 模式下自动屏蔽）
    val latestBaseSpeed by rememberUpdatedState(basePlaybackSpeed)
    val latestIsLocked by rememberUpdatedState(isLocked)
    val latestInPip by rememberUpdatedState(isInPipMode)

    val videoGestureModifier = Modifier
        .pointerInput(isVideo) {
            if (!isVideo) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (latestInPip) return@awaitEachGesture

                // 锁屏状态下完全屏蔽观影手势，仅轻触时唤醒左侧解锁按钮提示
                if (latestIsLocked) {
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.changes.all { !it.pressed }) {
                            lockedUnlockHintTick++
                            break
                        }
                    }
                    return@awaitEachGesture
                }

                val downPos = down.position
                val boxW = size.width.toFloat().coerceAtLeast(1f)
                val boxH = size.height.toFloat().coerceAtLeast(1f)
                val touchSlop = viewConfiguration.touchSlop
                val longPressMs = viewConfiguration.longPressTimeoutMillis.coerceIn(300L, 550L)

                var mode = VideoDragMode.NONE
                var releasedBeforeSlop = false
                var lastAppliedVolStep = -1

                try {
                    val phase1Done = withTimeoutOrNull(longPressMs) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                releasedBeforeSlop = true
                                return@withTimeoutOrNull true
                            }
                            val dx = change.position.x - downPos.x
                            val dy = change.position.y - downPos.y
                            if (hypot(dx, dy) > touchSlop) {
                                mode = if (abs(dx) > abs(dy)) {
                                    VideoDragMode.SEEK
                                } else {
                                    val xRatio = downPos.x / boxW
                                    when {
                                        xRatio < 1f / 3f -> VideoDragMode.BRIGHTNESS
                                        xRatio > 2f / 3f -> VideoDragMode.VOLUME
                                        else -> VideoDragMode.IGNORED
                                    }
                                }
                                change.consume()
                                return@withTimeoutOrNull true
                            }
                        }
                    }

                    if (phase1Done == null) {
                        // 长按任意区域 -> 即时切换 2.0x 倍速播放，松手立刻恢复原播放速度
                        val sp = MediaPlaybackService.sharedPlayer
                        if (sp != null) {
                            isSpeedBoostActive = true
                            runCatching { sp.setPlaybackSpeed(2.0f) }
                        }
                        while (true) {
                            val ev = awaitPointerEvent()
                            ev.changes.forEach { if (it.pressed) it.consume() }
                            if (ev.changes.none { it.pressed }) break
                        }
                    } else if (mode != VideoDragMode.NONE) {
                        val sp = MediaPlaybackService.sharedPlayer
                        val dur = sp?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                        val startSeekPos = sp?.currentPosition?.coerceAtLeast(0L) ?: 0L

                        val currentAttrBrightness = dialogWindow?.attributes?.screenBrightness
                            ?: activity?.window?.attributes?.screenBrightness
                            ?: -1f
                        val startBrightness = if (currentAttrBrightness >= 0f) {
                            currentAttrBrightness.coerceIn(0.01f, 1.0f)
                        } else {
                            runCatching {
                                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
                            }.getOrDefault(0.5f).coerceIn(0.05f, 1.0f)
                        }

                        val startVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                        val startVolRatio = (startVol.toFloat() / maxMusicVolume.toFloat()).coerceIn(0f, 1f)
                        lastAppliedVolStep = startVol

                        when (mode) {
                            VideoDragMode.SEEK -> if (dur > 0L) {
                                seekStartPosMs = startSeekPos
                                seekTargetPosMs = startSeekPos
                                seekDurationMs = dur
                                isGestureSeeking = true
                            }
                            VideoDragMode.BRIGHTNESS -> {
                                brightnessHudRatio = startBrightness
                                isGestureBrightness = true
                            }
                            VideoDragMode.VOLUME -> {
                                volumeHudPercent = (startVolRatio * 100f).roundToInt().coerceIn(0, 100)
                                isGestureVolume = true
                            }
                            else -> {}
                        }

                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull()
                            if (ch == null || !ch.pressed) break
                            ch.consume()
                            val totalDx = ch.position.x - downPos.x
                            val totalDy = ch.position.y - downPos.y

                            when (mode) {
                                VideoDragMode.SEEK -> if (dur > 0L) {
                                    val fullSpanMs = minOf(dur, 120_000L).coerceAtLeast(15_000L)
                                    val deltaMs = ((totalDx / boxW) * fullSpanMs).toLong()
                                    seekTargetPosMs = (startSeekPos + deltaMs).coerceIn(0L, dur)
                                }
                                VideoDragMode.BRIGHTNESS -> {
                                    val delta = -totalDy / (boxH * 0.72f)
                                    val nextB = (startBrightness + delta).coerceIn(0.01f, 1.0f)
                                    brightnessHudRatio = nextB
                                    listOfNotNull(dialogWindow, activity?.window).forEach { win ->
                                        runCatching {
                                            val lp = win.attributes
                                            lp.screenBrightness = nextB
                                            win.attributes = lp
                                        }
                                    }
                                }
                                VideoDragMode.VOLUME -> {
                                    val delta = -totalDy / (boxH * 0.72f)
                                    val nextRatio = (startVolRatio + delta).coerceIn(0f, 1f)
                                    val nextStep = (nextRatio * maxMusicVolume).roundToInt().coerceIn(0, maxMusicVolume)
                                    if (nextStep != lastAppliedVolStep) {
                                        runCatching {
                                            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, nextStep, 0)
                                        }
                                        lastAppliedVolStep = nextStep
                                    }
                                    volumeHudPercent = (nextRatio * 100f).roundToInt().coerceIn(0, 100)
                                }
                                else -> {}
                            }
                        }

                        if (mode == VideoDragMode.SEEK && isGestureSeeking && seekDurationMs > 0L) {
                            commitVideoSeek(seekTargetPosMs)
                        }
                    } else if (releasedBeforeSlop) {
                        // 单击 vs 双击消歧
                        val secondDown = withTimeoutOrNull(220L) {
                            awaitFirstDown(requireUnconsumed = false)
                        }
                        if (secondDown != null) {
                            val secondUp = withTimeoutOrNull(240L) {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == secondDown.id }
                                        ?: ev.changes.firstOrNull()
                                    if (ch == null || !ch.pressed) return@withTimeoutOrNull true
                                    if (hypot(ch.position.x - secondDown.position.x, ch.position.y - secondDown.position.y) > touchSlop) {
                                        return@withTimeoutOrNull false
                                    }
                                }
                            }
                            if (secondUp == true) {
                                secondDown.consume()
                                MediaPlaybackService.sharedPlayer?.let { p ->
                                    if (p.isPlaying) {
                                        p.pause()
                                        doubleTapFeedbackText = "已暂停"
                                    } else {
                                        p.play()
                                        doubleTapFeedbackText = "继续播放"
                                    }
                                    doubleTapFeedbackSeq++
                                }
                            }
                        } else {
                            controlsVisible = !controlsVisible
                        }
                    }
                } finally {
                    if (isSpeedBoostActive) {
                        isSpeedBoostActive = false
                        runCatching { MediaPlaybackService.sharedPlayer?.setPlaybackSpeed(latestBaseSpeed) }
                    }
                    isGestureSeeking = false
                    isGestureBrightness = false
                    isGestureVolume = false
                }
            }
        }

    // 音频模式仅保留轻量横向进度手势（不干扰音频底部原生控制条）
    val audioSeekModifier = Modifier.pointerInput(isVideo) {
        if (isVideo) return@pointerInput
        var accumPx = 0f
        detectHorizontalDragGestures(
            onDragStart = {
                val p = MediaPlaybackService.sharedPlayer ?: return@detectHorizontalDragGestures
                val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return@detectHorizontalDragGestures
                seekStartPosMs = p.currentPosition.coerceAtLeast(0L)
                seekTargetPosMs = seekStartPosMs
                seekDurationMs = dur
                accumPx = 0f
                isGestureSeeking = true
            },
            onHorizontalDrag = { change, dragAmount ->
                if (!isGestureSeeking || seekDurationMs <= 0L) return@detectHorizontalDragGestures
                change.consume()
                accumPx += dragAmount
                val widthPx = size.width.coerceAtLeast(1).toFloat()
                val fullSpanMs = minOf(seekDurationMs, 120_000L).coerceAtLeast(15_000L)
                val deltaMs = ((accumPx / widthPx) * fullSpanMs).toLong()
                seekTargetPosMs = (seekStartPosMs + deltaMs).coerceIn(0L, seekDurationMs)
            },
            onDragEnd = {
                if (isGestureSeeking) {
                    runCatching { MediaPlaybackService.sharedPlayer?.seekTo(seekTargetPosMs) }
                    livePositionMs = seekTargetPosMs
                    isGestureSeeking = false
                }
            },
            onDragCancel = { isGestureSeeking = false }
        )
    }

    // ---------------- 共用视频舞台浮层组件 ----------------

    @Composable
    fun VideoOverlays(isCompactStage: Boolean, modifier: Modifier = Modifier) {
        Box(modifier = modifier) {
            // 顶部 2.0x 倍速快进胶囊（带非线性的脉冲光点）
            AnimatedVisibility(
                visible = isSpeedBoostActive && !isInPipMode,
                enter = fadeIn(appleTween(180)),
                exit = fadeOut(appleTween(180)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (isCompactStage) 12.dp else 22.dp)
            ) {
                val pulseTransition = rememberInfiniteTransition(label = "boostDot")
                val dotAlpha by pulseTransition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 520, easing = AppleEaseOut),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "boostDotAlpha"
                )
                Row(
                    modifier = Modifier
                        .liquidGlassSurface(shape = CircleShape, isLight = false, baseAlpha = 0.72f)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(LiquidPalette.FireflyTeal.copy(alpha = dotAlpha))
                    )
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "2.0x 倍速快进中",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 居中手势 HUD：横向进度 / 左侧亮度 / 右侧音量 / 双击反馈
            AnimatedVisibility(
                visible = !isInPipMode && (isGestureSeeking || isGestureBrightness || isGestureVolume || doubleTapFeedbackText != null),
                enter = fadeIn(appleTween(140)),
                exit = fadeOut(appleTween(180)),
                modifier = Modifier.align(Alignment.Center)
            ) {
                when {
                    isGestureSeeking && seekDurationMs > 0L -> {
                        val deltaSec = (seekTargetPosMs - seekStartPosMs) / 1000L
                        val deltaLabel = when {
                            deltaSec > 0 -> "+${deltaSec}s"
                            deltaSec < 0 -> "-${abs(deltaSec)}s"
                            else -> "0s"
                        }
                        val ratio = (seekTargetPosMs.toFloat() / seekDurationMs.toFloat()).coerceIn(0f, 1f)
                        Column(
                            modifier = Modifier
                                .widthIn(min = 196.dp, max = 250.dp)
                                .liquidGlassSurface(
                                    shape = RoundedCornerShape(AppleCardRadius),
                                    isLight = false,
                                    baseAlpha = 0.76f
                                )
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${MediaPlaybackService.formatTime(seekTargetPosMs)} / ${MediaPlaybackService.formatTime(seekDurationMs)}",
                                color = Color.White,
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
                    isGestureBrightness -> {
                        val icon = when {
                            brightnessHudRatio < 0.33f -> Icons.Rounded.BrightnessLow
                            brightnessHudRatio < 0.72f -> Icons.Rounded.BrightnessMedium
                            else -> Icons.Rounded.BrightnessHigh
                        }
                        GlassMeterHud(
                            icon = icon,
                            title = "亮度 ${(brightnessHudRatio * 100f).roundToInt().coerceIn(1, 100)}%",
                            progress = brightnessHudRatio
                        )
                    }
                    isGestureVolume -> {
                        val icon = when {
                            volumeHudPercent <= 0 -> Icons.Rounded.VolumeOff
                            volumeHudPercent < 50 -> Icons.Rounded.VolumeDown
                            else -> Icons.Rounded.VolumeUp
                        }
                        GlassMeterHud(
                            icon = icon,
                            title = "音量 $volumeHudPercent%",
                            progress = volumeHudPercent / 100f
                        )
                    }
                    doubleTapFeedbackText != null -> {
                        Row(
                            modifier = Modifier
                                .liquidGlassSurface(shape = CircleShape, isLight = false, baseAlpha = 0.74f)
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (livePlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = null,
                                tint = LiquidPalette.FireflyTeal,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = doubleTapFeedbackText.orEmpty(),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // 轻量状态提示胶囊（续播位置、画面比例、字幕切换等）
            AnimatedVisibility(
                visible = !isInPipMode && toastHintText != null && !isSpeedBoostActive,
                enter = fadeIn(appleTween(180)),
                exit = fadeOut(appleTween(200)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (isCompactStage) 12.dp else if (controlsVisible) 68.dp else 20.dp)
            ) {
                Box(
                    modifier = Modifier
                        .liquidGlassSurface(shape = CircleShape, isLight = false, baseAlpha = 0.72f)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = toastHintText.orEmpty(),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // 锁屏防误触：仅在左侧边保留一把半透明解锁按钮
            AnimatedVisibility(
                visible = !isInPipMode && isLocked,
                enter = fadeIn(appleTween(200)),
                exit = fadeOut(appleTween(200)),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .liquidGlassSurface(
                            shape = CircleShape,
                            isLight = false,
                            baseAlpha = if (lockedUnlockHintTick > 0) 0.72f else 0.46f
                        )
                        .iosPressScale(pressedScale = 0.96f) {
                            isLocked = false
                            controlsVisible = true
                            showHint("已解锁屏幕操作")
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LockOpen,
                        contentDescription = "解锁屏幕",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "解锁",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 持续缓冲超过 800ms 时才显示轻量提示
            AnimatedVisibility(
                visible = !isInPipMode && showBufferingSpinner && !isGestureSeeking && !isGestureBrightness && !isGestureVolume && serviceState.errorMessage.isNullOrBlank(),
                enter = fadeIn(appleTween(180)),
                exit = fadeOut(appleTween(180)),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    modifier = Modifier
                        .liquidGlassSurface(
                            shape = RoundedCornerShape(AppleButtonRadius),
                            isLight = false,
                            baseAlpha = 0.72f
                        )
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = LiquidPalette.FireflyTeal,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "正在缓冲...",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // 异常提示
            serviceState.errorMessage?.takeIf { !isInPipMode && it.isNotBlank() }?.let { errMsg ->
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .liquidGlassSurface(
                            shape = RoundedCornerShape(AppleButtonRadius),
                            isLight = false,
                            baseAlpha = 0.80f
                        )
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = LiquidPalette.DangerCoral,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = errMsg,
                        color = LiquidPalette.DangerCoral,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    // ---------------- 主界面分发 ----------------

    val playerBackProgress = remember { Animatable(0f) }
    var playerBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    BackHandler(enabled = !isInPipMode && (isLocked || showEpisodeDrawer)) {
        if (isLocked) {
            lockedUnlockHintTick++
            showHint("已锁屏，请点击左侧解锁")
        } else if (showEpisodeDrawer) {
            showEpisodeDrawer = false
        }
    }

    PredictiveBackHandler(enabled = !isInPipMode && !isLocked && !showEpisodeDrawer) { progressFlow ->
        try {
            progressFlow.collect { event ->
                playerBackEdge = event.swipeEdge
                playerBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            onMinimizeToBackground()
        } catch (_: CancellationException) {
            scope.launch {
                playerBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
            .predictiveBackGraphicsLayer(
                progress = playerBackProgress.value,
                swipeEdge = playerBackEdge,
                maxCornerDp = 24f
            )
    ) {
        if (isVideo && (isInPipMode || isLandscape)) {
            // 全屏横屏视频模式 & PiP 纯净小窗模式
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .then(videoGestureModifier)
            ) {
                AndroidView(
                    factory = {
                        (playerView.parent as? android.view.ViewGroup)?.removeView(playerView)
                        playerView
                    },
                    update = { view ->
                        if (view.player == null) {
                            runCatching { view.player = MediaPlaybackService.sharedPlayer }
                        }
                        view.resizeMode = resizeOption.resizeMode
                        view.useController = false
                    },
                    modifier = Modifier.fillMaxSize()
                )

                VideoOverlays(isCompactStage = false, modifier = Modifier.fillMaxSize())

                if (!isInPipMode && !isLocked) {
                    // 横屏顶部液态玻璃控制栏
                    AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(appleTween(200)),
                        exit = fadeOut(appleTween(200)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0xD9050914), Color(0x00050914))
                                    )
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {}
                                .statusBarsPadding()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .let { mod ->
                                        if (canCopyTitle) mod.clickable(onClick = copyCurrentFileName) else mod
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = activeTitle,
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (canCopyTitle) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = "复制文件名",
                                            tint = Color.White.copy(alpha = 0.75f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                val epTip = if (videoEpisodes.size > 1) {
                                    val idx = videoEpisodes.indexOfFirst { it.name == activeTitle }.coerceAtLeast(0)
                                    "第 ${idx + 1}/${videoEpisodes.size} 集"
                                } else if (queueSize > 1) {
                                    "第 ${queueIndex + 1}/$queueSize 项"
                                } else {
                                    "在线视频"
                                }
                                Text(
                                    text = "$epTip · 左滑亮度 · 右滑音量 · 长按 2.0x",
                                    color = LiquidPalette.FireflyTeal,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (videoEpisodes.size > 1) {
                                GlassPillControlButton(
                                    label = "选集",
                                    icon = Icons.Rounded.VideoLibrary,
                                    highlighted = showEpisodeDrawer,
                                    onClick = { showEpisodeDrawer = !showEpisodeDrawer }
                                )
                            }

                            GlassPillControlButton(
                                label = if (selectedSubtitleIdx >= 0 && availableTextTracks.isNotEmpty()) "字幕·开" else "字幕",
                                icon = if (selectedSubtitleIdx >= 0 && availableTextTracks.isNotEmpty()) Icons.Rounded.Subtitles else Icons.Rounded.SubtitlesOff,
                                highlighted = selectedSubtitleIdx >= 0 && availableTextTracks.isNotEmpty(),
                                dimmed = matchedSubtitles.isEmpty() && availableTextTracks.isEmpty(),
                                onClick = cycleSubtitles
                            )

                            GlassPillControlButton(
                                label = resizeOption.label,
                                icon = Icons.Rounded.AspectRatio,
                                onClick = cycleResizeMode
                            )

                            GlassPillControlButton(
                                label = "${basePlaybackSpeed}x",
                                icon = Icons.Rounded.Speed,
                                onClick = cyclePlaybackSpeed
                            )

                            GlassPillControlButton(
                                label = "画中画",
                                icon = Icons.Rounded.PictureInPictureAlt,
                                onClick = enterPipMode
                            )

                            GlassPillControlButton(
                                label = "后台听课",
                                icon = Icons.Rounded.Headphones,
                                highlighted = true,
                                onClick = switchToBackgroundListen
                            )

                            IconButton(onClick = {
                                isLocked = true
                                controlsVisible = false
                                showEpisodeDrawer = false
                            }) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "锁屏防误触",
                                    tint = Color.White
                                )
                            }

                            IconButton(onClick = toggleOrientation) {
                                Icon(
                                    imageVector = Icons.Rounded.FullscreenExit,
                                    contentDescription = "退出横屏",
                                    tint = Color.White
                                )
                            }

                            IconButton(onClick = handleStopAndClose) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "停止并关闭",
                                    tint = Color.White
                                )
                            }
                        }
                    }

                    // 横屏底部液态玻璃进度与播控栏
                    AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(appleTween(200)),
                        exit = fadeOut(appleTween(200)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0x00050914), Color(0xE0050914))
                                    )
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {}
                                .navigationBarsPadding()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidVideoSeekBar(
                                positionMs = if (isGestureSeeking) seekTargetPosMs else livePositionMs,
                                durationMs = liveDurationMs,
                                onSeekPreview = { previewMs ->
                                    isGestureSeeking = true
                                    seekStartPosMs = livePositionMs
                                    seekDurationMs = liveDurationMs
                                    seekTargetPosMs = previewMs
                                },
                                onSeekCommit = { targetMs ->
                                    commitVideoSeek(targetMs)
                                    isGestureSeeking = false
                                }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (queueSize > 1 || videoEpisodes.size > 1) {
                                        IconButton(onClick = onPrev) {
                                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一集", tint = Color.White)
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(LiquidPalette.FireflyTeal)
                                            .iosPressScale(pressedScale = 0.94f) {
                                                MediaPlaybackService.sharedPlayer?.let { p ->
                                                    if (p.isPlaying) p.pause() else p.play()
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (livePlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = if (livePlaying) "暂停" else "播放",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    if (queueSize > 1 || videoEpisodes.size > 1) {
                                        IconButton(onClick = onNext) {
                                            Icon(Icons.Rounded.SkipNext, contentDescription = "下一集", tint = Color.White)
                                        }
                                    }
                                }

                                Text(
                                    text = "${MediaPlaybackService.formatTime(livePositionMs)} / ${MediaPlaybackService.formatTime(liveDurationMs)}",
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // 竖屏视频 / 音频模式
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF0080A10))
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
                                text = (if (isVideo) "在线视频" else "在线音频") + queueTip + resumeTip,
                                color = LiquidPalette.FireflyTeal,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .let { mod ->
                                        if (canCopyTitle) mod.clickable(onClick = copyCurrentFileName) else mod
                                    }
                            ) {
                                Text(
                                    text = activeTitle,
                                    color = LiquidPalette.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (canCopyTitle) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "复制文件名",
                                        tint = LiquidPalette.TextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                        if (isVideo) {
                            IconButton(onClick = enterPipMode) {
                                Icon(
                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = "画中画",
                                    tint = LiquidPalette.TextPrimary
                                )
                            }
                        }
                        IconButton(onClick = toggleOrientation) {
                            Icon(
                                imageVector = if (isLandscape) Icons.Rounded.FullscreenExit else Icons.Rounded.ScreenRotation,
                                contentDescription = if (isLandscape) "切换竖屏" else "切换横屏",
                                tint = LiquidPalette.FireflyTeal
                            )
                        }
                        IconButton(onClick = handleStopAndClose) {
                            Icon(Icons.Rounded.Close, contentDescription = "停止并关闭", tint = LiquidPalette.TextPrimary)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    serviceState.errorMessage?.takeIf { it.isNotBlank() }?.let { errMsg ->
                        Row(
                            modifier = Modifier.padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = LiquidPalette.DangerCoral,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = errMsg,
                                color = LiquidPalette.DangerCoral,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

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
                                        .clip(RoundedCornerShape(AppleButtonRadius))
                                        .background(Color.Black)
                                        .then(audioSeekModifier)
                                ) {
                                    AndroidView(
                                        factory = {
                                            (playerView.parent as? android.view.ViewGroup)?.removeView(playerView)
                                            playerView
                                        },
                                        update = { view ->
                                            if (view.player == null) {
                                                runCatching { view.player = MediaPlaybackService.sharedPlayer }
                                            }
                                            view.useController = true
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    VideoOverlays(isCompactStage = true, modifier = Modifier.fillMaxSize())
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    LiquidGlassButton(
                                        text = "${basePlaybackSpeed}x",
                                        icon = Icons.Rounded.Speed,
                                        accentStart = Color(0xFF334155),
                                        accentEnd = Color(0xFF475569),
                                        modifier = Modifier.weight(0.8f),
                                        onClick = cyclePlaybackSpeed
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
                                        accentStart = LiquidPalette.FireflyTeal,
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
                                .clip(RoundedCornerShape(AppleButtonRadius))
                                .background(Color.Black)
                                .then(if (isVideo) videoGestureModifier else audioSeekModifier)
                        ) {
                            AndroidView(
                                factory = {
                                    (playerView.parent as? android.view.ViewGroup)?.removeView(playerView)
                                    playerView
                                },
                                update = { view ->
                                    if (view.player == null) {
                                        runCatching { view.player = MediaPlaybackService.sharedPlayer }
                                    }
                                    view.resizeMode = resizeOption.resizeMode
                                    view.useController = !isVideo
                                },
                                modifier = Modifier.fillMaxSize()
                            )

                            VideoOverlays(isCompactStage = true, modifier = Modifier.fillMaxSize())

                            // 竖屏视频自带轻薄底部播控条（可拖动进度 + 播停 + 锁屏 + 全屏）
                            if (isVideo && !isLocked && controlsVisible) {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, Color(0xCC050914))
                                            )
                                        )
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {}
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    LiquidVideoSeekBar(
                                        positionMs = if (isGestureSeeking) seekTargetPosMs else livePositionMs,
                                        durationMs = liveDurationMs,
                                        onSeekPreview = { previewMs ->
                                            isGestureSeeking = true
                                            seekStartPosMs = livePositionMs
                                            seekDurationMs = liveDurationMs
                                            seekTargetPosMs = previewMs
                                        },
                                        onSeekCommit = { targetMs ->
                                            runCatching { MediaPlaybackService.sharedPlayer?.seekTo(targetMs) }
                                            livePositionMs = targetMs
                                            isGestureSeeking = false
                                        }
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (livePlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                contentDescription = if (livePlaying) "暂停" else "播放",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .size(26.dp)
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        MediaPlaybackService.sharedPlayer?.let { p ->
                                                            if (p.isPlaying) p.pause() else p.play()
                                                        }
                                                    }
                                            )
                                            Text(
                                                text = "${MediaPlaybackService.formatTime(livePositionMs)} / ${MediaPlaybackService.formatTime(liveDurationMs)}",
                                                color = Color.White.copy(alpha = 0.9f),
                                                fontSize = 12.sp
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Lock,
                                                contentDescription = "锁屏",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        isLocked = true
                                                        controlsVisible = false
                                                    }
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.Fullscreen,
                                                contentDescription = "全屏横屏",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .clickable { toggleOrientation() }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 竖屏视频专属工具行：字幕 / 画面比例 / 选集 / 锁屏
                        if (isVideo) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                GlassPillControlButton(
                                    label = if (selectedSubtitleIdx >= 0 && availableTextTracks.isNotEmpty()) "字幕·开" else "字幕",
                                    icon = if (selectedSubtitleIdx >= 0 && availableTextTracks.isNotEmpty()) Icons.Rounded.Subtitles else Icons.Rounded.SubtitlesOff,
                                    highlighted = selectedSubtitleIdx >= 0 && availableTextTracks.isNotEmpty(),
                                    dimmed = matchedSubtitles.isEmpty() && availableTextTracks.isEmpty(),
                                    modifier = Modifier.weight(1f),
                                    onClick = cycleSubtitles
                                )
                                GlassPillControlButton(
                                    label = "比例:${resizeOption.label}",
                                    icon = Icons.Rounded.AspectRatio,
                                    modifier = Modifier.weight(1f),
                                    onClick = cycleResizeMode
                                )
                                if (videoEpisodes.size > 1) {
                                    GlassPillControlButton(
                                        label = "选集 (${videoEpisodes.size})",
                                        icon = Icons.Rounded.VideoLibrary,
                                        highlighted = showEpisodeDrawer,
                                        modifier = Modifier.weight(1f),
                                        onClick = { showEpisodeDrawer = !showEpisodeDrawer }
                                    )
                                }
                            }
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
                                text = "${basePlaybackSpeed}x",
                                icon = Icons.Rounded.Speed,
                                accentStart = Color(0xFF334155),
                                accentEnd = Color(0xFF475569),
                                modifier = Modifier.weight(0.85f),
                                onClick = cyclePlaybackSpeed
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
                                text = if (isVideo) "后台听课" else "后台播放",
                                icon = Icons.Rounded.Headphones,
                                accentStart = LiquidPalette.FireflyTeal,
                                accentEnd = LiquidPalette.FireflyTeal,
                                modifier = Modifier.weight(1.25f),
                                onClick = if (isVideo) switchToBackgroundListen else onMinimizeToBackground
                            )
                        }
                    }
                }
            }
        }

        // ---------------- 液态玻璃选集抽屉（横屏右侧滑出 / 竖屏底部滑出） ----------------
        if (!isInPipMode && isVideo && videoEpisodes.size > 1) {
            AnimatedVisibility(
                visible = showEpisodeDrawer,
                enter = fadeIn(appleTween(180)),
                exit = fadeOut(appleTween(180)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showEpisodeDrawer = false }
                )
            }

            if (isLandscape) {
                AnimatedVisibility(
                    visible = showEpisodeDrawer,
                    enter = slideInHorizontally(animationSpec = iosBouncySpring()) { it } + fadeIn(appleTween(180)),
                    exit = slideOutHorizontally(animationSpec = appleTween(200)) { it } + fadeOut(appleTween(180)),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                ) {
                    EpisodeDrawerContent(
                        episodes = videoEpisodes,
                        activeTitle = activeTitle,
                        activeRemotePath = activeRemotePath,
                        resolvedDirPath = resolvedDirPath,
                        onSelect = switchToEpisode,
                        onClose = { showEpisodeDrawer = false },
                        modifier = Modifier
                            .width(310.dp)
                            .fillMaxHeight()
                            .liquidGlassSurface(
                                shape = RoundedCornerShape(topStart = AppleCardRadius, bottomStart = AppleCardRadius),
                                isLight = false,
                                baseAlpha = 0.86f
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = showEpisodeDrawer,
                    enter = slideInVertically(animationSpec = iosBouncySpring()) { it } + fadeIn(appleTween(180)),
                    exit = slideOutVertically(animationSpec = appleTween(200)) { it } + fadeOut(appleTween(180)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    EpisodeDrawerContent(
                        episodes = videoEpisodes,
                        activeTitle = activeTitle,
                        activeRemotePath = activeRemotePath,
                        resolvedDirPath = resolvedDirPath,
                        onSelect = switchToEpisode,
                        onClose = { showEpisodeDrawer = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .liquidGlassSurface(
                                shape = RoundedCornerShape(topStart = AppleCardRadius, topEnd = AppleCardRadius),
                                isLight = false,
                                baseAlpha = 0.90f
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassMeterHud(
    icon: ImageVector,
    title: String,
    progress: Float
) {
    Column(
        modifier = Modifier
            .widthIn(min = 176.dp, max = 220.dp)
            .liquidGlassSurface(
                shape = RoundedCornerShape(AppleCardRadius),
                isLight = false,
                baseAlpha = 0.76f
            )
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(26.dp)
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        LiquidProgressBar(progress = progress.coerceIn(0f, 1f))
    }
}

@Composable
private fun GlassPillControlButton(
    label: String,
    icon: ImageVector,
    highlighted: Boolean = false,
    dimmed: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tintColor = when {
        highlighted -> LiquidPalette.FireflyTeal.copy(alpha = 0.28f)
        else -> Color.Transparent
    }
    val fgColor = when {
        dimmed -> Color.White.copy(alpha = 0.48f)
        highlighted -> Color.White
        else -> Color.White.copy(alpha = 0.92f)
    }
    Row(
        modifier = modifier
            .liquidGlassSurface(
                shape = CircleShape,
                isLight = false,
                baseAlpha = if (highlighted) 0.74f else 0.54f,
                tintColor = tintColor
            )
            .iosPressScale(pressedScale = 0.96f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (highlighted) LiquidPalette.FireflyTeal else fgColor,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            color = fgColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LiquidVideoSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: (Long) -> Unit
) {
    var widthPx by remember { mutableIntStateOf(1) }
    var isDragging by remember { mutableStateOf(false) }
    var dragRatio by remember { mutableFloatStateOf(0f) }

    val latestDur by rememberUpdatedState(durationMs)
    val latestOnPreview by rememberUpdatedState(onSeekPreview)
    val latestOnCommit by rememberUpdatedState(onSeekCommit)
    val progressRatio = if (isDragging) {
        dragRatio
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val density = LocalDensity.current
    val thumbSizeDp = if (isDragging) 16.dp else 12.dp
    val thumbPx = with(density) { thumbSizeDp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val dur = latestDur
                    if (dur <= 0L) return@awaitEachGesture
                    down.consume()
                    val w = size.width.coerceAtLeast(1).toFloat()
                    isDragging = true
                    dragRatio = (down.position.x / w).coerceIn(0f, 1f)
                    latestOnPreview((dragRatio * dur).toLong())
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                        if (change == null || !change.pressed) break
                        change.consume()
                        dragRatio = (change.position.x / w).coerceIn(0f, 1f)
                        latestOnPreview((dragRatio * dur).toLong())
                    }
                    isDragging = false
                    val finalDur = latestDur
                    if (finalDur > 0L) {
                        latestOnCommit((dragRatio * finalDur).toLong())
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isDragging) 6.dp else 4.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.28f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressRatio)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(LiquidPalette.FireflyTeal)
            )
        }
        val thumbOffsetX = ((widthPx - thumbPx) * progressRatio).roundToInt().coerceAtLeast(0)
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetX, 0) }
                .size(thumbSizeDp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun EpisodeDrawerContent(
    episodes: List<NasFileItem>,
    activeTitle: String,
    activeRemotePath: String,
    resolvedDirPath: String,
    onSelect: (NasFileItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeIdx = episodes.indexOfFirst { ep ->
        val epPath = if (resolvedDirPath.isNotBlank()) joinRemotePath(resolvedDirPath, ep.name) else ep.name
        ep.name == activeTitle || epPath == activeRemotePath
    }.coerceAtLeast(0)

    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.VideoLibrary,
                    contentDescription = null,
                    tint = LiquidPalette.FireflyTeal,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "选集 (${activeIdx + 1}/${episodes.size})",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭选集",
                    tint = Color.White.copy(alpha = 0.85f)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(episodes, key = { _, item -> item.name }) { idx, ep ->
                val epPath = if (resolvedDirPath.isNotBlank()) joinRemotePath(resolvedDirPath, ep.name) else ep.name
                val isCurrent = ep.name == activeTitle || epPath == activeRemotePath
                val rowShape = RoundedCornerShape(AppleButtonRadius)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .background(
                            if (isCurrent) LiquidPalette.FireflyTeal.copy(alpha = 0.22f)
                            else Color.White.copy(alpha = 0.06f)
                        )
                        .border(
                            width = if (isCurrent) 1.dp else 0.5.dp,
                            color = if (isCurrent) LiquidPalette.FireflyTeal else Color.White.copy(alpha = 0.12f),
                            shape = rowShape
                        )
                        .iosPressScale(pressedScale = 0.98f) { onSelect(ep) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                if (isCurrent) LiquidPalette.FireflyTeal
                                else Color.White.copy(alpha = 0.10f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isCurrent) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "播放中",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Text(
                                text = String.format(Locale.US, "%02d", idx + 1),
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ep.name,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sizeText = formatFileSizeCompact(ep.size)
                        if (isCurrent || sizeText.isNotBlank()) {
                            Text(
                                text = if (isCurrent) {
                                    if (sizeText.isNotBlank()) "正在播放 · $sizeText" else "正在播放"
                                } else {
                                    sizeText
                                },
                                color = if (isCurrent) LiquidPalette.FireflyTeal else Color.White.copy(alpha = 0.58f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
