package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LocalThemeAppearance

/**
 * 服务端专属精简配置页：聚焦本机中枢端口、Token 与可选 Root 能力开关
 */
@Composable
fun HubSettingsScreen(
    config: ServerConfig,
    onSave: (ServerConfig) -> Unit
) {
    val context = LocalContext.current
    var terminalName by remember(config.terminalName) { mutableStateOf(config.terminalName) }
    var hubPortText by remember(config.hubPort) { mutableStateOf(config.hubPort.toString()) }
    var hubToken by remember(config.hubToken) { mutableStateOf(config.hubToken) }
    var useRootFeatures by remember(config.hubUseRootFeatures) { mutableStateOf(config.hubUseRootFeatures) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "服务端中枢配置",
            color = LiquidPalette.TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )

        LiquidGlassCard {
            Text("本机连接参数（固定连接 127.0.0.1）", color = LiquidPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))

            val tfColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LiquidPalette.FireflyTeal,
                unfocusedBorderColor = LiquidPalette.GlassRimDim,
                focusedTextColor = LiquidPalette.TextPrimary,
                unfocusedTextColor = LiquidPalette.TextPrimary,
                focusedLabelColor = LiquidPalette.FireflyTeal,
                unfocusedLabelColor = LiquidPalette.TextMuted
            )

            OutlinedTextField(
                value = terminalName,
                onValueChange = { terminalName = it },
                label = { Text("中枢名称") },
                singleLine = true,
                colors = tfColors,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = hubPortText,
                onValueChange = { hubPortText = it.filter { c -> c.isDigit() } },
                label = { Text("本机 Home Hub 端口 (默认 5245)") },
                singleLine = true,
                colors = tfColors,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = hubToken,
                onValueChange = { hubToken = it },
                label = { Text("Home Hub Token (X-Hub-Token)") },
                singleLine = true,
                colors = tfColors,
                modifier = Modifier.fillMaxWidth()
            )
        }

        LiquidGlassCard {
            var showThemeStudio by remember { mutableStateOf(false) }
            val currentAppearance = LocalThemeAppearance.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("外观与皮肤自定义", color = LiquidPalette.FireflyTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "当前皮肤：${currentAppearance.resolvedPreset().name} · 支持背景图、图标与字体颜色自定义",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                LiquidGlassButton(
                    text = "换肤",
                    icon = Icons.Rounded.Palette,
                    onClick = { showThemeStudio = true }
                )
            }
            if (showThemeStudio) {
                ThemeStudioDialog(
                    current = currentAppearance,
                    isFirstLaunch = false,
                    onDismiss = { showThemeStudio = false }
                )
            }
        }

        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("启用 Root 硬件增强能力", color = LiquidPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "有 Root 时启用电池充电阈值控制与翻页时钟后台强跳；无 Root 设备自动忽略，不报错。",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = useRootFeatures,
                    onCheckedChange = { useRootFeatures = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = LiquidPalette.FireflyTeal)
                )
            }
        }

        LiquidGlassButton(
            text = "保存服务端配置",
            icon = Icons.Rounded.Check,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val updated = config.copy(
                    terminalName = terminalName.trim().ifBlank { "my_au_nas中枢" },
                    lanHost = "127.0.0.1",
                    hubPort = hubPortText.toIntOrNull()?.coerceIn(1, 65535) ?: 5245,
                    hubToken = hubToken.trim(),
                    hubUseRootFeatures = useRootFeatures
                )
                onSave(updated)
                Toast.makeText(context, "服务端配置已保存", Toast.LENGTH_SHORT).show()
            }
        )

        Spacer(Modifier.height(92.dp))
    }
}
