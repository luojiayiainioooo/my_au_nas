package io.github.auconputer.app.edition

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.network.TailscaleAutoManager
import io.github.auconputer.app.service.AiPushService
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.PhotoBackupService
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.ClientMediaHostState
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.iosBouncySpring
import io.github.auconputer.app.ui.screens.ClientAiPushSettingsCard
import io.github.auconputer.app.ui.screens.ClientOutdoorTailscaleBanner
import io.github.auconputer.app.ui.screens.ClientStudyCacheSettingsCard
import io.github.auconputer.app.ui.screens.ClientTailscaleSettingsCard
import io.github.auconputer.app.ui.screens.FilesScreen
import io.github.auconputer.app.ui.screens.LiquidGlassMiniPlayerBar
import io.github.auconputer.app.ui.screens.MediaPlayerDialog
import io.github.auconputer.app.ui.screens.MusicPlayerOverlay
import io.github.auconputer.app.ui.screens.NasDirectoryPickerDialog
import io.github.auconputer.app.ui.screens.SettingsScreen

/**
 * 客户使用端 (client) 编译期运行时绑定：极轻 NAS 网盘 + 远程开机 + 户外自动 Tailscale
 */
object EditionRuntime {
    const val isHub: Boolean = false

    fun triggerAutoPhotoBackupIfEnabled(context: Context) {
        val extras = NasExtrasStore(context)
        if (!extras.photoAutoBackupEnabled) return
        val hasPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        if (hasPerm) {
            PhotoBackupService.startBackup(context, forceRun = false)
        }
    }

    fun loadTransfers(context: Context) {
        TransferService.ensureLoaded(context)
    }

    fun syncTransferAccount(context: Context, scopeKey: String) {
        TransferService.syncActiveAccount(context, scopeKey)
    }

    fun startUploadCachedFiles(context: Context, targetDir: String, files: List<Pair<String, String>>) {
        TransferService.startUploadCachedFiles(context, targetDir, files)
    }

    @Composable
    fun RenderClientSettingsScreen(config: ServerConfig, onSave: suspend (ServerConfig) -> Unit) {
        SettingsScreen(config, onSave)
    }

    @Composable
    fun RenderUploadDirectoryPicker(
        title: String,
        subtitle: String,
        confirmText: String,
        initialPath: String,
        config: ServerConfig,
        onConfirm: (String) -> Unit,
        onDismiss: () -> Unit
    ) {
        NasDirectoryPickerDialog(title, subtitle, confirmText, initialPath, config, onConfirm, onDismiss)
    }

    fun getBleController(context: Context): BleController? = null

    fun getTailscaleController(): TailscaleController? = TailscaleAutoManager

    fun syncAiPushService(context: Context, enabled: Boolean) {
        AiPushService.sync(context, enabled)
    }

    fun dismissAiAlertNotification(context: Context, eventId: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(AiPushService.ALERT_NOTIF_ID)
        }
        AiPushService.markEventHandledLocally(eventId)
    }

    suspend fun shouldDefaultLaunchClock(context: Context): Boolean = false

    @Composable
    fun RenderClientFilesScreen(
        config: ServerConfig,
        onBackToHome: () -> Unit,
        isActiveTab: Boolean = true,
        onInternalBackActiveChange: (Boolean) -> Unit = {}
    ) {
        FilesScreen(
            config = config,
            onBackToHome = onBackToHome,
            isActiveTab = isActiveTab,
            onInternalBackActiveChange = onInternalBackActiveChange
        )
    }

    @Composable
    fun RenderHubClockScreen(config: ServerConfig, onOpenDashboard: () -> Unit) {
        // 客户端不使用服务端桌面时钟
    }

    @Composable
    fun RenderHubHomeScreen(
        config: ServerConfig,
        onOpenSettings: () -> Unit,
        onOpenClock: () -> Unit = {}
    ) {
        // 客户端不使用服务端中枢看板
    }

    @Composable
    fun RenderHubSettingsScreen(config: ServerConfig, onSave: (ServerConfig) -> Unit) {
        // 客户端使用标准 SettingsScreen
    }

    @Composable
    fun RenderClientAiPushSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        ClientAiPushSettingsCard(config = config, onConfigChanged = onConfigChanged)
    }

    @Composable
    fun RenderClientTailscaleSettingsCard(config: ServerConfig, onConfigChanged: (ServerConfig) -> Unit) {
        ClientTailscaleSettingsCard(config = config, onConfigChanged = onConfigChanged)
    }

    @Composable
    fun RenderClientOutdoorBanner(config: ServerConfig, onTunnelReady: () -> Unit) {
        ClientOutdoorTailscaleBanner(config = config, onTunnelReady = onTunnelReady)
    }

    @Composable
    fun RenderClientStudyCacheSettingsCard() {
        ClientStudyCacheSettingsCard()
    }

    @Composable
    fun RenderClientMediaHost(
        config: ServerConfig,
        dockHeightPx: Int,
        isInPipMode: Boolean
    ) {
        val context = LocalContext.current
        val density = LocalDensity.current
        val mediaState by MediaPlaybackService.uiState.collectAsState()
        val showVideoPlayer by ClientMediaHostState.showVideoPlayer.collectAsState()
        val showMusicOverlay by ClientMediaHostState.showMusicOverlay.collectAsState()
        val videoCtx by ClientMediaHostState.videoContext.collectAsState()
        val musicCtx by ClientMediaHostState.musicContext.collectAsState()

        LaunchedEffect(mediaState.active) {
            if (!mediaState.active) {
                ClientMediaHostState.closeVideoPlayer()
                ClientMediaHostState.closeMusicOverlay()
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            val dockHeightDp = if (dockHeightPx > 0) with(density) { dockHeightPx.toDp() } else 62.dp
            val miniBarBottomPadding = dockHeightDp + 14.dp + 8.dp
            val miniBarVisible = mediaState.active && !showVideoPlayer && !showMusicOverlay && !isInPipMode

            LiquidGlassMiniPlayerBar(
                state = mediaState,
                visible = miniBarVisible,
                onExpand = {
                    if (mediaState.isVideo && !mediaState.isFromVideoAudio) {
                        ClientMediaHostState.reopenVideoPlayer()
                    } else {
                        ClientMediaHostState.reopenMusicOverlay()
                    }
                },
                onTogglePlayPause = { MediaPlaybackService.togglePlayPause(context) },
                onNext = { MediaPlaybackService.skipNext(context) },
                onDismissStop = { MediaPlaybackService.stopPlayback(context) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = miniBarBottomPadding)
            )

            AnimatedVisibility(
                visible = showMusicOverlay && mediaState.active && !isInPipMode,
                enter = slideInVertically(animationSpec = iosBouncySpring()) { it / 4 } + fadeIn(appleTween(220)),
                exit = slideOutVertically(animationSpec = appleTween(200)) { it / 4 } + fadeOut(appleTween(180)),
                modifier = Modifier.fillMaxSize()
            ) {
                MusicPlayerOverlay(
                    state = mediaState,
                    config = config,
                    dirFiles = musicCtx.dirFiles,
                    activeHost = musicCtx.activeHost,
                    onDismiss = { ClientMediaHostState.closeMusicOverlay() },
                    onStopAndClose = {
                        MediaPlaybackService.stopPlayback(context)
                        ClientMediaHostState.closeMusicOverlay()
                    }
                )
            }

            AnimatedVisibility(
                visible = showVideoPlayer && mediaState.active,
                enter = fadeIn(appleTween(200)) + scaleIn(initialScale = 0.94f, animationSpec = iosBouncySpring()),
                exit = fadeOut(appleTween(180)) + scaleOut(targetScale = 0.94f, animationSpec = appleTween(180)),
                modifier = Modifier.fillMaxSize()
            ) {
                MediaPlayerDialog(
                    title = mediaState.title,
                    isVideo = mediaState.isVideo,
                    queueIndex = mediaState.queueIndex,
                    queueSize = mediaState.queueSize,
                    resumedFromMs = mediaState.resumedFromMs,
                    onPrev = { MediaPlaybackService.skipPrevious(context) },
                    onNext = { MediaPlaybackService.skipNext(context) },
                    onMinimizeToBackground = { ClientMediaHostState.closeVideoPlayer() },
                    onStopAndClose = {
                        ClientMediaHostState.closeVideoPlayer()
                        MediaPlaybackService.stopPlayback(context)
                    },
                    remotePath = mediaState.remotePath,
                    siblingFiles = videoCtx.siblingFiles,
                    currentDirPath = videoCtx.currentDirPath,
                    onResolveUrl = videoCtx.onResolveUrl,
                    onSelectEpisode = videoCtx.onSelectEpisode,
                    onSwitchBackgroundAudio = { track ->
                        val pos = MediaPlaybackService.sharedPlayer?.currentPosition?.coerceAtLeast(0L)
                            ?: MediaPlaybackService.uiState.value.positionMs.coerceAtLeast(0L)
                        if (track.url.isNotBlank()) {
                            MediaPlaybackService.play(
                                context = context,
                                url = track.url,
                                title = track.title,
                                isVideo = false,
                                remotePath = track.remotePath,
                                startPositionMs = pos,
                                isFromVideoAudio = true
                            )
                        }
                        ClientMediaHostState.closeVideoPlayer()
                    }
                )
            }
        }
    }
}
