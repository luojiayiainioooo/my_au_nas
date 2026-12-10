package io.github.auconputer.app.ui.screens

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.auconputer.app.data.HubClockConfig
import io.github.auconputer.app.data.HubClockStore
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ln
import kotlin.random.Random

private val PET_GREETINGS = listOf(
    "嘿嘿~ 流萤一直在左下角陪着你 ✨",
    "记得多喝水、活动一下肩颈哦 💧",
    "轻 NAS 后台一切平稳运行中 🌿",
    "双指捏合时钟数字可以自由调大小哦！",
    "今天也要开开心心的 ✨"
)

private val WATER_REMIND_TEXTS = listOf(
    "💧 已经 30 分钟啦！快喝口温水、起来动一动肩颈吧 ~",
    "🌿 休息时间到！远眺 20 秒、喝口水再继续加油哦 ~",
    "✨ 流萤提醒你：久坐累眼睛，快站起来伸个懒腰喝口水吧！"
)

@Composable
fun HubFlipClockScreen(
    onOpenDashboard: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val store = remember { HubClockStore(context) }
    val clockCfg by store.configFlow.collectAsState(initial = HubClockConfig())

    // 全屏沉浸式隐藏状态栏/导航栏 + 24h 防息屏常亮，退出时钟自动恢复
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controller?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.attributes = window?.attributes?.apply { screenBrightness = -1f }
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // 1. 零轮询监听本机实时电量、充电状态与电池温度
    var batteryPct by remember { mutableIntStateOf(100) }
    var isCharging by remember { mutableStateOf(false) }
    var batteryTempC by remember { mutableFloatStateOf(30.0f) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (level >= 0) batteryPct = (level * 100 / scale).coerceIn(0, 100)
                val st = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                batteryTempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10f
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // 2. 环境光传感器实时自适应亮度（彻底告别死板定时黑屏太暗）
    var ambientLux by remember { mutableFloatStateOf(-1f) }
    DisposableEffect(context, clockCfg.autoAmbientBrightness) {
        if (!clockCfg.autoAmbientBrightness) {
            ambientLux = -1f
            return@DisposableEffect onDispose {}
        }
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val lightSensor = sm?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sm == null || lightSensor == null) {
            return@DisposableEffect onDispose {}
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val lux = event?.values?.firstOrNull() ?: return
                if (lux >= 0f) ambientLux = lux
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { sm.unregisterListener(listener) }
    }

    var lastAppliedBrightness by remember { mutableFloatStateOf(-2f) }
    LaunchedEffect(ambientLux, clockCfg.autoAmbientBrightness, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        val target = if (!clockCfg.autoAmbientBrightness || ambientLux < 0f) {
            -1f // 跟随系统亮度
        } else {
            // 对数映射环境照度：全黑 0~3 lux -> 0.16f 柔和清晰；室内台灯 50~150 lux -> 0.52~0.68f；明亮白天 500+ lux -> 0.92~1.0f
            (0.16f + (ln(ambientLux.toDouble() + 1.0).toFloat() / 6.8f) * 0.84f).coerceIn(0.16f, 1.0f)
        }
        if (target == -1f && lastAppliedBrightness == -1f) return@LaunchedEffect
        if (target >= 0f && lastAppliedBrightness >= 0f && kotlin.math.abs(target - lastAppliedBrightness) < 0.04f) return@LaunchedEffect
        lastAppliedBrightness = target
        val lp = window.attributes
        lp.screenBrightness = target
        window.attributes = lp
    }

    // 3. 每秒精确时钟滴答
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            val remain = 1000L - (nowMillis % 1000L)
            delay(remain.coerceIn(50L, 1000L))
        }
    }

    val activeZone = remember(clockCfg.primaryZoneId) {
        runCatching {
            if (clockCfg.primaryZoneId.isBlank()) ZoneId.systemDefault() else ZoneId.of(clockCfg.primaryZoneId)
        }.getOrElse { ZoneId.systemDefault() }
    }
    val zdt = remember(nowMillis, activeZone) { ZonedDateTime.now(activeZone) }

    // 4. OLED 像素微移（每 60s 在 ±10dp 内平滑漂移防烧屏）
    var shiftX by remember { mutableStateOf(0.dp) }
    var shiftY by remember { mutableStateOf(0.dp) }
    LaunchedEffect(clockCfg.oledPixelShiftEnabled) {
        if (!clockCfg.oledPixelShiftEnabled) {
            shiftX = 0.dp; shiftY = 0.dp
            return@LaunchedEffect
        }
        while (true) {
            delay(60_000L)
            shiftX = Random.nextInt(-10, 11).dp
            shiftY = Random.nextInt(-10, 11).dp
        }
    }
    val animShiftX by animateDpAsState(targetValue = shiftX, animationSpec = tween(2200), label = "oledShiftX")
    val animShiftY by animateDpAsState(targetValue = shiftY, animationSpec = tween(2200), label = "oledShiftY")

    // 5. 高温保护：电池 ≥38.5°C 提前降频至 24fps（留出 2.5°C 裕量避开 41°C 停充线），≤36.0°C 恢复 60fps
    var thermalThrottled by remember { mutableStateOf(false) }
    LaunchedEffect(batteryTempC, clockCfg.thermalGuardEnabled) {
        if (!clockCfg.thermalGuardEnabled) thermalThrottled = false
        else if (batteryTempC >= 38.5f) thermalThrottled = true
        else if (batteryTempC <= 36.0f) thermalThrottled = false
    }
    val petFps = if (thermalThrottled) 24 else 60

    // 6. 每隔 30 分钟主动提醒喝水 & 动一动
    var petBubble by remember { mutableStateOf<String?>(null) }
    var isRemindBubble by remember { mutableStateOf(false) }
    var bubbleTick by remember { mutableIntStateOf(0) }
    var remindTriggerTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(clockCfg.waterRemindEnabled) {
        if (!clockCfg.waterRemindEnabled) return@LaunchedEffect
        while (true) {
            delay(30L * 60L * 1000L)
            isRemindBubble = true
            petBubble = WATER_REMIND_TEXTS.random()
            remindTriggerTick++
            bubbleTick++
        }
    }

    LaunchedEffect(petBubble, bubbleTick) {
        if (petBubble != null) {
            delay(if (isRemindBubble) 20_000L else 3_200L)
            petBubble = null
            isRemindBubble = false
        }
    }

    // 加载大面积自定义背景图（RGB_565 省内存）
    var bgBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(clockCfg.bgImagePath) {
        bgBitmap = withContext(Dispatchers.IO) {
            val p = clockCfg.bgImagePath
            if (p.isBlank()) return@withContext null
            val f = File(p)
            if (!f.exists()) return@withContext null
            runCatching {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                BitmapFactory.decodeFile(p, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }

    var showAppearanceDialog by remember { mutableStateOf(false) }
    var showWorldDialog by remember { mutableStateOf(false) }
    var liveClockScale by remember { mutableFloatStateOf(1.0f) }
    LaunchedEffect(clockCfg.clockScale) { liveClockScale = clockCfg.clockScale }

    val digitColor = remember(clockCfg.clockTextColorHex) {
        if (clockCfg.clockTextColorHex.equals("#F8FAFC", ignoreCase = true)) {
            Color(0xFFC8CCD4)
        } else {
            parseHexColorSafe(clockCfg.clockTextColorHex, Color(0xFFC8CCD4))
        }
    }
    val accentColor = remember(clockCfg.clockAccentColorHex) {
        parseHexColorSafe(clockCfg.clockAccentColorHex, LiquidPalette.FireflyTeal)
    }
    val cardColor = remember(clockCfg.cardTintColorHex) {
        if (clockCfg.cardTintColorHex.equals("#141B2D", ignoreCase = true)) Color(0xFF0E0F12)
        else parseHexColorSafe(clockCfg.cardTintColorHex, Color(0xFF0E0F12)).copy(alpha = 0.90f)
    }
    val digitWeight = remember(clockCfg.clockFontWeight) { FontWeight(clockCfg.clockFontWeight.coerceIn(300, 900)) }

    val hourVal = if (clockCfg.use24Hour) zdt.hour else ((zdt.hour % 12).let { if (it == 0) 12 else it })
    val amPm = if (clockCfg.use24Hour) "" else if (zdt.hour < 12) "AM" else "PM"
    val hh = String.format(Locale.US, "%02d", hourVal)
    val mm = String.format(Locale.US, "%02d", zdt.minute)
    val ss = String.format(Locale.US, "%02d", zdt.second)
    val shortYear = zdt.year % 100
    val dateShort = String.format(Locale.US, "%02d/%02d/%02d", shortYear, zdt.monthValue, zdt.dayOfMonth)
    val cityTag = if (clockCfg.primaryZoneId.isBlank()) "" else " · ${cityDisplayName(clockCfg.primaryZoneId).substringBefore(" /")}"
    val worldFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val screenW = maxWidth
        val screenH = maxHeight
        val isWide = screenW >= 480.dp

        // 严格按屏幕宽高动态撑满双巨无霸翻页卡，支持双指捏合实时拉大缩小 (0.65x ~ 1.38x)
        val outerPadH = if (isWide) 10.dp else 8.dp
        val cardGap = if (isWide) 18.dp else 10.dp
        val baseCardW = ((screenW - outerPadH * 2 - cardGap) / 2f).coerceAtLeast(120.dp)
        val baseCardH = minOf(baseCardW * 1.08f, screenH * 0.56f).coerceAtLeast(155.dp)
        val clampedScale = liveClockScale.coerceIn(0.65f, 1.38f)
        val maxAvailW = (screenW - 12.dp - cardGap) / 2f
        val cardW = (baseCardW * clampedScale).coerceIn(100.dp, maxAvailW)
        val cardH = (baseCardH * clampedScale).coerceIn(120.dp, screenH * 0.72f)
        val cornerR = (cardW.value * 0.085f).coerceIn(18f, 34f).dp
        val digitSp = (minOf(cardW.value * 0.80f, cardH.value * 0.78f)).coerceIn(68f, 320f).sp
        val dateSp = (cardW.value * 0.095f).coerceIn(14f, 32f).sp
        val secSp = (cardW.value * 0.11f).coerceIn(15f, 38f).sp
        val batSp = (baseCardW.value * 0.088f).coerceIn(15f, 26f).sp
        val petBoxSize = if (isWide) 188.dp else 148.dp

        // 1. 大面积自定义背景图
        if (bgBitmap != null) {
            Image(
                bitmap = bgBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = clockCfg.bgScrimAlpha)))
        }

        // 2. 双巨无霸翻页时钟核心区（带 OLED ±10dp 平滑像素漂移）
        Column(
            modifier = Modifier
                .fillMaxSize()
                .offset(x = animShiftX, y = animShiftY)
                .padding(horizontal = outerPadH),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 顶部对称栏：左侧常驻明显「时钟设置 / 全球时间 / 中枢」，右侧极简电量显示
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ClockTopPill("设置", Icons.Rounded.Settings, LiquidPalette.FireflyTeal) {
                        showAppearanceDialog = true
                    }
                    ClockTopPill("全球时间", Icons.Rounded.Public, Color(0xFFFBBF24)) {
                        showWorldDialog = true
                    }
                    ClockTopPill("中枢", Icons.Rounded.Router, Color(0xFF38BDF8)) {
                        onOpenDashboard()
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (thermalThrottled) {
                        Text(
                            text = "${String.format(Locale.US, "%.1f°C", batteryTempC)} 降温  ",
                            color = Color(0xFFFBBF24),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Text(
                        text = "$batteryPct%",
                        color = digitColor.copy(alpha = 0.88f),
                        fontSize = batSp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                        contentDescription = null,
                        tint = if (batteryPct <= 20) Color(0xFFFB7185) else digitColor.copy(alpha = 0.88f),
                        modifier = Modifier.size((batSp.value * 1.15f).dp)
                    )
                }
            }

            // 双巨无霸翻页卡片：[时] + [分]（支持双指自由拉大/缩小卡片与字号，双击还原 1.0x）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                liveClockScale = 1.0f
                                scope.launch { store.save(clockCfg.copy(clockScale = 1.0f)) }
                                Toast.makeText(context, "时钟大小已还原默认 (100%)", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    .pointerInput(clockCfg) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var zoomed = false
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f) {
                                        liveClockScale = (liveClockScale * zoom).coerceIn(0.65f, 1.38f)
                                        zoomed = true
                                        event.changes.forEach { if (it.pressed) it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            if (zoomed) {
                                val finalScale = liveClockScale
                                scope.launch { store.save(clockCfg.copy(clockScale = finalScale)) }
                            }
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(cardGap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GiantFlipCard(
                    value = hh,
                    width = cardW,
                    height = cardH,
                    cornerRadius = cornerR,
                    fontSize = digitSp,
                    fontWeight = digitWeight,
                    textColor = digitColor,
                    cardColor = cardColor,
                    topCenterLabel = "$dateShort$cityTag",
                    topCenterSp = dateSp,
                    topLeftBadge = amPm,
                    bottomRightLabel = "",
                    bottomRightSp = secSp
                )
                GiantFlipCard(
                    value = mm,
                    width = cardW,
                    height = cardH,
                    cornerRadius = cornerR,
                    fontSize = digitSp,
                    fontWeight = digitWeight,
                    textColor = digitColor,
                    cardColor = cardColor,
                    topCenterLabel = "",
                    topCenterSp = dateSp,
                    topLeftBadge = "",
                    bottomRightLabel = ss,
                    bottomRightSp = secSp
                )
            }

            // 全球世界时间条（稍微偏右避让左下角流萤半身窗口，点击任一城市设为主时钟）
            if (clockCfg.worldZoneIds.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (clockCfg.petEnabled && isWide) 186.dp else 0.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    clockCfg.worldZoneIds.forEach { zid ->
                        val cityTime = remember(zdt.minute, zid) {
                            runCatching { ZonedDateTime.now(ZoneId.of(zid)).format(worldFmt) }.getOrDefault("--:--")
                        }
                        val isPrimary = clockCfg.primaryZoneId == zid
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isPrimary) accentColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                                .clickable { scope.launch { store.save(clockCfg.copy(primaryZoneId = zid)) } }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(cityDisplayName(zid).substringBefore(" /"), color = digitColor.copy(alpha = 0.72f), fontSize = 12.sp)
                            Text(cityTime, color = if (isPrimary) accentColor else digitColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(if (clockCfg.petEnabled) 64.dp else 10.dp))
        }

        // 3. 左下角固定半身 Q 版 60fps 3D 流萤（会笑 / 会摇头 / 点击必响应 / 每 30 分钟提醒喝水动一动）
        if (clockCfg.petEnabled) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 6.dp, bottom = 2.dp)
                    .size(petBoxSize)
            ) {
                HubPet3DStage(
                    modelPath = clockCfg.petModelPath,
                    scale = clockCfg.petScale,
                    targetFps = petFps,
                    remindTriggerTick = remindTriggerTick,
                    onPetTapped = {
                        isRemindBubble = false
                        petBubble = PET_GREETINGS.random()
                        bubbleTick++
                    },
                    onModelLoadError = { err ->
                        Toast.makeText(context, "3D 模型加载失败，已自动切回默认小人: $err", Toast.LENGTH_LONG).show()
                        scope.launch { store.save(clockCfg.copy(petModelPath = "", petModelName = "")) }
                    },
                    onRenderCrash = { msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 流萤右侧弹出互动 / 30 分钟喝水活动提醒气泡
            AnimatedVisibility(
                visible = petBubble != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = petBoxSize + 4.dp, bottom = 52.dp, end = 16.dp)
            ) {
                Text(
                    text = petBubble ?: "",
                    color = Color.White,
                    fontSize = if (isRemindBubble) 14.sp else 12.sp,
                    fontWeight = if (isRemindBubble) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isRemindBubble) Color(0xE60D3B38) else Color(0xCC111827))
                        .border(
                            width = if (isRemindBubble) 1.2.dp else 0.8.dp,
                            color = LiquidPalette.FireflyTeal.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable {
                            petBubble = null
                            isRemindBubble = false
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }

    if (showAppearanceDialog) {
        HubClockAppearanceDialog(
            config = clockCfg,
            store = store,
            onUpdate = { updated -> scope.launch { store.save(updated) } },
            onDismiss = { showAppearanceDialog = false }
        )
    }

    if (showWorldDialog) {
        HubWorldClockDialog(
            config = clockCfg,
            onUpdate = { updated -> scope.launch { store.save(updated) } },
            onDismiss = { showWorldDialog = false }
        )
    }
}

@Composable
private fun ClockTopPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .border(0.8.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(label, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * 1:1 复刻经典巨无霸双卡 3D 机械翻页单元（支持内嵌顶部日期、右下角秒数、自定义粗细与双指缩放）
 */
@Composable
private fun GiantFlipCard(
    value: String,
    width: Dp,
    height: Dp,
    cornerRadius: Dp,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    textColor: Color,
    cardColor: Color,
    topCenterLabel: String,
    topCenterSp: TextUnit,
    topLeftBadge: String,
    bottomRightLabel: String,
    bottomRightSp: TextUnit
) {
    var oldVal by remember { mutableStateOf(value) }
    val flipAnim = remember { Animatable(180f) }
    val density = LocalDensity.current.density

    LaunchedEffect(value) {
        if (value != oldVal) {
            flipAnim.snapTo(0f)
            flipAnim.animateTo(180f, animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing))
            oldVal = value
        }
    }

    val angle = flipAnim.value
    val isFlipping = angle < 180f && oldVal != value
    val displayText = if (isFlipping && angle < 90f) oldVal else value
    val visualRotX = if (!isFlipping) 0f else if (angle < 90f) -angle * 0.45f else (180f - angle) * 0.45f

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                rotationX = visualRotX
                cameraDistance = 16f * density
            }
            .clip(RoundedCornerShape(cornerRadius))
            .background(cardColor)
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        if (topCenterLabel.isNotBlank()) {
            Text(
                text = topCenterLabel,
                color = textColor.copy(alpha = 0.78f),
                fontSize = topCenterSp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = (height.value * 0.045f).dp)
            )
        }

        if (topLeftBadge.isNotBlank()) {
            Text(
                text = topLeftBadge,
                color = textColor.copy(alpha = 0.7f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 12.dp)
            )
        }

        Text(
            text = displayText,
            color = textColor,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = FontFamily.SansSerif,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                letterSpacing = (-4).sp
            ),
            modifier = Modifier.offset(y = if (topCenterLabel.isNotBlank()) (height.value * 0.04f).dp else 0.dp)
        )

        if (bottomRightLabel.isNotBlank()) {
            Text(
                text = bottomRightLabel,
                color = textColor.copy(alpha = 0.75f),
                fontSize = bottomRightSp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 10.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.88f))
        )
    }
}
