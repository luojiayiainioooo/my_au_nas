package io.github.auconputer.app.ui.screens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette

private const val PERM_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

private fun isLocalNetworkGranted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 37) return true
    return ContextCompat.checkSelfPermission(context, PERM_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
}

/**
 * Android 17 (API 37+) 局域网访问权限自检引导卡片
 * 若未授予 ACCESS_LOCAL_NETWORK，提供一键弹窗申请与直达系统权限页，避免局域网连接被系统拦截
 */
@Composable
fun LocalNetworkPermissionBanner(onGranted: () -> Unit = {}) {
    if (Build.VERSION.SDK_INT < 37) return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(isLocalNetworkGranted(context)) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = isLocalNetworkGranted(context)
                if (now && !granted) onGranted()
                granted = now
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok || isLocalNetworkGranted(context)
        if (granted) onGranted()
    }

    if (granted) return

    LiquidGlassCard(tintColor = Color(0x33FBBF24), contentPadding = 14.dp) {
        Text(
            text = "⚠️ 需要授予 Android 17「访问局域网设备」权限",
            color = LiquidPalette.FireflyGold,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "未授权时系统会拦截对局域网 NAS (192.168.x.x) 的连接，请点击下方一键授权。",
            color = LiquidPalette.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiquidGlassButton(
                text = "一键授权",
                icon = Icons.Rounded.Wifi,
                accentStart = Color(0xFF0EA5E9),
                accentEnd = LiquidPalette.FireflyTeal,
                modifier = Modifier.weight(1f),
                onClick = { launcher.launch(PERM_LOCAL_NETWORK) }
            )
            LiquidGlassButton(
                text = "权限设置",
                icon = Icons.Rounded.Settings,
                accentStart = Color(0xFF475569),
                accentEnd = Color(0xFF334155),
                modifier = Modifier.weight(1f),
                onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                }
            )
        }
    }
}
