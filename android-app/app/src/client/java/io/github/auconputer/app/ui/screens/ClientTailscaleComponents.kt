package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.network.TailscaleAutoManager
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import kotlinx.coroutines.launch

/**
 * 客户端顶部户外自动 Tailscale 悬浮状态条：
 * 仅在检测到户外且 VPN 尚未连通（或刚被系统拦截需一键打开 Tailscale）时优雅出现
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
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xD91E293B))
            .border(1.dp, LiquidPalette.FireflyGold.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
            .clickable {
                if (tsState.needsManualLaunch) {
                    val opened = TailscaleAutoManager.openTailscaleApp(context)
                    if (!opened) {
                        Toast.makeText(context, "未检测到 Tailscale App，请先安装并登录", Toast.LENGTH_SHORT).show()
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
            Icon(Icons.Rounded.VpnKey, contentDescription = null, tint = LiquidPalette.FireflyGold, modifier = Modifier.size(18.dp))
            Column {
                Text(tsState.label, color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (tsState.needsManualLaunch) "点此一键打开 Tailscale 连通回家" else tsState.detail,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 11.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(LiquidPalette.FireflyGold.copy(alpha = 0.25f))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = if (tsState.needsManualLaunch) "打开 Tailscale" else "重试",
                color = LiquidPalette.FireflyGold,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * 客户端设置页专属：户外自动 Tailscale 隧道与离线语音播报设置卡片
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

    LiquidGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Public, contentDescription = null, tint = LiquidPalette.SkyCyan, modifier = Modifier.size(20.dp))
                Text("户外自动 Tailscale 隧道", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            val pillColor = when {
                tsState.vpnActive -> LiquidPalette.FireflyEmerald
                tsState.isOutdoor -> LiquidPalette.FireflyGold
                else -> LiquidPalette.SkyCyan
            }
            val pillLabel = if (tsState.vpnActive) "VPN 已连" else if (tsState.isOutdoor) "户外未连" else "家庭内网"
            LiquidPillBadge(tint = pillColor.copy(alpha = 0.16f), borderTint = pillColor.copy(alpha = 0.48f)) {
                Text(text = pillLabel, color = pillColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "${tsState.label} · ${tsState.detail}",
            color = LiquidPalette.TextSecondary,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("打开客户端检测到户外自动开 Tailscale", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                Text("切到 4G/5G 或外部 Wi-Fi（家网不通）时自动尝试建连", color = LiquidPalette.TextMuted, fontSize = 11.sp)
            }
            Switch(
                checked = config.autoTailscaleOnOutdoor,
                onCheckedChange = { checked ->
                    onConfigChanged(config.copy(autoTailscaleOnOutdoor = checked))
                },
                colors = SwitchDefaults.colors(checkedThumbColor = LiquidPalette.FireflyTeal)
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("后台离家自动守护（可选）", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                Text("走出家门切 5G 自动连 Tailscale，回家连上家网自动断开省电", color = LiquidPalette.TextMuted, fontSize = 11.sp)
            }
            Switch(
                checked = config.tailscaleBackgroundGuard,
                onCheckedChange = { checked ->
                    onConfigChanged(config.copy(tailscaleBackgroundGuard = checked))
                    TailscaleAutoManager.syncBackgroundGuard(context, checked)
                    Toast.makeText(
                        context,
                        if (checked) "已开启后台离家自动守护" else "已关闭后台守护（仅打开 App 时自动检测）",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                colors = SwitchDefaults.colors(checkedThumbColor = LiquidPalette.FireflyTeal)
            )
        }

        if (config.tailscaleBackgroundGuard) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("回家连上家庭局域网自动断开 Tailscale", color = LiquidPalette.TextPrimary, fontSize = 13.sp)
                    Text("降低居家日常耗电并优先走局域网高速直连", color = LiquidPalette.TextMuted, fontSize = 11.sp)
                }
                Switch(
                    checked = config.tailscaleAutoDisconnectAtHome,
                    onCheckedChange = { checked ->
                        onConfigChanged(config.copy(tailscaleAutoDisconnectAtHome = checked))
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = LiquidPalette.FireflyTeal)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiquidGlassButton(
                text = "立即拉起 Tailscale",
                icon = Icons.Rounded.VpnKey,
                accentStart = LiquidPalette.SkyCyan,
                accentEnd = LiquidPalette.FireflyTeal,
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
                text = "Tailscale 权限设置",
                icon = Icons.Rounded.Settings,
                accentStart = Color(0xFF475569),
                accentEnd = Color(0xFF334155),
                modifier = Modifier.weight(1f),
                onClick = {
                    TailscaleAutoManager.openTailscaleAppSettings(context)
                    Toast.makeText(context, "建议将 Tailscale 设为「允许自启动 + 省电无限制」", Toast.LENGTH_LONG).show()
                }
            )
        }
    }
}
