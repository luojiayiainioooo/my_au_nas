package io.github.auconputer.app.ui

import io.github.auconputer.app.data.NasFileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ClientVideoHostContext(
    val siblingFiles: List<NasFileItem> = emptyList(),
    val currentDirPath: String = "",
    val onResolveUrl: (suspend (NasFileItem) -> String?)? = null,
    val onSelectEpisode: ((NasFileItem) -> Unit)? = null
)

data class ClientMusicHostContext(
    val dirFiles: List<NasFileItem> = emptyList(),
    val activeHost: String = ""
)

/**
 * 全局客户端媒体叠加层状态：
 * 统一协调 MainActivity 根层中的全屏视频播放器、沉浸音乐页与 Dock 上方悬浮迷你播条。
 */
object ClientMediaHostState {
    private val _showVideoPlayer = MutableStateFlow(false)
    val showVideoPlayer: StateFlow<Boolean> = _showVideoPlayer.asStateFlow()

    private val _showMusicOverlay = MutableStateFlow(false)
    val showMusicOverlay: StateFlow<Boolean> = _showMusicOverlay.asStateFlow()

    private val _videoContext = MutableStateFlow(ClientVideoHostContext())
    val videoContext: StateFlow<ClientVideoHostContext> = _videoContext.asStateFlow()

    private val _musicContext = MutableStateFlow(ClientMusicHostContext())
    val musicContext: StateFlow<ClientMusicHostContext> = _musicContext.asStateFlow()

    fun openVideoPlayer(
        siblingFiles: List<NasFileItem> = emptyList(),
        currentDirPath: String = "",
        onResolveUrl: (suspend (NasFileItem) -> String?)? = null,
        onSelectEpisode: ((NasFileItem) -> Unit)? = null
    ) {
        _videoContext.value = ClientVideoHostContext(
            siblingFiles = siblingFiles,
            currentDirPath = currentDirPath,
            onResolveUrl = onResolveUrl,
            onSelectEpisode = onSelectEpisode
        )
        _showMusicOverlay.value = false
        _showVideoPlayer.value = true
    }

    fun reopenVideoPlayer() {
        _showMusicOverlay.value = false
        _showVideoPlayer.value = true
    }

    fun closeVideoPlayer() {
        _showVideoPlayer.value = false
    }

    fun openMusicOverlay(
        dirFiles: List<NasFileItem> = emptyList(),
        activeHost: String = ""
    ) {
        _musicContext.value = ClientMusicHostContext(
            dirFiles = dirFiles,
            activeHost = activeHost
        )
        _showVideoPlayer.value = false
        _showMusicOverlay.value = true
    }

    fun reopenMusicOverlay() {
        _showVideoPlayer.value = false
        _showMusicOverlay.value = true
    }

    fun closeMusicOverlay() {
        _showMusicOverlay.value = false
    }
}
