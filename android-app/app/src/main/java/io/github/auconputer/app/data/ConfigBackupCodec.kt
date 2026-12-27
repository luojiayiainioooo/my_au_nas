package io.github.auconputer.app.data

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 配置加密备份编解码器（Hub 端与 Client 端共用，纯 JVM 实现，不依赖 Android API，可直接单测）。
 *
 * 文件格式（`.myaunas-cfg`，二进制）：
 * ```
 * | 魔数 "MAN1" 4B | 版本 1B | PBKDF2 迭代数 4B(大端) | 盐 16B | IV 12B | AES-GCM 密文+16B 认证标签 |
 * ```
 * - 密钥派生：PBKDF2WithHmacSHA256，迭代 [DEFAULT_ITERATIONS] 次，输出 256 位 AES 密钥。
 * - 加密：AES/GCM/NoPadding，头部（魔数+版本+迭代数+盐）作为 AAD 一并认证，防头部被篡改。
 * - 明文：调用方提供的 JSON 字符串（如 `ServerConfig.toJsonString()`），本类不关心内容。
 *
 * 安全边界：口令错误或文件被篡改一律抛 [ConfigBackupException]（Fail-Closed），绝不返回半截明文；
 * 迭代数有上限，防止恶意备份文件借超大迭代数拖死设备。
 */
object ConfigBackupCodec {
    const val FILE_EXTENSION = ".myaunas-cfg"
    const val MIME_TYPE = "application/octet-stream"

    private val MAGIC = byteArrayOf('M'.code.toByte(), 'A'.code.toByte(), 'N'.code.toByte(), '1'.code.toByte())
    private const val VERSION: Byte = 1
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val HEADER_LEN = 4 + 1 + 4 + SALT_LEN // 魔数+版本+迭代数+盐
    const val DEFAULT_ITERATIONS = 210_000
    private const val MAX_ITERATIONS = 2_000_000
    const val MIN_PASSWORD_LEN = 6
    const val MAX_BLOB_BYTES = 1024 * 1024
    private const val OVERHEAD = HEADER_LEN + IV_LEN + TAG_BITS / 8

    private val rng = SecureRandom()

    /** 建议的导出文件名，例如 `my_au_nas-20261228-1530.myaunas-cfg` */
    fun suggestedFileName(nowMs: Long = System.currentTimeMillis()): String {
        val t = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date(nowMs))
        return "my_au_nas-$t$FILE_EXTENSION"
    }

    /** 快速判断一段字节是否像本格式的备份文件（仅看魔数，不做解密） */
    fun isBackupBlob(blob: ByteArray): Boolean =
        blob.size in (OVERHEAD + 1)..MAX_BLOB_BYTES && blob.copyOfRange(0, 4).contentEquals(MAGIC)

    /**
     * 文档提供方可能不报告长度，不能靠 available() 或文件名判断安全性。
     * 最多多读一个字节以区分恰好达到上限和超限；流的所有权仍归调用方。
     */
    fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer, 0, minOf(buffer.size, MAX_BLOB_BYTES - out.size() + 1))
            if (n < 0) break
            if (n == 0 || out.size() + n > MAX_BLOB_BYTES) throw ConfigBackupException("备份读取异常或超过 1 MiB")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun validate(password: CharArray, iterations: Int) {
        if (password.size < MIN_PASSWORD_LEN) throw ConfigBackupException("备份口令至少 $MIN_PASSWORD_LEN 位")
        if (iterations !in 1..MAX_ITERATIONS) throw ConfigBackupException("备份文件参数异常，已拒绝处理")
    }

    /** 用口令加密明文 JSON，返回可直接写入文件的字节。口令过短抛 [ConfigBackupException]。 */
    fun encrypt(plainJson: String, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        validate(password, iterations)
        val payload = plainJson.toByteArray(Charsets.UTF_8)
        try {
            if (payload.isEmpty() || payload.size > MAX_BLOB_BYTES - OVERHEAD) {
                throw ConfigBackupException("配置为空或过大")
            }
            val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
            val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
            val header = buildHeader(iterations, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            return header + iv + cipher.doFinal(payload)
        } catch (_: java.security.GeneralSecurityException) {
            throw ConfigBackupException("设备无法完成备份加密")
        } finally {
            payload.fill(0)
        }
    }

    /** 解密备份文件，返回明文 JSON；口令错误/文件损坏/非本格式一律抛 [ConfigBackupException]。 */
    fun decrypt(blob: ByteArray, password: CharArray): String {
        if (!isBackupBlob(blob)) throw ConfigBackupException("不是有效的 my_au_nas 配置备份文件")
        if (blob[4] != VERSION) throw ConfigBackupException("备份文件版本不受支持，请升级 App 后重试")
        val iterations = java.nio.ByteBuffer.wrap(blob, 5, 4).int
        validate(password, iterations)
        val header = blob.copyOfRange(0, HEADER_LEN)
        val salt = blob.copyOfRange(9, HEADER_LEN)
        val iv = blob.copyOfRange(HEADER_LEN, HEADER_LEN + IV_LEN)
        val ct = blob.copyOfRange(HEADER_LEN + IV_LEN, blob.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            val plain = cipher.doFinal(ct)
            try { plain.decodeToString(throwOnInvalidSequence = true) } finally { plain.fill(0) }
        } catch (_: AEADBadTagException) {
            throw ConfigBackupException("口令错误或备份文件已损坏")
        } catch (_: java.security.GeneralSecurityException) {
            throw ConfigBackupException("口令错误或备份文件已损坏")
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw ConfigBackupException("备份内容不是有效的 UTF-8")
        }
    }

    private fun buildHeader(iterations: Int, salt: ByteArray): ByteArray =
        MAGIC + byteArrayOf(VERSION) + java.nio.ByteBuffer.allocate(4).putInt(iterations).array() + salt

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return try { SecretKeySpec(raw, "AES") } finally { raw.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }
}

/** 备份导入导出失败（message 为可直接展示给用户的中文说明） */
class ConfigBackupException(message: String) : Exception(message)
