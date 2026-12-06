package io.github.auconputer.app.voice

import android.content.Context
import android.util.Base64
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import io.github.auconputer.app.edition.LocalSpeakerLock
import io.github.auconputer.app.edition.SpeakerVerifyResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 服务端 (OPPO Hub) 专属：文本无关 3D-Speaker CAM++ 本人声纹锁 (512 维，纯端侧 CPU 0 延迟)
 * - 完整移植自 PC speaker_verifier.py 算法（静音裁剪 + L2 归一化 + 质心/单条融合评分）
 * - 模板持久保存在 OPPO 本地 filesDir/wake_templates，电脑彻底关机仍保持 24×7 声纹防误触
 */
object LocalSpeakerVerifier : LocalSpeakerLock {
    private const val MODEL_ASSET_PATH = "speaker-sv/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
    private const val SAMPLE_RATE = 16000
    // 基于真机实测分布（房间远场本人 0.22~0.38 vs 旁人 0.03~0.17）采用黄金防误放阈值，兼顾不误杀本人
    private const val THRESHOLD_WAKE = 0.20f
    private const val THRESHOLD_CMD = 0.24f
    private const val THRESHOLD_SHORT_CMD = 0.18f

    private val initMutex = Mutex()
    private val stateLock = Any()

    @Volatile
    private var extractor: SpeakerEmbeddingExtractor? = null
    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var ownerEmbeddings: List<FloatArray> = emptyList()
    @Volatile
    private var ownerCentroid: FloatArray? = null
    @Volatile
    private var templateFileNames: List<String> = emptyList()

    private fun getTemplateDir(): File? {
        val ctx = appContext ?: return null
        val dir = File(ctx.filesDir, "wake_templates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * 首次升级迁入：若外部目录 externalFilesDir/wake_templates 存在预置迁移的 .wav，自动导入内部目录
     */
    private fun importStagedTemplatesIfNeeded(internalDir: File) {
        val ctx = appContext ?: return
        val stagedDir = File(ctx.getExternalFilesDir(null), "wake_templates")
        if (!stagedDir.isDirectory) return
        val stagedWavs = stagedDir.listFiles { f -> f.isFile && f.name.endsWith(".wav", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?: return
        if (stagedWavs.isEmpty()) return
        for (src in stagedWavs) {
            val dst = File(internalDir, src.name)
            if (!dst.exists()) {
                runCatching { src.copyTo(dst, overwrite = true) }
            }
            runCatching { src.delete() }
        }
    }

    override suspend fun ensureLoaded(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        appContext = context.applicationContext
        if (extractor != null) {
            reload()
            return@withContext Result.success(Unit)
        }
        initMutex.withLock {
            if (extractor != null) {
                reload()
                return@withContext Result.success(Unit)
            }
            runCatching {
                val cfg = SpeakerEmbeddingExtractorConfig(
                    model = MODEL_ASSET_PATH,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
                extractor = SpeakerEmbeddingExtractor(context.applicationContext.assets, cfg)
                reload()
                Unit
            }
        }
    }

    override fun isReady(): Boolean = extractor != null

    override fun isEnrolled(): Boolean = extractor != null && ownerEmbeddings.isNotEmpty()

    override fun templateCount(): Int = ownerEmbeddings.size

    override fun reload(): Int {
        val ext = extractor ?: return 0
        val dir = getTemplateDir() ?: return 0
        synchronized(stateLock) {
            importStagedTemplatesIfNeeded(dir)
            val wavs = dir.listFiles { f -> f.isFile && f.name.endsWith(".wav", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?: emptyList()
            val embs = ArrayList<FloatArray>(wavs.size)
            val names = ArrayList<String>(wavs.size)
            for (f in wavs) {
                runCatching {
                    val samples = decodeWavTo16kFloat(f.readBytes())
                    val emb = extractEmbeddingLocked(ext, samples)
                    if (emb != null) {
                        embs.add(emb)
                        names.add(f.name)
                    }
                }
            }
            ownerEmbeddings = embs
            templateFileNames = names
            ownerCentroid = if (embs.isNotEmpty()) {
                val dim = embs[0].size
                val mean = FloatArray(dim)
                for (e in embs) {
                    for (i in 0 until dim) mean[i] += e[i]
                }
                val inv = 1f / embs.size.toFloat()
                for (i in 0 until dim) mean[i] *= inv
                l2Normalize(mean)
            } else {
                null
            }
            return embs.size
        }
    }

    override fun verifyPcm16(samples: ShortArray, count: Int, mode: String): SpeakerVerifyResult {
        if (!isEnrolled()) {
            return SpeakerVerifyResult(
                ok = true,
                score = 1.0,
                threshold = 0.0,
                enrolled = false,
                mode = "sv_unenrolled_pass"
            )
        }
        val safeCount = min(count, samples.size)
        if (safeCount < 3200) { // < 0.20s
            return SpeakerVerifyResult(
                ok = false,
                score = 0.0,
                threshold = THRESHOLD_WAKE.toDouble(),
                enrolled = true,
                mode = "sv_short_pcm"
            )
        }
        val floats = FloatArray(safeCount) { i -> samples[i] / 32768.0f }
        return verifyFloatSamples(floats, mode)
    }

    private fun verifyFloatSamples(samples: FloatArray, mode: String): SpeakerVerifyResult {
        val ext = extractor
        val refs = ownerEmbeddings
        val centroid = ownerCentroid
        if (ext == null || refs.isEmpty()) {
            return SpeakerVerifyResult(true, 1.0, 0.0, false, "sv_unenrolled_pass")
        }
        val emb = synchronized(stateLock) { extractEmbeddingLocked(ext, samples) }
            ?: return SpeakerVerifyResult(false, 0.0, THRESHOLD_WAKE.toDouble(), true, "sv_too_short")

        var bestSingle = -1f
        for (ref in refs) {
            val d = dot(emb, ref)
            if (d > bestSingle) bestSingle = d
        }
        val centroidScore = if (centroid != null) dot(emb, centroid) else bestSingle
        val finalScore = max(centroidScore, bestSingle * 0.96f)

        val durSec = samples.size.toFloat() / SAMPLE_RATE.toFloat()
        val thresh = when {
            mode == "wake" -> THRESHOLD_WAKE
            durSec < 0.85f -> THRESHOLD_SHORT_CMD
            else -> THRESHOLD_CMD
        }
        var ok = finalScore >= thresh
        var rejectReason = if (ok) "sv_owner_pass" else "sv_non_owner_rejected"

        // 抗多人混音双检：长句 (>3.5s) 额外核验最后 2.5 秒切片，防止「本人说完一句 + 旁人接话」被混过
        if (ok && mode == "cmd" && samples.size >= (SAMPLE_RATE * 3.5f).toInt()) {
            val tailLen = (SAMPLE_RATE * 2.5f).toInt()
            val tailSlice = samples.copyOfRange(samples.size - tailLen, samples.size)
            val tailEmb = synchronized(stateLock) { extractEmbeddingLocked(ext, tailSlice) }
            if (tailEmb != null) {
                var tailBest = -1f
                for (ref in refs) {
                    val d = dot(tailEmb, ref)
                    if (d > tailBest) tailBest = d
                }
                val tailCent = if (centroid != null) dot(tailEmb, centroid) else tailBest
                val tailScore = max(tailCent, tailBest * 0.96f)
                if (tailScore < THRESHOLD_SHORT_CMD) {
                    ok = false
                    rejectReason = "sv_tail_non_owner_rejected"
                }
            }
        }

        val rounded = (finalScore * 1000.0).roundToInt() / 1000.0
        return SpeakerVerifyResult(
            ok = ok,
            score = rounded,
            threshold = thresh.toDouble(),
            enrolled = true,
            mode = rejectReason
        )
    }

    override fun enrollWavBase64(audioB64: String): String {
        val ext = extractor
        val dir = getTemplateDir()
        if (ext == null || dir == null) {
            return JSONObject().put("ok", false).put("error", "speaker_model_not_ready").toString()
        }
        return runCatching {
            val raw = Base64.decode(audioB64, Base64.DEFAULT)
            if (raw.size < 1600) {
                return JSONObject().put("ok", false).put("error", "录音过短，请完整说出「流萤流萤」").toString()
            }
            val samples = decodeWavTo16kFloat(raw)
            val emb = synchronized(stateLock) { extractEmbeddingLocked(ext, samples) }
                ?: return JSONObject().put("ok", false).put("error", "有效语音过短，请靠近麦克风重试").toString()
            if (emb.isEmpty()) {
                return JSONObject().put("ok", false).put("error", "声纹提取失败").toString()
            }
            val name = "wake_${System.currentTimeMillis()}.wav"
            File(dir, name).writeBytes(raw)
            val cnt = reload()
            JSONObject()
                .put("ok", true)
                .put("file", name)
                .put("count", cnt)
                .put("ready", cnt > 0)
                .put("speaker_lock_active", cnt > 0)
                .toString()
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "enroll_failed").toString()
        }
    }

    override fun clearTemplates(): String {
        val dir = getTemplateDir() ?: return JSONObject().put("ok", false).put("error", "not_ready").toString()
        synchronized(stateLock) {
            dir.listFiles { f -> f.isFile && f.name.endsWith(".wav", ignoreCase = true) }
                ?.forEach { runCatching { it.delete() } }
        }
        val cnt = reload()
        return JSONObject()
            .put("ok", true)
            .put("count", cnt)
            .put("ready", false)
            .put("speaker_lock_active", false)
            .toString()
    }

    override fun statusJson(): String {
        val filesArr = JSONArray()
        for (n in templateFileNames) filesArr.put(n)
        val cnt = ownerEmbeddings.size
        return JSONObject()
            .put("ok", true)
            .put("model_ready", extractor != null)
            .put("ready", cnt > 0)
            .put("count", cnt)
            .put("speaker_lock_active", extractor != null && cnt > 0)
            .put("files", filesArr)
            .put("engine", "oppo_local_3dspeaker_campplus")
            .toString()
    }

    private fun extractEmbeddingLocked(ext: SpeakerEmbeddingExtractor, samples: FloatArray): FloatArray? {
        if (samples.size < (SAMPLE_RATE * 0.22f).toInt()) return null
        val trimmed = trimActiveSpeech(samples)
        val input = if (trimmed.size >= (SAMPLE_RATE * 0.22f).toInt()) trimmed else samples
        val stream = ext.createStream()
        return try {
            stream.acceptWaveform(input, SAMPLE_RATE)
            stream.inputFinished()
            if (!ext.isReady(stream)) return null
            val raw = ext.compute(stream)
            l2Normalize(raw)
        } finally {
            runCatching { stream.release() }
        }
    }

    private fun trimActiveSpeech(samples: FloatArray): FloatArray {
        if (samples.size < (SAMPLE_RATE * 0.30f).toInt()) return samples
        val frame = (SAMPLE_RATE * 0.02f).toInt() // 320 samples (20ms)
        val n = samples.size / frame
        if (n <= 3) return samples
        val rms = FloatArray(n)
        var peak = 0f
        for (i in 0 until n) {
            var sum = 0.0
            val base = i * frame
            for (j in 0 until frame) {
                val v = samples[base + j]
                sum += (v * v).toDouble()
            }
            val r = sqrt(sum / frame + 1e-10).toFloat()
            rms[i] = r
            if (r > peak) peak = r
        }
        if (peak < 1e-4f) return samples
        val thresh = max(peak * 0.12f, 0.004f)
        var first = -1
        var last = -1
        for (i in 0 until n) {
            if (rms[i] >= thresh) {
                if (first < 0) first = i
                last = i
            }
        }
        if (first < 0) return samples
        val s = max(0, first - 2) * frame
        val e = min(n, last + 3) * frame
        return if (e > s) samples.copyOfRange(s, e) else samples
    }

    private fun l2Normalize(vec: FloatArray): FloatArray? {
        var sumSq = 0.0
        for (v in vec) sumSq += (v * v).toDouble()
        val norm = sqrt(sumSq).toFloat()
        if (norm < 1e-6f) return null
        val out = FloatArray(vec.size)
        for (i in vec.indices) out[i] = vec[i] / norm
        return out
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        var sum = 0f
        for (i in 0 until len) sum += a[i] * b[i]
        return sum
    }

    /**
     * 解析 RIFF/WAVE PCM16 字节并重采样至 16kHz 单声道 FloatArray
     */
    private fun decodeWavTo16kFloat(raw: ByteArray): FloatArray {
        if (raw.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        // 检查 RIFF 头
        val isRiff = raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte() &&
            raw[2] == 'F'.code.toByte() && raw[3] == 'F'.code.toByte()
        var sr = SAMPLE_RATE
        var channels = 1
        var dataOffset = 0
        var dataSize = raw.size
        if (isRiff) {
            var pos = 12
            while (pos + 8 <= raw.size) {
                val id = String(raw, pos, 4, Charsets.US_ASCII)
                val size = bb.getInt(pos + 4)
                val chunkStart = pos + 8
                if (id == "fmt " && chunkStart + 16 <= raw.size) {
                    channels = bb.getShort(chunkStart + 2).toInt().coerceAtLeast(1)
                    sr = bb.getInt(chunkStart + 4).coerceAtLeast(8000)
                } else if (id == "data") {
                    dataOffset = chunkStart
                    dataSize = min(size, raw.size - chunkStart).coerceAtLeast(0)
                    break
                }
                pos = chunkStart + size + (size and 1)
            }
        }
        val totalShorts = dataSize / 2
        if (totalShorts <= 0) return FloatArray(0)
        val frames = totalShorts / channels
        val mono = FloatArray(frames)
        var byteIdx = dataOffset
        for (i in 0 until frames) {
            var acc = 0f
            for (c in 0 until channels) {
                if (byteIdx + 1 < raw.size) {
                    val s = ((raw[byteIdx].toInt() and 0xFF) or (raw[byteIdx + 1].toInt() shl 8)).toShort()
                    acc += s / 32768.0f
                }
                byteIdx += 2
            }
            mono[i] = acc / channels.toFloat()
        }
        if (sr == SAMPLE_RATE || mono.isEmpty()) return mono
        val newLen = max(1, (mono.size.toDouble() * SAMPLE_RATE / sr.toDouble()).roundToInt())
        val resampled = FloatArray(newLen)
        val scale = mono.size.toDouble() / newLen.toDouble()
        for (i in 0 until newLen) {
            val srcPos = i * scale
            val i0 = srcPos.toInt().coerceIn(0, mono.size - 1)
            val i1 = min(i0 + 1, mono.size - 1)
            val frac = (srcPos - i0).toFloat()
            resampled[i] = mono[i0] * (1f - frac) + mono[i1] * frac
        }
        return resampled
    }
}
