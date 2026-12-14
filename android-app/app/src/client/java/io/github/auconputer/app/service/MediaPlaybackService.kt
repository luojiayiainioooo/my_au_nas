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
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.StudyWorkspaceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

data class MediaQueueItem(
    val remotePath: String,
    val title: String,
    val url: String,
    val isVideo: Boolean = false,
    val artist: String = "",
    val album: String = "",
    val fullPath: String = remotePath
)

typealias MediaTrack = MediaQueueItem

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
    val resumedFromMs: Long = 0L,
    val errorMessage: String? = null,
    val repeatMode: Int = Player.REPEAT_MODE_ALL,
    val shuffleEnabled: Boolean = false,
    val sleepTimerRemainingMs: Long = 0L,
    val sleepAfterCurrentTrack: Boolean = false,
    val artworkBytes: ByteArray? = null,
    val artist: String = "",
    val album: String = "",
    val fullPath: String = "",
    val isFromVideoAudio: Boolean = false,
    val playlist: List<MediaTrack> = emptyList(),
    val currentIndex: Int = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaPlaybackUiState) return false
        return active == other.active &&
            title == other.title &&
            url == other.url &&
            remotePath == other.remotePath &&
            isVideo == other.isVideo &&
            isPlaying == other.isPlaying &&
            positionMs == other.positionMs &&
            durationMs == other.durationMs &&
            queueIndex == other.queueIndex &&
            queueSize == other.queueSize &&
            resumedFromMs == other.resumedFromMs &&
            errorMessage == other.errorMessage &&
            repeatMode == other.repeatMode &&
            shuffleEnabled == other.shuffleEnabled &&
            sleepTimerRemainingMs == other.sleepTimerRemainingMs &&
            sleepAfterCurrentTrack == other.sleepAfterCurrentTrack &&
            artworkBytes.contentEquals(other.artworkBytes) &&
            artist == other.artist &&
            album == other.album &&
            fullPath == other.fullPath &&
            isFromVideoAudio == other.isFromVideoAudio &&
            playlist == other.playlist &&
            currentIndex == other.currentIndex
    }

    override fun hashCode(): Int {
        var result = active.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + url.hashCode()
        result = 31 * result + remotePath.hashCode()
        result = 31 * result + isVideo.hashCode()
        result = 31 * result + isPlaying.hashCode()
        result = 31 * result + positionMs.hashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + queueIndex
        result = 31 * result + queueSize
        result = 31 * result + resumedFromMs.hashCode()
        result = 31 * result + (errorMessage?.hashCode() ?: 0)
        result = 31 * result + repeatMode
        result = 31 * result + shuffleEnabled.hashCode()
        result = 31 * result + sleepTimerRemainingMs.hashCode()
        result = 31 * result + sleepAfterCurrentTrack.hashCode()
        result = 31 * result + (artworkBytes?.contentHashCode() ?: 0)
        result = 31 * result + artist.hashCode()
        result = 31 * result + album.hashCode()
        result = 31 * result + fullPath.hashCode()
        result = 31 * result + isFromVideoAudio.hashCode()
        result = 31 * result + playlist.hashCode()
        result = 31 * result + currentIndex
        return result
    }
}

typealias PlaybackState = MediaPlaybackUiState

private data class ExtractedTrackMeta(
    val artist: String,
    val album: String,
    val artworkBytes: ByteArray?,
    val artworkBitmap: Bitmap?
)

private data class PendingPlayRequest(
    val queue: List<MediaQueueItem>,
    val startIndex: Int,
    val startPositionMs: Long,
    val isFromVideoAudio: Boolean
)

/**
 * 后台媒体与音乐播放前台服务（深度适配 HyperOS 超级岛 / 系统灵动胶囊 + 全功能音乐控制台）
 * - 使用 Media3 MediaSession + MediaStyleNotificationHelper.MediaStyle 对接系统超级岛与锁屏控制中心
 * - 切歌时在 IO 线程异步提取内嵌封面、歌手与专辑，严格压缩封面 <= 512x512 / 512KB 防止 Binder 超限
 * - 支持列表循环 / 单曲循环 / 随机播放、睡眠定时、指定曲目跳转、视频后台听课无缝进度接力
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
        private const val MAX_ARTWORK_BYTES = 256 * 1024
        private const val MAX_ARTWORK_DIM = 512
        private const val MAX_DEFAULT_ART_DIM = 256
        private const val MAX_DEFAULT_ART_BYTES = 64 * 1024
        private const val MAX_ARTWORK_PROBE_BYTES = 1536 * 1024

        private val MEDIA_EXT_REGEX = Regex(
            "\\.(mp3|flac|m4a|aac|ogg|opus|wav|wma|ape|alac|mp4|mkv|webm|mov|avi|m4v)$",
            RegexOption.IGNORE_CASE
        )

        @Volatile
        var sharedPlayer: ExoPlayer? = null
            private set

        private val _sharedPlayerFlow = MutableStateFlow<ExoPlayer?>(null)
        val sharedPlayerFlow: StateFlow<ExoPlayer?> = _sharedPlayerFlow.asStateFlow()

        @Volatile
        private var activeInstance: MediaPlaybackService? = null

        @Volatile
        private var mediaSimpleCache: SimpleCache? = null

        @OptIn(UnstableApi::class)
        private fun getOrCreateCache(ctx: Context): SimpleCache {
            mediaSimpleCache?.let { return it }
            return synchronized(this) {
                mediaSimpleCache ?: run {
                    val oldDir = File(ctx.applicationContext.cacheDir, "media_stream_cache")
                    if (oldDir.exists()) runCatching { oldDir.deleteRecursively() }
                    val dir = File(ctx.applicationContext.cacheDir, "media_stream_cache_v2").apply { mkdirs() }
                    val evictor = LeastRecentlyUsedCacheEvictor(128L * 1024L * 1024L)
                    val db = StandaloneDatabaseProvider(ctx.applicationContext)
                    SimpleCache(dir, evictor, db).also { mediaSimpleCache = it }
                }
            }
        }

        @Volatile
        private var pendingRequest: PendingPlayRequest? = null

        private val _uiState = MutableStateFlow(MediaPlaybackUiState())
        val uiState: StateFlow<MediaPlaybackUiState> = _uiState.asStateFlow()
        val playbackState: StateFlow<PlaybackState> get() = uiState

        fun stripExtension(name: String): String = name.replace(MEDIA_EXT_REGEX, "").ifBlank { name }

        @JvmOverloads
        fun play(
            context: Context,
            url: String,
            title: String,
            isVideo: Boolean,
            remotePath: String = title,
            startPositionMs: Long = 0L,
            isFromVideoAudio: Boolean = false
        ) {
            playQueue(
                context = context,
                items = listOf(MediaQueueItem(remotePath = remotePath, title = title, url = url, isVideo = isVideo)),
                startIndex = 0,
                startPositionMs = startPositionMs,
                isFromVideoAudio = isFromVideoAudio
            )
        }

        @JvmOverloads
        fun playQueue(
            context: Context,
            items: List<MediaQueueItem>,
            startIndex: Int,
            startPositionMs: Long = 0L,
            isFromVideoAudio: Boolean = false
        ) {
            if (items.isEmpty()) return
            pendingRequest = PendingPlayRequest(
                queue = items.toList(),
                startIndex = startIndex.coerceIn(0, items.lastIndex),
                startPositionMs = startPositionMs.coerceAtLeast(0L),
                isFromVideoAudio = isFromVideoAudio
            )
            val intent = Intent(context, MediaPlaybackService::class.java).setAction(ACTION_PLAY_QUEUE)
            runCatching { context.startForegroundService(intent) }.onFailure { e ->
                android.util.Log.w("MediaPlaybackService", "startForegroundService failed: ${e.message}")
            }
        }

        @JvmOverloads
        fun togglePlayPause(context: Context? = null) {
            val svc = activeInstance
            if (svc != null) {
                svc.dispatchMain { svc.performTogglePlayPause() }
                return
            }
            context?.let {
                runCatching { it.startService(Intent(it, MediaPlaybackService::class.java).setAction(ACTION_TOGGLE)) }
            }
        }

        @JvmOverloads
        fun skipNext(context: Context? = null) {
            val svc = activeInstance
            if (svc != null) {
                svc.dispatchMain { svc.performSkipNext() }
                return
            }
            context?.let {
                runCatching { it.startService(Intent(it, MediaPlaybackService::class.java).setAction(ACTION_NEXT)) }
            }
        }

        @JvmOverloads
        fun skipPrevious(context: Context? = null) {
            val svc = activeInstance
            if (svc != null) {
                svc.dispatchMain { svc.performSkipPrevious() }
                return
            }
            context?.let {
                runCatching { it.startService(Intent(it, MediaPlaybackService::class.java).setAction(ACTION_PREV)) }
            }
        }

        fun skipToIndex(index: Int) {
            val svc = activeInstance ?: return
            svc.dispatchMain { svc.performSkipToIndex(index) }
        }

        fun seekTo(positionMs: Long) {
            val svc = activeInstance
            if (svc != null) {
                svc.dispatchMain { svc.performSeekTo(positionMs) }
            } else {
                runCatching { sharedPlayer?.seekTo(positionMs.coerceAtLeast(0L)) }
            }
        }

        fun cyclePlayMode() {
            val svc = activeInstance ?: return
            svc.dispatchMain { svc.performCyclePlayMode() }
        }

        fun setSleepTimer(minutes: Int, afterCurrent: Boolean = false) {
            val svc = activeInstance ?: return
            svc.dispatchMain { svc.performSetSleepTimer(minutes, afterCurrent) }
        }

        @JvmOverloads
        fun stopPlayback(context: Context? = null) {
            val svc = activeInstance
            if (svc != null) {
                svc.dispatchMain {
                    svc.saveCurrentPosition()
                    svc.stopAndRelease()
                }
                return
            }
            context?.let {
                val intent = Intent(it, MediaPlaybackService::class.java).setAction(ACTION_STOP)
                runCatching { it.startService(intent) }
            }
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
    private var sleepTimerJob: Job? = null
    private var metadataJob: Job? = null
    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var defaultArtworkBitmap: Bitmap? = null
    private var defaultArtworkBytes: ByteArray? = null
    private var currentTrackArtworkBitmap: Bitmap? = null
    private var currentTrackArtworkBytes: ByteArray? = null
    private var currentTrackArtist: String = ""
    private var currentTrackAlbum: String = ""
    private var currentIsFromVideoAudio: Boolean = false
    private var sleepTimerRemainingMs: Long = 0L
    private var sleepAfterCurrentTrack: Boolean = false
    private var isForegroundStarted = false
    private lateinit var extrasStore: NasExtrasStore
    private lateinit var studyStore: StudyWorkspaceStore
    private lateinit var metadataHttpClient: OkHttpClient

    private val trackMetaCache = object : LruCache<String, ExtractedTrackMeta>(24) {}
    private var activeQueue: List<MediaQueueItem> = emptyList()
    private var tickCount: Int = 0

    private fun dispatchMain(block: () -> Unit) {
        scope.launch { block() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        extrasStore = NasExtrasStore(applicationContext)
        studyStore = StudyWorkspaceStore.get(applicationContext)
        metadataHttpClient = SharedHttpPool.newClient(connectSec = 6, readSec = 10, writeSec = 10)

        val ch = NotificationChannel(
            CHANNEL_ID,
            "后台媒体播放（超级岛与进度控制）",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "在系统超级岛与锁屏展示专辑封面、可拖动进度条、上一首、暂停/播放、下一首与停止"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)

        runCatching {
            val rawBmp = BitmapFactory.decodeResource(resources, R.drawable.ic_launcher_foreground_img)
            if (rawBmp != null) {
                val maxSide = maxOf(rawBmp.width, rawBmp.height)
                val scaledBmp = if (maxSide > MAX_DEFAULT_ART_DIM) {
                    val ratio = MAX_DEFAULT_ART_DIM.toFloat() / maxSide.toFloat()
                    val w = (rawBmp.width * ratio).toInt().coerceAtLeast(1)
                    val h = (rawBmp.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(rawBmp, w, h, true).also {
                        if (it !== rawBmp) rawBmp.recycle()
                    }
                } else {
                    rawBmp
                }
                var q = 85
                var bytes = ByteArrayOutputStream().use { out ->
                    scaledBmp.compress(Bitmap.CompressFormat.JPEG, q, out)
                    out.toByteArray()
                }
                while (bytes.size > MAX_DEFAULT_ART_BYTES && q > 40) {
                    q -= 15
                    bytes = ByteArrayOutputStream().use { out ->
                        scaledBmp.compress(Bitmap.CompressFormat.JPEG, q, out)
                        out.toByteArray()
                    }
                }
                defaultArtworkBitmap = scaledBmp
                defaultArtworkBytes = bytes.takeIf { it.size <= MAX_DEFAULT_ART_BYTES }
            }
        }

        val mediaHttpClient = SharedHttpPool.newClient(connectSec = 10, readSec = 30, writeSec = 15)
        val rawHttpFactory = DataSource.Factory { SharedOkHttpDataSource(mediaHttpClient) }
        val upstreamFactory = DefaultDataSource.Factory(this, rawHttpFactory)
        val httpFactory = runCatching {
            CacheDataSource.Factory()
                .setCache(getOrCreateCache(this))
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }.getOrElse { upstreamFactory }

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                4_000,  // minBufferMs
                25_000, // maxBufferMs
                200,    // bufferForPlaybackMs（极速首帧起播）
                300     // bufferForPlaybackAfterRebufferMs（拖动进度条极速出画/出声）
            )
            .setBackBuffer(10_000, true)
            .setTargetBufferBytes(12 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
            .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)

        val player = runCatching {
            ExoPlayer.Builder(this)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory, extractorsFactory))
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttrs, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()
                .apply {
                    // 拖动进度条直跳最近关键帧，秒出画不卡缓冲
                    setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    repeatMode = Player.REPEAT_MODE_ALL
                    shuffleModeEnabled = false
                }
        }.onFailure { e ->
            android.util.Log.e("MediaPlaybackService", "ExoPlayer init failed: ${e.message}", e)
            _uiState.value = _uiState.value.copy(
                isPlaying = false,
                errorMessage = "播放器初始化失败: ${e.message ?: "硬件解码异常"}"
            )
            stopSelf()
        }.getOrNull() ?: return

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                saveCurrentPosition()
                syncStateFromPlayer(updateNotification = true, clearError = isPlaying)
                updateWakeLock(isPlaying)
                scheduleIdleReleaseIfNeeded(isPlaying = isPlaying, ended = player.playbackState == Player.STATE_ENDED)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    syncStateFromPlayer(updateNotification = true, clearError = true)
                    return
                }
                if (sleepAfterCurrentTrack &&
                    (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                ) {
                    sleepAfterCurrentTrack = false
                    sleepTimerRemainingMs = 0L
                    runCatching {
                        player.pause()
                        player.seekTo(0L)
                    }
                    updateWakeLock(false)
                    syncStateFromPlayer(updateNotification = true, clearError = true)
                    scheduleIdleReleaseIfNeeded(isPlaying = false, ended = false)
                    return
                }

                val idx = player.currentMediaItemIndex
                val qItem = activeQueue.getOrNull(idx)
                var resumed = 0L
                if (qItem != null) {
                    val saved = resolveSavedPosition(qItem)
                    if (saved > 3_000L && player.currentPosition < 2_000L) {
                        runCatching { player.seekTo(saved) }
                        resumed = saved
                    }
                }
                resetCurrentTrackMetadata(qItem)
                syncStateFromPlayer(updateNotification = true, resumedOverride = resumed, clearError = true)
                if (qItem != null) {
                    launchTrackMetadataExtraction(qItem, idx)
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val idx = player.currentMediaItemIndex
                val qItem = activeQueue.getOrNull(idx) ?: return
                val streamArtist = mediaMetadata.artist?.toString()?.trim().orEmpty()
                val streamAlbum = mediaMetadata.albumTitle?.toString()?.trim().orEmpty()
                val streamArt = mediaMetadata.artworkData
                var updated = false
                if (currentTrackArtist.isBlank() && streamArtist.isNotBlank() && !streamArtist.startsWith("my_au_nas")) {
                    currentTrackArtist = streamArtist
                    updated = true
                }
                if (currentTrackAlbum.isBlank() && streamAlbum.isNotBlank() && streamAlbum != "轻 NAS 媒体库") {
                    currentTrackAlbum = streamAlbum
                    updated = true
                }
                if (currentTrackArtworkBytes == null && streamArt != null && streamArt.isNotEmpty()) {
                    scope.launch {
                        val compressed = withContext(Dispatchers.IO) { compressArtwork(streamArt) }
                        if (compressed != null && activeQueue.getOrNull(player.currentMediaItemIndex)?.remotePath == qItem.remotePath) {
                            currentTrackArtworkBytes = compressed.first
                            currentTrackArtworkBitmap = compressed.second
                            trackMetaCache.put(
                                qItem.remotePath,
                                ExtractedTrackMeta(currentTrackArtist, currentTrackAlbum, compressed.first, compressed.second)
                            )
                            syncStateFromPlayer(updateNotification = true)
                        }
                    }
                } else if (updated) {
                    syncStateFromPlayer(updateNotification = true)
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                syncStateFromPlayer(updateNotification = false)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                syncStateFromPlayer(updateNotification = false)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    val cur = activeQueue.getOrNull(player.currentMediaItemIndex)
                    if (cur != null && !studyStore.isPathProtected(cur.fullPath)) {
                        extrasStore.savePlaybackPosition(cur.remotePath, 0L, 10_000L)
                        studyStore.saveMediaProgress(cur.fullPath, 0L, 10_000L)
                    }
                    if (sleepAfterCurrentTrack) {
                        sleepAfterCurrentTrack = false
                        sleepTimerRemainingMs = 0L
                    }
                    updateWakeLock(false)
                    scheduleIdleReleaseIfNeeded(isPlaying = false, ended = true)
                }
                syncStateFromPlayer(updateNotification = true)
            }

            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.w("MediaPlaybackService", "ExoPlayer error: ${error.errorCodeName} ${error.message}")
                updateWakeLock(false)
                scheduleIdleReleaseIfNeeded(isPlaying = false, ended = false)
                syncStateFromPlayer(
                    updateNotification = true,
                    errorOverride = "播放出错 (${error.errorCodeName}): ${error.localizedMessage ?: "媒体格式或网络异常"}"
                )
            }
        })

        exoPlayer = player
        sharedPlayer = player
        _sharedPlayerFlow.value = player

        val openAppPi = PendingIntent.getActivity(
            this, 10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = runCatching {
            MediaSession.Builder(this, player)
                .setSessionActivity(openAppPi)
                .setCallback(object : MediaSession.Callback {})
                .build()
        }.onFailure { e ->
            android.util.Log.w("MediaPlaybackService", "MediaSession init failed: ${e.message}")
        }.getOrNull()

        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyAuConputer:MediaPlaybackLock")?.apply {
                setReferenceCounted(false)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_QUEUE -> {
                saveCurrentPosition()
                val req = pendingRequest
                pendingRequest = null
                if (req == null || req.queue.isEmpty()) {
                    ensureForeground(buildMediaStyleNotification(_uiState.value))
                    stopAndRelease()
                    return START_NOT_STICKY
                }
                activeQueue = req.queue
                val startIdx = req.startIndex.coerceIn(0, (activeQueue.size - 1).coerceAtLeast(0))
                val explicitStartPos = req.startPositionMs
                currentIsFromVideoAudio = req.isFromVideoAudio

                val first = activeQueue.getOrNull(startIdx)
                if (first == null) {
                    ensureForeground(buildMediaStyleNotification(_uiState.value))
                    stopAndRelease()
                    return START_NOT_STICKY
                }
                val initialPos = if (explicitStartPos > 0L) explicitStartPos else resolveSavedPosition(first)
                resetCurrentTrackMetadata(first)

                val p = exoPlayer
                val repeat = p?.repeatMode ?: Player.REPEAT_MODE_ALL
                val shuffle = p?.shuffleModeEnabled ?: false

                _uiState.value = MediaPlaybackUiState(
                    active = true,
                    title = first.title,
                    url = first.url,
                    remotePath = first.remotePath,
                    isVideo = first.isVideo,
                    isPlaying = true,
                    positionMs = initialPos,
                    durationMs = 0L,
                    queueIndex = startIdx,
                    queueSize = activeQueue.size,
                    resumedFromMs = initialPos,
                    errorMessage = null,
                    repeatMode = repeat,
                    shuffleEnabled = shuffle,
                    sleepTimerRemainingMs = sleepTimerRemainingMs,
                    sleepAfterCurrentTrack = sleepAfterCurrentTrack,
                    artworkBytes = currentTrackArtworkBytes,
                    artist = currentTrackArtist,
                    album = currentTrackAlbum,
                    fullPath = first.fullPath,
                    isFromVideoAudio = currentIsFromVideoAudio,
                    playlist = activeQueue,
                    currentIndex = startIdx
                )
                ensureForeground(buildMediaStyleNotification(_uiState.value))

                if (p == null) {
                    _uiState.value = _uiState.value.copy(isPlaying = false, errorMessage = "播放器未就绪")
                    return START_NOT_STICKY
                }
                val mediaItems = activeQueue.mapIndexed { i, q ->
                    buildMediaItemForQueue(q, i, activeQueue.size)
                }

                runCatching {
                    val seekOnStart = if (explicitStartPos > 0L) explicitStartPos else if (initialPos > 3_000L) initialPos else 0L
                    p.setMediaItems(mediaItems, startIdx, seekOnStart)
                    p.prepare()
                    p.playWhenReady = true
                }.onFailure { e ->
                    android.util.Log.w("MediaPlaybackService", "prepare failed: ${e.message}")
                    _uiState.value = _uiState.value.copy(isPlaying = false, errorMessage = "无法加载媒体: ${e.message ?: "链接无效"}")
                }
                updateWakeLock(true)
                startProgressTicker()
                launchTrackMetadataExtraction(first, startIdx)
            }
            ACTION_TOGGLE -> performTogglePlayPause()
            ACTION_PREV -> performSkipPrevious()
            ACTION_NEXT -> performSkipNext()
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

    private fun performTogglePlayPause() {
        runCatching {
            exoPlayer?.let { p ->
                if (p.isPlaying) {
                    p.pause()
                } else {
                    if (p.playbackState == Player.STATE_ENDED) {
                        p.seekTo(0L)
                    }
                    p.play()
                }
            }
        }
        syncStateFromPlayer(updateNotification = true)
    }

    private fun performSkipPrevious() {
        runCatching {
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
        }
        syncStateFromPlayer(updateNotification = true, clearError = true)
    }

    private fun performSkipNext() {
        runCatching {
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
        }
        syncStateFromPlayer(updateNotification = true, clearError = true)
    }

    private fun performSkipToIndex(index: Int) {
        val p = exoPlayer ?: return
        if (activeQueue.isEmpty()) return
        val safeIdx = index.coerceIn(0, activeQueue.lastIndex)
        runCatching {
            saveCurrentPosition()
            p.seekTo(safeIdx, 0L)
            p.play()
        }
        syncStateFromPlayer(updateNotification = true, clearError = true)
    }

    private fun performSeekTo(positionMs: Long) {
        val p = exoPlayer ?: return
        runCatching {
            val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            val target = if (dur != null) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
            p.seekTo(target)
        }
        syncStateFromPlayer(updateNotification = false)
    }

    private fun performCyclePlayMode() {
        val p = exoPlayer ?: return
        when {
            p.shuffleModeEnabled -> {
                // 随机播放 -> 列表循环
                p.shuffleModeEnabled = false
                p.repeatMode = Player.REPEAT_MODE_ALL
            }
            p.repeatMode == Player.REPEAT_MODE_ALL -> {
                // 列表循环 -> 单曲循环
                p.shuffleModeEnabled = false
                p.repeatMode = Player.REPEAT_MODE_ONE
            }
            p.repeatMode == Player.REPEAT_MODE_ONE -> {
                // 单曲循环 -> 随机播放
                p.repeatMode = Player.REPEAT_MODE_ALL
                p.shuffleModeEnabled = true
            }
            else -> {
                p.shuffleModeEnabled = false
                p.repeatMode = Player.REPEAT_MODE_ALL
            }
        }
        syncStateFromPlayer(updateNotification = false)
    }

    private fun performSetSleepTimer(minutes: Int, afterCurrent: Boolean) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (afterCurrent) {
            sleepAfterCurrentTrack = true
            sleepTimerRemainingMs = 0L
            syncStateFromPlayer(updateNotification = false)
            return
        }
        sleepAfterCurrentTrack = false
        if (minutes <= 0) {
            sleepTimerRemainingMs = 0L
            syncStateFromPlayer(updateNotification = false)
            return
        }
        sleepTimerRemainingMs = minutes.toLong() * 60_000L
        syncStateFromPlayer(updateNotification = false)
        sleepTimerJob = scope.launch {
            while (isActive && _uiState.value.active && sleepTimerRemainingMs > 0L) {
                delay(1000L)
                sleepTimerRemainingMs = (sleepTimerRemainingMs - 1000L).coerceAtLeast(0L)
                if (sleepTimerRemainingMs <= 0L) {
                    runCatching { exoPlayer?.pause() }
                    runCatching { saveCurrentPosition() }
                    updateWakeLock(false)
                    syncStateFromPlayer(updateNotification = true)
                    break
                } else {
                    syncStateFromPlayer(updateNotification = false)
                }
            }
        }
    }

    private fun resolveSavedPosition(item: MediaQueueItem): Long {
        val fromExtras = extrasStore.getPlaybackPosition(item.remotePath)
        if (fromExtras > 3_000L) return fromExtras
        val fromStudy = studyStore.getMediaProgress(item.fullPath)
        return if (fromStudy > 3_000L) fromStudy else 0L
    }

    private fun buildMediaItemForQueue(q: MediaQueueItem, index: Int, total: Int): MediaItem {
        val cached = trackMetaCache.get(q.remotePath)
        val displayTitle = stripExtension(q.title)
        val artistText = cached?.artist?.ifBlank { null }
            ?: q.artist.ifBlank { null }
            ?: if (total > 1) "my_au_nas · 第 ${index + 1}/$total 首" else "my_au_nas · 轻 NAS"
        val albumText = cached?.album?.ifBlank { null }
            ?: q.album.ifBlank { null }
            ?: q.fullPath.substringBeforeLast('/', "").substringAfterLast('/').ifBlank { "轻 NAS 媒体库" }
        val meta = MediaMetadata.Builder()
            .setTitle(displayTitle)
            .setDisplayTitle(displayTitle)
            .setArtist(artistText)
            .setAlbumTitle(albumText)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(if (q.isVideo) MediaMetadata.MEDIA_TYPE_VIDEO else MediaMetadata.MEDIA_TYPE_MUSIC)
            .build()
        return MediaItem.Builder()
            .setMediaId(q.remotePath)
            .setUri(q.url)
            .setMediaMetadata(meta)
            .build()
    }

    private fun resetCurrentTrackMetadata(qItem: MediaQueueItem?) {
        if (qItem == null) {
            currentTrackArtist = ""
            currentTrackAlbum = ""
            currentTrackArtworkBytes = null
            currentTrackArtworkBitmap = null
            return
        }
        val cached = trackMetaCache.get(qItem.remotePath)
        if (cached != null) {
            currentTrackArtist = cached.artist.ifBlank { qItem.artist }
            currentTrackAlbum = cached.album.ifBlank { qItem.album }
            currentTrackArtworkBytes = cached.artworkBytes
            currentTrackArtworkBitmap = cached.artworkBitmap
        } else {
            currentTrackArtist = qItem.artist
            currentTrackAlbum = qItem.album
            currentTrackArtworkBytes = null
            currentTrackArtworkBitmap = null
        }
    }

    private fun launchTrackMetadataExtraction(item: MediaQueueItem, expectedIndex: Int) {
        metadataJob?.cancel()
        // 在线播放视频时无需后台拉取音频封面并 replaceMediaItem，避免起播或拖动被打断
        if (item.isVideo && !currentIsFromVideoAudio) return
        val cached = trackMetaCache.get(item.remotePath)
        if (cached != null) {
            updatePlayerMediaItemMetadata(expectedIndex, item, cached)
            return
        }
        metadataJob = scope.launch {
            val extracted = withContext(Dispatchers.IO) {
                extractTrackMetadataAndArtwork(item)
            } ?: return@launch
            if (!isActive) return@launch
            val p = exoPlayer ?: return@launch
            val curIdx = p.currentMediaItemIndex
            val curItem = activeQueue.getOrNull(curIdx) ?: return@launch
            if (curItem.remotePath != item.remotePath) return@launch

            trackMetaCache.put(item.remotePath, extracted)
            currentTrackArtist = extracted.artist.ifBlank { item.artist }
            currentTrackAlbum = extracted.album.ifBlank { item.album }
            currentTrackArtworkBytes = extracted.artworkBytes
            currentTrackArtworkBitmap = extracted.artworkBitmap

            updatePlayerMediaItemMetadata(curIdx, item, extracted)
            syncStateFromPlayer(updateNotification = true)
        }
    }

    private fun updatePlayerMediaItemMetadata(index: Int, qItem: MediaQueueItem, metaData: ExtractedTrackMeta) {
        val p = exoPlayer ?: return
        if (index !in 0 until p.mediaItemCount) return
        val existing = p.getMediaItemAt(index)
        if (existing.mediaId != qItem.remotePath) return

        // 清理非当前曲目的内联封面，确保队列中至多只有当前曲目携带 <= 256KB 封面，防止 Binder IPC 超限
        for (i in 0 until p.mediaItemCount) {
            if (i != index) {
                val other = p.getMediaItemAt(i)
                if (other.mediaMetadata.artworkData != null) {
                    val strippedMeta = other.mediaMetadata.buildUpon()
                        .setArtworkData(null, null)
                        .build()
                    runCatching { p.replaceMediaItem(i, other.buildUpon().setMediaMetadata(strippedMeta).build()) }
                }
            }
        }

        val displayTitle = stripExtension(qItem.title)
        val artistText = metaData.artist.ifBlank {
            if (activeQueue.size > 1) "my_au_nas · 第 ${index + 1}/${activeQueue.size} 首"
            else "my_au_nas · 轻 NAS"
        }
        val albumText = metaData.album.ifBlank {
            qItem.fullPath.substringBeforeLast('/', "").substringAfterLast('/').ifBlank { "轻 NAS 媒体库" }
        }
        val artForSession = metaData.artworkBytes?.takeIf { it.size <= MAX_ARTWORK_BYTES }
            ?: defaultArtworkBytes?.takeIf { it.size <= MAX_ARTWORK_BYTES }
        val newMeta = MediaMetadata.Builder()
            .setTitle(displayTitle)
            .setDisplayTitle(displayTitle)
            .setArtist(artistText)
            .setAlbumTitle(albumText)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(if (qItem.isVideo) MediaMetadata.MEDIA_TYPE_VIDEO else MediaMetadata.MEDIA_TYPE_MUSIC)
            .apply {
                artForSession?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
            }
            .build()
        val updated = existing.buildUpon().setMediaMetadata(newMeta).build()
        runCatching { p.replaceMediaItem(index, updated) }
    }

    private suspend fun extractTrackMetadataAndArtwork(item: MediaQueueItem): ExtractedTrackMeta? {
        return withTimeoutOrNull(6_000L) {
            val retriever = MediaMetadataRetriever()
            var tempProbeFile: File? = null
            try {
                val cachedLocal = studyStore.resolveCachedFile(item.fullPath)
                var sourceReady = false
                if (cachedLocal != null && cachedLocal.isFile && cachedLocal.length() > 0L) {
                    runCatching {
                        retriever.setDataSource(cachedLocal.absolutePath)
                        sourceReady = true
                    }
                }
                if (!sourceReady && (item.url.startsWith("file://") || item.url.startsWith("/"))) {
                    val path = if (item.url.startsWith("file://")) Uri.parse(item.url).path else item.url
                    if (!path.isNullOrBlank() && File(path).isFile) {
                        runCatching {
                            retriever.setDataSource(path)
                            sourceReady = true
                        }
                    }
                }
                // 统一通过 SharedHttpPool Range 探针（1.5MB）落盘后本地解析，防阻塞并自动继承 TLS 钉扎与签名
                if (!sourceReady && !item.isVideo && item.url.startsWith("http", ignoreCase = true)) {
                    tempProbeFile = downloadProbeHeader(item.url)
                    if (tempProbeFile != null && tempProbeFile.length() > 0L) {
                        sourceReady = runCatching {
                            retriever.setDataSource(tempProbeFile.absolutePath)
                            true
                        }.getOrDefault(false)
                    }
                }
                if (!sourceReady) return@withTimeoutOrNull null

                val artist = runCatching {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty()
                }.getOrDefault("")
                val album = runCatching {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim().orEmpty()
                }.getOrDefault("")
                val rawPic = runCatching { retriever.embeddedPicture }.getOrNull()
                val compressed = if (rawPic != null && rawPic.isNotEmpty()) compressArtwork(rawPic) else null

                if (artist.isBlank() && album.isBlank() && compressed == null) {
                    null
                } else {
                    ExtractedTrackMeta(
                        artist = artist,
                        album = album,
                        artworkBytes = compressed?.first,
                        artworkBitmap = compressed?.second
                    )
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
                runCatching { tempProbeFile?.delete() }
            }
        }
    }

    private fun downloadProbeHeader(url: String): File? {
        var tmp: File? = null
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=0-${MAX_ARTWORK_PROBE_BYTES - 1}")
                .build()
            metadataHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val file = File(cacheDir, "art_probe_${System.nanoTime()}.tmp")
                tmp = file
                body.byteStream().use { inp ->
                    FileOutputStream(file).use { out ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (total < MAX_ARTWORK_PROBE_BYTES) {
                            val n = inp.read(buf, 0, minOf(buf.size, MAX_ARTWORK_PROBE_BYTES - total))
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            total += n
                        }
                    }
                }
                if (file.length() > 0L) file else {
                    runCatching { file.delete() }
                    null
                }
            }
        } catch (_: Throwable) {
            runCatching { tmp?.delete() }
            null
        }
    }

    private fun compressArtwork(rawBytes: ByteArray): Pair<ByteArray, Bitmap>? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (bounds.outWidth / sample > MAX_ARTWORK_DIM * 2 ||
                bounds.outHeight / sample > MAX_ARTWORK_DIM * 2
            ) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return@runCatching null

            val needsResize = decoded.width > MAX_ARTWORK_DIM || decoded.height > MAX_ARTWORK_DIM
            var currentBmp = if (needsResize) {
                val ratio = minOf(
                    MAX_ARTWORK_DIM.toFloat() / decoded.width.toFloat(),
                    MAX_ARTWORK_DIM.toFloat() / decoded.height.toFloat()
                )
                val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            if (rawBytes.size <= MAX_ARTWORK_BYTES && !needsResize) {
                return@runCatching rawBytes to currentBmp
            }

            fun encodeJpeg(bmp: Bitmap, quality: Int): ByteArray =
                ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    out.toByteArray()
                }

            var quality = 85
            var jpegBytes = encodeJpeg(currentBmp, quality)
            while (jpegBytes.size > MAX_ARTWORK_BYTES && quality > 45) {
                quality -= 15
                jpegBytes = encodeJpeg(currentBmp, quality)
            }
            var scaleSteps = 0
            while (jpegBytes.size > MAX_ARTWORK_BYTES && scaleSteps < 4 && currentBmp.width > 64 && currentBmp.height > 64) {
                scaleSteps++
                val nextW = (currentBmp.width * 0.75f).toInt().coerceAtLeast(64)
                val nextH = (currentBmp.height * 0.75f).toInt().coerceAtLeast(64)
                val smaller = Bitmap.createScaledBitmap(currentBmp, nextW, nextH, true)
                if (smaller !== currentBmp) currentBmp.recycle()
                currentBmp = smaller
                jpegBytes = encodeJpeg(currentBmp, 70)
                if (jpegBytes.size > MAX_ARTWORK_BYTES) {
                    jpegBytes = encodeJpeg(currentBmp, 50)
                }
            }
            if (jpegBytes.size > MAX_ARTWORK_BYTES) {
                currentBmp.recycle()
                return@runCatching null
            }
            jpegBytes to currentBmp
        }.getOrNull()
    }

    private fun saveCurrentPosition() {
        val p = exoPlayer ?: return
        val cur = activeQueue.getOrNull(p.currentMediaItemIndex) ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        if (!studyStore.isPathProtected(cur.fullPath)) {
            extrasStore.savePlaybackPosition(cur.remotePath, pos, dur)
            studyStore.saveMediaProgress(cur.fullPath, pos, dur)
        }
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
            val ok = runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            }.onFailure { e ->
                android.util.Log.w("MediaPlaybackService", "startForeground failed: ${e.message}")
                stopAndRelease()
            }.isSuccess
            if (ok) isForegroundStarted = true
        } else {
            runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, notification) }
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
                syncStateFromPlayer(updateNotification = false)
                delay(1000L)
            }
        }
    }

    private fun syncStateFromPlayer(
        updateNotification: Boolean,
        resumedOverride: Long? = null,
        errorOverride: String? = null,
        clearError: Boolean = false
    ) {
        val p = exoPlayer ?: return
        val cur = _uiState.value
        if (!cur.active) return
        val idx = p.currentMediaItemIndex.coerceIn(0, (activeQueue.size - 1).coerceAtLeast(0))
        val qItem = activeQueue.getOrNull(idx)
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val nextError = when {
            errorOverride != null -> errorOverride
            clearError -> null
            else -> cur.errorMessage
        }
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
            resumedFromMs = resumedOverride ?: cur.resumedFromMs,
            errorMessage = nextError,
            repeatMode = p.repeatMode,
            shuffleEnabled = p.shuffleModeEnabled,
            sleepTimerRemainingMs = sleepTimerRemainingMs,
            sleepAfterCurrentTrack = sleepAfterCurrentTrack,
            artworkBytes = currentTrackArtworkBytes,
            artist = currentTrackArtist,
            album = currentTrackAlbum,
            fullPath = qItem?.fullPath ?: cur.fullPath,
            isFromVideoAudio = currentIsFromVideoAudio,
            playlist = activeQueue,
            currentIndex = idx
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

        val subtitle = buildString {
            if (st.artist.isNotBlank()) {
                append(st.artist)
            } else if (hasQueue) {
                append("my_au_nas · 第 ${st.queueIndex + 1}/${st.queueSize} 首")
            } else {
                append(if (st.isVideo) "my_au_nas · 视频后台播放" else "my_au_nas · 音频后台播放")
            }
            if (st.album.isNotBlank()) {
                append(" · ")
                append(st.album)
            }
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(
                if (st.isPlaying) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
            )
            .setLargeIcon(currentTrackArtworkBitmap ?: defaultArtworkBitmap)
            .setContentTitle(stripExtension(st.title).ifBlank { "my_au_nas 媒体" })
            .setContentText(subtitle)
            .setOnlyAlertOnce(true)
            .setOngoing(st.isPlaying)
            .setDeleteIntent(stopPi)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setContentIntent(openAppPi)
            .addAction(
                if (hasQueue) android.R.drawable.ic_media_previous else android.R.drawable.ic_media_rew,
                if (hasQueue) "上一首" else "-15s",
                prevPi
            )
            .addAction(
                if (st.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (st.isPlaying) "暂停" else "播放",
                togglePi
            )
            .addAction(
                if (hasQueue) android.R.drawable.ic_media_next else android.R.drawable.ic_media_ff,
                if (hasQueue) "下一首" else "+15s",
                nextPi
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                stopPi
            )

        // 绑定 Media3 MediaSession Style：自动激活小米 HyperOS 超级岛、锁屏媒体卡片与原生可拖动进度条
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
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        metadataJob?.cancel()
        metadataJob = null
        sleepTimerRemainingMs = 0L
        sleepAfterCurrentTrack = false
        currentIsFromVideoAudio = false
        currentTrackArtworkBytes = null
        currentTrackArtworkBitmap = null
        currentTrackArtist = ""
        currentTrackAlbum = ""
        updateWakeLock(false)
        runCatching { exoPlayer?.stop() }
        runCatching { exoPlayer?.clearMediaItems() }
        activeQueue = emptyList()
        _uiState.value = MediaPlaybackUiState()
        isForegroundStarted = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    override fun onDestroy() {
        activeInstance = null
        runCatching { saveCurrentPosition() }
        idleReleaseJob?.cancel()
        progressJob?.cancel()
        sleepTimerJob?.cancel()
        metadataJob?.cancel()
        scope.cancel()
        updateWakeLock(false)
        sharedPlayer = null
        _sharedPlayerFlow.value = null
        runCatching { mediaSession?.release() }
        mediaSession = null
        runCatching { exoPlayer?.release() }
        exoPlayer = null
        runCatching { defaultArtworkBitmap?.recycle() }
        defaultArtworkBitmap = null
        defaultArtworkBytes = null
        currentTrackArtworkBitmap = null
        currentTrackArtworkBytes = null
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
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {
    private val requestProperties = LinkedHashMap<String, String>()
    private var currentUri: Uri? = null
    private var currentCall: okhttp3.Call? = null
    private var response: Response? = null
    private var responseCode: Int = -1
    private var inputStream: InputStream? = null
    private var bytesToRead: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun getResponseCode(): Int = responseCode

    override fun setRequestProperty(name: String, value: String) {
        synchronized(requestProperties) { requestProperties[name] = value }
    }

    override fun clearRequestProperty(name: String) {
        synchronized(requestProperties) { requestProperties.remove(name) }
    }

    override fun clearAllRequestProperties() {
        synchronized(requestProperties) { requestProperties.clear() }
    }

    override fun getResponseHeaders(): Map<String, List<String>> {
        return response?.headers?.toMultimap() ?: emptyMap()
    }

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        responseCode = -1
        transferInitializing(dataSpec)
        val reqBuilder = try {
            Request.Builder()
                .url(dataSpec.uri.toString())
                .header("Accept-Encoding", "identity")
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid media URL: ${dataSpec.uri}", e)
        }
        synchronized(requestProperties) {
            for ((k, v) in requestProperties) {
                reqBuilder.header(k, v)
            }
        }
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
        val resp = try {
            call.execute()
        } catch (e: IOException) {
            closeQuietly()
            throw e
        } catch (t: Throwable) {
            closeQuietly()
            throw IOException(t.message ?: "Network error", t)
        }
        response = resp
        responseCode = resp.code
        if (resp.code == 416) {
            val docSize = HttpUtil.getDocumentSize(resp.header("Content-Range"))
            if (pos == docSize && docSize >= 0L) {
                closeQuietly()
                bytesToRead = 0L
                opened = true
                transferStarted(dataSpec)
                return 0L
            }
            closeQuietly()
            throw IOException("HTTP 416")
        }
        if (!resp.isSuccessful) {
            val code = resp.code
            closeQuietly()
            throw IOException("HTTP $code")
        }
        val body = resp.body ?: run {
            closeQuietly()
            throw IOException("Empty media body")
        }
        try {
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
            val contentLen = HttpUtil.getContentLength(
                resp.header("Content-Length"),
                resp.header("Content-Range")
            ).let { parsed ->
                if (parsed >= 0L) parsed else body.contentLength()
            }
            val availableLen = when {
                contentLen >= 0L && resp.code == 200 && pos > 0L -> (contentLen - pos).coerceAtLeast(0L)
                contentLen >= 0L -> contentLen
                else -> C.LENGTH_UNSET.toLong()
            }
            bytesToRead = when {
                len != C.LENGTH_UNSET.toLong() && availableLen != C.LENGTH_UNSET.toLong() -> minOf(len, availableLen)
                len != C.LENGTH_UNSET.toLong() -> len
                else -> availableLen
            }
            opened = true
            transferStarted(dataSpec)
            return bytesToRead
        } catch (e: IOException) {
            closeQuietly()
            throw e
        } catch (t: Throwable) {
            closeQuietly()
            throw IOException(t.message ?: "Stream open failed", t)
        }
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
