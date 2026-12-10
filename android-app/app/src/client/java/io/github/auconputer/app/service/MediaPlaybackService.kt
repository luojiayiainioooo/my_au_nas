package io.github.auconputer.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.SharedHttpPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.Locale

data class MediaQueueItem(
    val remotePath: String,
    val title: String,
    val url: String,
    val isVideo: Boolean
)

data class MediaPlaybackUiState(
    val active: Boolean = false,
    val title: String = "",
    val url: String = "",
    val remotePath: String = "",
    val isVideo: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queueIndex: Int = 0,
    val queueSize: Int = 1,
    val resumedFromMs: Long = 0L
)

/**
 * 仿 B 站后台播放前台服务（支持 HyperOS 超级岛 / 系统灵动胶囊 + 原生可拖动进度条）
 * - 使用 MediaStyleNotificationHelper.MediaStyle(mediaSession) 对接系统超级岛与锁屏大卡片
 * - 原生 ExoPlayer 播放列表支持上一集 / 播放暂停 / 下一集 / 进度条任意拖动 / 播完自动连播 / 断点续播
 * - onStartCommand 毫秒级挂起 startForeground，彻底杜绝后台闪退
 */
@OptIn(UnstableApi::class)
class MediaPlaybackService : Service() {
    companion object {
        private const val ACTION_PLAY_QUEUE = "io.github.auconputer.MEDIA_PLAY_QUEUE"
        private const val ACTION_TOGGLE = "io.github.auconputer.MEDIA_TOGGLE"
        private const val ACTION_PREV = "io.github.auconputer.MEDIA_PREV"
        private const val ACTION_NEXT = "io.github.auconputer.MEDIA_NEXT"
        private const val ACTION_STOP = "io.github.auconputer.MEDIA_STOP"

        private const val CHANNEL_ID = "grammer_media_island_v2"
        private const val NOTIF_ID = 5248

        @Volatile
        var sharedPlayer: ExoPlayer? = null
            private set

        @Volatile
        private var mediaSimpleCache: SimpleCache? = null

        @OptIn(UnstableApi::class)
        private fun getOrCreateCache(ctx: Context): SimpleCache {
            mediaSimpleCache?.let { return it }
            return synchronized(this) {
                mediaSimpleCache ?: run {
                    val dir = File(ctx.applicationContext.cacheDir, "media_stream_cache").apply { mkdirs() }
                    val evictor = LeastRecentlyUsedCacheEvictor(128L * 1024L * 1024L)
                    val db = StandaloneDatabaseProvider(ctx.applicationContext)
                    SimpleCache(dir, evictor, db).also { mediaSimpleCache = it }
                }
            }
        }

        @Volatile
        private var pendingQueue: List<MediaQueueItem> = emptyList()
        @Volatile
        private var pendingStartIndex: Int = 0

        private val _uiState = MutableStateFlow(MediaPlaybackUiState())
        val uiState = _uiState.asStateFlow()

        fun play(context: Context, url: String, title: String, isVideo: Boolean, remotePath: String = title) {
            playQueue(context, listOf(MediaQueueItem(remotePath, title, url, isVideo)), 0)
        }

        fun playQueue(context: Context, items: List<MediaQueueItem>, startIndex: Int) {
            if (items.isEmpty()) return
            pendingQueue = items
            pendingStartIndex = startIndex.coerceIn(0, items.lastIndex)
            val intent = Intent(context, MediaPlaybackService::class.java).setAction(ACTION_PLAY_QUEUE)
            context.startForegroundService(intent)
        }

        fun skipNext(context: Context) {
            runCatching { context.startService(Intent(context, MediaPlaybackService::class.java).setAction(ACTION_NEXT)) }
        }

        fun skipPrevious(context: Context) {
            runCatching { context.startService(Intent(context, MediaPlaybackService::class.java).setAction(ACTION_PREV)) }
        }

        fun stopPlayback(context: Context) {
            val intent = Intent(context, MediaPlaybackService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        fun formatTime(ms: Long): String {
            if (ms <= 0L) return "00:00"
            val totalSec = ms / 1000L
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return if (h > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.US, "%02d:%02d", m, s)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var progressJob: Job? = null
    private var idleReleaseJob: Job? = null
    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var artworkBitmap: Bitmap? = null
    private var artworkBytes: ByteArray? = null
    private var isForegroundStarted = false
    private lateinit var extrasStore: NasExtrasStore

    private var activeQueue: List<MediaQueueItem> = emptyList()
    private var tickCount: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        extrasStore = NasExtrasStore(applicationContext)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "后台媒体播放（超级岛与进度控制）",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "在系统超级岛与锁屏展示可拖动进度条、上一集、暂停/播放、下一集与停止"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)

        artworkBitmap = runCatching {
            BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_foreground_img)
        }.getOrNull()
        artworkBytes = artworkBitmap?.let { bmp ->
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
                out.toByteArray()
            }
        }

        val mediaHttpClient = SharedHttpPool.newClient(connectSec = 10, readSec = 30, writeSec = 15)
        val upstreamFactory = DataSource.Factory { SharedOkHttpDataSource(mediaHttpClient) }
        val httpFactory = runCatching {
            CacheDataSource.Factory()
                .setCache(getOrCreateCache(this))
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }.getOrElse { upstreamFactory }

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                4_000,  // minBufferMs
                25_000, // maxBufferMs
                200,    // bufferForPlaybackMs（极速首帧起播，原 900ms -> 200ms）
                300     // bufferForPlaybackAfterRebufferMs（拖动进度条极速出画，原 2000ms -> 300ms）
            )
            .setBackBuffer(10_000, true) // 保留 10s 后向缓冲，往回微调 0ms 零网络瞬跳
            .setTargetBufferBytes(12 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory, extractorsFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                // 拖动进度条直跳最近关键帧，免去下载与空解 5-10 秒废帧
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                saveCurrentPosition()
                syncStateFromPlayer(updateNotification = true)
                updateWakeLock(isPlaying)
                scheduleIdleReleaseIfNeeded(isPlaying = isPlaying, ended = player.playbackState == Player.STATE_ENDED)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = player.currentMediaItemIndex
                val qItem = activeQueue.getOrNull(idx)
                var resumed = 0L
                if (qItem != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    val saved = extrasStore.getPlaybackPosition(qItem.remotePath)
                    if (saved > 3_000L && player.currentPosition < 2_000L) {
                        player.seekTo(saved)
                        resumed = saved
                    }
                }
                syncStateFromPlayer(updateNotification = true, resumedOverride = resumed)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    val cur = activeQueue.getOrNull(player.currentMediaItemIndex)
                    if (cur != null) {
                        extrasStore.savePlaybackPosition(cur.remotePath, 0L, 10_000L)
                    }
                    updateWakeLock(false)
                    scheduleIdleReleaseIfNeeded(isPlaying = false, ended = true)
                }
                syncStateFromPlayer(updateNotification = true)
            }
        })

        exoPlayer = player
        sharedPlayer = player

        val openAppPi = PendingIntent.getActivity(
            this, 10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openAppPi)
            .build()

        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyAuConputer:MediaPlaybackLock").apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_QUEUE -> {
                saveCurrentPosition()
                activeQueue = pendingQueue
                val startIdx = pendingStartIndex.coerceIn(0, (activeQueue.size - 1).coerceAtLeast(0))
                val first = activeQueue.getOrNull(startIdx)
                if (first == null) {
                    stopAndRelease()
                    return START_NOT_STICKY
                }
                val savedPos = extrasStore.getPlaybackPosition(first.remotePath)
                _uiState.value = MediaPlaybackUiState(
                    active = true,
                    title = first.title,
                    url = first.url,
                    remotePath = first.remotePath,
                    isVideo = first.isVideo,
                    isPlaying = true,
                    positionMs = savedPos,
                    durationMs = 0L,
                    queueIndex = startIdx,
                    queueSize = activeQueue.size,
                    resumedFromMs = savedPos
                )
                // 第一毫秒挂起 MediaStyle 前台服务，触发 HyperOS 超级岛并杜绝后台超时崩溃
                ensureForeground(buildMediaStyleNotification(_uiState.value))

                val mediaItems = activeQueue.mapIndexed { i, q ->
                    val meta = MediaMetadata.Builder()
                        .setTitle(q.title)
                        .setArtist(
                            if (activeQueue.size > 1) "my_au_nas · 第 ${i + 1}/${activeQueue.size} 集"
                            else "my_au_nas · 轻 NAS"
                        )
                        .apply {
                            artworkBytes?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                        }
                        .build()
                    MediaItem.Builder()
                        .setMediaId(q.remotePath)
                        .setUri(q.url)
                        .setMediaMetadata(meta)
                        .build()
                }

                exoPlayer?.apply {
                    setMediaItems(mediaItems, startIdx, if (savedPos > 3_000L) savedPos else 0L)
                    prepare()
                    playWhenReady = true
                }
                updateWakeLock(true)
                startProgressTicker()
            }
            ACTION_TOGGLE -> {
                exoPlayer?.let { p -> if (p.isPlaying) p.pause() else p.play() }
                syncStateFromPlayer(updateNotification = true)
            }
            ACTION_PREV -> {
                exoPlayer?.let { p ->
                    saveCurrentPosition()
                    if (p.hasPreviousMediaItem()) {
                        p.seekToPreviousMediaItem()
                    } else if (activeQueue.size > 1) {
                        p.seekTo(activeQueue.lastIndex, 0L)
                    } else {
                        p.seekTo((p.currentPosition - 15_000L).coerceAtLeast(0L))
                    }
                    p.play()
                }
                syncStateFromPlayer(updateNotification = true)
            }
            ACTION_NEXT -> {
                exoPlayer?.let { p ->
                    saveCurrentPosition()
                    if (p.hasNextMediaItem()) {
                        p.seekToNextMediaItem()
                    } else if (activeQueue.size > 1) {
                        p.seekTo(0, 0L)
                    } else {
                        val dur = p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                        p.seekTo((p.currentPosition + 15_000L).coerceAtMost(dur))
                    }
                    p.play()
                }
                syncStateFromPlayer(updateNotification = true)
            }
            ACTION_STOP -> {
                saveCurrentPosition()
                stopAndRelease()
                return START_NOT_STICKY
            }
            else -> {
                if (!_uiState.value.active) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                ensureForeground(buildMediaStyleNotification(_uiState.value))
            }
        }
        return START_STICKY
    }

    private fun saveCurrentPosition() {
        val p = exoPlayer ?: return
        val cur = activeQueue.getOrNull(p.currentMediaItemIndex) ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        extrasStore.savePlaybackPosition(cur.remotePath, p.currentPosition.coerceAtLeast(0L), dur)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrentPosition()
        val playing = exoPlayer?.isPlaying == true || _uiState.value.active
        if (!playing) {
            stopAndRelease()
        }
    }

    private fun ensureForeground(notification: Notification) {
        if (!isForegroundStarted) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
            isForegroundStarted = true
        } else {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification)
        }
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && _uiState.value.active) {
                tickCount++
                if (tickCount % 3 == 0) {
                    saveCurrentPosition()
                }
                // MediaStyle 原生进度条由 MediaSession 驱动平滑走动，无需每秒重绘通知防闪烁
                syncStateFromPlayer(updateNotification = false)
                delay(1000L)
            }
        }
    }

    private fun syncStateFromPlayer(updateNotification: Boolean, resumedOverride: Long? = null) {
        val p = exoPlayer ?: return
        val cur = _uiState.value
        if (!cur.active) return
        val idx = p.currentMediaItemIndex.coerceIn(0, (activeQueue.size - 1).coerceAtLeast(0))
        val qItem = activeQueue.getOrNull(idx)
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val updated = cur.copy(
            title = qItem?.title ?: cur.title,
            url = qItem?.url ?: cur.url,
            remotePath = qItem?.remotePath ?: cur.remotePath,
            isVideo = qItem?.isVideo ?: cur.isVideo,
            isPlaying = p.isPlaying,
            positionMs = pos,
            durationMs = dur,
            queueIndex = idx,
            queueSize = activeQueue.size.coerceAtLeast(1),
            resumedFromMs = resumedOverride ?: cur.resumedFromMs
        )
        _uiState.value = updated
        if (updateNotification) {
            ensureForeground(buildMediaStyleNotification(updated))
        }
    }

    private fun buildMediaStyleNotification(st: MediaPlaybackUiState): Notification {
        val openAppPi = PendingIntent.getActivity(
            this, 10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prevPi = serviceActionPi(15, ACTION_PREV)
        val togglePi = serviceActionPi(12, ACTION_TOGGLE)
        val nextPi = serviceActionPi(16, ACTION_NEXT)
        val stopPi = serviceActionPi(14, ACTION_STOP)
        val hasQueue = st.queueSize > 1

        val subtitle = if (hasQueue) {
            "my_au_nas · 第 ${st.queueIndex + 1}/${st.queueSize} 集"
        } else {
            if (st.isVideo) "my_au_nas · 视频后台播放" else "my_au_nas · 音频后台播放"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(
                if (st.isPlaying) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
            )
            .setLargeIcon(artworkBitmap)
            .setContentTitle(st.title.ifBlank { "my_au_nas媒体" })
            .setContentText(subtitle)
            .setOnlyAlertOnce(true)
            .setOngoing(st.isPlaying)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setContentIntent(openAppPi)
            .addAction(
                if (hasQueue) android.R.drawable.ic_media_previous else android.R.drawable.ic_media_rew,
                if (hasQueue) "上一集" else "-15s",
                prevPi
            )
            .addAction(
                if (st.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (st.isPlaying) "暂停" else "播放",
                togglePi
            )
            .addAction(
                if (hasQueue) android.R.drawable.ic_media_next else android.R.drawable.ic_media_ff,
                if (hasQueue) "下一集" else "+15s",
                nextPi
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                stopPi
            )

        // 绑定 Media3 MediaSession Style：自动激活小米 HyperOS 超级岛、锁屏媒体卡片与原生可拖动进度条！
        mediaSession?.let { session ->
            builder.setStyle(
                MediaStyleNotificationHelper.MediaStyle(session)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        }

        return builder.build()
    }

    private fun serviceActionPi(reqCode: Int, action: String): PendingIntent {
        val intent = Intent(this, MediaPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun updateWakeLock(hold: Boolean) {
        val wl = wakeLock ?: return
        runCatching {
            if (hold && !wl.isHeld) {
                wl.acquire(6 * 60 * 60 * 1000L)
            } else if (!hold && wl.isHeld) {
                wl.release()
            }
        }
    }

    private fun scheduleIdleReleaseIfNeeded(isPlaying: Boolean, ended: Boolean) {
        idleReleaseJob?.cancel()
        if (isPlaying) return
        val timeoutMs = if (ended) 30_000L else 5 * 60_000L
        idleReleaseJob = scope.launch {
            delay(timeoutMs)
            val p = exoPlayer
            if (p == null || !p.isPlaying) {
                stopAndRelease()
            }
        }
    }

    private fun stopAndRelease() {
        idleReleaseJob?.cancel()
        progressJob?.cancel()
        updateWakeLock(false)
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        activeQueue = emptyList()
        _uiState.value = MediaPlaybackUiState()
        isForegroundStarted = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        saveCurrentPosition()
        idleReleaseJob?.cancel()
        progressJob?.cancel()
        scope.cancel()
        updateWakeLock(false)
        sharedPlayer = null
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        artworkBitmap?.recycle()
        artworkBitmap = null
        artworkBytes = null
        _uiState.value = MediaPlaybackUiState()
        super.onDestroy()
    }
}

/**
 * 复用 SharedHttpPool 的轻量流式 DataSource：
 * 自动继承全局 TLS 1.3 证书 SHA-256 指纹钉扎与 HMAC-SHA256 防重放签名，
 * 并原生支持 HTTP Range 拖动进度条，确保纯 5G 直连流畅播音视频。
 */
@OptIn(UnstableApi::class)
private class SharedOkHttpDataSource(
    private val client: OkHttpClient
) : BaseDataSource(/* isNetwork = */ true) {
    private var currentUri: Uri? = null
    private var currentCall: okhttp3.Call? = null
    private var response: Response? = null
    private var inputStream: InputStream? = null
    private var bytesToRead: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun getResponseHeaders(): Map<String, List<String>> {
        return response?.headers?.toMultimap() ?: emptyMap()
    }

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)
        val reqBuilder = Request.Builder()
            .url(dataSpec.uri.toString())
            .header("Accept-Encoding", "identity")
        for ((k, v) in dataSpec.httpRequestHeaders) {
            reqBuilder.header(k, v)
        }
        val pos = dataSpec.position
        val len = dataSpec.length
        if (pos > 0L || len != C.LENGTH_UNSET.toLong()) {
            val end = if (len != C.LENGTH_UNSET.toLong()) (pos + len - 1L).toString() else ""
            reqBuilder.header("Range", "bytes=$pos-$end")
        }
        val call = client.newCall(reqBuilder.build())
        currentCall = call
        val resp = call.execute()
        response = resp
        if (!resp.isSuccessful) {
            val code = resp.code
            closeQuietly()
            throw IOException("HTTP $code")
        }
        val body = resp.body ?: run {
            closeQuietly()
            throw IOException("Empty media body")
        }
        val stream = BufferedInputStream(body.byteStream(), 262_144)
        // 若服务端忽略 Range 返回 200 且请求偏移 > 0，安全跳过前 pos 字节避免解码错位
        if (resp.code == 200 && pos > 0L) {
            var remaining = pos
            val skipBuf = ByteArray(8192)
            while (remaining > 0L) {
                val read = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                if (read == -1) {
                    closeQuietly()
                    throw IOException("Unexpected EOF while skipping to position $pos")
                }
                remaining -= read.toLong()
            }
        }
        inputStream = stream
        val contentLen = body.contentLength()
        bytesToRead = when {
            len != C.LENGTH_UNSET.toLong() -> len
            contentLen >= 0L && resp.code == 200 && pos > 0L -> (contentLen - pos).coerceAtLeast(0L)
            contentLen >= 0L -> contentLen
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesToRead == 0L) return C.RESULT_END_OF_INPUT
        val stream = inputStream ?: return C.RESULT_END_OF_INPUT
        val toRead = if (bytesToRead == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesToRead).toInt()
        }
        val n = stream.read(buffer, offset, toRead)
        if (n == -1) return C.RESULT_END_OF_INPUT
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            bytesToRead -= n.toLong()
        }
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        closeQuietly()
        if (opened) {
            opened = false
            transferEnded()
        }
        currentUri = null
    }

    private fun closeQuietly() {
        // 先 cancel Call 立即斩断未读完的大文件 TCP 流，避免 OkHttp 排空连接打满上行带宽
        runCatching { currentCall?.cancel() }
        currentCall = null
        runCatching { inputStream?.close() }
        inputStream = null
        runCatching { response?.close() }
        response = null
    }
}
