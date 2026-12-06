package io.github.auconputer.app.service

import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * 16kHz 16-bit 单声道 PCM 与 WAV 封装 + RMS 响度计算工具
 */
object PcmWavUtil {
    const val SAMPLE_RATE = 16000

    fun computeRms(pcm16: ShortArray, count: Int): Double {
        if (count <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until count) {
            val v = pcm16[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / count)
    }

    fun pcmBytesToWav(pcmData: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val totalDataLen = pcmData.size + 36
        val byteRate = sampleRate * 2
        val out = ByteArrayOutputStream(pcmData.size + 44)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, totalDataLen)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, 16) // PCM chunk size
        writeShortLE(out, 1) // AudioFormat = PCM
        writeShortLE(out, 1) // Mono
        writeIntLE(out, sampleRate)
        writeIntLE(out, byteRate)
        writeShortLE(out, 2) // BlockAlign
        writeShortLE(out, 16) // BitsPerSample
        out.write("data".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, pcmData.size)
        out.write(pcmData)
        return out.toByteArray()
    }

    private fun writeIntLE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xff)
        out.write((v shr 8) and 0xff)
        out.write((v shr 16) and 0xff)
        out.write((v shr 24) and 0xff)
    }

    private fun writeShortLE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xff)
        out.write((v shr 8) and 0xff)
    }
}
