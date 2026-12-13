package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.service.AiPushService
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidPalette

@Composable
fun ClientAiPushSettingsCard(
    config: ServerConfig,
    onConfigChanged: (ServerConfig) -> Unit
) {
    val context = LocalContext.current

    IosGroupedSection(title = "通知服务") {
        IosGroupedRow(
            title = "AI 助手系统通知",
            subtitle = "后台常驻接收审批与完成通知",
            icon = Icons.Rounded.NotificationsActive,
            iconTint = LiquidPalette.FireflyTeal,
            showDivider = false,
            trailing = {
                IosSwitch(
                    checked = config.aiPushEnabled,
                    onCheckedChange = { checked ->
                        onConfigChanged(config.copy(aiPushEnabled = checked))
                        if (checked && !config.isConfigured) {
                            Toast.makeText(context, "请先填写并保存服务器地址", Toast.LENGTH_SHORT).show()
                        } else {
                            AiPushService.sync(context, checked)
                            Toast.makeText(
                                context,
                                if (checked) "已开启通知后台常驻" else "已停止通知后台服务",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }
        )
    }
}
