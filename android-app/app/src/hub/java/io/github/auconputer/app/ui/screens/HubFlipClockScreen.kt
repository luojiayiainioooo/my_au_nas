package io.github.auconputer.app.ui.screens

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.auconputer.app.data.AiAssistantEvent
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.HubClockConfig
import io.github.auconputer.app.data.HubClockStore
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.TerminalStatus
import io.github.auconputer.app.ui.components.IosAiDynamicIslandPill
import io.github.auconputer.app.ui.components.IosAiFullscreenAlertModal
import io.github.auconputer.app.ui.components.IosAiNotificationSheet
import io.github.auconputer.app.ui.components.iosPressScale
import io.github.auconputer.app.ui.glass.appleSpring
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.iosBouncySpring
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 时钟与各计时页共用的状态色。
internal val AppleGreen = Color(0xFF30D158)
private val AppleOrange = Color(0xFFFF9F0A)
internal val AppleRed = Color(0xFFFF453A)
private val StandByIvory = Color(0xFFF5F5F7)
private val StandByCardTop = Color(0xFF1C1C1E)

/**
 * 时钟宿主独占沉浸窗口、传感器、计时器和位移时钟。Pager 只负责展示，预加载或销毁
 * 相邻页面不能重建倒计时、重置番茄钟，也不能重复启动温控监听和状态轮询。
 */
@Composable
fun HubFlipClockScreen(config: ServerConfig, onOpenDashboard: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 配置存储与网络客户端随宿主复用，避免按秒重建。
    val clockStore = remember(context) { HubClockStore(context) }
    val clockCfg by clockStore.configFlow.collectAsState(initial = HubClockConfig())
    val latestClockCfg by rememberUpdatedState(clockCfg)
    val hubClient = remember { HomeHubClient() }

    // 背景图和模型统一交给系统选择器，导入成功后才更新配置。
    val bgPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            clockStore.importBackgroundImage(uri).onSuccess { path ->
                clockStore.save(latestClockCfg.copy(bgImagePath = path))
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "导入背景失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val petModelPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val displayName = resolveDisplayName(context, uri)
        scope.launch {
            clockStore.importPetModel(uri, displayName).onSuccess { (path, name) ->
                clockStore.save(
                    latestClockCfg.copy(
                        petMode = "model3d",
                        petModelPath = path,
                        petModelName = name
                    )
                )
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "导入 3D 模型失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 按整秒边界校时，避免连续 delay(1000) 累积调度误差。
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val ms = System.currentTimeMillis()
            nowMs = ms
            val msToNext = 1000L - (ms % 1000L)
            delay(msToNext.coerceAtLeast(50L))
        }
    }
    val use24h = clockCfg.use24Hour
    val activeZone = remember(clockCfg.primaryZoneId) {
        if (clockCfg.primaryZoneId.isBlank()) TimeZone.getDefault()
        else TimeZone.getTimeZone(clockCfg.primaryZoneId)
    }
    val timeSnapshot = remember(nowMs, use24h, activeZone.id) {
        buildClockSnapshot(nowMs, activeZone, use24h)
    }

    // 防烧屏：每分钟随机偏移 ±10 像素；graphicsLayer 的位移量是像素而非 dp。
    var oledOffsetX by remember { mutableFloatStateOf(0f) }
    var oledOffsetY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(clockCfg.oledPixelShiftEnabled) {
        if (!clockCfg.oledPixelShiftEnabled) {
            oledOffsetX = 0f
            oledOffsetY = 0f
            return@LaunchedEffect
        }
        val rnd = java.util.Random()
        while (true) {
            delay(60_000L)
            oledOffsetX = (rnd.nextInt(21) - 10).toFloat()
            oledOffsetY = (rnd.nextInt(21) - 10).toFloat()
        }
    }

    // 本机电量、充电和温度只订阅系统广播，不依赖网络或后台轮询。
    var batteryLevel by remember { mutableIntStateOf(0) }
    var batteryCharging by remember { mutableStateOf(false) }
    var batteryTempC by remember { mutableFloatStateOf(0f) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                intent ?: return
                val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (lvl >= 0 && scale > 0) batteryLevel = (lvl * 100) / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                if (temp > 0) batteryTempC = temp / 10f
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // 温控使用滞回区间：38.5℃ 触发，36℃ 恢复，避免阈值附近反复切换帧率。
    var thermalThrottled by remember { mutableStateOf(false) }
    LaunchedEffect(batteryTempC, clockCfg.thermalGuardEnabled) {
        if (!clockCfg.thermalGuardEnabled) {
            thermalThrottled = false
        } else if (batteryTempC >= 38.5f) {
            thermalThrottled = true
        } else if (batteryTempC <= 36.0f) {
            thermalThrottled = false
        }
    }

    // 环境光改变时按对数调节亮度；退出时归还窗口亮度控制权。
    DisposableEffect(context, clockCfg.autoAmbientBrightness) {
        val act = context.findActivity()
        if (!clockCfg.autoAmbientBrightness) {
            act?.window?.attributes = act?.window?.attributes?.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            return@DisposableEffect onDispose {}
        }
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return@DisposableEffect onDispose {}
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val lux = e.values.getOrNull(0) ?: return
                val activity = context.findActivity() ?: return
                val target = (0.15f + 0.55f * (0.32f * ln(lux + 1f))).coerceIn(0.10f, 0.85f)
                val attrs = activity.window.attributes ?: WindowManager.LayoutParams().also { activity.window.attributes = it }
                val cur = attrs.screenBrightness
                if (cur < 0f || abs(cur - target) >= 0.04f) {
                    attrs.screenBrightness = target
                    activity.window.attributes = attrs
                }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose {
            sm.unregisterListener(listener)
            act?.window?.attributes = act?.window?.attributes?.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    // 沉浸与常亮只属于时钟窗口，离开时必须恢复系统栏。
    DisposableEffect(context) {
        val act = context.findActivity()
        act?.apply {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.hide(WindowInsets.Type.systemBars())
                window.insetsController?.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                        View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
        }
        onDispose {
            act?.apply {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                window.attributes = window.attributes.apply { screenBrightness = -1f }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    window.setDecorFitsSystemWindows(true)
                    window.insetsController?.show(WindowInsets.Type.systemBars())
                }
            }
        }
    }

    // 饮水提醒与页面索引解耦，左右滑动不得重置半小时周期。
    var remindTriggerTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(clockCfg.waterRemindEnabled) {
        if (!clockCfg.waterRemindEnabled) return@LaunchedEffect
        while (true) {
            delay(30 * 60 * 1000L)
            remindTriggerTick++
        }
    }

    // AI 事件流：快照用于重建，新事件按 ID 去重；断开后有限退避，配置变化取消旧订阅。
    var aiEvents by remember { mutableStateOf<List<AiAssistantEvent>>(emptyList()) }
    var aiAlertTriggerTick by remember { mutableIntStateOf(0) }
    var fullscreenAlertEvent by remember { mutableStateOf<AiAssistantEvent?>(null) }
    var showAiSheet by remember { mutableStateOf(false) }

    LaunchedEffect(clockCfg.aiOverlayEnabled, config.hubPort, config.hubToken) {
        if (!clockCfg.aiOverlayEnabled || config.hubToken.isBlank()) {
            aiEvents = emptyList()
            fullscreenAlertEvent = null
            showAiSheet = false
            return@LaunchedEffect
        }
        var backoffMs = 2_000L
        while (isActive) {
            val res = hubClient.streamAiEvents(
                host = "127.0.0.1",
                port = config.hubPort,
                token = config.hubToken,
                onSnapshot = { list ->
                    backoffMs = 2_000L
                    scope.launch {
                        if (!latestClockCfg.aiOverlayEnabled) return@launch
                        aiEvents = list.sortedByDescending { it.createdAtMs }.take(64)
                    }
                },
                onCreated = { ev ->
                    scope.launch {
                        if (!latestClockCfg.aiOverlayEnabled) return@launch
                        aiEvents = (listOf(ev) + aiEvents.filterNot { it.id == ev.id }).take(64)
                        aiAlertTriggerTick++
                        fullscreenAlertEvent = ev
                        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                        val isNight = hour >= 23 || hour < 7
                        if (latestClockCfg.aiOverlayEnabled && latestClockCfg.aiChimeEnabled && !(isNight && latestClockCfg.aiNightMuteEnabled)) {
                            playChime()
                        }
                    }
                },
                onAcked = { ids, all ->
                    scope.launch {
                        if (all) {
                            aiEvents = aiEvents.map { it.copy(acked = true) }
                            fullscreenAlertEvent = null
                        } else {
                            val idSet = ids.toSet()
                            aiEvents = aiEvents.map { if (it.id in idSet) it.copy(acked = true) else it }
                            if (fullscreenAlertEvent?.id in idSet) fullscreenAlertEvent = null
                        }
                    }
                },
                onDeleted = { ids, all ->
                    scope.launch {
                        if (all) {
                            aiEvents = emptyList()
                            fullscreenAlertEvent = null
                        } else {
                            val idSet = ids.toSet()
                            aiEvents = aiEvents.filterNot { it.id in idSet }
                            if (fullscreenAlertEvent?.id in idSet) fullscreenAlertEvent = null
                        }
                    }
                },
                onResync = {
                    scope.launch {
                        hubClient.fetchAiEvents("127.0.0.1", config.hubPort, config.hubToken)
                            .onSuccess { fetched ->
                                aiEvents = fetched.events.sortedByDescending { it.createdAtMs }.take(64)
                            }
                    }
                },
                onDecided = { id, action ->
                    scope.launch {
                        aiEvents = aiEvents.map {
                            if (it.id == id) it.copy(acked = true, decision = action) else it
                        }
                        if (fullscreenAlertEvent?.id == id) fullscreenAlertEvent = null
                    }
                }
            )
            if (!isActive) break
            delay(backoffMs)
            backoffMs = if (res.isSuccess) 2_000L else (backoffMs * 2L).coerceAtMost(15_000L)
        }
    }

    // 背景按 RGB_565 解码，避免常亮页面长期占用额外位图内存。
    var bgImage by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(clockCfg.bgImagePath) {
        val p = clockCfg.bgImagePath
        if (p.isBlank()) {
            bgImage = null
            return@LaunchedEffect
        }
        bgImage = withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(p, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }

    // 捏合即时预览，双击还原；持久化与手势处理分开。
    var clockScale by remember { mutableFloatStateOf(clockCfg.clockScale) }
    LaunchedEffect(clockCfg.clockScale) {
        if (abs(clockScale - clockCfg.clockScale) > 0.01f) {
            clockScale = clockCfg.clockScale
        }
    }
    LaunchedEffect(clockScale) {
        delay(400L)
        if (abs(clockScale - latestClockCfg.clockScale) > 0.01f) {
            clockStore.save(latestClockCfg.copy(clockScale = clockScale.coerceIn(0.65f, 1.38f)))
        }
    }

    // 外观和世界时钟弹窗由宿主统一管理。
    var showAppearance by remember { mutableStateOf(false) }
    var showWorldClock by remember { mutableStateOf(false) }
    var pet3dCrashed by remember { mutableStateOf(false) }

    // 宠物提示自动消失，不阻塞页面切换。
    var petBubble by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(petBubble) {
        if (petBubble != null) {
            delay(2500L)
            petBubble = null
        }
    }

    // 保留原三个页面的索引和滑动方向：时钟左滑仍是番茄钟，右滑仍是倒计时。
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { 4 })
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var hubStatus by remember(config.hubPort, config.hubToken) { mutableStateOf<TerminalStatus?>(null) }
    val onDesk = pagerState.settledPage == 3
    // 本地广播仍负责电池与温控。仅补充服务端才知道的停充异常；桌搭页复用同一份快照。
    // 预加载页不触发请求，退到后台即取消，取数失败清空快照，不把旧在线状态当成实时值。
    LaunchedEffect(lifecycle, config.hubPort, config.hubToken, onDesk) {
        if (config.hubToken.isBlank()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                hubStatus = hubClient.fetchStatus("127.0.0.1", config.hubPort, config.hubToken).getOrNull()
                delay(if (onDesk) 10_000L else 60_000L)
            }
        }
    }
    val chargeWarning = !hubStatus?.battery?.chargeAnomaly.isNullOrBlank()
    var pomodoroState by remember { mutableStateOf(PomodoroState()) }
    var countdownState by remember { mutableStateOf(CountdownState()) }

    fun notifyTimerFinished(message: String) {
        petBubble = message
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isNight = hour >= 23 || hour < 7
        if (latestClockCfg.aiChimeEnabled && !(isNight && latestClockCfg.aiNightMuteEnabled)) {
            playChime()
        }
    }

    LaunchedEffect(pomodoroState.running) {
        if (!pomodoroState.running) return@LaunchedEffect
        while (isActive && pomodoroState.running) {
            delay(1000L)
            val (nextState, alertMsg) = pomodoroState.tickOneSecond()
            pomodoroState = nextState
            if (alertMsg != null) notifyTimerFinished(alertMsg)
        }
    }

    LaunchedEffect(countdownState.running) {
        if (!countdownState.running) return@LaunchedEffect
        while (isActive && countdownState.running) {
            delay(1000L)
            val (nextState, alertMsg) = countdownState.tickOneSecond()
            countdownState = nextState
            if (alertMsg != null) notifyTimerFinished(alertMsg)
        }
    }

    // 颜色解析与编辑器共用规则，非法配置回退到默认色。
    val cardColor = remember(clockCfg.cardTintColorHex) {
        parseHexColorSafe(clockCfg.cardTintColorHex) ?: StandByCardTop
    }
    val digitColor = remember(clockCfg.clockTextColorHex) {
        parseHexColorSafe(clockCfg.clockTextColorHex) ?: StandByIvory
    }
    val fontWeight = remember(clockCfg.clockFontWeight) {
        FontWeight(clockCfg.clockFontWeight.coerceIn(100, 900))
    }

    val petEnabled = clockCfg.petEnabled
    val unreadAiCount = aiEvents.count { !it.acked }
    val activeAi = aiEvents.firstOrNull { !it.acked }

    fun ackAiEventItem(ev: AiAssistantEvent) {
        aiEvents = aiEvents.map { if (it.id == ev.id) it.copy(acked = true) else it }
        if (fullscreenAlertEvent?.id == ev.id) fullscreenAlertEvent = null
        scope.launch {
            hubClient.ackAiEvent("127.0.0.1", config.hubPort, config.hubToken, id = ev.id)
        }
    }

    fun decideAiEventItem(ev: AiAssistantEvent, action: String) {
        aiEvents = aiEvents.map {
            if (it.id == ev.id) it.copy(acked = true, decision = action) else it
        }
        if (fullscreenAlertEvent?.id == ev.id) fullscreenAlertEvent = null
        scope.launch {
            hubClient.decideAiEvent("127.0.0.1", config.hubPort, config.hubToken, ev.id, action)
        }
    }

    fun deleteAiEventItem(ev: AiAssistantEvent) {
        aiEvents = aiEvents.filterNot { it.id == ev.id }
        if (fullscreenAlertEvent?.id == ev.id) fullscreenAlertEvent = null
        scope.launch {
            hubClient.deleteAiEvent("127.0.0.1", config.hubPort, config.hubToken, id = ev.id)
        }
    }

    fun clearAllAiEvents() {
        aiEvents = emptyList()
        fullscreenAlertEvent = null
        scope.launch {
            hubClient.deleteAiEvent("127.0.0.1", config.hubPort, config.hubToken, all = true)
        }
    }

    // 以当前窗口实际可用宽高计算双卡大小。
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF000000))) {
        val screenW = maxWidth
        val screenH = maxHeight
        val isWide = screenW >= 480.dp
        val outerPadH = if (isWide) 24.dp else 14.dp
        val cardGap = if (isWide) 18.dp else 10.dp
        val baseCardW = ((screenW - outerPadH * 2 - cardGap) / 2f).coerceAtLeast(120.dp)
        val baseCardH = minOf(baseCardW * 1.06f, screenH * 0.54f).coerceAtLeast(155.dp)
        val safeScale = clockScale.coerceIn(0.65f, 1.38f)
        val maxAvailCardW = ((screenW - 16.dp - cardGap) / 2f).coerceAtLeast(120.dp)
        val maxAvailCardH = (screenH * 0.68f).coerceAtLeast(155.dp)
        val cardW = (baseCardW * safeScale).coerceIn(90.dp, maxAvailCardW)
        val cardH = (baseCardH * safeScale).coerceIn(115.dp, maxAvailCardH)
        val petBoxSize = (if (isWide) 156f else 124f)
            .let { (it * clockCfg.petScale.coerceIn(0.6f, 1.4f)).dp }

        // 背景与遮罩分层，保证翻页文字对比度。
        if (bgImage != null) {
            Image(
                bitmap = bgImage!!,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.94f },
                contentScale = ContentScale.Crop
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = clockCfg.bgScrimAlpha.coerceIn(0f, 1f)))
            )
        }

        // 导航与四页内容整体位移，避免固定元素长期停留在同一像素。
        // 顶部栏与四页导航固定在顶部（Arrangement.Top），下方 HorizontalPager 以 weight(1f) 恒定占位，
        // 彻底杜绝左右切页或邻页预加载高度差异引起的整屏上下跳动（0 Layout Shift）。
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 12.dp, bottom = if (petEnabled) 84.dp else 12.dp)
                .graphicsLayer {
                    translationX = oledOffsetX
                    translationY = oledOffsetY
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            // 控件与四页导航分行，狭窄窗口只滚动工具区，始终为电池和告警留出空间。
            val pageTitles = remember { listOf("倒计时", "时钟", "番茄钟", "桌搭控制台") }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = outerPadH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiquidGlassPill(height = 36.dp, onClick = { showAppearance = true }) {
                        Icon(
                            Icons.Filled.Settings, null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "设置",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    LiquidGlassPill(height = 36.dp, onClick = { showWorldClock = true }) {
                        Icon(
                            Icons.Filled.Public, null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (clockCfg.primaryZoneId.isBlank()) "世界" else cityDisplayName(clockCfg.primaryZoneId),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    LiquidGlassPill(height = 36.dp, onClick = onOpenDashboard) {
                        Icon(
                            Icons.Filled.Home, null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "中枢",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (pagerState.currentPage != 2 && pomodoroState.running) {
                        LiquidGlassPill(
                            height = 36.dp,
                            onClick = {
                                scope.launch { pagerState.animateScrollToPage(2, animationSpec = iosBouncySpring()) }
                            }
                        ) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .background(AppleOrange, RoundedCornerShape(3.dp))
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = formatCompactRemaining(pomodoroState.remainingSec),
                                color = StandByIvory,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    } else if (pagerState.currentPage != 0 && countdownState.running) {
                        LiquidGlassPill(
                            height = 36.dp,
                            onClick = {
                                scope.launch { pagerState.animateScrollToPage(0, animationSpec = iosBouncySpring()) }
                            }
                        ) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .background(AppleGreen, RoundedCornerShape(3.dp))
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = formatCompactRemaining(countdownState.remainingSec),
                                color = StandByIvory,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    if (clockCfg.aiOverlayEnabled && activeAi != null && fullscreenAlertEvent == null) {
                        IosAiDynamicIslandPill(
                            active = activeAi,
                            unreadCount = unreadAiCount,
                            onExpand = { showAiSheet = true },
                            onSwipeDelete = { ev -> deleteAiEventItem(ev) }
                        )
                    }
                }
                LiquidGlassPill(height = 36.dp) {
                    if (thermalThrottled || chargeWarning) {
                        Icon(
                            Icons.Filled.Warning, if (chargeWarning) "停充异常，请检查充电线" else "温控降帧",
                            tint = if (chargeWarning) AppleRed else AppleOrange,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    BatteryGlyph(level = batteryLevel, charging = batteryCharging, anomaly = chargeWarning)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (chargeWarning) "停充 $batteryLevel%" else "$batteryLevel%",
                        color = if (chargeWarning) AppleOrange else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                pageTitles.forEachIndexed { idx, title ->
                    val selected = pagerState.currentPage == idx
                    if (idx > 0) {
                        Text(
                            text = "·",
                            color = StandByIvory.copy(alpha = 0.30f),
                            fontSize = 12.sp
                        )
                    }
                    Text(
                        text = title,
                        color = StandByIvory.copy(alpha = if (selected) 0.96f else 0.50f),
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .iosPressScale(0.96f) {
                                scope.launch {
                                    pagerState.animateScrollToPage(idx, animationSpec = iosBouncySpring())
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))

            // 四页都在外层 OLED 位移容器内，桌搭按钮不得单独固定到屏幕坐标。
            val leftTopCenter = if (clockCfg.primaryZoneId.isBlank()) {
                timeSnapshot.dateLabel
            } else {
                "${timeSnapshot.dateLabel} · ${cityDisplayName(clockCfg.primaryZoneId)}"
            }
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pagerState,
                    snapAnimationSpec = iosBouncySpring()
                ),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { page ->
                when (page) {
                    0 -> HubCountdownPage(
                        state = countdownState,
                        cardW = cardW,
                        cardH = cardH,
                        cardGap = cardGap,
                        cardColor = cardColor,
                        digitColor = digitColor,
                        fontWeight = fontWeight,
                        isWide = isWide,
                        petEnabled = petEnabled,
                        onToggleRun = { countdownState = countdownState.toggleRun() },
                        onReset = { countdownState = countdownState.reset() },
                        onAdjustMinutes = { delta -> countdownState = countdownState.adjustMinutes(delta) },
                        onSelectPreset = { minutes -> countdownState = countdownState.selectPreset(minutes) }
                    )

                    1 -> Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // 仅在双指捏合时消费缩放事件，单指横向滑动无阻交由 HorizontalPager 切页
                        Row(
                            modifier = Modifier
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val event = awaitPointerEvent()
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount >= 2) {
                                                val zoom = event.calculateZoom()
                                                if (abs(zoom - 1f) > 0.005f) {
                                                    clockScale = (clockScale * zoom).coerceIn(0.65f, 1.38f)
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(onDoubleTap = {
                                        clockScale = 1.0f
                                        scope.launch { clockStore.save(latestClockCfg.copy(clockScale = 1.0f)) }
                                    })
                                },
                            horizontalArrangement = Arrangement.spacedBy(cardGap, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StandByFlipCard(
                                value = timeSnapshot.hh,
                                cardWidth = cardW,
                                cardHeight = cardH,
                                cardColor = cardColor,
                                digitColor = digitColor,
                                fontWeight = fontWeight,
                                topLeftLabel = if (!use24h) timeSnapshot.amPm else null,
                                topCenterLabel = leftTopCenter
                            )
                            StandByFlipCard(
                                value = timeSnapshot.mm,
                                cardWidth = cardW,
                                cardHeight = cardH,
                                cardColor = cardColor,
                                digitColor = digitColor,
                                fontWeight = fontWeight,
                                bottomRightLabel = timeSnapshot.ss
                            )
                        }

                        // 世界时间单行展示，不挤压双卡空间。
                        val zones = clockCfg.worldZoneIds
                        if (zones.isNotEmpty()) {
                            Spacer(Modifier.height(if (isWide) 16.dp else 12.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = if (petEnabled && isWide) 188.dp else 20.dp,
                                        end = 20.dp
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    zones.forEachIndexed { idx, zoneId ->
                                        val selected = zoneId == clockCfg.primaryZoneId
                                        val zoneTime = remember(nowMs, zoneId, use24h) {
                                            formatTime(nowMs, TimeZone.getTimeZone(zoneId), use24h)
                                        }
                                        if (idx > 0) {
                                            Text(
                                                text = "  ·  ",
                                                color = StandByIvory.copy(alpha = 0.35f),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Normal
                                            )
                                        }
                                        val shortName = if (zoneId == "Asia/Shanghai") "北京" else cityDisplayName(zoneId)
                                        Text(
                                            text = "$shortName $zoneTime",
                                            color = StandByIvory.copy(alpha = if (selected) 0.96f else 0.62f),
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .iosPressScale(0.97f) {
                                                    val nextPrimary = if (selected) "" else zoneId
                                                    scope.launch { clockStore.save(latestClockCfg.copy(primaryZoneId = nextPrimary)) }
                                                }
                                                .padding(horizontal = 2.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    2 -> HubPomodoroPage(
                        state = pomodoroState,
                        cardW = cardW,
                        cardH = cardH,
                        cardGap = cardGap,
                        cardColor = cardColor,
                        digitColor = digitColor,
                        fontWeight = fontWeight,
                        isWide = isWide,
                        petEnabled = petEnabled,
                        onToggleRun = { pomodoroState = pomodoroState.toggleRun() },
                        onReset = { pomodoroState = pomodoroState.reset() },
                        onSkipPhase = { pomodoroState = pomodoroState.nextPhase(autoRun = false) },
                        onSelectPreset = { preset -> pomodoroState = pomodoroState.selectPreset(preset) }
                    )
                    3 -> HubDeskMacroPage(
                        config = config,
                        status = hubStatus,
                        active = onDesk,
                        petInset = 0.dp
                    )
                }
            }
        }

        // 宠物浮层独立于翻页动画，复用同一温控与防烧屏状态；桌搭控制台页自动避让隐藏，避免遮挡操作按钮与底部状态栏。
        if (petEnabled && !onDesk) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 4.dp)
                    .graphicsLayer {
                        translationX = oledOffsetX * 0.5f
                        translationY = oledOffsetY * 0.5f
                    }
            ) {
                if (clockCfg.petMode == "model3d" && !pet3dCrashed) {
                    HubPet3DStage(
                        modelPath = clockCfg.petModelPath,
                        scale = clockCfg.petScale,
                        targetFps = if (thermalThrottled) 24 else 60,
                        remindTriggerTick = remindTriggerTick,
                        onPetTapped = { mood ->
                            petBubble = when (mood) {
                                "happy" -> "好开心，主人来看我啦"
                                "shy" -> "唔…突然摸头会害羞的…"
                                else -> "一切正常，随时待命中"
                            }
                        },
                        onModelLoadError = { err ->
                            Toast.makeText(context, "3D 模型加载失败: $err", Toast.LENGTH_SHORT).show()
                        },
                        onRenderCrash = { msg ->
                            pet3dCrashed = true
                            petBubble = msg
                        },
                        modifier = Modifier.size(petBoxSize)
                    )
                } else {
                    HubChibiPetStage(
                        skin = clockCfg.petSkin,
                        scale = clockCfg.petScale,
                        remindTriggerTick = remindTriggerTick,
                        aiAlertTriggerTick = aiAlertTriggerTick,
                        onPetTapped = {
                            petBubble = listOf(
                                "我在陪着主人看时间哦",
                                "注意休息，别太累啦",
                                "一切正常，Hub 运转良好"
                            ).random()
                        },
                        modifier = Modifier.size(petBoxSize)
                    )
                }
            }

            // 气泡位于宠物右侧，避免遮挡模型。
            AnimatedVisibility(
                visible = petBubble != null,
                enter = fadeIn(appleTween(220)) + scaleIn(
                    initialScale = 0.94f,
                    transformOrigin = TransformOrigin(0f, 0.5f),
                    animationSpec = appleSpring()
                ),
                exit = fadeOut(appleTween(180)) + scaleOut(
                    targetScale = 0.94f,
                    transformOrigin = TransformOrigin(0f, 0.5f),
                    animationSpec = appleTween(180)
                ),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = petBoxSize + 6.dp, bottom = 54.dp)
                    .graphicsLayer {
                        translationX = oledOffsetX * 0.5f
                        translationY = oledOffsetY * 0.5f
                    }
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF1C1C1E))
                        .border(
                            0.5.dp,
                            Color.White.copy(alpha = 0.08f),
                            RoundedCornerShape(14.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        petBubble.orEmpty(),
                        color = StandByIvory,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        if (clockCfg.aiOverlayEnabled) {
            // 全屏消息层保持挂载，进出动画由组件内部管理。
            IosAiFullscreenAlertModal(
                event = fullscreenAlertEvent,
                onDismissToPill = { fullscreenAlertEvent = null },
                onMarkHandled = { ev -> ackAiEventItem(ev) },
                onDecide = { ev, act -> decideAiEventItem(ev, act) }
            )

            // 通知列表保持挂载，关闭时保留退场动画。
            IosAiNotificationSheet(
                visible = showAiSheet,
                events = aiEvents,
                onDismiss = { showAiSheet = false },
                onAck = { ev -> ackAiEventItem(ev) },
                onDecide = { ev, act -> decideAiEventItem(ev, act) },
                onDelete = { ev -> deleteAiEventItem(ev) },
                onClearAll = { clearAllAiEvents() }
            )
        }

        // 外观弹窗从设置入口缩放展开。
        AnimatedVisibility(
            visible = showAppearance,
            enter = fadeIn(appleTween(240)) + scaleIn(
                initialScale = 0.94f,
                transformOrigin = TransformOrigin(0.12f, 0.06f),
                animationSpec = appleSpring()
            ),
            exit = fadeOut(appleTween(200)) + scaleOut(
                targetScale = 0.94f,
                transformOrigin = TransformOrigin(0.12f, 0.06f),
                animationSpec = appleTween(200)
            )
        ) {
            HubClockAppearanceDialog(
                config = clockCfg,
                onUpdate = { newCfg -> scope.launch { clockStore.save(newCfg) } },
                onRequestPickBackground = { bgPickerLauncher.launch("image/*") },
                onClearBackground = {
                    scope.launch { clockStore.save(latestClockCfg.copy(bgImagePath = "")) }
                },
                onImportPetModel = { petModelPickerLauncher.launch(arrayOf("*/*")) },
                onResetPetModel = {
                    pet3dCrashed = false
                    scope.launch {
                        clockStore.save(
                            latestClockCfg.copy(
                                petMode = "chibi",
                                petSkin = "classic",
                                petModelPath = "",
                                petModelName = ""
                            )
                        )
                    }
                },
                onDismiss = { showAppearance = false }
            )
        }

        // 世界时钟弹窗从世界时间入口缩放展开。
        AnimatedVisibility(
            visible = showWorldClock,
            enter = fadeIn(appleTween(240)) + scaleIn(
                initialScale = 0.94f,
                transformOrigin = TransformOrigin(0.24f, 0.06f),
                animationSpec = appleSpring()
            ),
            exit = fadeOut(appleTween(200)) + scaleOut(
                targetScale = 0.94f,
                transformOrigin = TransformOrigin(0.24f, 0.06f),
                animationSpec = appleTween(200)
            )
        ) {
            HubWorldClockDialog(
                config = clockCfg,
                onUpdate = { newCfg -> scope.launch { clockStore.save(newCfg) } },
                onDismiss = { showWorldClock = false }
            )
        }
    }
}

// 提示音、时间快照与宿主窗口辅助方法。
private fun playChime() {
    runCatching {
        val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
        tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
        Handler(Looper.getMainLooper())
            .postDelayed({ runCatching { tg.release() } }, 600L)
    }
}

private data class ClockSnapshot(
    val hh: String,
    val mm: String,
    val ss: String,
    val amPm: String,
    val dateLabel: String
)

private fun buildClockSnapshot(epochMs: Long, zone: TimeZone, use24h: Boolean): ClockSnapshot {
    val cal = Calendar.getInstance(zone).apply { timeInMillis = epochMs }
    val h24 = cal.get(Calendar.HOUR_OF_DAY)
    val m = cal.get(Calendar.MINUTE)
    val s = cal.get(Calendar.SECOND)
    val amPm = if (h24 >= 12) "PM" else "AM"
    val hDisplay = if (use24h) {
        h24
    } else {
        when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
    }
    val dateLabel = "%02d/%02d/%02d".format(
        cal.get(Calendar.YEAR) % 100,
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH)
    )
    return ClockSnapshot(
        hh = "%02d".format(hDisplay),
        mm = "%02d".format(m),
        ss = "%02d".format(s),
        amPm = amPm,
        dateLabel = dateLabel
    )
}

private fun formatTime(epochMs: Long, zone: TimeZone, use24h: Boolean): String {
    val cal = Calendar.getInstance(zone).apply { timeInMillis = epochMs }
    val h = cal.get(Calendar.HOUR_OF_DAY)
    val m = cal.get(Calendar.MINUTE)
    return if (use24h) {
        "%02d:%02d".format(h, m)
    } else {
        val suffix = if (h >= 12) "PM" else "AM"
        val h12 = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        "%02d:%02d %s".format(h12, m, suffix)
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    var name = ""
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx).orEmpty()
            }
        }
    }
    return name.ifBlank { uri.lastPathSegment?.substringAfterLast('/').orEmpty() }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
