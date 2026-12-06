package io.github.auconputer.app.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import io.github.auconputer.app.BuildConfig
import io.github.auconputer.app.edition.LocalAsrEngine
import io.github.auconputer.app.edition.LocalAsrSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 双端共享：Sherpa-ONNX 端侧离线流式中文语音识别引擎 (zh-14M int8)
 * - Hub 服务端（OPPO Find N 12GB）：4 线程 + 0.45s 短停顿快判，房间远场 24×7 秒响应，不依赖 PC
 * - Client 客户端（红米随身端）：2 线程 + 0.85s 连续对话停顿，平衡户外省电与自然断句
 */
object SherpaOnnxAsrEngine : LocalAsrEngine {
    private const val MODEL_DIR = "asr-zh-14m"
    private val initMutex = Mutex()

    @Volatile
    private var recognizer: OnlineRecognizer? = null

    override val isAvailable: Boolean = true
    override val engineName: String = if (BuildConfig.IS_HUB_EDITION) {
        "OPPO 端侧离线流式中文 (zh-14M)"
    } else {
        "Sherpa-ONNX 端侧离线流式中文"
    }

    override suspend fun ensureLoaded(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        if (recognizer != null) return@withContext Result.success(Unit)
        initMutex.withLock {
            if (recognizer != null) return@withContext Result.success(Unit)
            runCatching {
                val isHub = BuildConfig.IS_HUB_EDITION
                val cfg = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = "$MODEL_DIR/encoder.int8.onnx",
                            decoder = "$MODEL_DIR/decoder.onnx",
                            joiner = "$MODEL_DIR/joiner.int8.onnx"
                        ),
                        tokens = "$MODEL_DIR/tokens.txt",
                        numThreads = if (isHub) 4 else 2,
                        debug = false,
                        provider = "cpu",
                        modelType = "zipformer"
                    ),
                    endpointConfig = EndpointConfig(
                        rule1 = EndpointRule(
                            mustContainNonSilence = false,
                            minTrailingSilence = if (isHub) 2.6f else 2.4f,
                            minUtteranceLength = 0.0f
                        ),
                        rule2 = EndpointRule(
                            mustContainNonSilence = true,
                            // 唤醒词走流式实时匹配零延迟；0.85s 黄金停顿兼顾长句自然换气与低回复延迟
                            minTrailingSilence = if (isHub) 0.85f else 0.85f,
                            minUtteranceLength = 0.0f
                        ),
                        rule3 = EndpointRule(
                            mustContainNonSilence = false,
                            minTrailingSilence = 0.0f,
                            minUtteranceLength = if (isHub) 30.0f else 25.0f
                        )
                    ),
                    enableEndpoint = true,
                    decodingMethod = "greedy_search"
                )
                recognizer = OnlineRecognizer(assetManager = context.applicationContext.assets, config = cfg)
                Unit
            }
        }
    }

    override fun createSession(): LocalAsrSession? {
        val rec = recognizer ?: return null
        val stream = runCatching { rec.createStream() }.getOrNull() ?: return null
        return SherpaStreamSession(rec, stream)
    }

    override fun release() {
        runCatching { recognizer?.release() }
        recognizer = null
    }

    private class SherpaStreamSession(
        private val recognizer: OnlineRecognizer,
        private val stream: OnlineStream
    ) : LocalAsrSession {
        @Volatile
        private var released = false

        override fun acceptPcm16(samples: ShortArray, count: Int) {
            if (released || count <= 0) return
            val floats = FloatArray(count) { idx -> samples[idx] / 32768.0f }
            synchronized(this) {
                if (released) return
                stream.acceptWaveform(floats, 16000)
                while (recognizer.isReady(stream)) {
                    recognizer.decode(stream)
                }
            }
        }

        override fun getText(): String {
            if (released) return ""
            synchronized(this) {
                if (released) return ""
                return recognizer.getResult(stream).text.trim()
            }
        }

        override fun isEndpoint(): Boolean {
            if (released) return false
            synchronized(this) {
                if (released) return false
                return recognizer.isEndpoint(stream)
            }
        }

        override fun reset() {
            if (released) return
            synchronized(this) {
                if (released) return
                recognizer.reset(stream)
            }
        }

        override fun release() {
            synchronized(this) {
                if (released) return
                released = true
                runCatching { stream.release() }
            }
        }
    }
}
