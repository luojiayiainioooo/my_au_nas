package io.github.auconputer.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.edition.ContinuousCallController
import io.github.auconputer.app.edition.ContinuousCallPhase
import io.github.auconputer.app.edition.ContinuousCallState
import io.github.auconputer.app.network.TailscaleAutoManager
import io.github.auconputer.app.service.StreamPcmPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 客户使用端：户外/室内全双工「实时连续对话」状态机
 * 1. 说话 0ms 端侧 Sherpa-ONNX 实时出字幕（不依赖 PC 开机、不耗 5G 上行推流）
 * 2. 停顿 ~0.85s 自动切句发送纯文本至 OPPO 流萤大脑
 * 3. PC 在线播放流萤原声流式 TTS；PC 离线按用户开关轻提示音出字或系统 TTS 朗读
 * 4. 播报完毕自动续听下一句；说「退下」立即静默挂断；随时可点击打断
 */
object ContinuousVoiceController : ContinuousCallController {
    private val EXIT_CMD_REGEX = Regex("(好了|行了|没事了|先|可以|你|请)?(退下|推下|退下了|退下吧|不用了|别听了|退出对话|结束对话|挂断)")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hubClient = HomeHubClient()
    private val streamPlayer = StreamPcmPlayer()

    private val _state = MutableStateFlow(ContinuousCallState())
    override val state: StateFlow<ContinuousCallState> = _state

    private var callJob: Job? = null
    private val runningFlag = AtomicBoolean(false)
    private val pausedForSpeaking = AtomicBoolean(false)
    private val interruptRequested = AtomicBoolean(false)

    @Volatile
    private var offlineTtsFlag = false
    @Volatile
    private var systemTts: TextToSpeech? = null
    @Volatile
    private var systemTtsReady = false

    override fun setOfflineTtsEnabled(enabled: Boolean) {
        offlineTtsFlag = enabled
    }

    override fun interruptSpeaking() {
        if (_state.value.phase == ContinuousCallPhase.SPEAKING) {
            interruptRequested.set(true)
            streamPlayer.stop()
            runCatching { systemTts?.stop() }
        }
    }

    override fun stopCall() {
        runningFlag.set(false)
        pausedForSpeaking.set(false)
        interruptRequested.set(true)
        streamPlayer.stop()
        runCatching { systemTts?.stop() }
        callJob?.cancel()
        callJob = null
        _state.value = ContinuousCallState(phase = ContinuousCallPhase.IDLE)
    }

    @SuppressLint("MissingPermission")
    override fun startCall(
        context: Context,
        config: ServerConfig,
        offlineTtsEnabled: Boolean,
        onHistoryUpdated: () -> Unit
    ) {
        if (runningFlag.get()) return
        val appCtx = context.applicationContext
        offlineTtsFlag = offlineTtsEnabled
        runningFlag.set(true)
        pausedForSpeaking.set(false)
        interruptRequested.set(false)

        callJob = scope.launch {
            _state.value = ContinuousCallState(
                phase = ContinuousCallPhase.LOADING_MODEL,
                partialText = "正在唤醒端侧语音引擎..."
            )

            // 若在户外且开启自动 Tailscale，先触发隧道检测
            if (config.autoTailscaleOnOutdoor) {
                TailscaleAutoManager.checkAndEnsureTunnel(appCtx, config, forceBroadcast = false)
            }

            // 预加载端侧 Sherpa-ONNX 模型
            val loadRes = SherpaOnnxAsrEngine.ensureLoaded(appCtx)
            if (loadRes.isFailure) {
                _state.value = ContinuousCallState(
                    phase = ContinuousCallPhase.IDLE,
                    errorText = "端侧语音模型加载失败：${loadRes.exceptionOrNull()?.message}"
                )
                runningFlag.set(false)
                return@launch
            }

            val session = SherpaOnnxAsrEngine.createSession()
            if (session == null) {
                _state.value = ContinuousCallState(
                    phase = ContinuousCallPhase.IDLE,
                    errorText = "无法创建端侧语音识别会话"
                )
                runningFlag.set(false)
                return@launch
            }

            val minBuf = AudioRecord.getMinBufferSize(
                16000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(6400)

            val recorder = createBestRecorder(minBuf)
            if (recorder == null) {
                session.release()
                _state.value = ContinuousCallState(
                    phase = ContinuousCallPhase.IDLE,
                    errorText = "无法打开麦克风，请授予录音权限"
                )
                runningFlag.set(false)
                return@launch
            }

            val audioMgr = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val prevMode = audioMgr?.mode ?: AudioManager.MODE_NORMAL

            try {
                recorder.startRecording()
                playSoftCueTone(ToneGenerator.TONE_PROP_ACK, 90)

                val epInit = SmartEndpointResolver.resolve(config)
                _state.value = _state.value.copy(
                    phase = ContinuousCallPhase.LISTENING,
                    partialText = "",
                    routeBadge = when (epInit.routeType) {
                        RouteType.LAN -> "家庭局域网 ${epInit.latencyMs}ms"
                        RouteType.TAILSCALE -> if (epInit.latencyMs >= 0) "Tailscale ${epInit.latencyMs}ms" else "Tailscale 等待连通"
                        RouteType.NONE -> "未配置终端"
                    },
                    errorText = ""
                )

                val buf = ShortArray(1600) // 100ms @ 16kHz
                var lastPartial = ""

                while (runningFlag.get()) {
                    val n = recorder.read(buf, 0, buf.size)
                    if (n <= 0) continue

                    // 播报或思考阶段丢弃麦克风回声帧，防自听自答
                    if (pausedForSpeaking.get()) {
                        continue
                    }

                    session.acceptPcm16(buf, n)
                    val curText = session.getText()
                    if (curText != lastPartial) {
                        lastPartial = curText
                        _state.value = _state.value.copy(
                            phase = ContinuousCallPhase.LISTENING,
                            partialText = curText
                        )
                    }

                    if (session.isEndpoint()) {
                        val utterance = curText.trim()
                        session.reset()
                        lastPartial = ""

                        if (utterance.length < 2) {
                            _state.value = _state.value.copy(partialText = "")
                            continue
                        }

                        // 「退下」等指令直接静默结束连续对话（不发大模型、不播报）
                        if (EXIT_CMD_REGEX.containsMatchIn(utterance) && utterance.length <= 10) {
                            playSoftCueTone(ToneGenerator.TONE_PROP_NACK, 80)
                            break
                        }

                        // 进入思考与播报阶段（暂停向识别器喂帧）
                        pausedForSpeaking.set(true)
                        interruptRequested.set(false)
                        _state.value = _state.value.copy(
                            phase = ContinuousCallPhase.THINKING,
                            partialText = "",
                            lastUserText = utterance,
                            errorText = ""
                        )

                        handleUtteranceTurn(appCtx, config, utterance, onHistoryUpdated)

                        if (!runningFlag.get()) break

                        // 清空播报期间残留的录音缓冲再自动续听下一句
                        delay(220L)
                        session.reset()
                        pausedForSpeaking.set(false)
                        _state.value = _state.value.copy(
                            phase = ContinuousCallPhase.LISTENING,
                            partialText = ""
                        )
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                session.release()
                streamPlayer.stop()
                runCatching { systemTts?.stop() }
                runCatching { audioMgr?.mode = prevMode }
                runningFlag.set(false)
                pausedForSpeaking.set(false)
                _state.value = _state.value.copy(
                    phase = ContinuousCallPhase.IDLE,
                    partialText = ""
                )
            }
        }
    }

    private suspend fun handleUtteranceTurn(
        context: Context,
        config: ServerConfig,
        utterance: String,
        onHistoryUpdated: () -> Unit
    ) {
        var ep = SmartEndpointResolver.resolve(config)
        if (ep.host.isBlank() || ep.latencyMs < 0) {
            if (config.autoTailscaleOnOutdoor) {
                TailscaleAutoManager.checkAndEnsureTunnel(context, config, forceBroadcast = true)
                delay(1500L)
                ep = SmartEndpointResolver.resolve(config)
            }
        }
        val routeText = when (ep.routeType) {
            RouteType.LAN -> "家庭局域网 ${ep.latencyMs}ms"
            RouteType.TAILSCALE -> if (ep.latencyMs >= 0) "Tailscale ${ep.latencyMs}ms" else "Tailscale 离线"
            RouteType.NONE -> "未配置"
        }
        if (ep.host.isBlank()) {
            _state.value = _state.value.copy(
                routeBadge = routeText,
                errorText = "无法连接家里 OPPO 中枢，请确认 Tailscale 已开启"
            )
            delay(1000L)
            return
        }

        val chatRes = hubClient.sendAiChat(
            host = ep.host,
            port = config.hubPort,
            token = config.hubToken,
            text = utterance,
            source = "client_call",
            wantAudio = true,
            asyncAudio = true
        )

        val chat = chatRes.getOrNull()
        if (chat == null) {
            _state.value = _state.value.copy(
                routeBadge = routeText,
                errorText = chatRes.exceptionOrNull()?.message ?: "流萤大脑暂时无响应"
            )
            delay(900L)
            return
        }

        _state.value = _state.value.copy(
            phase = ContinuousCallPhase.SPEAKING,
            lastReplyText = chat.reply,
            routeBadge = routeText,
            pcVoiceOnline = chat.pcVoiceOnline,
            errorText = ""
        )
        onHistoryUpdated()

        if (interruptRequested.get() || !runningFlag.get()) return

        if (chat.pcVoiceOnline && chat.id > 0) {
            val streamUrl = "http://${ep.host}:${config.hubPort}/api/ai/tts_stream?id=${chat.id}"
            val played = streamPlayer.playStreamBlocking(streamUrl, config.hubToken)
            if (!played && !interruptRequested.get() && runningFlag.get()) {
                handleOfflineReplyFeedback(context, chat.reply)
            }
        } else {
            handleOfflineReplyFeedback(context, chat.reply)
        }
    }

    private suspend fun handleOfflineReplyFeedback(context: Context, replyText: String) {
        if (offlineTtsFlag && replyText.isNotBlank()) {
            speakWithSystemTtsBlocking(context, replyText)
        } else {
            // 默认方案：轻提示音 + 屏幕展示文字，不放生硬机械音破坏流萤人设
            playSoftCueTone(ToneGenerator.TONE_PROP_BEEP, 85)
            delay(750L)
        }
    }

    private fun speakWithSystemTtsBlocking(context: Context, text: String) {
        ensureSystemTts(context)
        val tts = systemTts
        if (tts == null || !systemTtsReady) {
            playSoftCueTone(ToneGenerator.TONE_PROP_BEEP, 85)
            return
        }
        val latch = CountDownLatch(1)
        val uttId = "ff_offline_${System.currentTimeMillis()}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId) latch.countDown()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId) latch.countDown()
            }
        })
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
        latch.await(25, TimeUnit.SECONDS)
    }

    private fun ensureSystemTts(context: Context) {
        if (systemTts != null && systemTtsReady) return
        val latch = CountDownLatch(1)
        systemTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                systemTts?.language = Locale.SIMPLIFIED_CHINESE
                systemTtsReady = true
            }
            latch.countDown()
        }
        latch.await(2500, TimeUnit.MILLISECONDS)
    }

    @SuppressLint("MissingPermission")
    private fun createBestRecorder(minBuf: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (src in sources) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    private fun playSoftCueTone(toneType: Int, durationMs: Int) {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 48)
            tg.startTone(toneType, durationMs)
            Thread.sleep(durationMs + 40L)
            tg.release()
        }
    }
}
