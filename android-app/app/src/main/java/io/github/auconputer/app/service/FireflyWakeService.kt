package io.github.auconputer.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.auconputer.app.BuildConfig
import io.github.auconputer.app.MainActivity
import io.github.auconputer.app.R
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.edition.BleController
import io.github.auconputer.app.edition.EditionRuntime
import io.github.auconputer.app.edition.LocalAsrSession
import io.github.auconputer.app.edition.LocalSpeakerLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class WakeServiceState(
    val running: Boolean = false,
    val statusText: String = "未启动",
    val lastHeard: String = "",
    val bleBridgeActive: Boolean = false,
    val wsStreamConnected: Boolean = false,
    val liveTranscript: String = "",
    val historyVersion: Long = 0L
)

/**
 * 双端全端侧语音唤醒中枢服务：
 * - Hub 服务端（OPPO Find N 12GB）：
 *   1. 纯本地 Sherpa-ONNX (zh-14M int8) 80ms 远场流式识别 + VAD 省电门控（零网络往返、电脑关机照常 24×7 秒响应）
 *   2. 纯本地 3D-Speaker CAM++ 本人声纹锁（文本无关 512 维，防旁人/视频外放误触）
 *   3. 唤醒瞬间静默预热 PC 流萤原声 + Root 强跳流萤页 + 0ms 内置「我在！」+ 40 秒无指令切回原 App
 *   4. PC 在线走流萤原声首包流式播报；PC 关机/离线自动降级为 OPPO 本机中文 TTS 朗读，绝不哑火
 * - Client 客户端（红米随身端）：
 *   1. 居家局域网自动静默避让给家里 OPPO 中枢（防双机抢答）
 *   2. 户外自动启用端侧离线流式唤醒与连续追问
 */
class FireflyWakeService : Service() {
    companion object {
        private const val CHANNEL_ID = "firefly_wake_channel"
        private const val NOTIF_ID = 4102
        const val PREFS_NAME = "firefly_wake_prefs"
        const val KEY_AUTO_START = "auto_start_wake"
        const val ACTION_START = "io.github.auconputer.action.WAKE_START"
        const val ACTION_STOP = "io.github.auconputer.action.WAKE_STOP"

        private const val CHUNK_SAMPLES = 1280       // 80ms @ 16kHz
        private const val MIN_VAD_THRESHOLD = 95.0
        private const val PRE_ROLL_CHUNKS = 8        // ~640ms 前置缓存，绝不吞掉开头「流」字
        private const val IDLE_SILENT_LIMIT = 24     // ~1.92s 纯静音后暂停 ONNX 解码省电降温
        private const val MAX_SV_SAMPLES = 16000 * 12 // 声纹核验音频缓冲最多保留最近 12 秒有效人声
        private const val FOLLOW_UP_WINDOW_MS = 18_000L // 连续对话窗口 18 秒，仅本人语音续期
        private const val TAG = "FireflyHub"

        private val EXIT_CMD_REGEX = Regex(
            "(好了|行了|没事了|先|可以|你|请)?(退下|推下|退下了|退下吧|不用了|先不用说|不用说|别听了|退出对话|结束对话)"
        )
        private val WAKE_4CHAR_REGEX = Regex(
            "(你好|嗨|喂)?(?:(?:[流刘柳留六楼陆][萤莹盈影英吟银音迎云颖印樱营]){2}|" +
                "[萤莹盈影英吟银音迎云颖印樱营][流刘柳留六楼陆][萤莹盈影英吟银音迎云颖印樱营])"
        )
        private val WAKE_2CHAR_REGEX = Regex(
            "(你好|嗨|喂)?[流刘柳留六楼陆][萤莹盈影英吟银音迎云颖印樱营]"
        )

        private val _state = MutableStateFlow(WakeServiceState())
        val state: StateFlow<WakeServiceState> = _state

        fun start(context: Context) {
            val intent = Intent(context, FireflyWakeService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, FireflyWakeService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hubClient = HomeHubClient()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val streamPlayer = StreamPcmPlayer()

    private var bleBridge: BleController? = null
    private var mediaPlayer: MediaPlayer? = null

    @Volatile
    private var localTts: TextToSpeech? = null
    @Volatile
    private var localTtsReady = false

    @Volatile
    private var isActive = false
    @Volatile
    private var pausedForPlayback = false
    @Volatile
    private var awaitingCommandUntilMs = 0L
    @Volatile
    private var hasSavedPrevApp = false
    @Volatile
    private var clientYieldingToHomeHub = false
    private val executingCommand = AtomicBoolean(false)

    private val isHubEdition: Boolean = BuildConfig.IS_HUB_EDITION

    private val sourceTag: String
        get() = if (isHubEdition) "hub" else "client"

    private suspend fun resolveHubHost(cfg: ServerConfig): String {
        if (isHubEdition) return "127.0.0.1"
        val ep = SmartEndpointResolver.resolve(cfg)
        if (ep.host.isNotBlank()) return ep.host
        return cfg.lanHost.ifBlank { cfg.tailscaleHost }.trim()
    }

    private fun hubIdleBanner(svEnrolled: Boolean, svCount: Int): String {
        return if (svEnrolled) {
            "端侧离线流式 + 声纹锁($svCount)待命中 · 喊「流萤流萤」"
        } else {
            "端侧离线流式待命中 · 喊「流萤流萤」"
        }
    }

    private val returnToPreviousAppRunnable = Runnable {
        if (!hasSavedPrevApp) return@Runnable
        hasSavedPrevApp = false
        if (!isHubEdition) return@Runnable
        scope.launch {
            val cfg = ServerConfigStore(applicationContext).configFlow.first()
            if (cfg.hubUseRootFeatures) {
                hubClient.triggerReturnPrev("127.0.0.1", cfg.hubPort, cfg.hubToken)
            }
            _state.value = _state.value.copy(statusText = "40 秒无指令 · 已自动切回原应用")
            val sv = EditionRuntime.getLocalSpeakerLock()
            updateNotification(hubIdleBanner(sv?.isEnrolled() == true, sv?.templateCount() ?: 0))
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeLocalScreenBriefly() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            val wl = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "myau:firefly_wake_screen"
            )
            wl?.acquire(3500L)
        }
    }

    private fun jumpToFireflyPageAndArmReturnTimer() {
        val targetTab = if (isHubEdition) 1 else 2
        if (isHubEdition) {
            scope.launch {
                val cfg = ServerConfigStore(applicationContext).configFlow.first()
                if (cfg.hubUseRootFeatures) {
                    hasSavedPrevApp = true
                    hubClient.triggerWakeJump("127.0.0.1", cfg.hubPort, cfg.hubToken)
                } else {
                    wakeLocalScreenBriefly()
                }
            }
        } else {
            wakeLocalScreenBriefly()
        }
        mainHandler.post {
            runCatching {
                val i = Intent(applicationContext, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                    putExtra(MainActivity.EXTRA_OPEN_TAB, targetTab)
                }
                startActivity(i)
            }
            if (isHubEdition) resetReturnTimer40s()
        }
    }

    private fun resetReturnTimer40s() {
        mainHandler.removeCallbacks(returnToPreviousAppRunnable)
        if (hasSavedPrevApp) {
            mainHandler.postDelayed(returnToPreviousAppRunnable, 40_000L)
        }
    }

    private fun triggerPcWarmupAsync() {
        if (!isHubEdition) return
        scope.launch {
            runCatching {
                val cfg = ServerConfigStore(applicationContext).configFlow.first()
                hubClient.triggerPcWarmup("127.0.0.1", cfg.hubPort, cfg.hubToken)
            }
        }
    }

    private fun dismissSilentlyToWake() {
        awaitingCommandUntilMs = 0L
        pausedForPlayback = false
        streamPlayer.stop()
        runCatching { mediaPlayer?.stop() }
        runCatching { localTts?.stop() }
        _state.value = _state.value.copy(
            liveTranscript = "",
            statusText = "已静默退下 · 等下次喊「流萤流萤」再响应"
        )
        val sv = EditionRuntime.getLocalSpeakerLock()
        val tip = if (isHubEdition) {
            hubIdleBanner(sv?.isEnrolled() == true, sv?.templateCount() ?: 0)
        } else {
            "户外端侧离线聆听中 · 喊「流萤流萤」"
        }
        updateNotification(tip)
    }

    private fun executeVoiceCommandAsync(cmd: String) {
        if (EXIT_CMD_REGEX.containsMatchIn(cmd)) {
            dismissSilentlyToWake()
            return
        }
        if (!executingCommand.compareAndSet(false, true)) return
        scope.launch {
            pausedForPlayback = true
            try {
                val cfg = ServerConfigStore(applicationContext).configFlow.first()
                val hubHost = resolveHubHost(cfg)
                if (hubHost.isBlank()) {
                    _state.value = _state.value.copy(statusText = "未配置中枢地址，请先在设置中填写", liveTranscript = "")
                    return@launch
                }
                _state.value = _state.value.copy(statusText = "执行中：$cmd")
                updateNotification("执行中：$cmd")
                if (isHubEdition) mainHandler.post { resetReturnTimer40s() }

                // 1. 文字先行（asyncAudio = true，快筛 0.3s 拿到文字、msgId 和 pcVoiceOnline 状态）
                val chatRes = hubClient.sendAiChat(
                    host = hubHost,
                    port = cfg.hubPort,
                    token = cfg.hubToken,
                    text = cmd,
                    source = sourceTag,
                    wantAudio = true,
                    asyncAudio = true
                )
                chatRes.onSuccess { chat ->
                    _state.value = _state.value.copy(
                        statusText = "流萤：${chat.reply.take(28)}",
                        liveTranscript = "",
                        historyVersion = System.currentTimeMillis()
                    )
                    var spoken = false
                    // 2. PC 在线时优先走流萤原声首包流式播报（若 PC 正在 20s 冷启动返回 503，绝不二次干等 /api/ai/tts，0ms 直接降级本机 TTS）
                    if (chat.pcVoiceOnline) {
                        val streamUrl = "http://$hubHost:${cfg.hubPort}/api/ai/tts_stream?id=${chat.id}"
                        spoken = streamPlayer.playStreamBlocking(streamUrl, cfg.hubToken)
                        if (!spoken && chat.audioUrl.isNotBlank()) {
                            spoken = playAudioSync("http://$hubHost:${cfg.hubPort}${chat.audioUrl}", cfg.hubToken)
                        }
                    }
                    // 3. PC 关机/离线或流萤引擎正在冷启动不可用时，无缝降级为 OPPO 本机中文 TTS 朗读
                    if (!spoken && chat.reply.isNotBlank()) {
                        val ttsOk = speakLocalTtsBlocking(chat.reply)
                        if (!ttsOk) {
                            playSoftAckTone()
                        }
                    }
                    _state.value = _state.value.copy(historyVersion = System.currentTimeMillis())
                }.onFailure { err ->
                    _state.value = _state.value.copy(
                        statusText = "执行失败：${err.message?.take(24)}",
                        liveTranscript = ""
                    )
                }

                // 回复完毕，留 25 秒连续长对话窗口（说话期间自动续期）并刷新 40 秒切回原 App 计时器
                awaitingCommandUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
                if (isHubEdition) mainHandler.post { resetReturnTimer40s() }
            } finally {
                pausedForPlayback = false
                executingCommand.set(false)
                val sv = EditionRuntime.getLocalSpeakerLock()
                val tip = if (isHubEdition) {
                    hubIdleBanner(sv?.isEnrolled() == true, sv?.templateCount() ?: 0)
                } else {
                    "户外端侧离线聆听中 · 喊「流萤流萤」"
                }
                updateNotification(tip)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        initLocalTtsAsync()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (intent?.action == ACTION_STOP) {
            prefs.edit().putBoolean(KEY_AUTO_START, false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        prefs.edit().putBoolean(KEY_AUTO_START, true).apply()
        val notifTip = if (isHubEdition) {
            "正在加载端侧中文 ASR 与 3D-Speaker 声纹锁..."
        } else {
            "流萤随身端侧语音待命中 · 喊「流萤流萤」"
        }
        startForeground(NOTIF_ID, buildNotification(notifTip))
        if (!isActive) {
            isActive = true
            if (isHubEdition) {
                bleBridge = EditionRuntime.getBleController(applicationContext)?.also { it.start() }
                _state.value = WakeServiceState(
                    running = true,
                    statusText = "正在加载端侧流式识别与 3D-Speaker 声纹模型...",
                    bleBridgeActive = bleBridge != null
                )
                startHubLocalWakeLoop()
            } else {
                _state.value = WakeServiceState(
                    running = true,
                    statusText = "随身端侧唤醒启动中...",
                    bleBridgeActive = false
                )
                startClientLocalWakeLoop()
            }
        }
        return START_STICKY
    }

    /**
     * Hub 服务端专属（OPPO Find N 12GB）：
     * - 100% 端侧 Sherpa-ONNX (zh-14M int8) 80ms 流式识别 + 3D-Speaker 本人声纹锁
     * - VAD 门控省电：房间纯安静 >1.9s 时暂停 ONNX 解码，一开口立刻补喂 640ms pre-roll 不吞字
     * - 电脑彻底关机时照常 24×7 房间远场秒唤醒、控灯、对话、远程 WOL 开电脑
     */
    @SuppressLint("MissingPermission")
    private fun startHubLocalWakeLoop() {
        thread(name = "HubLocalWakeThread", isDaemon = true) {
            var recorder: AudioRecord? = null
            var session: LocalAsrSession? = null
            try {
                val asrEngine = EditionRuntime.getLocalAsrEngine()
                val speakerLock: LocalSpeakerLock? = EditionRuntime.getLocalSpeakerLock()

                var asrOk = false
                val initLatch = CountDownLatch(1)
                scope.launch {
                    asrOk = asrEngine.ensureLoaded(applicationContext).isSuccess
                    speakerLock?.ensureLoaded(applicationContext)
                    initLatch.countDown()
                }
                initLatch.await(25, TimeUnit.SECONDS)

                if (!asrOk) {
                    _state.value = _state.value.copy(
                        wsStreamConnected = false,
                        statusText = "端侧离线语音模型加载失败"
                    )
                    return@thread
                }
                session = asrEngine.createSession()
                if (session == null) {
                    _state.value = _state.value.copy(statusText = "端侧识别会话创建失败")
                    return@thread
                }

                val minBuf = AudioRecord.getMinBufferSize(
                    PcmWavUtil.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(CHUNK_SAMPLES * 6)
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    PcmWavUtil.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    _state.value = _state.value.copy(statusText = "麦克风初始化失败，请授予录音权限")
                    return@thread
                }
                recorder.startRecording()

                val idleBanner = hubIdleBanner(
                    speakerLock?.isEnrolled() == true,
                    speakerLock?.templateCount() ?: 0
                )
                _state.value = _state.value.copy(
                    wsStreamConnected = true,
                    statusText = idleBanner
                )
                updateNotification(idleBanner)

                val chunkBuf = ShortArray(CHUNK_SAMPLES)
                val preRoll = ArrayDeque<ShortArray>(PRE_ROLL_CHUNKS + 1)
                val svBuffer = ShortRingBuffer(MAX_SV_SAMPLES)
                var noiseFloor = 95.0
                var idleSilentChunks = IDLE_SILENT_LIMIT
                var speechTrailingChunks = 0
                var lastPartialShown = ""
                var consecutiveNonOwnerRejects = 0

                fun resetSessionAndAudio() {
                    session?.reset()
                    svBuffer.clear()
                    speechTrailingChunks = 0
                    lastPartialShown = ""
                }

                while (isActive) {
                    val n = recorder.read(chunkBuf, 0, CHUNK_SAMPLES)
                    if (n <= 0) {
                        Thread.sleep(20)
                        continue
                    }
                    if (pausedForPlayback || executingCommand.get()) {
                        idleSilentChunks = IDLE_SILENT_LIMIT
                        preRoll.clear()
                        svBuffer.clear()
                        speechTrailingChunks = 0
                        session.reset()
                        lastPartialShown = ""
                        continue
                    }

                    val now = System.currentTimeMillis()
                    val rms = PcmWavUtil.computeRms(chunkBuf, n)
                    val dynamicThresh = (noiseFloor * 1.55).coerceIn(MIN_VAD_THRESHOLD, 320.0)
                    val isLoud = rms >= dynamicThresh
                    if (!isLoud) {
                        noiseFloor = noiseFloor * 0.96 + rms * 0.04
                    }
                    val inCmd = now < awaitingCommandUntilMs

                    // VAD 门控：纯安静时仅维护 640ms pre-roll，不空跑 ONNX 解码；仅将有效人声帧送入声纹缓冲
                    if (isLoud) {
                        if (idleSilentChunks >= IDLE_SILENT_LIMIT || speechTrailingChunks == 0) {
                            for (p in preRoll) {
                                if (idleSilentChunks >= IDLE_SILENT_LIMIT) {
                                    session.acceptPcm16(p, p.size)
                                }
                                svBuffer.append(p, p.size)
                            }
                            preRoll.clear()
                        }
                        idleSilentChunks = 0
                        speechTrailingChunks = 5 // 保留 ~400ms 尾音确保声纹完整
                        session.acceptPcm16(chunkBuf, n)
                        svBuffer.append(chunkBuf, n)
                    } else if (inCmd) {
                        // 对话态继续喂给 ASR 触发 0.85s 断句，但不因为旁人小声说话而续期窗口
                        idleSilentChunks = 0
                        session.acceptPcm16(chunkBuf, n)
                        if (speechTrailingChunks > 0) {
                            speechTrailingChunks--
                            svBuffer.append(chunkBuf, n)
                        } else {
                            preRoll.addLast(chunkBuf.copyOf(n))
                            while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeFirst()
                        }
                    } else if (idleSilentChunks < IDLE_SILENT_LIMIT) {
                        idleSilentChunks++
                        session.acceptPcm16(chunkBuf, n)
                        if (speechTrailingChunks > 0) {
                            speechTrailingChunks--
                            svBuffer.append(chunkBuf, n)
                        }
                        if (idleSilentChunks >= IDLE_SILENT_LIMIT) {
                            val curEnd = session.getText()
                            if (curEnd.isNotBlank() && WAKE_2CHAR_REGEX.containsMatchIn(curEnd)) {
                                handleHubWakeCandidate(curEnd, svBuffer, speakerLock, isFourChar = false)
                            }
                            resetSessionAndAudio()
                            continue
                        }
                    } else {
                        preRoll.addLast(chunkBuf.copyOf(n))
                        while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeFirst()
                        continue
                    }

                    val cur = session.getText()
                    val norm = cur.replace(" ", "").trim()
                    if (inCmd && norm.length >= 2 && norm != lastPartialShown) {
                        lastPartialShown = norm
                        _state.value = _state.value.copy(liveTranscript = norm, lastHeard = norm)
                        // 正在讲长句（仅当确实达到人声阈值 isLoud 且距离窗口到期 < 4s 时）顺延 6 秒避免话没说完断链，但绝不无限续期
                        if (isLoud && awaitingCommandUntilMs - now < 4_000L) {
                            awaitingCommandUntilMs = now + 6_000L
                        }
                    }

                    // 1) 实时流式 4 字叠词秒唤醒（「流萤流萤」及全同音变体 + 3D-Speaker 本人声纹核验）
                    if (!inCmd && WAKE_4CHAR_REGEX.containsMatchIn(norm)) {
                        val handled = handleHubWakeCandidate(norm, svBuffer, speakerLock, isFourChar = true)
                        if (handled) consecutiveNonOwnerRejects = 0
                        resetSessionAndAudio()
                        if (handled) continue
                    }

                    // 2) 句末端点触发（0.85s 自然停顿断句，严格 Fail-Closed 本人声纹校验）
                    if (session.isEndpoint()) {
                        val finalTxt = norm
                        val pcmSnap = svBuffer.snapshot()
                        resetSessionAndAudio()
                        if (finalTxt.isEmpty()) continue

                        if (EXIT_CMD_REGEX.containsMatchIn(finalTxt)) {
                            // 退出指令也要粗检一下是否本人，防止旁人聊天说到「不用了」误退
                            val exitSv = speakerLock?.verifyPcm16(pcmSnap, pcmSnap.size, mode = "wake")
                            if (exitSv == null || !exitSv.enrolled || exitSv.ok) {
                                Log.w(TAG, "DISMISS text=$finalTxt sv=${exitSv?.score}")
                                consecutiveNonOwnerRejects = 0
                                dismissSilentlyToWake()
                            }
                            continue
                        }

                        if (inCmd && finalTxt.length >= 2) {
                            // Fail-Closed：只要已录入声纹，无论 pcmSnap 是否过短都强制过 verifyPcm16，绝不跳过放行！
                            val svRes = speakerLock?.verifyPcm16(pcmSnap, pcmSnap.size, mode = "cmd")
                            Log.w(TAG, "CMD endpoint text='$finalTxt' pcm=${pcmSnap.size} sv=${svRes?.score} ok=${svRes?.ok} th=${svRes?.threshold} mode=${svRes?.mode}")
                            if (svRes != null && svRes.enrolled && !svRes.ok) {
                                consecutiveNonOwnerRejects++
                                val pct = (svRes.score * 100).toInt()
                                _state.value = _state.value.copy(
                                    liveTranscript = "",
                                    statusText = "仅识别本人声纹 · 已拦截旁人($pct%)"
                                )
                                // 连续 2 次检测到旁人聊天，立刻退出追问态回到纯唤醒待命，杜绝持续听旁人聊天！
                                if (consecutiveNonOwnerRejects >= 2) {
                                    Log.w(TAG, "AUTO_EXIT_FOLLOWUP due to consecutive non-owner speech")
                                    awaitingCommandUntilMs = 0L
                                    consecutiveNonOwnerRejects = 0
                                }
                                continue
                            }
                            consecutiveNonOwnerRejects = 0
                            // 追问态若用户又带了「流萤流萤」前缀，剥离后执行；纯喊唤醒词则续期不浪费大模型
                            val cleanedCmd = finalTxt
                                .replace(WAKE_4CHAR_REGEX, "")
                                .replace(WAKE_2CHAR_REGEX, "")
                                .trim('，', '。', '！', '？', ' ', ',', '.', '!', '?')
                            if (cleanedCmd.length < 2) {
                                awaitingCommandUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
                                _state.value = _state.value.copy(
                                    statusText = "流萤：我在听，请继续说~",
                                    liveTranscript = ""
                                )
                                continue
                            }
                            awaitingCommandUntilMs = 0L
                            _state.value = _state.value.copy(lastHeard = cleanedCmd, liveTranscript = cleanedCmd)
                            executeVoiceCommandAsync(cleanedCmd)
                        } else if (!inCmd && WAKE_2CHAR_REGEX.containsMatchIn(finalTxt)) {
                            val handled = handleHubWakeCandidate(finalTxt, ShortRingBuffer.from(pcmSnap), speakerLock, isFourChar = false)
                            if (handled) consecutiveNonOwnerRejects = 0
                        } else {
                            _state.value = _state.value.copy(liveTranscript = "")
                        }
                    }
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    wsStreamConnected = false,
                    statusText = "端侧唤醒异常：${e.message?.take(28)}"
                )
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                session?.release()
            }
        }
    }

    private fun handleHubWakeCandidate(
        normText: String,
        svBuffer: ShortRingBuffer,
        speakerLock: LocalSpeakerLock?,
        isFourChar: Boolean
    ): Boolean {
        val pcmSnap = svBuffer.snapshot()
        val svRes = speakerLock?.verifyPcm16(pcmSnap, pcmSnap.size, mode = "wake")
        Log.w(TAG, "WAKE candidate text='$normText' four=$isFourChar pcm=${pcmSnap.size} sv=${svRes?.score} ok=${svRes?.ok} mode=${svRes?.mode}")
        if (svRes != null && svRes.enrolled && !svRes.ok) {
            val pct = (svRes.score * 100).toInt()
            _state.value = _state.value.copy(
                liveTranscript = "",
                statusText = "仅识别本人声纹 · 已忽略旁人语音($pct%)"
            )
            return false
        }

        val regex = if (isFourChar) WAKE_4CHAR_REGEX else WAKE_2CHAR_REGEX
        val afterWake = normText.replace(regex, "").trim('，', '。', '！', '？', ' ', ',', '.', '!', '?')
        val scoreTag = if (svRes != null && svRes.enrolled) " (${(svRes.score * 100).toInt()}%)" else ""
        _state.value = _state.value.copy(lastHeard = "$normText$scoreTag")

        // 命中瞬间同步异步预热 PC 流萤引擎 + 穿透切屏跳流萤页
        triggerPcWarmupAsync()
        jumpToFireflyPageAndArmReturnTimer()

        if (afterWake.length >= 2) {
            executeVoiceCommandAsync(afterWake)
        } else {
            awaitingCommandUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
            _state.value = _state.value.copy(
                statusText = "流萤：我在！请说出指令（支持 25 秒连续长对话）",
                liveTranscript = ""
            )
            updateNotification("流萤：我在！正在听你说话...")
            scope.launch { playWakeReplyWozai() }
        }
        return true
    }

    /**
     * 客户使用端专属后台唤醒回路：
     * 1. 居家防双机抢答：检测到处于家庭局域网 (RouteType.LAN) 且家里中枢在线时，自动静默避让
     * 2. 户外模式：完全使用端侧 Sherpa-ONNX 离线流式识别监听「流萤流萤」与连续追问
     */
    @SuppressLint("MissingPermission")
    private fun startClientLocalWakeLoop() {
        thread(name = "ClientLocalWakeThread", isDaemon = true) {
            var recorder: AudioRecord? = null
            var session: LocalAsrSession? = null
            try {
                val engine = EditionRuntime.getLocalAsrEngine()
                var loaded = false
                val loadLatch = CountDownLatch(1)
                scope.launch {
                    loaded = engine.ensureLoaded(applicationContext).isSuccess
                    loadLatch.countDown()
                }
                loadLatch.await(15, TimeUnit.SECONDS)
                if (!loaded) {
                    _state.value = _state.value.copy(statusText = "端侧离线模型初始化失败")
                    return@thread
                }
                session = engine.createSession()
                if (session == null) return@thread

                val minBuf = AudioRecord.getMinBufferSize(
                    PcmWavUtil.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(6400)
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    PcmWavUtil.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    _state.value = _state.value.copy(statusText = "麦克风打开失败，请授予录音权限")
                    return@thread
                }
                recorder.startRecording()

                val buf = ShortArray(1600)
                var lastHomeCheckMs = 0L

                while (isActive) {
                    val now = System.currentTimeMillis()
                    if (now - lastHomeCheckMs >= 12_000L) {
                        lastHomeCheckMs = now
                        val checkLatch = CountDownLatch(1)
                        scope.launch {
                            val cfg = ServerConfigStore(applicationContext).configFlow.first()
                            val ep = SmartEndpointResolver.resolve(cfg)
                            clientYieldingToHomeHub = (ep.routeType == RouteType.LAN && ep.latencyMs >= 0)
                            if (clientYieldingToHomeHub) {
                                _state.value = _state.value.copy(
                                    wsStreamConnected = true,
                                    statusText = "居家避让中 · 由家里 OPPO 中枢响应（防双机抢答）",
                                    liveTranscript = ""
                                )
                                updateNotification("居家避让中 · 已交由家里 OPPO 响应")
                            } else {
                                _state.value = _state.value.copy(
                                    wsStreamConnected = true,
                                    statusText = "户外端侧离线唤醒待命中 · 喊「流萤流萤」"
                                )
                                updateNotification("户外端侧离线聆听中 · 喊「流萤流萤」")
                            }
                            checkLatch.countDown()
                        }
                        checkLatch.await(2, TimeUnit.SECONDS)
                    }

                    val n = recorder.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (pausedForPlayback || clientYieldingToHomeHub) continue

                    session.acceptPcm16(buf, n)
                    val cur = session.getText()
                    val inCmd = now < awaitingCommandUntilMs
                    if (inCmd && cur.length >= 2) {
                        _state.value = _state.value.copy(liveTranscript = cur, lastHeard = cur)
                    }

                    if (!inCmd && WAKE_4CHAR_REGEX.containsMatchIn(cur)) {
                        val afterWake = cur.replace(WAKE_4CHAR_REGEX, "").trim()
                        session.reset()
                        _state.value = _state.value.copy(lastHeard = cur)
                        jumpToFireflyPageAndArmReturnTimer()
                        if (afterWake.length >= 2) {
                            executeVoiceCommandAsync(afterWake)
                        } else {
                            awaitingCommandUntilMs = System.currentTimeMillis() + 14_000L
                            _state.value = _state.value.copy(statusText = "流萤：我在！请说出指令", liveTranscript = "")
                            scope.launch { playWakeReplyWozai() }
                        }
                        continue
                    }

                    if (session.isEndpoint()) {
                        val txt = cur.trim()
                        session.reset()
                        if (txt.isEmpty()) continue
                        if (EXIT_CMD_REGEX.containsMatchIn(txt)) {
                            dismissSilentlyToWake()
                        } else if (inCmd && txt.length >= 2) {
                            awaitingCommandUntilMs = 0L
                            _state.value = _state.value.copy(lastHeard = txt, liveTranscript = txt)
                            executeVoiceCommandAsync(txt)
                        } else {
                            _state.value = _state.value.copy(liveTranscript = "")
                        }
                    }
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(statusText = "端侧唤醒异常：${e.message?.take(24)}")
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                session?.release()
            }
        }
    }

    override fun onDestroy() {
        isActive = false
        mainHandler.removeCallbacks(returnToPreviousAppRunnable)
        streamPlayer.stop()
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        runCatching { localTts?.stop() }
        runCatching { localTts?.shutdown() }
        localTts = null
        localTtsReady = false
        bleBridge?.stop()
        bleBridge = null
        _state.value = WakeServiceState(running = false, statusText = "已停止", bleBridgeActive = false)
        scope.cancel()
        super.onDestroy()
    }

    private fun initLocalTtsAsync() {
        mainHandler.post {
            runCatching {
                localTts = TextToSpeech(applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        val langRes = localTts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                        localTtsReady = langRes != TextToSpeech.LANG_MISSING_DATA &&
                            langRes != TextToSpeech.LANG_NOT_SUPPORTED
                        localTts?.setSpeechRate(1.06f)
                    } else {
                        localTtsReady = false
                    }
                }
            }
        }
    }

    private fun speakLocalTtsBlocking(text: String): Boolean {
        val tts = localTts ?: return false
        if (!localTtsReady) return false
        val clean = text.replace(Regex("[*#`_~]"), "").trim()
        if (clean.isEmpty()) return false
        val uttId = "hub_tts_${UUID.randomUUID()}"
        val latch = CountDownLatch(1)
        var ok = false
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == uttId) ok = true
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId) latch.countDown()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId) latch.countDown()
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == uttId) latch.countDown()
            }
        })
        val res = tts.speak(clean.take(260), TextToSpeech.QUEUE_FLUSH, null, uttId)
        if (res != TextToSpeech.SUCCESS) return false
        runCatching { latch.await(28, TimeUnit.SECONDS) }
        return ok || latch.count == 0L
    }

    private fun playSoftAckTone() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 75)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 120)
            Thread.sleep(150)
            tg.release()
        }
    }

    /**
     * 0 延迟播放内置真·流萤原声「我在！」，播报时暂停采集防回声
     */
    private fun playWakeReplyWozai() {
        pausedForPlayback = true
        val latch = CountDownLatch(1)
        var played = false
        mainHandler.post {
            runCatching {
                runCatching { mediaPlayer?.release() }
                mediaPlayer = null
                val mp = MediaPlayer.create(applicationContext, R.raw.firefly_wozai)
                if (mp != null) {
                    played = true
                    mp.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    mp.setOnCompletionListener {
                        runCatching { it.release() }
                        if (mediaPlayer === it) mediaPlayer = null
                        latch.countDown()
                    }
                    mp.setOnErrorListener { p, _, _ ->
                        runCatching { p.release() }
                        if (mediaPlayer === p) mediaPlayer = null
                        latch.countDown()
                        true
                    }
                    mediaPlayer = mp
                    mp.start()
                } else {
                    latch.countDown()
                }
            }.onFailure { latch.countDown() }
        }
        runCatching { latch.await(2500, TimeUnit.MILLISECONDS) }
        if (!played) playSoftAckTone()
        runCatching { Thread.sleep(50) }
        pausedForPlayback = false
    }

    private fun playAudioSync(url: String, token: String): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        runCatching {
            val req = Request.Builder().url(url).apply {
                if (token.isNotBlank()) header("X-Hub-Token", token)
            }.build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    latch.countDown()
                    return false
                }
                val bytes = resp.body?.bytes() ?: run {
                    latch.countDown()
                    return false
                }
                if (bytes.size < 64) {
                    latch.countDown()
                    return false
                }
                val tmp = File(cacheDir, "wake_reply.audio")
                tmp.writeBytes(bytes)
                mainHandler.post {
                    runCatching {
                        mediaPlayer?.release()
                        val mp = MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            setDataSource(tmp.absolutePath)
                            setOnCompletionListener {
                                ok = true
                                it.release()
                                latch.countDown()
                            }
                            setOnErrorListener { p, _, _ ->
                                p.release()
                                latch.countDown()
                                true
                            }
                            prepare()
                            start()
                        }
                        mediaPlayer = mp
                    }.onFailure { latch.countDown() }
                }
            }
        }.onFailure { latch.countDown() }
        runCatching { latch.await(25, TimeUnit.SECONDS) }
        return ok
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "流萤语音唤醒与灯带桥接", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val targetTab = if (isHubEdition) 1 else 2
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, targetTab)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("格拉默 · 流萤语音中枢")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    /**
     * 轻量环形 PCM16 缓冲区，供 3D-Speaker 声纹核验抽取当前整句人声（零 GC 抖动）
     */
    private class ShortRingBuffer(private val capacity: Int) {
        private val buf = ShortArray(capacity)
        private var writePos = 0
        private var size = 0

        fun append(src: ShortArray, count: Int) {
            val n = count.coerceAtMost(src.size)
            for (i in 0 until n) {
                buf[writePos] = src[i]
                writePos = (writePos + 1) % capacity
                if (size < capacity) size++
            }
        }

        fun snapshot(): ShortArray {
            if (size == 0) return ShortArray(0)
            val out = ShortArray(size)
            val start = (writePos - size + capacity) % capacity
            val firstPart = (capacity - start).coerceAtMost(size)
            System.arraycopy(buf, start, out, 0, firstPart)
            if (firstPart < size) {
                System.arraycopy(buf, 0, out, firstPart, size - firstPart)
            }
            return out
        }

        fun clear() {
            writePos = 0
            size = 0
        }

        companion object {
            fun from(samples: ShortArray): ShortRingBuffer {
                val rb = ShortRingBuffer(samples.size.coerceAtLeast(1))
                rb.append(samples, samples.size)
                return rb
            }
        }
    }
}
