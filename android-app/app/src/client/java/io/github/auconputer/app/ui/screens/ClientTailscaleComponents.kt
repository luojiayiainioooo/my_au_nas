package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.network.TailscaleAutoManager
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.iosPressScale
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import kotlinx.coroutines.launch

/**
 * 客户端顶部户外自动 Tailscale 悬浮状态条：
 * 仅在检测到户外且 VPN 尚未连通时出现
 */
@Composable
fun ClientOutdoorTailscaleBanner(
    config: ServerConfig,
    onTunnelReady: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tsState by TailscaleAutoManager.state.collectAsState()

    LaunchedEffect(tsState.vpnActive) {
        if (tsState.vpnActive && tsState.isOutdoor) {
            onTunnelReady()
        }
    }

    if (!tsState.isOutdoor || tsState.vpnActive) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .liquidGlassSurface(
                shape = RoundedCornerShape(AppleButtonRadius),
                tintColor = LiquidPalette.SystemOrange.copy(alpha = 0.08f)
            )
            .iosPressScale(pressedScale = 0.97f) {
                if (tsState.needsManualLaunch) {
                    val opened = TailscaleAutoManager.openTailscaleApp(context)
                    if (!opened) {
                        Toast.makeText(context, "未检测到 Tailscale，请先安装并登录", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    scope.launch {
                        TailscaleAutoManager.checkAndEnsureTunnel(context, config, forceBroadcast = true)
                    }
                }
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.VpnKey, contentDescription = null, tint = LiquidPalette.SystemOrange, modifier = Modifier.size(18.dp))
            Column {
                Text(tsState.label, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (tsState.needsManualLaunch) "点击打开 Tailscale 隧道" else tsState.detail,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(LiquidPalette.SystemOrange.copy(alpha = 0.16f))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = if (tsState.needsManualLaunch) "打开" else "重试",
                color = LiquidPalette.SystemOrange,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * 客户端设置页专属：户外 Tailscale 隧道配置分组
 */
@Composable
fun ClientTailscaleSettingsCard(
    config: ServerConfig,
    onConfigChanged: (ServerConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tsState by TailscaleAutoManager.state.collectAsState()

    LaunchedEffect(config.lanHost, config.tailscaleHost) {
        TailscaleAutoManager.checkAndEnsureTunnel(context, config, forceBroadcast = false)
    }

    IosGroupedSection(
        title = "户外隧道",
        footer = "${tsState.label} · ${tsState.detail}"
    ) {
        IosGroupedRow(
            title = "户外自动连接 Tailscale",
            subtitle = "非家庭网络时自动拉起隧道",
            icon = Icons.Rounded.Public,
            iconTint = LiquidPalette.FireflyTeal,
            showDivider = true,
            trailing = {
                IosSwitch(
                    checked = config.autoTailscaleOnOutdoor,
                    onCheckedChange = { checked ->
                        onConfigChanged(config.copy(autoTailscaleOnOutdoor = checked))
                    }
                )
            }
        )
        IosGroupedRow(
            title = "后台离家守护",
            subtitle = "切至移动网络自动建连",
            showDivider = config.tailscaleBackgroundGuard,
            trailing = {
                IosSwitch(
                    checked = config.tailscaleBackgroundGuard,
                    onCheckedChange = { checked ->
                        onConfigChanged(config.copy(tailscaleBackgroundGuard = checked))
                        TailscaleAutoManager.syncBackgroundGuard(context, checked)
                        Toast.makeText(
                            context,
                            if (checked) "已开启后台离家守护" else "已关闭后台守护",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
        )
        AnimatedVisibility(
            visible = config.tailscaleBackgroundGuard,
            enter = expandVertically(appleTween()) + fadeIn(appleTween()),
            exit = shrinkVertically(appleTween()) + fadeOut(appleTween())
        ) {
            IosGroupedRow(
                title = "回家自动断开",
                subtitle = "连上局域网后断开省电",
                showDivider = true,
                trailing = {
                    IosSwitch(
                        checked = config.tailscaleAutoDisconnectAtHome,
                        onCheckedChange = { checked ->
                            onConfigChanged(config.copy(tailscaleAutoDisconnectAtHome = checked))
                        }
                    )
                }
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiquidGlassButton(
                text = "拉起隧道",
                icon = Icons.Rounded.VpnKey,
                accentStart = LiquidPalette.FireflyTeal,
                modifier = Modifier.weight(1f),
                onClick = {
                    scope.launch {
                        val st = TailscaleAutoManager.checkAndEnsureTunnel(context, config, forceBroadcast = true)
                        if (st.needsManualLaunch) {
                            TailscaleAutoManager.openTailscaleApp(context)
                        } else {
                            Toast.makeText(context, st.label, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
            LiquidGlassButton(
                text = "权限设置",
                icon = Icons.Rounded.Settings,
                accentStart = LiquidPalette.SecondarySurface,
                modifier = Modifier.weight(1f),
                onClick = {
                    TailscaleAutoManager.openTailscaleAppSettings(context)
                    Toast.makeText(context, "建议设为允许自启动与省电无限制", Toast.LENGTH_LONG).show()
                }
            )
        }
    }
}
