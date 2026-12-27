package io.github.auconputer.app.data

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** ConfigBackupCodec 往返与异常路径单测（迭代数调小以加速） */
class ConfigBackupCodecTest {
    private val json = """{"hubToken":"abc","note":"中文✓"}"""
    private val pwd = "correct-horse".toCharArray()

    @Test
    fun roundTrip_ok() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, iterations = 1000)
        assertTrue(ConfigBackupCodec.isBackupBlob(blob))
        assertEquals(json, ConfigBackupCodec.decrypt(blob, pwd))
    }

    @Test
    fun wrongPassword_throws() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, iterations = 1000)
        try {
            ConfigBackupCodec.decrypt(blob, "wrong-pass".toCharArray()); fail("应抛异常")
        } catch (_: ConfigBackupException) {
        }
    }

    @Test
    fun tamperedCiphertext_throws() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, iterations = 1000)
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 1).toByte()
        try {
            ConfigBackupCodec.decrypt(blob, pwd); fail("应抛异常")
        } catch (_: ConfigBackupException) {
        }
    }

    @Test
    fun tamperedHeader_throws() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, iterations = 1000)
        blob[8] = (blob[8].toInt() xor 1).toByte() // 改迭代数 -> AAD/密钥均不匹配
        try {
            ConfigBackupCodec.decrypt(blob, pwd); fail("应抛异常")
        } catch (_: ConfigBackupException) {
        }
    }

    @Test
    fun notBackup_rejected() {
        assertFalse(ConfigBackupCodec.isBackupBlob("hello".toByteArray()))
        try {
            ConfigBackupCodec.decrypt(ByteArray(100), pwd); fail("应抛异常")
        } catch (_: ConfigBackupException) {
        }
    }

    @Test
    fun shortPassword_rejected() {
        try {
            ConfigBackupCodec.encrypt(json, "123".toCharArray(), iterations = 1000); fail("应抛异常")
        } catch (_: ConfigBackupException) {
        }
    }

    @Test
    fun defaultParametersAndUnicodeRoundTrip() {
        val pass = "中文口令-多字节".toCharArray()
        val blob = ConfigBackupCodec.encrypt(json, pass)
        assertEquals(ConfigBackupCodec.DEFAULT_ITERATIONS, ByteBuffer.wrap(blob, 5, 4).int)
        assertEquals(json, ConfigBackupCodec.decrypt(blob, pass))
    }

    @Test
    fun independentSaltAndIvForEachExport() {
        val a = ConfigBackupCodec.encrypt(json, pwd, 1000)
        val b = ConfigBackupCodec.encrypt(json, pwd, 1000)
        assertFalse(a.copyOfRange(9, 25).contentEquals(b.copyOfRange(9, 25)))
        assertFalse(a.copyOfRange(25, 37).contentEquals(b.copyOfRange(25, 37)))
        assertEquals(json, ConfigBackupCodec.decrypt(b, pwd))
    }

    @Test
    fun rejectTruncationAtEveryBoundaryAndTrailingBytes() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, 1000)
        for (size in blob.indices) {
            assertThrows(ConfigBackupException::class.java) {
                ConfigBackupCodec.decrypt(blob.copyOf(size), pwd)
            }
        }
        assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.decrypt(blob + byteArrayOf(0), pwd) }
    }

    @Test
    fun rejectModifiedMagicVersionSaltIvPayloadAndTag() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, 1000)
        for (index in listOf(0, 4, 9, 25, 37, blob.lastIndex)) {
            val changed = blob.copyOf()
            changed[index] = (changed[index].toInt() xor 1).toByte()
            assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.decrypt(changed, pwd) }
        }
    }

    @Test
    fun rejectInvalidIterationCountsBeforeDerivation() {
        val blob = ConfigBackupCodec.encrypt(json, pwd, 1000)
        for (count in listOf(-1, 0, 2_000_001, Int.MAX_VALUE)) {
            ByteBuffer.wrap(blob, 5, 4).putInt(count)
            assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.encrypt(json, pwd, count) }
            assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.decrypt(blob, pwd) }
        }
    }

    @Test
    fun passwordBoundaryAndEmptyContent() {
        val minimum = CharArray(ConfigBackupCodec.MIN_PASSWORD_LEN) { '字' }
        val blob = ConfigBackupCodec.encrypt(json, minimum, 1000)
        assertEquals(json, ConfigBackupCodec.decrypt(blob, minimum))
        assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.encrypt("", minimum, 1000) }
        assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.decrypt(blob, minimum.copyOf(minimum.size - 1)) }
    }

    @Test
    fun enforceDocumentSizeForStreamAndByteArray() {
        val limit = ConfigBackupCodec.MAX_BLOB_BYTES
        assertEquals(limit, ConfigBackupCodec.readBounded(ByteArray(limit).inputStream()).size)
        val large = ByteArray(limit + 1)
        assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.readBounded(large.inputStream()) }
        assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.decrypt(large, pwd) }
        assertThrows(ConfigBackupException::class.java) { ConfigBackupCodec.encrypt("字".repeat(limit / 2), pwd, 1000) }
    }

    @Test
    fun suggestedNameMatchesSafContract() {
        assertTrue(Regex("""my_au_nas-\d{8}-\d{4}\.myaunas-cfg""").matches(ConfigBackupCodec.suggestedFileName(0)))
        assertEquals("application/octet-stream", ConfigBackupCodec.MIME_TYPE)
    }
}
