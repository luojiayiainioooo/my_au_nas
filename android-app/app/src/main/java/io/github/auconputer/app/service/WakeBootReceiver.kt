package io.github.auconputer.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.auconputer.app.BuildConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.edition.EditionRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 手机开机 / 应用更新后自动恢复后台服务：
 * - 服务端 (hub)：恢复「流萤流萤」远场语音唤醒与 BLE 桥接
 * - 客户使用端 (client)：按开关恢复可选的后台唤醒或离家 Tailscale 守护
 */
class WakeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val act = intent?.action ?: return
        if (act != Intent.ACTION_BOOT_COMPLETED && act != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences(FireflyWakeService.PREFS_NAME, Context.MODE_PRIVATE)
        val shouldAutoStart = prefs.getBoolean(FireflyWakeService.KEY_AUTO_START, BuildConfig.IS_HUB_EDITION)
        if (shouldAutoStart) {
            runCatching { FireflyWakeService.start(context) }
        }
        if (!BuildConfig.IS_HUB_EDITION) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    val cfg = ServerConfigStore(context.applicationContext).getCurrent()
                    if (cfg.tailscaleBackgroundGuard) {
                        EditionRuntime.getTailscaleController()?.syncBackgroundGuard(context.applicationContext, true)
                    }
                }
                pending.finish()
            }
        }
    }
}
