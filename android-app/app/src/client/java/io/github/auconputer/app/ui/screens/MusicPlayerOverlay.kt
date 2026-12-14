package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import io.github.auconputer.app.data.NasFileItem
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.MediaPlaybackUiState
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleSpring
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
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToInt

private val MiniPlayerRadius = 24.dp
private const val MAX_LRC_BYTES = 2 * 1024 * 1024

data class LrcLine(
    val timeMs: Long,
    val text: String
)

/**
 * 纯 Kotlin 零依赖 LRC 歌词解析器：
 * - 支持 [mm:ss.xx] / [mm:ss.xxx] / [mm:ss] / 多时间标签同行
 * - 自动解析 [offset:] 并过滤 [ar:] / [ti:] 等元信息标签与空行
 * - 严格 UTF-8 解码，遇到非法字节序列自动回退 GBK，杜绝中文歌词乱码
 */
object LrcParser {
    private val TIME_TAG_REGEX = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val META_TAG_REGEX = Regex("^\\[(ar|ti|al|by|offset|re|ve|id|length|tool):(.*)]$", RegexOption.IGNORE_CASE)
    private val ENHANCED_WORD_TIME_REGEX = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")

    fun decodeTextWithCharsetFallback(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val utf8Text = runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        val raw = utf8Text ?: runCatching {
            String(bytes, Charset.forName("GBK"))
        }.getOrElse {
            String(bytes, Charsets.UTF_8)
        }
        return raw.removePrefix("\uFEFF")
    }

    fun parse(bytes: ByteArray): List<LrcLine> = parseText(decodeTextWithCharsetFallback(bytes))

    fun parseText(raw: String): List<LrcLine> {
        if (raw.isBlank()) return emptyList()
        var offsetMs = 0L
        val entries = ArrayList<LrcLine>()

        raw.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            val metaMatch = META_TAG_REGEX.matchEntire(line)
            if (metaMatch != null) {
                if (metaMatch.groupValues[1].equals("offset", ignoreCase = true)) {
                    offsetMs = metaMatch.groupValues[2].trim().toLongOrNull() ?: 0L
                }
                return@forEach
            }

            val timeMatches = TIME_TAG_REGEX.findAll(line).toList()
            if (timeMatches.isEmpty()) return@forEach

            val lyricText = TIME_TAG_REGEX.replace(line, "")
                .replace(ENHANCED_WORD_TIME_REGEX, "")
                .trim()
            if (lyricText.isBlank()) return@forEach

            for (match in timeMatches) {
                val min = match.groupValues[1].toLongOrNull() ?: continue
                val sec = match.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = match.groupValues[3]
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val ts = ((min * 60L + sec) * 1000L + millis + offsetMs).coerceAtLeast(0L)
                entries += LrcLine(timeMs = ts, text = lyricText)
            }
        }

        entries.sortBy { it.timeMs }
        return entries
    }

    fun findActiveLineIndex(lines: List<LrcLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val target = positionMs + 120L
        if (target < lines[0].timeMs) return -1
        var lo = 0
        var hi = lines.lastIndex
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= target) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}

private object LrcCacheStore {
    private val cache = object : LruCache<String, List<LrcLine>>(32) {}
    private val lrcHttpClient = SharedHttpPool.newClient(connectSec = 8, readSec = 15, writeSec = 10)

    fun getCached(key: String): List<LrcLine>? = cache.get(key)

    suspend fun loadLyricsForTrack(
        context: android.content.Context,
        state: MediaPlaybackUiState,
        dirFiles: List<NasFileItem>,
        config: ServerConfig?,
        activeHost: String
    ): List<LrcLine> = withContext(Dispatchers.IO) {
        val rawFullPath = state.fullPath.ifBlank { state.remotePath }
        val normPath = if (rawFullPath.startsWith("/")) rawFullPath else "/$rawFullPath"
        val cacheKey = normPath
        cache.get(cacheKey)?.let { return@withContext it }

        val fileName = normPath.substringAfterLast('/').ifBlank { state.title }
        val baseName = fileName.substringBeforeLast('.', fileName).trim()
        if (baseName.isBlank()) return@withContext emptyList()
        val expectedLrcName = "$baseName.lrc"
        val parentDir = normPath.substringBeforeLast('/', "").ifBlank { "/" }
        val lrcFullPath = if (parentDir == "/") "/$expectedLrcName" else "${parentDir.trimEnd('/')}/$expectedLrcName"

        // 1. 优先读取离线缓存目录中的同名 .lrc 文件
        val cachedLocal = StudyWorkspaceStore.get(context).resolveCachedFile(lrcFullPath)
        if (cachedLocal != null && cachedLocal.isFile && cachedLocal.length() in 1L..MAX_LRC_BYTES.toLong()) {
            val parsed = runCatching { LrcParser.parse(cachedLocal.readBytes()) }.getOrDefault(emptyList())
            cache.put(cacheKey, parsed)
            return@withContext parsed
        }

        // 2. 若当前是本地文件 URI，尝试检查同级本地 .lrc
        if (state.url.startsWith("file://") || state.url.startsWith("/")) {
            val localMediaPath = if (state.url.startsWith("file://")) android.net.Uri.parse(state.url).path else state.url
            if (!localMediaPath.isNullOrBlank()) {
                val parentLocal = File(localMediaPath).parentFile
                val sibling = parentLocal?.listFiles()?.firstOrNull {
                    it.isFile && it.name.equals(expectedLrcName, ignoreCase = true) && it.length() <= MAX_LRC_BYTES
                }
                if (sibling != null) {
                    val parsed = runCatching { LrcParser.parse(sibling.readBytes()) }.getOrDefault(emptyList())
                    cache.put(cacheKey, parsed)
                    return@withContext parsed
                }
            }
        }

        // 3. 从 NAS 同目录文件列表匹配同名 .lrc 并流式拉取（限制 <= 2 MB）
        val resolvedCfg = config ?: runCatching { ServerConfigStore(context).getCurrent() }.getOrNull()
        val host = activeHost.ifBlank {
            if (resolvedCfg != null && resolvedCfg.isConfigured) {
                runCatching { SmartEndpointResolver.resolve(resolvedCfg).host }.getOrDefault("")
            } else {
                ""
            }
        }
        if (host.isBlank() || resolvedCfg == null) {
            return@withContext emptyList()
        }

        var lrcItem = dirFiles.firstOrNull {
            !it.isDir && it.name.equals(expectedLrcName, ignoreCase = true)
        }
        if (lrcItem == null) {
            val dirListing = OpenListClient.getCachedDir(host, resolvedCfg.nasPort, parentDir)
                ?: OpenListClient().listDir(
                    host,
                    resolvedCfg.nasPort,
                    resolvedCfg.nasUsername,
                    resolvedCfg.nasPassword,
                    parentDir
                ).getOrNull()
                ?: emptyList()
            lrcItem = dirListing.firstOrNull {
                !it.isDir && it.name.equals(expectedLrcName, ignoreCase = true)
            }
        }
        if (lrcItem == null || lrcItem.size > MAX_LRC_BYTES.toLong()) {
            cache.put(cacheKey, emptyList())
            return@withContext emptyList()
        }

        val actualLrcPath = if (parentDir == "/") "/${lrcItem.name}" else "${parentDir.trimEnd('/')}/${lrcItem.name}"
        val lrcUrl = OpenListClient.buildDirectUrl(host, resolvedCfg.nasPort, actualLrcPath, lrcItem.sign)
            ?: OpenListClient().getDownloadUrl(
                host,
                resolvedCfg.nasPort,
                resolvedCfg.nasUsername,
                resolvedCfg.nasPassword,
                actualLrcPath
            ).getOrNull()
            ?: return@withContext emptyList()

        val bytes = streamFetchLrcBytes(lrcUrl) ?: return@withContext emptyList()
        val parsed = LrcParser.parse(bytes)
        cache.put(cacheKey, parsed)
        parsed
    }

    private fun streamFetchLrcBytes(url: String): ByteArray? {
        return runCatching {
            val req = Request.Builder().url(url).build()
            lrcHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body ?: return@runCatching null
                val contentLen = body.contentLength()
                if (contentLen > MAX_LRC_BYTES.toLong()) return@runCatching null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                body.byteStream().use { inp ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_LRC_BYTES) return@runCatching null
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray()
            }
        }.getOrNull()
    }
}

@Composable
private fun rememberArtworkImageBitmap(bytes: ByteArray?): ImageBitmap? {
    var bmp by remember(bytes) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(bytes) {
        bmp = if (bytes == null || bytes.isEmpty()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    return bmp
}

private fun playModeLabel(state: MediaPlaybackUiState): String = when {
    state.shuffleEnabled -> "随机播放"
    state.repeatMode == Player.REPEAT_MODE_ONE -> "单曲循环"
    else -> "列表循环"
}

/**
 * Dock 上方极薄液态玻璃迷你播条（56dp 高悬浮胶囊，24dp 同心圆角，向右滑动关闭并停止播放）
 */
@Composable
fun LiquidGlassMiniPlayerBar(
    state: MediaPlaybackUiState,
    visible: Boolean = state.active,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit = { MediaPlaybackService.togglePlayPause() },
    onNext: () -> Unit = { MediaPlaybackService.skipNext() },
    onDismissStop: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val isLight = LiquidPalette.IsLightTheme
    val artworkBmp = rememberArtworkImageBitmap(state.artworkBytes)

    val swipeOffsetX = remember { Animatable(0f) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }

    val latestState by rememberUpdatedState(state)
    val latestOnExpand by rememberUpdatedState(onExpand)
    val latestOnStop by rememberUpdatedState(onDismissStop)

    LaunchedEffect(visible, state.remotePath) {
        if (visible && swipeOffsetX.value != 0f) {
            swipeOffsetX.snapTo(0f)
        }
    }

    AnimatedVisibility(
        visible = visible && state.active,
        enter = slideInVertically(animationSpec = iosBouncySpring()) { it / 2 } +
            scaleIn(initialScale = 0.94f, animationSpec = iosBouncySpring()) +
            fadeIn(animationSpec = appleTween(220)),
        exit = slideOutVertically(animationSpec = iosBouncySpring()) { it / 2 } +
            scaleOut(targetScale = 0.94f, animationSpec = iosBouncySpring()) +
            fadeOut(animationSpec = appleTween(180)),
        modifier = modifier
    ) {
        val barShape = RoundedCornerShape(MiniPlayerRadius)
        val dismissThresholdPx = with(density) {
            minOf(
                if (barWidthPx > 0f) barWidthPx * 0.34f else 112.dp.toPx(),
                116.dp.toPx()
            )
        }
        val dragAlpha = (1f - (swipeOffsetX.value / dismissThresholdPx.coerceAtLeast(1f)) * 0.65f)
            .coerceIn(0.25f, 1f)

        val displayTitle = remember(state.title) {
            MediaPlaybackService.stripExtension(state.title).ifBlank { "未知曲目" }
        }
        val subtitleText = remember(
            state.artist,
            state.isFromVideoAudio,
            state.isPlaying,
            state.sleepTimerRemainingMs,
            state.sleepAfterCurrentTrack
        ) {
            val parts = mutableListOf<String>()
            when {
                state.artist.isNotBlank() -> parts += state.artist
                state.isFromVideoAudio -> parts += "后台听课"
                else -> parts += if (state.isPlaying) "正在播放" else "已暂停"
            }
            when {
                state.sleepAfterCurrentTrack -> parts += "播完本曲定时"
                state.sleepTimerRemainingMs > 0L -> parts += "定时 ${MediaPlaybackService.formatTime(state.sleepTimerRemainingMs)}"
            }
            parts.joinToString(" · ")
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .onSizeChanged { barWidthPx = it.width.toFloat() }
                .offset { IntOffset(swipeOffsetX.value.roundToInt(), 0) }
                .graphicsLayer { alpha = dragAlpha }
                .shadow(
                    elevation = if (isLight) 10.dp else 14.dp,
                    shape = barShape,
                    ambientColor = Color.Black.copy(alpha = if (isLight) 0.12f else 0.26f),
                    spotColor = Color.Black.copy(alpha = if (isLight) 0.16f else 0.32f),
                    clip = false
                )
                .liquidGlassSurface(
                    shape = barShape,
                    isLight = isLight,
                    baseAlpha = if (isLight) 0.56f else 0.44f,
                    borderWidth = 0.8.dp,
                    rimAlphaScale = 1.0f,
                    lightX = 0.28f,
                    glassIntensity = 1.35f
                )
                .pointerInput(latestState.remotePath) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val velocityTracker = VelocityTracker()
                        var dragStarted = false
                        val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                            if (over > 0f || swipeOffsetX.value > 0f) {
                                change.consume()
                                dragStarted = true
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val nextX = (swipeOffsetX.value + over).coerceAtLeast(0f)
                                scope.launch { swipeOffsetX.snapTo(nextX) }
                            }
                        }
                        if (dragStart != null || dragStarted) {
                            horizontalDrag(down.id) { change ->
                                val dx = change.positionChange().x
                                change.consume()
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val next = swipeOffsetX.value + dx
                                val clamped = if (next < 0f) next * 0.15f else next
                                scope.launch { swipeOffsetX.snapTo(clamped) }
                            }
                            val vx = velocityTracker.calculateVelocity().x
                            if (swipeOffsetX.value > dismissThresholdPx || vx > 650f) {
                                val targetOut = (barWidthPx.takeIf { it > 0f } ?: 900f)
                                scope.launch {
                                    swipeOffsetX.animateTo(targetOut, animationSpec = appleTween(180))
                                    latestOnStop?.invoke() ?: MediaPlaybackService.stopPlayback(context)
                                }
                            } else {
                                scope.launch {
                                    swipeOffsetX.animateTo(0f, animationSpec = iosBouncySpring())
                                }
                            }
                        }
                    }
                }
                .clickable { latestOnExpand() }
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左侧 40dp 同心圆角专辑封面 (24 - 8 = 16dp)
                val artShape = RoundedCornerShape(16.dp)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(artShape)
                        .background(
                            if (isLight) Color(0xFFE9ECF2) else Color(0xFF232732)
                        )
                        .border(0.5.dp, LiquidPalette.CardBorder, artShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (artworkBmp != null) {
                        Image(
                            bitmap = artworkBmp,
                            contentDescription = displayTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isFromVideoAudio) Icons.Rounded.Headphones else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = LiquidPalette.FireflyTeal,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                // 中间单行跑马灯歌名 + 副标题
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = displayTitle,
                        color = LiquidPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                    Text(
                        text = subtitleText,
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }

                Spacer(Modifier.width(6.dp))

                // 右侧播放/暂停 & 下一首按钮
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .iosPressScale(pressedScale = 0.90f, onClick = onTogglePlayPause),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "暂停" else "播放",
                        tint = LiquidPalette.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .iosPressScale(pressedScale = 0.90f, onClick = onNext),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        tint = LiquidPalette.TextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * 专属沉浸音乐播放页（专辑封面柔光高斯模糊 / 黑胶深空背景 + 封面与 LRC 滚动歌词双视图 + 睡眠定时与歌单抽屉）
 */
@Composable
fun MusicPlayerOverlay(
    state: MediaPlaybackUiState,
    onDismiss: () -> Unit,
    config: ServerConfig? = null,
    activeHost: String = "",
    dirFiles: List<NasFileItem> = emptyList(),
    onTogglePlayPause: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
    onSeekTo: (Long) -> Unit = { MediaPlaybackService.seekTo(it) },
    onSkipToIndex: (Int) -> Unit = { MediaPlaybackService.skipToIndex(it) },
    onCyclePlayMode: () -> Unit = { MediaPlaybackService.cyclePlayMode() },
    onSetSleepTimer: (minutes: Int, afterCurrent: Boolean) -> Unit = { m, after ->
        MediaPlaybackService.setSleepTimer(m, after)
    },
    onStopAndClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val isLight = LiquidPalette.IsLightTheme
    val artworkBmp = rememberArtworkImageBitmap(state.artworkBytes)

    val storedConfigFlow = remember(context) { ServerConfigStore(context).configFlow }
    val storedConfig by storedConfigFlow.collectAsState(initial = ServerConfig())
    val effectiveConfig = config ?: storedConfig

    var isLyricsMode by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showPlaylistDrawer by remember { mutableStateOf(false) }

    // LRC 歌词异步加载
    var lrcLines by remember(state.fullPath, state.remotePath) {
        mutableStateOf(LrcCacheStore.getCached(state.fullPath.ifBlank { state.remotePath }) ?: emptyList())
    }
    var isLrcLoading by remember(state.fullPath, state.remotePath) {
        mutableStateOf(LrcCacheStore.getCached(state.fullPath.ifBlank { state.remotePath }) == null)
    }

    LaunchedEffect(state.fullPath, state.remotePath, dirFiles, effectiveConfig.nasPort, activeHost) {
        val key = state.fullPath.ifBlank { state.remotePath }
        val existing = LrcCacheStore.getCached(key)
        if (existing != null) {
            lrcLines = existing
            isLrcLoading = false
        } else {
            isLrcLoading = true
            val loaded = LrcCacheStore.loadLyricsForTrack(
                context = context,
                state = state,
                dirFiles = dirFiles,
                config = effectiveConfig,
                activeHost = activeHost
            )
            lrcLines = loaded
            isLrcLoading = false
        }
    }

    val activeLineIdx = remember(lrcLines, state.positionMs) {
        LrcParser.findActiveLineIndex(lrcLines, state.positionMs)
    }

    // 原生 Predictive Back 联动
    val backProgress = remember { Animatable(0f) }
    var backEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    PredictiveBackHandler(enabled = !showSleepDialog && !showPlaylistDrawer) { progressFlow ->
        try {
            progressFlow.collect { event ->
                backEdge = event.swipeEdge
                backProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            onDismiss()
        } catch (_: CancellationException) {
            scope.launch {
                backProgress.animateTo(0f, animationSpec = iosBouncySpring())
            }
        }
    }

    // 顶部与封面区域下拉收起手势
    val dragOffsetY = remember { Animatable(0f) }
    val pullDismissPx = with(density) { 120.dp.toPx() }

    val displayTitle = remember(state.title) {
        MediaPlaybackService.stripExtension(state.title).ifBlank { "未知曲目" }
    }
    val displayArtistAlbum = remember(state.artist, state.album, state.isFromVideoAudio) {
        buildString {
            if (state.artist.isNotBlank()) {
                append(state.artist)
            } else {
                append(if (state.isFromVideoAudio) "视频后台听课" else "轻 NAS 音乐")
            }
            if (state.album.isNotBlank()) {
                append(" · ")
                append(state.album)
            }
        }
    }

    val invokeToggle: () -> Unit = {
        onTogglePlayPause?.invoke() ?: MediaPlaybackService.togglePlayPause(context)
    }
    val invokeNext: () -> Unit = {
        onNext?.invoke() ?: MediaPlaybackService.skipNext(context)
    }
    val invokePrev: () -> Unit = {
        onPrevious?.invoke() ?: MediaPlaybackService.skipPrevious(context)
    }
    val invokeStop: () -> Unit = {
        onStopAndClose?.invoke() ?: run {
            MediaPlaybackService.stopPlayback(context)
            onDismiss()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
            .predictiveBackGraphicsLayer(
                progress = backProgress.value,
                swipeEdge = backEdge,
                maxCornerDp = 28f
            )
            .graphicsLayer {
                val dy = dragOffsetY.value.coerceAtLeast(0f)
                if (dy > 0.5f) {
                    translationY = dy
                    val shrink = (dy / 2200f).coerceIn(0f, 0.06f)
                    scaleX = 1f - shrink
                    scaleY = 1f - shrink
                    shape = RoundedCornerShape(((dy / pullDismissPx).coerceIn(0f, 1f) * 28f).dp)
                    clip = true
                }
            }
    ) {
        // 1. 背景层：封面柔光高斯模糊 (API 31+ Modifier.blur(64.dp)) 或克制苹果黑胶深空柔光
        ImmersivePlayerBackdrop(
            artworkBitmap = artworkBmp,
            isLight = isLight
        )

        // 2. 主内容层
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 顶部操控栏（支持下拉收起）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val tracker = VelocityTracker()
                            var dragging = false
                            val started = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                                if (over > 0f) {
                                    change.consume()
                                    dragging = true
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    scope.launch {
                                        dragOffsetY.snapTo((dragOffsetY.value + over).coerceAtLeast(0f))
                                    }
                                }
                            }
                            if (started != null || dragging) {
                                verticalDrag(down.id) { change ->
                                    val dy = change.positionChange().y
                                    change.consume()
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val next = (dragOffsetY.value + dy).coerceAtLeast(0f)
                                    scope.launch { dragOffsetY.snapTo(next) }
                                }
                                val vy = tracker.calculateVelocity().y
                                if (dragOffsetY.value > pullDismissPx || vy > 900f) {
                                    onDismiss()
                                } else {
                                    scope.launch {
                                        dragOffsetY.animateTo(0f, animationSpec = iosBouncySpring())
                                    }
                                }
                            }
                        }
                    }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .liquidGlassSurface(
                                shape = CircleShape,
                                isLight = isLight,
                                baseAlpha = if (isLight) 0.50f else 0.34f,
                                glassIntensity = 1.2f
                            )
                            .iosPressScale(pressedScale = 0.92f, onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起播放器",
                            tint = LiquidPalette.TextPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(LiquidPalette.TextSecondary.copy(alpha = 0.35f))
                        )
                        Spacer(Modifier.height(6.dp))
                        val headerTag = buildString {
                            append(if (state.isFromVideoAudio) "后台听课" else "正在播放")
                            if (state.queueSize > 1) {
                                append(" · ${state.queueIndex + 1}/${state.queueSize}")
                            }
                        }
                        Text(
                            text = headerTag,
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .liquidGlassSurface(
                                shape = CircleShape,
                                isLight = isLight,
                                baseAlpha = if (isLight) 0.50f else 0.34f,
                                tintColor = if (isLyricsMode) LiquidPalette.FireflyTeal.copy(alpha = 0.18f) else Color.Transparent,
                                glassIntensity = 1.2f
                            )
                            .iosPressScale(pressedScale = 0.92f) {
                                isLyricsMode = !isLyricsMode
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isLyricsMode) Icons.Rounded.Album else Icons.Rounded.Lyrics,
                            contentDescription = if (isLyricsMode) "切换到封面" else "切换到歌词",
                            tint = if (isLyricsMode) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 中央双视图切换区（封面模式 <-> 歌词模式）
            AnimatedContent(
                targetState = isLyricsMode,
                transitionSpec = {
                    (fadeIn(appleTween(240)) + scaleIn(initialScale = 0.96f, animationSpec = iosBouncySpring())) togetherWith
                        (fadeOut(appleTween(180)) + scaleOut(targetScale = 0.96f, animationSpec = appleTween(180)))
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                label = "playerModeSwitch"
            ) { showLyrics ->
                if (!showLyrics) {
                    CoverModeContent(
                        state = state,
                        artworkBmp = artworkBmp,
                        displayTitle = displayTitle,
                        displayArtistAlbum = displayArtistAlbum,
                        lrcLines = lrcLines,
                        activeLineIdx = activeLineIdx,
                        isLrcLoading = isLrcLoading,
                        isLight = isLight,
                        onOpenLyrics = { isLyricsMode = true }
                    )
                } else {
                    LyricsModeContent(
                        artworkBmp = artworkBmp,
                        displayTitle = displayTitle,
                        displayArtistAlbum = displayArtistAlbum,
                        lrcLines = lrcLines,
                        activeLineIdx = activeLineIdx,
                        isLrcLoading = isLrcLoading,
                        isFromVideoAudio = state.isFromVideoAudio,
                        isLight = isLight,
                        onSeekTo = onSeekTo,
                        onBackToCover = { isLyricsMode = false }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 底部全功能操控台
            PlayerControlConsole(
                state = state,
                isLight = isLight,
                onSeekTo = onSeekTo,
                onTogglePlayPause = invokeToggle,
                onPrevious = invokePrev,
                onNext = invokeNext,
                onCyclePlayMode = onCyclePlayMode,
                onOpenPlaylist = { showPlaylistDrawer = true },
                onOpenSleepTimer = { showSleepDialog = true },
                onStopPlayback = invokeStop
            )
        }
    }

    if (showSleepDialog) {
        SleepTimerDialog(
            state = state,
            onSelect = { minutes, afterCurrent ->
                onSetSleepTimer(minutes, afterCurrent)
                showSleepDialog = false
            },
            onDismiss = { showSleepDialog = false }
        )
    }

    if (showPlaylistDrawer) {
        PlaylistDrawerDialog(
            state = state,
            onSelectTrack = { idx ->
                onSkipToIndex(idx)
                showPlaylistDrawer = false
            },
            onDismiss = { showPlaylistDrawer = false }
        )
    }
}

@Composable
private fun ImmersivePlayerBackdrop(
    artworkBitmap: ImageBitmap?,
    isLight: Boolean
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (artworkBitmap != null) {
            Image(
                bitmap = artworkBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.28f
                        scaleY = 1.28f
                    }
                    .blur(64.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            if (isLight) {
                                listOf(
                                    Color(0xB8EDF2F8),
                                    Color(0xCEE6ECF4),
                                    Color(0xE0DEE5F0)
                                )
                            } else {
                                listOf(
                                    Color(0x9E080A10),
                                    Color(0xBF0B0F18),
                                    Color(0xDF07090E)
                                )
                            }
                        )
                    )
            )
        } else {
            // 无封面：克制的苹果黑胶深空柔光（零霓虹、零漂浮光球）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            if (isLight) {
                                listOf(Color(0xFFE9EEF6), Color(0xFFF5F7FB), Color(0xFFE4EAF3))
                            } else {
                                listOf(Color(0xFF080A10), Color(0xFF101521), Color(0xFF0B0E16))
                            }
                        )
                    )
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width * 0.5f, size.height * 0.36f)
                val radius = size.minDimension * 0.65f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = if (isLight) {
                            listOf(Color(0x160A84FF), Color.Transparent)
                        } else {
                            listOf(Color(0x1E0A84FF), Color(0x0D1E293B), Color.Transparent)
                        },
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
            }
        }
    }
}

@Composable
private fun CoverModeContent(
    state: MediaPlaybackUiState,
    artworkBmp: ImageBitmap?,
    displayTitle: String,
    displayArtistAlbum: String,
    lrcLines: List<LrcLine>,
    activeLineIdx: Int,
    isLrcLoading: Boolean,
    isLight: Boolean,
    onOpenLyrics: () -> Unit
) {
    val coverScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.92f,
        animationSpec = iosBouncySpring(stiffness = 210f, dampingRatio = 0.78f),
        label = "coverBreathScale"
    )
    val artShape = RoundedCornerShape(AppleCardRadius)

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        // 大圆角专辑封面卡片
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 310.dp)
                .aspectRatio(1f)
                .graphicsLayer {
                    scaleX = coverScale
                    scaleY = coverScale
                }
                .shadow(
                    elevation = if (state.isPlaying) 24.dp else 10.dp,
                    shape = artShape,
                    ambientColor = Color.Black.copy(alpha = if (isLight) 0.16f else 0.45f),
                    spotColor = Color.Black.copy(alpha = if (isLight) 0.22f else 0.55f),
                    clip = false
                )
                .clip(artShape)
                .background(
                    if (isLight) Color(0xFFE7ECF4) else Color(0xFF141822)
                )
                .border(0.75.dp, LiquidPalette.CardBorder, artShape),
            contentAlignment = Alignment.Center
        ) {
            if (artworkBmp != null) {
                Image(
                    bitmap = artworkBmp,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // 克制的苹果黑胶唱片盘面矢量底
                AppleVinylPlaceholder(
                    isLight = isLight,
                    isFromVideoAudio = state.isFromVideoAudio,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 歌曲标题与作者信息（点击歌名一键复制文件名）
        val copyContext = LocalContext.current
        val studyStore = remember(copyContext) { StudyWorkspaceStore.get(copyContext) }
        val trackPath = state.fullPath.ifBlank { state.remotePath }
        val canCopyTitle = trackPath.isNotBlank() && !studyStore.isPathProtected(trackPath)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .let { mod ->
                    if (canCopyTitle) {
                        mod.clickable {
                            runCatching {
                                val cm = copyContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("filename", displayTitle))
                                Toast.makeText(copyContext, "已复制: $displayTitle", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        mod
                    }
                }
                .padding(vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = displayTitle,
                    color = LiquidPalette.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .basicMarquee()
                )
                if (canCopyTitle) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "复制歌名",
                        tint = LiquidPalette.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = displayArtistAlbum,
                color = LiquidPalette.TextSecondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }

        // 下方 2 行实时歌词预览（点击展开全屏滚动歌词）
        val previewShape = RoundedCornerShape(20.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(previewShape)
                .liquidGlassSurface(
                    shape = previewShape,
                    isLight = isLight,
                    baseAlpha = if (isLight) 0.44f else 0.26f,
                    borderWidth = 0.6.dp,
                    glassIntensity = 1.0f
                )
                .iosPressScale(pressedScale = 0.98f, onClick = onOpenLyrics)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            when {
                isLrcLoading -> {
                    Text(
                        text = "正在匹配同目录歌词...",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                lrcLines.isEmpty() -> {
                    Text(
                        text = "同目录暂无 .lrc 歌词",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "点击进入歌词视图",
                        color = LiquidPalette.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                else -> {
                    val curIdx = if (activeLineIdx >= 0) activeLineIdx else 0
                    val line1 = lrcLines.getOrNull(curIdx)?.text.orEmpty()
                    val line2 = lrcLines.getOrNull(curIdx + 1)?.text.orEmpty()
                    Text(
                        text = line1,
                        color = if (activeLineIdx >= 0) LiquidPalette.TextPrimary else LiquidPalette.TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    if (line2.isNotBlank()) {
                        Text(
                            text = line2,
                            color = LiquidPalette.TextSecondary,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppleVinylPlaceholder(
    isLight: Boolean,
    isFromVideoAudio: Boolean,
    modifier: Modifier = Modifier
) {
    val ringColor = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.08f)
    val discBg = if (isLight) Color(0xFFDDE3EE) else Color(0xFF161A24)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize().padding(28.dp)) {
            val c = Offset(size.width * 0.5f, size.height * 0.5f)
            val r = size.minDimension * 0.5f
            drawCircle(color = discBg, radius = r, center = c)
            listOf(0.95f, 0.78f, 0.62f, 0.46f).forEach { factor ->
                drawCircle(
                    color = ringColor,
                    radius = r * factor,
                    center = c,
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
        }
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(
                    if (isLight) Color.White.copy(alpha = 0.75f) else Color(0xFF202634)
                )
                .border(0.75.dp, LiquidPalette.CardBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isFromVideoAudio) Icons.Rounded.Headphones else Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = LiquidPalette.FireflyTeal,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

@Composable
private fun LyricsModeContent(
    artworkBmp: ImageBitmap?,
    displayTitle: String,
    displayArtistAlbum: String,
    lrcLines: List<LrcLine>,
    activeLineIdx: Int,
    isLrcLoading: Boolean,
    isFromVideoAudio: Boolean,
    isLight: Boolean,
    onSeekTo: (Long) -> Unit,
    onBackToCover: () -> Unit
) {
    val listState = rememberLazyListState()
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            lastUserScrollMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(activeLineIdx, lrcLines.size) {
        if (activeLineIdx in lrcLines.indices && !listState.isScrollInProgress) {
            val sinceUserScroll = System.currentTimeMillis() - lastUserScrollMs
            if (sinceUserScroll > 2_400L) {
                val centerOffset = if (viewportHeightPx > 0) -(viewportHeightPx / 3) else -180
                runCatching {
                    listState.animateScrollToItem(index = activeLineIdx, scrollOffset = centerOffset)
                }
            } else {
                delay(2_400L - sinceUserScroll)
                if (!listState.isScrollInProgress) {
                    val centerOffset = if (viewportHeightPx > 0) -(viewportHeightPx / 3) else -180
                    runCatching {
                        listState.animateScrollToItem(index = activeLineIdx, scrollOffset = centerOffset)
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部精简曲目条（点击返回封面模式）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .liquidGlassSurface(
                    shape = RoundedCornerShape(20.dp),
                    isLight = isLight,
                    baseAlpha = if (isLight) 0.48f else 0.30f,
                    borderWidth = 0.6.dp,
                    glassIntensity = 1.0f
                )
                .iosPressScale(pressedScale = 0.98f, onClick = onBackToCover)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val miniShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(miniShape)
                    .background(if (isLight) Color(0xFFE9ECF2) else Color(0xFF232732))
                    .border(0.5.dp, LiquidPalette.CardBorder, miniShape),
                contentAlignment = Alignment.Center
            ) {
                if (artworkBmp != null) {
                    Image(
                        bitmap = artworkBmp,
                        contentDescription = displayTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (isFromVideoAudio) Icons.Rounded.Headphones else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = LiquidPalette.FireflyTeal,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayTitle,
                    color = LiquidPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = displayArtistAlbum,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "封面",
                color = LiquidPalette.FireflyTeal,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { viewportHeightPx = it.height },
            contentAlignment = Alignment.Center
        ) {
            when {
                isLrcLoading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = LiquidPalette.FireflyTeal,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "正在加载同目录 .lrc 歌词...",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
                lrcLines.isEmpty() -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 20.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lyrics,
                            contentDescription = null,
                            tint = LiquidPalette.TextMuted,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "同目录暂无 .lrc 歌词",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "将同名 .lrc 歌词文件放到当前曲目同目录即可自动匹配滚动",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(vertical = 100.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(
                            items = lrcLines,
                            key = { idx, item -> "${idx}_${item.timeMs}" }
                        ) { idx, line ->
                            val isActive = idx == activeLineIdx
                            val lineScale by animateFloatAsState(
                                targetValue = if (isActive) 1.03f else 1.0f,
                                animationSpec = appleSpring(stiffness = 340f, dampingRatio = 0.85f),
                                label = "lrcScale"
                            )
                            val activeBg = if (isActive) {
                                if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.09f)
                            } else {
                                Color.Transparent
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(activeBg)
                                    .clickable {
                                        lastUserScrollMs = 0L
                                        onSeekTo(line.timeMs)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = line.text,
                                    color = if (isActive) LiquidPalette.TextPrimary else LiquidPalette.TextSecondary.copy(alpha = 0.58f),
                                    fontSize = 17.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    lineHeight = 24.sp,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = lineScale
                                        scaleY = lineScale
                                    }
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
private fun PlayerControlConsole(
    state: MediaPlaybackUiState,
    isLight: Boolean,
    onSeekTo: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onStopPlayback: () -> Unit
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }

    val playbackFraction = if (durationMs > 0L) {
        (state.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayFraction = if (isDraggingSeek) dragFraction else playbackFraction
    val displayedPosMs = if (isDraggingSeek && durationMs > 0L) {
        (dragFraction * durationMs).toLong().coerceIn(0L, durationMs)
    } else {
        state.positionMs.coerceAtLeast(0L)
    }

    val trackHeight by animateDpAsState(
        targetValue = if (isDraggingSeek) 8.dp else 5.dp,
        animationSpec = appleSpring(stiffness = 420f, dampingRatio = 0.85f),
        label = "seekTrackHeight"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 可拖拽进度条 + 等宽时间戳
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            if (durationMs <= 0L) return@detectTapGestures
                            val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                            onSeekTo((frac * durationMs).toLong())
                        }
                    }
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                if (durationMs <= 0L) return@detectHorizontalDragGestures
                                isDraggingSeek = true
                                dragFraction = (startOffset.x / trackWidthPx).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                if (durationMs <= 0L) return@detectHorizontalDragGestures
                                change.consume()
                                dragFraction = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                if (isDraggingSeek && durationMs > 0L) {
                                    onSeekTo((dragFraction * durationMs).toLong())
                                }
                                isDraggingSeek = false
                            },
                            onDragCancel = {
                                isDraggingSeek = false
                            }
                        )
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                val trackBg = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.18f)
                val fillCol = if (isDraggingSeek) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(trackHeight)
                        .clip(CircleShape)
                        .background(trackBg)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(displayFraction.coerceIn(0f, 1f))
                            .height(trackHeight)
                            .clip(CircleShape)
                            .background(fillCol)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = MediaPlaybackService.formatTime(displayedPosMs),
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    text = if (durationMs > 0L) MediaPlaybackService.formatTime(durationMs) else "--:--",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
        }

        // 主播控区：播放模式 / 上一曲 / 液态玻璃播放暂停 / 下一曲 / 歌单抽屉
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val modeIcon = when {
                state.shuffleEnabled -> Icons.Rounded.Shuffle
                state.repeatMode == Player.REPEAT_MODE_ONE -> Icons.Rounded.RepeatOne
                else -> Icons.Rounded.Repeat
            }
            val modeHighlighted = state.shuffleEnabled || state.repeatMode == Player.REPEAT_MODE_ONE

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .iosPressScale(pressedScale = 0.90f, onClick = onCyclePlayMode),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = modeIcon,
                    contentDescription = playModeLabel(state),
                    tint = if (modeHighlighted) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .iosPressScale(pressedScale = 0.90f, onClick = onPrevious),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "上一首",
                    tint = LiquidPalette.TextPrimary,
                    modifier = Modifier.size(34.dp)
                )
            }

            // 中央大圆液态玻璃播放/暂停键
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .shadow(
                        elevation = if (isLight) 10.dp else 16.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.25f),
                        spotColor = Color.Black.copy(alpha = 0.35f),
                        clip = false
                    )
                    .liquidGlassSurface(
                        shape = CircleShape,
                        isLight = isLight,
                        baseAlpha = if (isLight) 0.72f else 0.48f,
                        borderWidth = 0.9.dp,
                        glassIntensity = 1.6f
                    )
                    .iosPressScale(pressedScale = 0.93f, onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                    tint = LiquidPalette.TextPrimary,
                    modifier = Modifier.size(36.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .iosPressScale(pressedScale = 0.90f, onClick = onNext),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "下一首",
                    tint = LiquidPalette.TextPrimary,
                    modifier = Modifier.size(34.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .iosPressScale(pressedScale = 0.90f, onClick = onOpenPlaylist),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.QueueMusic,
                    contentDescription = "播放列表",
                    tint = LiquidPalette.TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // 次级工具行：睡眠定时 + 播放模式/来源提示 + 停止
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val sleepActive = state.sleepAfterCurrentTrack || state.sleepTimerRemainingMs > 0L
            val sleepLabel = when {
                state.sleepAfterCurrentTrack -> "播完本曲"
                state.sleepTimerRemainingMs > 0L -> "定时 ${MediaPlaybackService.formatTime(state.sleepTimerRemainingMs)}"
                else -> "定时关闭"
            }

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .liquidGlassSurface(
                        shape = CircleShape,
                        isLight = isLight,
                        baseAlpha = if (isLight) 0.46f else 0.30f,
                        tintColor = if (sleepActive) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else Color.Transparent,
                        borderWidth = 0.6.dp,
                        glassIntensity = 1.0f
                    )
                    .iosPressScale(pressedScale = 0.95f, onClick = onOpenSleepTimer)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = null,
                    tint = if (sleepActive) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = sleepLabel,
                    color = if (sleepActive) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (sleepActive) FontWeight.SemiBold else FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }

            Text(
                text = buildString {
                    append(playModeLabel(state))
                    if (state.isFromVideoAudio) append(" · 后台听课")
                },
                color = LiquidPalette.TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onCyclePlayMode)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .liquidGlassSurface(
                        shape = CircleShape,
                        isLight = isLight,
                        baseAlpha = if (isLight) 0.46f else 0.30f,
                        borderWidth = 0.6.dp,
                        glassIntensity = 1.0f
                    )
                    .iosPressScale(pressedScale = 0.95f, onClick = onStopPlayback)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = "停止播放",
                    tint = LiquidPalette.DangerCoral,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "停止",
                    color = LiquidPalette.DangerCoral,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private data class SleepOption(
    val label: String,
    val minutes: Int,
    val afterCurrent: Boolean
)

@Composable
private fun SleepTimerDialog(
    state: MediaPlaybackUiState,
    onSelect: (minutes: Int, afterCurrent: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val options = remember {
        listOf(
            SleepOption("关闭定时", 0, false),
            SleepOption("15 分钟后暂停", 15, false),
            SleepOption("30 分钟后暂停", 30, false),
            SleepOption("60 分钟后暂停", 60, false),
            SleepOption("播完当前曲目后暂停", 0, true)
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        LiquidGlassCard(
            cornerRadius = AppleCardRadius,
            contentPadding = 18.dp,
            baseAlpha = if (LiquidPalette.IsLightTheme) 0.90f else 0.86f,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "睡眠定时",
                    color = LiquidPalette.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .iosPressScale(0.92f, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = LiquidPalette.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            options.forEachIndexed { idx, opt ->
                val isSelected = when {
                    opt.afterCurrent -> state.sleepAfterCurrentTrack
                    opt.minutes == 0 -> !state.sleepAfterCurrentTrack && state.sleepTimerRemainingMs <= 0L
                    else -> false
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(AppleButtonRadius))
                        .clickable { onSelect(opt.minutes, opt.afterCurrent) }
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = opt.label,
                        color = if (isSelected) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = LiquidPalette.FireflyTeal,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (idx < options.lastIndex) {
                    IosHairlineDivider(startIndent = 10.dp)
                }
            }
        }
    }
}

@Composable
private fun PlaylistDrawerDialog(
    state: MediaPlaybackUiState,
    onSelectTrack: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.currentIndex, state.playlist.size) {
        if (state.currentIndex in state.playlist.indices) {
            runCatching { listState.scrollToItem(state.currentIndex) }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onDismiss)
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            LiquidGlassCard(
                cornerRadius = AppleCardRadius,
                contentPadding = 16.dp,
                baseAlpha = if (LiquidPalette.IsLightTheme) 0.90f else 0.86f,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .clickable(enabled = false) {}
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "当前歌单",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "共 ${state.playlist.size} 首 · ${playModeLabel(state)}",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .iosPressScale(0.92f, onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = LiquidPalette.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (state.playlist.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "播放列表为空",
                            color = LiquidPalette.TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(
                            items = state.playlist,
                            key = { idx, item -> "${idx}_${item.remotePath}" }
                        ) { idx, track ->
                            val isCurrent = idx == state.currentIndex
                            val cleanName = MediaPlaybackService.stripExtension(track.title)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (isCurrent) LiquidPalette.FireflyTeal.copy(alpha = 0.12f)
                                        else Color.Transparent
                                    )
                                    .clickable { onSelectTrack(idx) }
                                    .padding(horizontal = 10.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.width(26.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (isCurrent) {
                                        Icon(
                                            imageVector = Icons.Rounded.GraphicEq,
                                            contentDescription = null,
                                            tint = LiquidPalette.FireflyTeal,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "${idx + 1}",
                                            color = LiquidPalette.TextMuted,
                                            fontSize = 12.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum")
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cleanName,
                                        color = if (isCurrent) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (track.artist.isNotBlank()) {
                                        Text(
                                            text = track.artist,
                                            color = LiquidPalette.TextSecondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            if (idx < state.playlist.lastIndex) {
                                IosHairlineDivider(startIndent = 36.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}
