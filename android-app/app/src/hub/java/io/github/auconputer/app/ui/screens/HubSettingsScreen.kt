package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosLargeHeader
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassButton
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
    var showThemeStudio by remember { mutableStateOf(false) }
    val currentAppearance = LocalThemeAppearance.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        IosLargeHeader(title = "中枢配置")

        IosGroupedSection(title = "本机连接 (127.0.0.1)") {
            val tfColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LiquidPalette.FireflyTeal,
                unfocusedBorderColor = LiquidPalette.CardBorder,
                focusedContainerColor = LiquidPalette.SecondarySurface,
                unfocusedContainerColor = LiquidPalette.SecondarySurface,
                focusedTextColor = LiquidPalette.TextPrimary,
                unfocusedTextColor = LiquidPalette.TextPrimary,
                focusedLabelColor = LiquidPalette.FireflyTeal,
                unfocusedLabelColor = LiquidPalette.TextSecondary
            )

            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = terminalName,
                    onValueChange = { terminalName = it },
                    label = { Text("中枢名称", fontSize = 12.sp) },
                    textStyle = TextStyle(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hubPortText,
                    onValueChange = { hubPortText = it.filter { c -> c.isDigit() } },
                    label = { Text("Home Hub 端口", fontSize = 12.sp) },
                    textStyle = TextStyle(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hubToken,
                    onValueChange = { hubToken = it },
                    label = { Text("Home Hub Token", fontSize = 12.sp) },
                    textStyle = TextStyle(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        IosGroupedSection(title = "外观") {
            IosGroupedRow(
                title = "外观与皮肤",
                subtitle = currentAppearance.resolvedPreset().name,
                icon = Icons.Rounded.Palette,
                iconTint = LiquidPalette.FireflyTeal,
                showDivider = false,
                onClick = { showThemeStudio = true },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = LiquidPalette.TextMuted
                    )
                }
            )
        }

        if (showThemeStudio) {
            ThemeStudioDialog(
                current = currentAppearance,
                isFirstLaunch = false,
                onDismiss = { showThemeStudio = false }
            )
        }

        IosGroupedSection(title = "硬件能力") {
            IosGroupedRow(
                title = "启用 Root 增强",
                subtitle = "充电阈值控制与时钟强跳，无 Root 自动跳过",
                showDivider = false,
                trailing = {
                    IosSwitch(
                        checked = useRootFeatures,
                        onCheckedChange = { useRootFeatures = it }
                    )
                }
            )
        }

        LiquidGlassButton(
            text = "保存",
            icon = Icons.Rounded.Check,
            accentStart = LiquidPalette.FireflyTeal,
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
