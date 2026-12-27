package io.github.auconputer.app.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 只负责内容指纹和秒传协商。不持有令牌，也不替调用方创建目录或写入备份记录。 */
object ContentHashUploader {
    private const val BLOCK_SIZE = 64 * 1024
    private const val HEX = "0123456789abcdef"

    suspend fun sha256(file: File): String = withContext(Dispatchers.IO) {
        file.inputStream().use { digest(it, file.length()) }
    }

    /** 相册提供的是内容地址，不能把它当作真实文件路径。读完即关闭，回退上传时另开新流。 */
    suspend fun sha256(context: Context, uri: Uri, expectedSize: Long? = null): String =
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开待备份的媒体")
            stream.use { digest(it, expectedSize) }
        }

    private suspend fun digest(stream: InputStream, expectedSize: Long?): String {
        val context = currentCoroutineContext()
        val hash = MessageDigest.getInstance("SHA-256")
        val block = ByteArray(BLOCK_SIZE)
        var bytes = 0L
        while (true) {
            // 大视频只复用一个缓冲区。用户取消时，最迟在当前一次读取返回后退出。
            context.ensureActive()
            val count = stream.read(block)
            if (count < 0) break
            bytes += count
            hash.update(block, 0, count)
        }
        context.ensureActive()
        // 媒体扫描与读取之间文件可能被改写，不能拿旧长度和新摘要去确认备份成功。
        if (expectedSize != null && bytes != expectedSize) throw IOException("读取期间文件大小发生变化")
        return buildString(64) {
            for (byte in hash.digest()) {
                val value = byte.toInt() and 0xff
                append(HEX[value ushr 4])
                append(HEX[value and 15])
            }
        }
    }

    /**
     * 只有服务端明确确认目标已存在，或持票复制成功，才允许跳过正文。
     * 旧版中枢、未知状态、无效票据、网络失败都交回原上传流程。取消不是网络失败，
     * 即使网络层把取消装进 Result.failure，也要继续向上传递，不能反而启动大文件上传。
     */
    suspend fun tryInstantDedup(
        hubClient: HomeHubClient,
        host: String,
        port: Int,
        token: String,
        destPath: String,
        size: Long,
        sha256: String
    ): Boolean {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (host.isBlank() || port !in 1..65535 || token.isBlank() || size < 0 ||
            destPath.isBlank() || sha256.length != 64 || sha256.any { it !in HEX }
        ) return false
        return try {
            val probe = hubClient.probeUploadDedup(host, port, token, destPath, size, sha256).getOrThrow()
            context.ensureActive()
            val done = when (probe.status) {
                "present" -> true
                "reusable" -> probe.ticket.isNotBlank() &&
                    hubClient.reuseUploadDedup(host, port, token, probe.ticket).getOrThrow()
                else -> false
            }
            context.ensureActive()
            done
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            context.ensureActive()
            false
        }
    }
}
