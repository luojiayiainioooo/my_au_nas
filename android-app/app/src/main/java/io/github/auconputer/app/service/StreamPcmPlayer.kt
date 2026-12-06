package io.github.auconputer.app.service

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 32kHz 16-bit Mono PCM 实时流式播放器 (基于原生 AudioTrack MODE_STREAM)
 * - 收到 PC 流萤引擎第一块音频 (~1.1~1.5s) 立刻开播，不必等待整句合成完毕
 * - 支持安全打断与阻塞播完（供唤醒服务防回声控制）
 */
class StreamPcmPlayer {
    companion object {
        private const val SAMPLE_RATE = 32000
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private val stopped = AtomicBoolean(false)
    @Volatile
    private var currentTrack: AudioTrack? = null

    fun stop() {
        stopped.set(true)
        runCatching {
            currentTrack?.pause()
            currentTrack?.flush()
            currentTrack?.stop()
            currentTrack?.release()
        }
        currentTrack = null
    }

    /**
     * 阻塞拉取并实时流式播报，返回 true 表示已成功流式出声
     */
    fun playStreamBlocking(url: String, token: String): Boolean {
        stopped.set(false)
        val req = Request.Builder().url(url).apply {
            if (token.isNotBlank()) header("X-Hub-Token", token)
        }.build()

        var track: AudioTrack? = null
        var playedBytes = 0L
        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val stream = resp.body?.byteStream() ?: return false
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(8192)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                currentTrack = track
                val buf = ByteArray(4096)
                var started = false
                var leftoverByte: Byte? = null

                while (!stopped.get()) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    // 保证每次写入 AudioTrack 的 PCM_16BIT 字节数为偶数对齐
                    var offset = 0
                    var count = n
                    if (leftoverByte != null) {
                        val pair = byteArrayOf(leftoverByte!!, buf[0])
                        if (!started) {
                            track?.play()
                            started = true
                        }
                        track?.write(pair, 0, 2, AudioTrack.WRITE_BLOCKING)
                        playedBytes += 2
                        leftoverByte = null
                        offset = 1
                        count = n - 1
                    }
                    if (count % 2 == 1) {
                        leftoverByte = buf[offset + count - 1]
                        count -= 1
                    }
                    if (count > 0) {
                        if (!started) {
                            track?.play()
                            started = true
                        }
                        track?.write(buf, offset, count, AudioTrack.WRITE_BLOCKING)
                        playedBytes += count
                    }
                }
                // 留出硬件缓冲区尾音播完的时间
                if (started && !stopped.get()) {
                    runCatching { Thread.sleep(220) }
                }
            }
            playedBytes > 1600
        } catch (_: Exception) {
            false
        } finally {
            runCatching {
                track?.stop()
                track?.release()
            }
            if (currentTrack === track) {
                currentTrack = null
            }
        }
    }
}
