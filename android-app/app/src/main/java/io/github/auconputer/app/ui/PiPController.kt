package io.github.auconputer.app.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 系统级画中画（PiP）跨层级状态桥接（hub / client 双 flavor 通用）
 * - 仅全屏视频播放中允许通过 Home / 上滑自动进入 PiP
 * - 进入 PiP 后自动通知播放器隐藏所有交互控件，呈现纯净小窗画面
 */
object PiPController {
    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    @Volatile
    var canAutoEnterPip: Boolean = false

    fun setInPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    fun requestEnterPip(
        activity: Activity,
        aspectWidth: Int = 16,
        aspectHeight: Int = 9
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val hasPipFeature = runCatching {
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        }.getOrDefault(true)
        if (!hasPipFeature) return false

        val safeW = aspectWidth.coerceAtLeast(1)
        val safeH = aspectHeight.coerceAtLeast(1)
        val rawRatio = safeW.toFloat() / safeH.toFloat()
        // Android 系统要求 PiP 宽高比严格位于 [1/2.39, 2.39/1] 之间
        val rational = if (rawRatio in 0.45f..2.35f) {
            Rational(safeW, safeH)
        } else {
            val clamped = rawRatio.coerceIn(0.45f, 2.35f)
            Rational((clamped * 1000f).toInt().coerceAtLeast(1), 1000)
        }

        return runCatching {
            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(rational)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setSeamlessResizeEnabled(true)
            }
            activity.enterPictureInPictureMode(builder.build())
        }.getOrDefault(false)
    }
}
