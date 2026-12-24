package io.github.auconputer.app.ui.screens

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import io.github.auconputer.app.ui.glass.appleLiquidGlassOverlay
import io.github.auconputer.app.ui.glass.appleSpring
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.iosBouncySpring
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.AiAssistantEvent
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.HubClockConfig
import io.github.auconputer.app.data.HubClockStore
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.ui.components.IosAiDynamicIslandPill
import io.github.auconputer.app.ui.components.IosAiFullscreenAlertModal
import io.github.auconputer.app.ui.components.IosAiNotificationSheet
import io.github.auconputer.app.ui.components.iosPressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ln

// ---- Apple StandBy tokens ----
private val AppleBlue = Color(0xFF0A84FF)
private val AppleGreen = Color(0xFF30D158)
private val AppleOrange = Color(0xFFFF9F0A)
private val AppleRed = Color(0xFFFF453A)
private val StandByIvory = Color(0xFFF5F5F7)
private val StandByCardTop = Color(0xFF1C1C1E)
private val StandBySeam = Color(0xCC06070A)
private val StandBySeamHighlight = Color(0x14FFFFFF)

@Composable
fun HubFlipClockScreen(config: ServerConfig, onOpenDashboard: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---------- Store / Client ----------
    val clockStore = remember(context) { HubClockStore(context) }
    val clockCfg by clockStore.configFlow.collectAsState(initial = HubClockConfig())
    val latestClockCfg by rememberUpdatedState(clockCfg)
    val hubClient = remember { HomeHubClient() }

    // ---------- Pickers (Background / 3D Pet Model) ----------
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

    // ---------- Clock tick (aligned every second) ----------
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

    // ---------- OLED anti burn-in drift (±10dp / 60s) ----------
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

    // ---------- Battery (zero polling: BroadcastReceiver) ----------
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

    // ---------- Thermal throttling (≥ 38.5℃) ----------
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

    // ---------- Ambient light auto brightness ----------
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

    // ---------- Immersive + keep screen on ----------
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

    // ---------- Water reminder (30min) ----------
    var remindTriggerTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(clockCfg.waterRemindEnabled) {
        if (!clockCfg.waterRemindEnabled) return@LaunchedEffect
        while (true) {
            delay(30 * 60 * 1000L)
            remindTriggerTick++
        }
    }

    // ---------- AI SSE stream ----------
    var aiEvents by remember { mutableStateOf<List<AiAssistantEvent>>(emptyList()) }
    var aiAlertTriggerTick by remember { mutableIntStateOf(0) }
    var fullscreenAlertEvent by remember { mutableStateOf<AiAssistantEvent?>(null) }
    var showAiSheet by remember { mutableStateOf(false) }

    LaunchedEffect(clockCfg.aiOverlayEnabled, config.hubPort, config.hubToken) {
        if (!clockCfg.aiOverlayEnabled) {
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

    // ---------- Background image (RGB_565) ----------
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

    // ---------- Pinch zoom / double-tap reset ----------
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

    // ---------- Appearance dialogs ----------
    var showAppearance by remember { mutableStateOf(false) }
    var showWorldClock by remember { mutableStateOf(false) }
    var pet3dCrashed by remember { mutableStateOf(false) }

    // ---------- Pet bubble ----------
    var petBubble by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(petBubble) {
        if (petBubble != null) {
            delay(2500L)
            petBubble = null
        }
    }

    // ---------- 三页滑动（0: 倒计时 ← 时钟[1] → 2: 番茄钟）与跨页保活计时 ----------
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { 3 })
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

    // ---------- Derived colors ----------
    val cardColor = remember(clockCfg.cardTintColorHex) {
        parseHexColor(clockCfg.cardTintColorHex, StandByCardTop)
    }
    val digitColor = remember(clockCfg.clockTextColorHex) {
        parseHexColor(clockCfg.clockTextColorHex, StandByIvory)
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

    // ---------- Root ----------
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

        // Background image + scrim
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

        // ---------- Centered Dual Flip Cards + World Time Strip ----------
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 12.dp, bottom = if (petEnabled) 44.dp else 12.dp)
                .graphicsLayer {
                    translationX = oledOffsetX
                    translationY = oledOffsetY
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 统一 36dp iOS 26 Liquid Glass 控制栏（左：设置/世界/中枢，中：正居中三页切换，右：运行微胶囊 + AI 灵动岛 + 电量）
            val headerWidth = cardW * 2 + cardGap
            val pageTitles = remember { listOf("倒计时", "时钟", "番茄钟") }
            Box(
                modifier = Modifier.width(headerWidth)
            ) {
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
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
                }
                if (isWide) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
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
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                    LiquidGlassPill(height = 36.dp) {
                        if (thermalThrottled) {
                            Icon(
                                Icons.Filled.Warning, null,
                                tint = AppleOrange,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        BatteryGlyph(level = batteryLevel, charging = batteryCharging)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "$batteryLevel%",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            // 三页横向平滑切换：左页[0] 倒计时 ← 中页[1] 时钟（默认）→ 右页[2] 番茄钟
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
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth()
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

                        // World time strip (single-line borderless lightweight text below the cards)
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

                    else -> HubPomodoroPage(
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
                }
            }
        }

        // ---------- Floating Pet Stage + Right-Side Speech Bubble ----------
        if (petEnabled) {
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

            // Speech bubble positioned cleanly to the RIGHT of the pet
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
            // ---------- Fullscreen AI alert (always mounted, internal AnimatedVisibility) ----------
            IosAiFullscreenAlertModal(
                event = fullscreenAlertEvent,
                onDismissToPill = { fullscreenAlertEvent = null },
                onMarkHandled = { ev -> ackAiEventItem(ev) },
                onDecide = { ev, act -> decideAiEventItem(ev, act) }
            )

            // ---------- Notification sheet (always mounted, internal AnimatedVisibility) ----------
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

        // ---------- Appearance dialog (origin-aware AnimatedVisibility) ----------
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

        // ---------- World clock dialog (origin-aware AnimatedVisibility) ----------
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

// ---------- LiquidGlassPill (iOS 26 36dp 液态玻璃控制胶囊) ----------
@Composable
internal fun LiquidGlassPill(
    height: Dp = 36.dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(height / 2)
    Row(
        modifier = modifier
            .height(height)
            .liquidGlassSurface(
                shape = shape,
                isLight = false,
                baseAlpha = 0.44f,
                borderWidth = 0.75.dp
            )
            .then(if (onClick != null) Modifier.iosPressScale(0.97f, onClick) else Modifier)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

// ---------- StandByFlipCard (Apple StandBy × 透明液态玻璃 3D 翻页大卡) ----------
@Composable
internal fun StandByFlipCard(
    value: String,
    cardWidth: Dp,
    cardHeight: Dp,
    cardColor: Color,
    digitColor: Color,
    fontWeight: FontWeight,
    topLeftLabel: String? = null,
    topCenterLabel: String? = null,
    bottomRightLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    var currentVal by remember { mutableStateOf(value) }
    var previousVal by remember { mutableStateOf(value) }
    val flipAnim = remember { Animatable(1f) }

    LaunchedEffect(value) {
        if (value != currentVal) {
            previousVal = currentVal
            currentVal = value
            flipAnim.snapTo(0f)
            flipAnim.animateTo(
                targetValue = 1f,
                animationSpec = appleTween(durationMs = 260)
            )
        }
    }

    val corner = (minOf(cardWidth.value, cardHeight.value) * 0.12f).coerceIn(18f, 30f).dp
    val shape = RoundedCornerShape(corner)
    val halfHeight = cardHeight / 2f
    val digitSp = minOf(cardWidth.value * 0.72f, cardHeight.value * 0.70f).sp
    val labelSp = if (cardWidth >= 220.dp) 13.sp else 12.sp
    val secondsSp = if (cardWidth >= 220.dp) 22.sp else 16.sp

    // 透明液态玻璃基底：透出背后壁纸，同时翻转瞬态折页微提不透明度防止文字透底重影
    val topBg = remember(cardColor) { cardColor.copy(alpha = 0.44f) }
    val bottomBg = remember(cardColor) {
        Color(
            red = (cardColor.red * 0.86f).coerceIn(0f, 1f),
            green = (cardColor.green * 0.86f).coerceIn(0f, 1f),
            blue = (cardColor.blue * 0.86f).coerceIn(0f, 1f),
            alpha = 0.38f
        )
    }
    val flapTopBg = remember(cardColor) { cardColor.copy(alpha = 0.68f) }
    val flapBottomBg = remember(cardColor) {
        Color(
            red = (cardColor.red * 0.86f).coerceIn(0f, 1f),
            green = (cardColor.green * 0.86f).coerceIn(0f, 1f),
            blue = (cardColor.blue * 0.86f).coerceIn(0f, 1f),
            alpha = 0.62f
        )
    }

    val progress = flipAnim.value
    val isFlipping = progress < 0.999f
    // 透明玻璃翻页去重影：前半段新顶字随折页揭开渐显，后半段旧底字随折页落下迅速隐去
    val staticTopDigitAlpha = if (isFlipping && progress < 0.5f) {
        ((progress * 2f - 0.15f) / 0.85f).coerceIn(0f, 1f)
    } else {
        1f
    }
    val staticBottomDigitAlpha = if (isFlipping && progress >= 0.5f) {
        (1f - ((progress - 0.5f) * 2f) * 2.2f).coerceIn(0f, 1f)
    } else {
        1f
    }

    Box(
        modifier = modifier
            .size(cardWidth, cardHeight)
            .clip(shape)
    ) {
        // Static top half (reveals new value during flip)
        FlipCardHalf(
            text = currentVal,
            isTop = true,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            halfHeight = halfHeight,
            backgroundColor = topBg,
            digitColor = digitColor.copy(alpha = digitColor.alpha * staticTopDigitAlpha),
            fontWeight = fontWeight,
            digitSp = digitSp,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Static bottom half (holds old value until bottom flap lands)
        FlipCardHalf(
            text = if (isFlipping) previousVal else currentVal,
            isTop = false,
            cardWidth = cardWidth,
            cardHeight = cardHeight,
            halfHeight = halfHeight,
            backgroundColor = bottomBg,
            digitColor = digitColor.copy(alpha = digitColor.alpha * staticBottomDigitAlpha),
            fontWeight = fontWeight,
            digitSp = digitSp,
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // Animated 3D flipping flap
        if (isFlipping) {
            if (progress < 0.5f) {
                val p = (progress * 2f).coerceIn(0f, 1f)
                FlipCardHalf(
                    text = previousVal,
                    isTop = true,
                    cardWidth = cardWidth,
                    cardHeight = cardHeight,
                    halfHeight = halfHeight,
                    backgroundColor = flapTopBg,
                    digitColor = digitColor,
                    fontWeight = fontWeight,
                    digitSp = digitSp,
                    shadowAlpha = p * 0.28f,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            rotationX = -p * 90f
                            cameraDistance = 12f * density
                        }
                )
            } else {
                val p = ((progress - 0.5f) * 2f).coerceIn(0f, 1f)
                FlipCardHalf(
                    text = currentVal,
                    isTop = false,
                    cardWidth = cardWidth,
                    cardHeight = cardHeight,
                    halfHeight = halfHeight,
                    backgroundColor = flapBottomBg,
                    digitColor = digitColor,
                    fontWeight = fontWeight,
                    digitSp = digitSp,
                    shadowAlpha = (1f - p) * 0.28f,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            rotationX = (1f - p) * 90f
                            cameraDistance = 12f * density
                        }
                )
            }
        }

        // iOS 26 液态玻璃顶部穹顶镜面光泽 + AGSL 光学折射高光边（无彩色霓虹）
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.10f),
                            Color.White.copy(alpha = 0.025f),
                            Color.Transparent
                        )
                    )
                )
                .appleLiquidGlassOverlay(
                    shape = shape,
                    lightX = 0.25f,
                    intensity = 1.12f,
                    isDark = true
                )
        )

        // Center hinge split line
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(1.dp)
                .background(StandBySeam)
        )
        Box(
            Modifier
                .align(Alignment.Center)
                .offset(y = 0.75.dp)
                .fillMaxWidth()
                .height(0.5.dp)
                .background(StandBySeamHighlight)
        )

        // Card corner & top-center metadata overlays
        if (!topLeftLabel.isNullOrBlank()) {
            Text(
                text = topLeftLabel,
                color = digitColor.copy(alpha = 0.72f),
                fontSize = labelSp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 12.dp)
            )
        }
        if (!topCenterLabel.isNullOrBlank()) {
            Text(
                text = topCenterLabel,
                color = digitColor.copy(alpha = 0.66f),
                fontSize = labelSp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        if (!bottomRightLabel.isNullOrBlank()) {
            Text(
                text = bottomRightLabel,
                color = digitColor.copy(alpha = 0.78f),
                fontSize = secondsSp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 12.dp)
            )
        }
    }
}

@Composable
private fun FlipCardHalf(
    text: String,
    isTop: Boolean,
    cardWidth: Dp,
    cardHeight: Dp,
    halfHeight: Dp,
    backgroundColor: Color,
    digitColor: Color,
    fontWeight: FontWeight,
    digitSp: androidx.compose.ui.unit.TextUnit,
    shadowAlpha: Float = 0f,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(cardWidth)
            .height(halfHeight)
            .clipToBounds()
            .background(backgroundColor),
        contentAlignment = if (isTop) Alignment.TopCenter else Alignment.BottomCenter
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .wrapContentHeight(
                    align = if (isTop) Alignment.Top else Alignment.Bottom,
                    unbounded = true
                )
                .height(cardHeight),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = digitColor,
                fontWeight = fontWeight,
                fontSize = digitSp,
                lineHeight = digitSp,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    fontFeatureSettings = "tnum",
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                )
            )
        }
        if (shadowAlpha > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = shadowAlpha))
            )
        }
    }
}

// ---------- Battery glyph inside glass pill ----------
@Composable
private fun BatteryGlyph(level: Int, charging: Boolean) {
    val fillColor = when {
        charging -> AppleGreen
        level <= 20 -> AppleRed
        else -> Color.White
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(22.dp)
                .height(11.dp)
                .border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(3.dp))
        ) {
            Box(
                Modifier
                    .padding(1.dp)
                    .fillMaxHeight()
                    .fillMaxWidth((level.coerceIn(0, 100) / 100f).coerceAtLeast(0.02f))
                    .background(fillColor, RoundedCornerShape(2.dp))
            )
        }
        Box(
            Modifier
                .offset(x = 1.dp)
                .size(2.dp, 5.dp)
                .background(Color(0x99FFFFFF), RoundedCornerShape(1.dp))
        )
    }
}

// ---------- Utility ----------
private fun playChime() {
    runCatching {
        val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
        tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
        Handler(Looper.getMainLooper())
            .postDelayed({ runCatching { tg.release() } }, 600L)
    }
}

private fun parseHexColor(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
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
