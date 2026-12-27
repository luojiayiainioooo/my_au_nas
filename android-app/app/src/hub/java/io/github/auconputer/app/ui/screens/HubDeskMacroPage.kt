package io.github.auconputer.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.TerminalStatus
import io.github.auconputer.app.service.BleBridgeClient
import io.github.auconputer.app.service.PowerActionService
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 桌搭页只消费时钟宿主提供的状态。邻页预加载不启动任务，也不自行建立定时器。
 * 唤醒和休眠沿用看板的后台服务；“提交”与“电脑已到达目标状态”必须分开显示。
 */
@Composable
internal fun HubDeskMacroPage(config: ServerConfig, status: TerminalStatus?, active: Boolean, petInset: Dp) {
    val context = LocalContext.current
    val bridge = remember(context) { BleBridgeClient.getInstance(context) }
    val ble by bridge.state.collectAsState()
    val scope = rememberCoroutineScope()
    var submitting by remember { mutableStateOf(false) }
    var changingLight by remember { mutableStateOf(false) }
    val ready = active && config.hubToken.isNotBlank()
    val pcLabel = when (status?.pcState) {
        "ONLINE" -> "在线"
        "BOOTING" -> "启动中"
        "OFFLINE" -> "离线"
        else -> "状态未知"
    }

    fun power(wake: Boolean) {
        if (!ready || submitting) return
        submitting = true
        val submitted = runCatching {
            PowerActionService.start(context, if (wake) "wake-wait" else "sleep-wait")
        }.isSuccess
        Toast.makeText(context, if (submitted) "已提交，等待电脑响应" else "提交失败，请检查服务", Toast.LENGTH_SHORT).show()
        scope.launch {
            delay(2000L)
            submitting = false
        }
    }

    fun light(preset: LedPresetColor?) {
        if (!ready || changingLight) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(context, "请先在系统设置中允许附近设备权限", Toast.LENGTH_SHORT).show()
            return
        }
        changingLight = true
        // 桥接回调来自工作线程，回到页面作用域更新状态；离开页面后不补发历史点击。
        bridge.sendLedControl(power = preset != null, rgb = preset?.rgb, onResult = { _, _ ->
            scope.launch { changingLight = false }
        })
    }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = petInset + 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(24.dp), isLight = false,
                    baseAlpha = 0.58f, borderWidth = 0.75.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("桌搭控制台", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("${config.pcName} · $pcLabel", color = if (status?.pcState == "ONLINE") AppleGreen else Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MacroPad("唤醒电脑", Modifier.weight(1f), ready && !submitting) { power(true) }
                MacroPad("休眠电脑", Modifier.weight(1f), ready && !submitting) { power(false) }
            }
            Text("蓝牙灯带", color = Color.White, fontWeight = FontWeight.SemiBold)
            HUB_LED_PRESETS.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { preset ->
                        MacroPad(preset.label, Modifier.weight(1f), ready && !changingLight, preset.swatch) {
                            light(preset)
                        }
                    }
                }
            }
            MacroPad("关闭灯带", Modifier.fillMaxWidth(), ready && !changingLight) { light(null) }
            Text(
                when {
                    config.hubToken.isBlank() -> "请在中枢设置中配置 Hub Token"
                    changingLight -> "正在控灯…"
                    ble.boundAddress.isBlank() -> "请先在看板绑定灯带"
                    else -> ble.lastResult.ifBlank { "灯带已绑定" }
                },
                color = Color.White.copy(alpha = 0.78f), fontSize = 13.sp
            )
            val storage = status?.storage
            val free = storage?.takeIf { it.totalGb > 0 }?.let { "${it.freeGb} GB" } ?: "—"
            val temp = status?.battery?.tempC?.takeIf { it != 0.0 }?.let { "$it °C" } ?: "—"
            Text("NAS 可用 $free  ·  电池温度 $temp", color = Color.White, fontSize = 14.sp)
        }
    }
}

/** 只消费明确的点击；不接管指针拖动，横向手势仍由上层 Pager 处理。 */
@Composable
private fun MacroPad(label: String, modifier: Modifier, enabled: Boolean, swatch: Color? = null, onClick: () -> Unit) {
    Row(
        modifier = modifier.height(52.dp).clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = if (enabled) 0.14f else 0.06f))
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (swatch != null) Box(Modifier.size(14.dp).background(swatch, CircleShape))
        Text(label, color = Color.White.copy(alpha = if (enabled) 1f else 0.55f), fontSize = 14.sp)
    }
}
