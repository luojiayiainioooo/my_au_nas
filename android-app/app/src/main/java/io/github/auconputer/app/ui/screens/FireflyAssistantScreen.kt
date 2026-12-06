package io.github.auconputer.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.BuildConfig
import io.github.auconputer.app.R
import io.github.auconputer.app.data.AiBenchItem
import io.github.auconputer.app.data.AiMessageItem
import io.github.auconputer.app.data.AiStatusResult
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ResolvedEndpoint
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.edition.ContinuousCallPhase
import io.github.auconputer.app.edition.ContinuousCallState
import io.github.auconputer.app.edition.EditionRuntime
import io.github.auconputer.app.edition.LocalAsrSession
import io.github.auconputer.app.service.FireflyWakeService
import io.github.auconputer.app.service.PcmWavUtil
import io.github.auconputer.app.service.StreamPcmPlayer
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

@Composable
fun FireflyAssistantScreen(
    config: ServerConfig,
    onSaveConfig: (ServerConfig) -> Unit = {},
    externalRefreshKey: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hubClient = remember { HomeHubClient() }
    val httpClient = remember { OkHttpClient() }
    val listState = rememberLazyListState()
    val wakeState by FireflyWakeService.state.collectAsState()
    val callController = remember { EditionRuntime.getContinuousCallController() }
    val fallbackCallFlow = remember { MutableStateFlow(ContinuousCallState()) }
    val callState by (callController?.state ?: fallbackCallFlow).collectAsState()
    val localAsrEngine = remember { EditionRuntime.getLocalAsrEngine() }
    val localAsrSessionRef = remember { mutableStateOf<LocalAsrSession?>(null) }
    var pendingActionAfterMicPerm by remember { mutableStateOf("record") }

    var endpoint by remember { mutableStateOf(ResolvedEndpoint("", RouteType.NONE, -1)) }
    var aiStatus by remember { mutableStateOf<AiStatusResult?>(null) }
    var messages by remember { mutableStateOf<List<AiMessageItem>>(emptyList()) }
    var inputText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showModelDialog by remember { mutableStateOf(false) }
    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingModels by remember { mutableStateOf(false) }
    var benchResults by remember { mutableStateOf<Map<String, AiBenchItem>>(emptyMap()) }
    var benchLoading by remember { mutableStateOf(false) }
    var editBaseUrl by remember { mutableStateOf("") }
    var editApiKey by remember { mutableStateOf("") }
    var editManualModel by remember { mutableStateOf("") }
    var editReasoning by remember { mutableStateOf("") }
    var editFastBaseUrl by remember { mutableStateOf("") }
    var editFastApiKey by remember { mutableStateOf("") }
    var editFastModel by remember { mutableStateOf("") }
    var editDisableThinking by remember { mutableStateOf(false) }
    var showApiKeyPlain by remember { mutableStateOf(false) }
    var savingAiCfg by remember { mutableStateOf(false) }
    var recordingVoice by remember { mutableStateOf(false) }
    var enrollingWake by remember { mutableStateOf(false) }
    var showClearWakeDialog by remember { mutableStateOf(false) }
    var pendingVoiceText by remember { mutableStateOf("") }

    val mediaPlayerRef = remember { mutableStateOf<MediaPlayer?>(null) }
    val streamPlayer = remember { StreamPcmPlayer() }
    val pcmBufferRef = remember { mutableStateOf<java.io.ByteArrayOutputStream?>(null) }
    val activeRecorderRef = remember { mutableStateOf<AudioRecord?>(null) }
    val sourceTag = remember {
        if (BuildConfig.IS_HUB_EDITION) "hub" else "client"
    }

    suspend fun resolveTargetEndpoint(): ResolvedEndpoint {
        if (BuildConfig.IS_HUB_EDITION) {
            return ResolvedEndpoint("127.0.0.1", RouteType.LAN, 1L)
        }
        return SmartEndpointResolver.resolve(config)
    }

    DisposableEffect(Unit) {
        onDispose {
            streamPlayer.stop()
            runCatching { localAsrSessionRef.value?.release() }
            localAsrSessionRef.value = null
            runCatching { mediaPlayerRef.value?.release() }
            mediaPlayerRef.value = null
        }
    }

    fun playReplyAudio(audioPath: String) {
        if (audioPath.isBlank() || endpoint.host.isBlank()) return
        val fullUrl = "http://${endpoint.host}:${config.hubPort}$audioPath"
        scope.launch(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(fullUrl).apply {
                    if (config.hubToken.isNotBlank()) header("X-Hub-Token", config.hubToken)
                }.build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val bytes = resp.body?.bytes() ?: return@use
                    val tmp = File(context.cacheDir, "ff_play_${System.currentTimeMillis()}.audio")
                    tmp.writeBytes(bytes)
                    withContext(Dispatchers.Main) {
                        runCatching { mediaPlayerRef.value?.release() }
                        val mp = MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            setDataSource(tmp.absolutePath)
                            setOnCompletionListener {
                                it.release()
                                tmp.delete()
                            }
                            prepare()
                            start()
                        }
                        mediaPlayerRef.value = mp
                    }
                }
            }
        }
    }

    suspend fun syncAll() {
        val ep = resolveTargetEndpoint()
        endpoint = ep
        if (ep.host.isBlank()) {
            errorMsg = "请先在设置中配置终端 IP"
            return
        }
        hubClient.fetchAiStatus(ep.host, config.hubPort, config.hubToken).onSuccess {
            aiStatus = it
            errorMsg = null
        }.onFailure {
            errorMsg = it.message
        }
        hubClient.fetchAiHistory(ep.host, config.hubPort, config.hubToken, 60).onSuccess {
            messages = it
            if (it.isNotEmpty()) {
                listState.animateScrollToItem(it.lastIndex)
            }
        }
    }

    fun fetchAndPlayAsyncAudio(host: String, msgId: Int) {
        if (msgId <= 0 || host.isBlank()) return
        scope.launch(Dispatchers.IO) {
            streamPlayer.stop()
            val streamUrl = "http://$host:${config.hubPort}/api/ai/tts_stream?id=$msgId"
            val streamed = streamPlayer.playStreamBlocking(streamUrl, config.hubToken)
            if (streamed) {
                withContext(Dispatchers.Main) { syncAll() }
            } else {
                hubClient.synthesizeMessageAudio(host, config.hubPort, config.hubToken, msgId).onSuccess { url ->
                    if (url.isNotBlank()) {
                        playReplyAudio(url)
                        withContext(Dispatchers.Main) { syncAll() }
                    }
                }
            }
        }
    }

    fun sendCommand(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || sending) return
        scope.launch {
            sending = true
            errorMsg = null
            inputText = ""
            val ep = if (endpoint.host.isBlank()) resolveTargetEndpoint().also { endpoint = it } else endpoint
            if (ep.host.isBlank()) {
                errorMsg = "未连接到格拉默终端"
                sending = false
                return@launch
            }
            val res = hubClient.sendAiChat(
                host = ep.host,
                port = config.hubPort,
                token = config.hubToken,
                text = text,
                source = sourceTag,
                wantAudio = true,
                asyncAudio = true
            )
            res.onSuccess { chat ->
                syncAll()
                if (chat.audioUrl.isNotBlank()) {
                    playReplyAudio(chat.audioUrl)
                } else if (chat.pcVoiceOnline) {
                    fetchAndPlayAsyncAudio(ep.host, chat.id)
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "请求失败"
            }
            sending = false
        }
    }

    fun sendVoiceWav(wavBytes: ByteArray) {
        if (sending || wavBytes.size < 2000) return
        scope.launch {
            sending = true
            errorMsg = null
            pendingVoiceText = "正在验声纹并转文字..."
            val ep = if (endpoint.host.isBlank()) SmartEndpointResolver.resolve(config).also { endpoint = it } else endpoint
            if (ep.host.isBlank()) {
                errorMsg = "未连接到格拉默终端"
                pendingVoiceText = ""
                sending = false
                return@launch
            }
            // 先过 3D-Speaker 本人声纹锁 + 160ms X-ASR 转文字，立即把你的话上屏到下方记忆页！
            val asrRes = hubClient.transcribeWithOwnerLock(ep.host, config.hubPort, config.hubToken, wavBytes)
            val asr = asrRes.getOrNull()
            if (asr == null) {
                pendingVoiceText = ""
                errorMsg = asrRes.exceptionOrNull()?.message ?: "语音识别引擎离线"
                sending = false
                return@launch
            }
            if (!asr.speakerOk) {
                pendingVoiceText = ""
                val pct = (asr.speakerScore * 100).toInt()
                Toast.makeText(context, "仅识别本人声音 · 已拦截非本人语音($pct%)", Toast.LENGTH_SHORT).show()
                sending = false
                return@launch
            }
            if (asr.text.isBlank()) {
                pendingVoiceText = ""
                Toast.makeText(context, "没有听清说话内容，请再说一遍", Toast.LENGTH_SHORT).show()
                sending = false
                return@launch
            }
            // 立刻把语音转出的文字接入下方记忆页动态气泡，随后提交执行并落盘记忆
            pendingVoiceText = asr.text
            val res = hubClient.sendAiChat(
                host = ep.host,
                port = config.hubPort,
                token = config.hubToken,
                text = asr.text,
                source = sourceTag,
                wantAudio = true,
                asyncAudio = true
            )
            pendingVoiceText = ""
            res.onSuccess { chat ->
                syncAll()
                if (chat.audioUrl.isNotBlank()) {
                    playReplyAudio(chat.audioUrl)
                } else {
                    fetchAndPlayAsyncAudio(ep.host, chat.id)
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "请求失败"
            }
            sending = false
        }
    }

    @SuppressLint("MissingPermission")
    fun toggleWakeEnrollRecording() {
        if (enrollingWake) {
            enrollingWake = false
            runCatching { activeRecorderRef.value?.stop() }
            runCatching { activeRecorderRef.value?.release() }
            activeRecorderRef.value = null
            val pcm = pcmBufferRef.value?.toByteArray() ?: ByteArray(0)
            pcmBufferRef.value = null
            if (pcm.size > 3200) {
                scope.launch {
                    val ep = if (endpoint.host.isBlank()) SmartEndpointResolver.resolve(config).also { endpoint = it } else endpoint
                    hubClient.enrollPersonalWake(ep.host, config.hubPort, config.hubToken, PcmWavUtil.pcmBytesToWav(pcm))
                        .onSuccess { cnt ->
                            Toast.makeText(context, "已录入第 $cnt 条专属「流萤流萤」声纹！", Toast.LENGTH_SHORT).show()
                            syncAll()
                        }.onFailure { err ->
                            Toast.makeText(context, "录入失败：${err.message}", Toast.LENGTH_SHORT).show()
                        }
                }
            }
            return
        }
        val minBuf = AudioRecord.getMinBufferSize(
            PcmWavUtil.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(6400)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, PcmWavUtil.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            Toast.makeText(context, "无法打开麦克风，请授予录音权限", Toast.LENGTH_SHORT).show()
            return
        }
        val out = java.io.ByteArrayOutputStream()
        pcmBufferRef.value = out
        activeRecorderRef.value = rec
        enrollingWake = true
        Toast.makeText(context, "请清晰喊一遍「流萤流萤」，喊完再点一次停止", Toast.LENGTH_SHORT).show()
        rec.startRecording()
        scope.launch(Dispatchers.IO) {
            val buf = ByteArray(3200)
            while (enrollingWake) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) out.write(buf, 0, n)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun toggleNativeRecording() {
        // 客户端优先走端侧离线 Sherpa-ONNX 实时语音转文字（PC 关机/户外 5G 照样秒转文字）
        if (!BuildConfig.IS_HUB_EDITION && localAsrEngine.isAvailable) {
            if (recordingVoice) {
                recordingVoice = false
                runCatching { activeRecorderRef.value?.stop() }
                runCatching { activeRecorderRef.value?.release() }
                activeRecorderRef.value = null
                val finalText = runCatching { localAsrSessionRef.value?.getText().orEmpty().trim() }.getOrDefault("")
                runCatching { localAsrSessionRef.value?.release() }
                localAsrSessionRef.value = null
                pendingVoiceText = ""
                if (finalText.isNotBlank()) {
                    sendCommand(finalText)
                } else {
                    Toast.makeText(context, "没有听清说话内容，请再试一次", Toast.LENGTH_SHORT).show()
                }
                return
            }

            scope.launch {
                pendingVoiceText = "正在唤醒端侧离线识别..."
                val loaded = localAsrEngine.ensureLoaded(context)
                if (loaded.isFailure) {
                    pendingVoiceText = ""
                    Toast.makeText(context, "端侧识别加载失败：${loaded.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val session = localAsrEngine.createSession()
                if (session == null) {
                    pendingVoiceText = ""
                    return@launch
                }
                val minBuf = AudioRecord.getMinBufferSize(
                    PcmWavUtil.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(6400)
                val rec = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        PcmWavUtil.SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                }.getOrNull()
                if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                    session.release()
                    pendingVoiceText = ""
                    Toast.makeText(context, "无法打开麦克风，请检查录音权限", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                localAsrSessionRef.value = session
                activeRecorderRef.value = rec
                recordingVoice = true
                pendingVoiceText = "正在端侧实时转文字..."
                rec.startRecording()
                launch(Dispatchers.IO) {
                    val buf = ShortArray(1600)
                    while (recordingVoice) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n > 0) {
                            session.acceptPcm16(buf, n)
                            val txt = session.getText()
                            if (txt.isNotBlank()) {
                                withContext(Dispatchers.Main) { pendingVoiceText = txt }
                            }
                        }
                    }
                }
            }
            return
        }

        if (recordingVoice) {
            recordingVoice = false
            runCatching { activeRecorderRef.value?.stop() }
            runCatching { activeRecorderRef.value?.release() }
            activeRecorderRef.value = null
            val pcm = pcmBufferRef.value?.toByteArray() ?: ByteArray(0)
            pcmBufferRef.value = null
            if (pcm.size > 3200) {
                sendVoiceWav(PcmWavUtil.pcmBytesToWav(pcm))
            }
            return
        }

        val minBuf = AudioRecord.getMinBufferSize(
            PcmWavUtil.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(6400)
        val rec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                PcmWavUtil.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            Toast.makeText(context, "无法打开麦克风，请检查录音权限", Toast.LENGTH_SHORT).show()
            return
        }
        val out = java.io.ByteArrayOutputStream()
        pcmBufferRef.value = out
        activeRecorderRef.value = rec
        recordingVoice = true
        rec.startRecording()
        scope.launch(Dispatchers.IO) {
            val buf = ByteArray(3200)
            while (recordingVoice) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) out.write(buf, 0, n)
            }
        }
    }

    fun startClientContinuousCall() {
        val ctrl = callController ?: return
        ctrl.startCall(
            context = context,
            config = config,
            offlineTtsEnabled = config.offlineSystemTtsFallback,
            onHistoryUpdated = { scope.launch { syncAll() } }
        )
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            when (pendingActionAfterMicPerm) {
                "call" -> startClientContinuousCall()
                "enroll" -> toggleWakeEnrollRecording()
                else -> toggleNativeRecording()
            }
        } else {
            Toast.makeText(context, "需要麦克风权限才能语音对话", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(config, externalRefreshKey) { syncAll() }

    // 隔空喊流萤说话并落库后，自动秒刷下方记忆列表并滚到底部
    LaunchedEffect(wakeState.historyVersion) {
        if (wakeState.historyVersion > 0L) {
            syncAll()
        }
    }
    LaunchedEffect(wakeState.liveTranscript, pendingVoiceText) {
        if (wakeState.liveTranscript.isNotBlank() || pendingVoiceText.isNotBlank()) {
            val targetIdx = messages.size
            runCatching { listState.animateScrollToItem(targetIdx) }
        }
    }

    if (showModelDialog) {
        AlertDialog(
            onDismissRequest = { showModelDialog = false },
            containerColor = Color(0xF50F1B33),
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text("AI 中转站 · 密钥与模型测速", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("自定义 OpenAI 兼容中转站（直存 OPPO 本机，换站秒生效）", fontSize = 11.sp, color = LiquidPalette.TextMuted)
                    OutlinedTextField(
                        value = editBaseUrl,
                        onValueChange = { editBaseUrl = it },
                        label = { Text("中转站接口 Base URL", fontSize = 12.sp) },
                        placeholder = { Text("https://api.deepseek.com", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        )
                    )
                    OutlinedTextField(
                        value = editApiKey,
                        onValueChange = { editApiKey = it },
                        label = { Text("API 密钥（留空或保留掩码则不修改）", fontSize = 12.sp) },
                        placeholder = { Text("sk-...", fontSize = 12.sp) },
                        singleLine = true,
                        visualTransformation = if (showApiKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKeyPlain = !showApiKeyPlain }) {
                                Icon(
                                    if (showApiKeyPlain) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "显示密钥",
                                    tint = LiquidPalette.TextSecondary
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        )
                    )

                    OutlinedTextField(
                        value = editManualModel,
                        onValueChange = { editManualModel = it },
                        label = { Text("主模型 ID（可手动输入或点下方列表）", fontSize = 12.sp) },
                        placeholder = { Text("deepseek-v4-flash", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("思考强度:", fontSize = 12.sp, color = LiquidPalette.TextSecondary)
                        listOf("" to "极速不传", "low" to "low", "minimal" to "minimal").forEach { (valKey, label) ->
                            val active = editReasoning == valKey
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) LiquidPalette.FireflyTeal.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f))
                                    .clickable { editReasoning = valKey }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Text(label, fontSize = 11.sp, color = if (active) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (editDisableThinking) LiquidPalette.FireflyEmerald.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f))
                                .clickable { editDisableThinking = !editDisableThinking }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                if (editDisableThinking) "已关思考" else "关思考",
                                fontSize = 11.sp,
                                color = if (editDisableThinking) LiquidPalette.FireflyEmerald else LiquidPalette.TextSecondary
                            )
                        }
                    }

                    Text("极速闲聊通道（可选 · 填非思考 1 秒模型，不填则复用主模型）", fontSize = 11.sp, color = LiquidPalette.FireflyGold)
                    OutlinedTextField(
                        value = editFastModel,
                        onValueChange = { editFastModel = it },
                        label = { Text("极速闲聊模型 ID（如 qwen3-32b / deepseek-chat）", fontSize = 11.sp) },
                        placeholder = { Text("留空复用主模型", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyGold,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        )
                    )
                    OutlinedTextField(
                        value = editFastBaseUrl,
                        onValueChange = { editFastBaseUrl = it },
                        label = { Text("闲聊独立 Base URL（可选，如 Groq/OpenRouter）", fontSize = 11.sp) },
                        placeholder = { Text("留空复用主中转站", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyGold,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        )
                    )
                    OutlinedTextField(
                        value = editFastApiKey,
                        onValueChange = { editFastApiKey = it },
                        label = { Text("闲聊独立 API Key（可选）", fontSize = 11.sp) },
                        placeholder = { Text("留空复用主密钥", fontSize = 11.sp) },
                        singleLine = true,
                        visualTransformation = if (showApiKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LiquidPalette.FireflyGold,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(LiquidPalette.FireflyTeal.copy(alpha = 0.24f))
                                .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                .clickable(enabled = !savingAiCfg) {
                                    savingAiCfg = true
                                    scope.launch {
                                        hubClient.saveAiConfig(
                                            host = endpoint.host,
                                            port = config.hubPort,
                                            token = config.hubToken,
                                            baseUrl = editBaseUrl,
                                            apiKey = editApiKey,
                                            model = editManualModel.takeIf { it.isNotBlank() },
                                            reasoningEffort = editReasoning.ifBlank { "off" },
                                            fastChatBaseUrl = editFastBaseUrl,
                                            fastChatApiKey = editFastApiKey,
                                            fastChatModel = editFastModel,
                                            disableThinking = editDisableThinking
                                        ).onSuccess {
                                            Toast.makeText(context, "已保存中转站与密钥", Toast.LENGTH_SHORT).show()
                                            loadingModels = true
                                            hubClient.fetchAiModels(endpoint.host, config.hubPort, config.hubToken).onSuccess {
                                                availableModels = it.first
                                            }
                                            loadingModels = false
                                            syncAll()
                                        }.onFailure {
                                            Toast.makeText(context, "保存失败：${it.message}", Toast.LENGTH_SHORT).show()
                                        }
                                        savingAiCfg = false
                                    }
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (savingAiCfg) "保存中..." else "保存并拉取模型", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(LiquidPalette.SkyCyan.copy(alpha = 0.18f))
                                .border(1.dp, LiquidPalette.SkyCyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                .clickable(enabled = !benchLoading) {
                                    benchLoading = true
                                    scope.launch {
                                        hubClient.benchmarkAiModels(endpoint.host, config.hubPort, config.hubToken).onSuccess { list ->
                                            benchResults = list.associateBy { it.model }
                                            if (availableModels.isEmpty()) availableModels = list.map { it.model }
                                        }
                                        benchLoading = false
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(14.dp), tint = LiquidPalette.SkyCyan)
                                Text(if (benchLoading) "测速中..." else "一键测速", color = LiquidPalette.SkyCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    Text("点击下方模型立即切换：", fontSize = 12.sp, color = LiquidPalette.TextSecondary)
                    if (loadingModels) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = LiquidPalette.FireflyTeal)
                            Text("正在请求 /v1/models ...", fontSize = 12.sp)
                        }
                    } else if (availableModels.isEmpty()) {
                        Text("暂未拉取到模型，请先点上方「保存并拉取模型」。", fontSize = 12.sp)
                    } else {
                        availableModels.forEach { m ->
                            val selected = m == aiStatus?.model
                            val bench = benchResults[m]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) LiquidPalette.FireflyTeal.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
                                    .clickable {
                                        scope.launch {
                                            hubClient.saveAiModel(endpoint.host, config.hubPort, config.hubToken, m).onSuccess {
                                                Toast.makeText(context, "已切换模型：$m", Toast.LENGTH_SHORT).show()
                                                syncAll()
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(m, color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (bench != null) {
                                        val speedColor = when {
                                            !bench.ok -> LiquidPalette.DangerCoral
                                            bench.ms <= 3000 -> LiquidPalette.FireflyEmerald
                                            else -> LiquidPalette.FireflyGold
                                        }
                                        Text(
                                            if (bench.ok) "${bench.ms}ms" else "超时",
                                            color = speedColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    if (selected) Text("当前", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModelDialog = false }) { Text("完成", color = LiquidPalette.FireflyTeal) }
            }
        )
    }

    if (showClearWakeDialog) {
        AlertDialog(
            onDismissRequest = { showClearWakeDialog = false },
            containerColor = Color(0xF50F1B33),
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text("清空并重录专属声纹？", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = { Text("当前已录入 ${aiStatus?.wakeTemplateCount ?: 0}/3 条「流萤流萤」声纹样本。清空后你可以重新清晰录制 3 遍。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    showClearWakeDialog = false
                    scope.launch {
                        val ep = if (endpoint.host.isBlank()) SmartEndpointResolver.resolve(config).also { endpoint = it } else endpoint
                        hubClient.clearPersonalWake(ep.host, config.hubPort, config.hubToken).onSuccess {
                            Toast.makeText(context, "已清空声纹，可以重新录入啦", Toast.LENGTH_SHORT).show()
                            syncAll()
                        }
                    }
                }) { Text("清空重录", color = LiquidPalette.DangerCoral) }
            },
            dismissButton = {
                TextButton(onClick = { showClearWakeDialog = false }) { Text("保留", color = LiquidPalette.TextSecondary) }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 92.dp)
    ) {
        // 顶部流萤中枢状态卡
        LiquidGlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground_img),
                        contentDescription = "流萤",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .border(2.dp, LiquidPalette.FireflyTeal, CircleShape)
                    )
                    Column {
                        Text("流萤 · 语音智能中枢", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        val veText = when {
                            aiStatus == null -> "正在同步中枢状态..."
                            aiStatus!!.voiceOnline && aiStatus!!.avoidGpu -> "游戏避让中 · 0显存语音"
                            aiStatus!!.voiceOnline -> "PC 语音在线 · ${aiStatus!!.vramUsedMb}/${aiStatus!!.vramTotalMb}MB"
                            else -> "PC 休眠 · 离线兜底模式"
                        }
                        Text(veText, color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                    }
                }
                Row {
                    IconButton(onClick = {
                        editBaseUrl = aiStatus?.baseUrl ?: ""
                        editApiKey = aiStatus?.apiKeyMasked ?: ""
                        editManualModel = aiStatus?.model ?: ""
                        editReasoning = aiStatus?.reasoningEffort ?: ""
                        editFastBaseUrl = aiStatus?.fastChatBaseUrl ?: ""
                        editFastApiKey = aiStatus?.fastChatApiKeyMasked ?: ""
                        editFastModel = aiStatus?.fastChatModel ?: ""
                        editDisableThinking = aiStatus?.disableThinking ?: false
                        showModelDialog = true
                        loadingModels = true
                        scope.launch {
                            hubClient.fetchAiModels(endpoint.host, config.hubPort, config.hubToken).onSuccess {
                                availableModels = it.first
                            }
                            loadingModels = false
                        }
                    }) {
                        Icon(Icons.Rounded.Tune, contentDescription = "切换模型", tint = LiquidPalette.FireflyTeal)
                    }
                    IconButton(onClick = { scope.launch { syncAll() } }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "同步双端记忆", tint = LiquidPalette.SkyCyan)
                    }
                    IconButton(onClick = {
                        scope.launch {
                            hubClient.clearAiHistory(endpoint.host, config.hubPort, config.hubToken).onSuccess {
                                messages = emptyList()
                                Toast.makeText(context, "已清空双端共享记忆", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空记忆", tint = LiquidPalette.TextMuted)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(LiquidPalette.FireflyTeal.copy(alpha = 0.18f))
                        .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(aiStatus?.model ?: "deepseek-v4-pro", color = LiquidPalette.FireflyTeal, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                val bleColor = if (aiStatus?.bleDirectReady == true) LiquidPalette.FireflyEmerald else LiquidPalette.SkyCyan
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(bleColor.copy(alpha = 0.18f))
                        .border(1.dp, bleColor.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(if (aiStatus?.bleDirectReady == true) "灯带BLE直连" else "灯带App兜底", color = bleColor, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (wakeState.running) LiquidPalette.FireflyEmerald.copy(alpha = 0.24f)
                            else Color.White.copy(alpha = 0.08f)
                        )
                        .border(
                            1.dp,
                            if (wakeState.running) LiquidPalette.FireflyEmerald else Color.White.copy(alpha = 0.2f),
                            RoundedCornerShape(999.dp)
                        )
                        .clickable {
                            if (wakeState.running) FireflyWakeService.stop(context) else FireflyWakeService.start(context)
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Hearing, contentDescription = null, modifier = Modifier.size(13.dp), tint = if (wakeState.running) LiquidPalette.FireflyEmerald else LiquidPalette.TextSecondary)
                        Text(
                            if (wakeState.running) "本机唤醒已开(流萤流萤)" else "开启本机唤醒",
                            color = if (wakeState.running) LiquidPalette.FireflyEmerald else LiquidPalette.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                val wakeCnt = aiStatus?.wakeTemplateCount ?: 0
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (enrollingWake) LiquidPalette.DangerCoral.copy(alpha = 0.28f)
                            else if (wakeCnt > 0) LiquidPalette.FireflyGold.copy(alpha = 0.2f)
                            else Color.White.copy(alpha = 0.08f)
                        )
                        .border(
                            1.dp,
                            if (enrollingWake) LiquidPalette.DangerCoral else if (wakeCnt > 0) LiquidPalette.FireflyGold.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.2f),
                            RoundedCornerShape(999.dp)
                        )
                        .clickable {
                            if (!enrollingWake && wakeCnt >= 3) {
                                showClearWakeDialog = true
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) toggleWakeEnrollRecording()
                                else {
                                    pendingActionAfterMicPerm = "enroll"
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (enrollingWake) "● 正在录「流萤流萤」点停" else if (wakeCnt >= 3) "专属声纹(3/3 · 点此重录)" else "录专属唤醒词($wakeCnt/3)",
                        color = if (enrollingWake) LiquidPalette.DangerCoral else if (wakeCnt > 0) LiquidPalette.FireflyGold else LiquidPalette.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (aiStatus?.speakerLockActive == true) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidPalette.FireflyEmerald.copy(alpha = 0.2f))
                            .border(1.dp, LiquidPalette.FireflyEmerald.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("仅本人声纹锁", color = LiquidPalette.FireflyEmerald, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                val memCnt = aiStatus?.memoryCount ?: 0
                if (memCnt > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidPalette.FireflyTeal.copy(alpha = 0.16f))
                            .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("长期记忆(${memCnt}条)", color = LiquidPalette.FireflyTeal, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (aiStatus?.xasrWsReady == true) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidPalette.SkyCyan.copy(alpha = 0.16f))
                            .border(1.dp, LiquidPalette.SkyCyan.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            if (aiStatus?.voiceOnline == true) "端侧ASR+流式原声" else "OPPO端侧离线唤醒",
                            color = LiquidPalette.SkyCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            if (wakeState.running) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "唤醒状态：${wakeState.statusText}${if (wakeState.lastHeard.isNotBlank()) " · 刚听到「${wakeState.lastHeard.take(18)}」" else ""}",
                    color = LiquidPalette.FireflyTeal,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // 客户端专属：户外/室内「实时连续语音对话」入口与沉浸式通话卡片
        if (!BuildConfig.IS_HUB_EDITION && callController != null) {
            if (callState.phase == ContinuousCallPhase.IDLE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(Color(0x442DD4BF), Color(0x4438BDF8))))
                        .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                        .clickable {
                            val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) startClientContinuousCall()
                            else {
                                pendingActionAfterMicPerm = "call"
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(LiquidPalette.FireflyTeal),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Call, contentDescription = null, tint = Color(0xFF042F2E), modifier = Modifier.size(19.dp))
                        }
                        Column {
                            Text("开启实时连续语音对话", color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("端侧离线实时转文字 · 停顿自动发话 · 播完续听 · 说「退下」挂断", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                        }
                    }
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(20.dp))
                }
            } else {
                LiquidGlassCard(tintColor = Color(0x3310B981), contentPadding = 14.dp) {
                    val phaseLabel = when (callState.phase) {
                        ContinuousCallPhase.LOADING_MODEL -> "正在唤醒端侧离线语音模型..."
                        ContinuousCallPhase.LISTENING -> "正在聆听 · 停顿即自动发送（说「退下」挂断）"
                        ContinuousCallPhase.THINKING -> "流萤正在思考并执行..."
                        ContinuousCallPhase.SPEAKING -> if (callState.pcVoiceOnline) "流萤正在原声回复（点打断可插话）" else "PC 离线 · 文字已回复"
                        ContinuousCallPhase.IDLE -> ""
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(phaseLabel, color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (callState.routeBadge.isNotBlank()) {
                                Text("通道：${callState.routeBadge} · 端侧离线转写", color = LiquidPalette.TextMuted, fontSize = 11.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (callState.phase == ContinuousCallPhase.SPEAKING) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(LiquidPalette.FireflyGold.copy(alpha = 0.25f))
                                        .clickable { callController.interruptSpeaking() }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("打断", color = LiquidPalette.FireflyGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(LiquidPalette.DangerCoral)
                                    .clickable { callController.stopCall() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.CallEnd, contentDescription = "挂断", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (callState.partialText.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "🎙 ${callState.partialText}",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (callState.errorText.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(callState.errorText, color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("PC 离线时启用系统语音朗读（默认轻提示音）", color = LiquidPalette.TextSecondary, fontSize = 11.sp)
                        Switch(
                            checked = config.offlineSystemTtsFallback,
                            onCheckedChange = { checked ->
                                callController.setOfflineTtsEnabled(checked)
                                onSaveConfig(config.copy(offlineSystemTtsFallback = checked))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = LiquidPalette.FireflyTeal)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // 快捷指令芯片
        val quickCmds = listOf("查终端状态", "开灯", "灯带调成流萤绿", "关灯", "唤醒电脑", "B站搜流萤PV")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            quickCmds.forEach { cmd ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                        .clickable(enabled = !sending) { sendCommand(cmd) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(cmd, color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                }
            }
        }

        if (errorMsg != null) {
            Spacer(Modifier.height(6.dp))
            Text(errorMsg!!, color = Color(0xFFFF8A80), fontSize = 12.sp)
        }

        Spacer(Modifier.height(8.dp))

        // 双端共享对话流
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(top = 42.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(34.dp))
                            Text("开拓者，我在听呢~", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("K80U 与家里 OPPO 的对话记忆实时同步，试着点下方麦克风说话吧。", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
            items(messages, key = { it.id }) { msg ->
                val isUser = msg.role == "user"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (isUser) 16.dp else 4.dp,
                                    bottomEnd = if (isUser) 4.dp else 16.dp
                                )
                            )
                            .background(
                                if (isUser) Brush.linearGradient(listOf(Color(0xCC1E5B75), Color(0xCC134E4A)))
                                else Brush.linearGradient(listOf(Color(0xCC152238), Color(0xCC0F1A2E)))
                            )
                            .border(
                                1.dp,
                                if (isUser) LiquidPalette.FireflyTeal.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.12f),
                                RoundedCornerShape(16.dp)
                            )
                            .padding(horizontal = 13.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (isUser) "你 · ${msg.source.uppercase()}" else "流萤",
                                color = if (isUser) LiquidPalette.SkyCyan else LiquidPalette.FireflyTeal,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!isUser && msg.audioUrl.isNotBlank()) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { playReplyAudio(msg.audioUrl) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "播报", modifier = Modifier.size(14.dp), tint = LiquidPalette.FireflyTeal)
                                    Text("重听", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(msg.content, color = LiquidPalette.TextPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                        if (msg.tools.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            msg.tools.forEach { t ->
                                Text(
                                    "⚡ ${t.name}${if (t.detail.isNotBlank()) " · ${t.detail.take(32)}" else ""}",
                                    color = if (t.ok) LiquidPalette.FireflyEmerald else LiquidPalette.DangerCoral,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
            val liveVoicePreview = pendingVoiceText.ifBlank { wakeState.liveTranscript }
            if (liveVoicePreview.isNotBlank()) {
                item(key = "live_voice_preview") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.84f)
                                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp))
                                .background(Brush.linearGradient(listOf(Color(0xAA164E63), Color(0xAA0F766E))))
                                .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                                .padding(horizontal = 13.dp, vertical = 10.dp)
                        ) {
                            Text("🎙 你 · 语音实时转文字（本人声纹）", color = LiquidPalette.FireflyTeal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(liveVoicePreview, color = LiquidPalette.TextPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 底部语音 + 文字输入栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        if (recordingVoice) Brush.linearGradient(listOf(LiquidPalette.DangerCoral, Color(0xFFEF4444)))
                        else Brush.linearGradient(listOf(LiquidPalette.FireflyTeal, LiquidPalette.SkyCyan))
                    )
                    .clickable(enabled = !sending) {
                        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) toggleNativeRecording()
                        else {
                            pendingActionAfterMicPerm = "record"
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (recordingVoice) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = if (recordingVoice) "停止并发送语音" else "开始录音",
                    tint = if (recordingVoice) Color.White else Color(0xFF041418),
                    modifier = Modifier.size(24.dp)
                )
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = {
                    Text(
                        if (recordingVoice) "正在录音... 点左侧红色按钮发送" else "发消息或点左侧麦克风直接说话...",
                        color = if (recordingVoice) LiquidPalette.DangerCoral else LiquidPalette.TextMuted,
                        fontSize = 13.sp
                    )
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LiquidPalette.FireflyTeal,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                    focusedTextColor = LiquidPalette.TextPrimary,
                    unfocusedTextColor = LiquidPalette.TextPrimary,
                    cursorColor = LiquidPalette.FireflyTeal
                )
            )

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (sending) Color.White.copy(alpha = 0.1f) else LiquidPalette.FireflyTeal.copy(alpha = 0.25f))
                    .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.6f), CircleShape)
                    .clickable(enabled = !sending && inputText.isNotBlank()) { sendCommand(inputText) },
                contentAlignment = Alignment.Center
            ) {
                if (sending) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LiquidPalette.FireflyTeal)
                } else {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "发送", tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
