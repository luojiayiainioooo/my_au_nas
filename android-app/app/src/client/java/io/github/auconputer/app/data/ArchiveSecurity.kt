package io.github.auconputer.app.data

import android.content.Context
import android.net.Uri
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URLDecoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 压缩包与离线阅读安全工具集（Fail-Closed）：
 * - ZipSlip 路径规范化与沙盒 canonicalPath 边界校验
 * - ZipBomb 流式实时字节计数（绝不轻信 entry.size）与条目数上限
 * - 外网图片 SSRF 防护（禁止内网/回环/链路本地/CGNAT IP 与重定向绕过）
 */
object ArchiveSecurity {
    const val MAX_ZIP_ENTRIES = 20_000
    const val MAX_TEXT_ENTRY_BYTES = 10L * 1024 * 1024
    const val MAX_IMAGE_ENTRY_BYTES = 30L * 1024 * 1024
    const val MAX_EXTRACT_FILE_BYTES = 80L * 1024 * 1024
    const val MAX_SESSION_EXTRACT_BYTES = 150L * 1024 * 1024
    const val MAX_EXTERNAL_IMAGE_BYTES = 15L * 1024 * 1024
    const val MAX_HTML_FILE_BYTES = 10L * 1024 * 1024

    fun normalizeZipEntryPath(rawName: String): String? {
        if (rawName.isBlank() || rawName.contains('\u0000')) return null
        if (rawName.startsWith('/') || rawName.startsWith('\\')) return null
        if (rawName.length >= 2 && rawName[1] == ':') return null
        val unified = rawName.replace('\\', '/')
        val segments = unified.split('/')
        val clean = ArrayList<String>(segments.size)
        for (seg in segments) {
            if (seg.isEmpty()) continue
            if (seg == "." || seg == "..") return null
            clean.add(seg)
        }
        if (clean.isEmpty()) return null
        return clean.joinToString("/")
    }

    fun resolveZipRelativePath(baseDir: String, rawHref: String): String? {
        val noFrag = rawHref.substringBefore('#').substringBefore('?').trim()
        if (noFrag.isBlank() || noFrag.contains('\u0000')) return null
        val decoded = runCatching {
            URLDecoder.decode(noFrag.replace("+", "%2B"), "UTF-8")
        }.getOrElse { noFrag }
        if (decoded.isBlank() || decoded.startsWith('/') || decoded.startsWith('\\')) return null
        if (decoded.contains(':') || decoded.contains('\u0000')) return null

        val stack = ArrayList<String>()
        val cleanBase = normalizeZipEntryPath(baseDir.trimEnd('/'))
        if (cleanBase != null) {
            stack.addAll(cleanBase.split('/'))
        }
        for (seg in decoded.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> continue
                ".." -> {
                    if (stack.isEmpty()) return null
                    stack.removeAt(stack.lastIndex)
                }
                else -> stack.add(seg)
            }
        }
        if (stack.isEmpty()) return null
        return stack.joinToString("/")
    }

    fun readZipEntryBytesBounded(
        zipFile: ZipFile,
        entry: ZipEntry,
        maxBytes: Long
    ): ByteArray {
        val out = ByteArrayOutputStream(32 * 1024)
        val buf = ByteArray(16 * 1024)
        var total = 0L
        zipFile.getInputStream(entry).use { inp ->
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw SecurityException("条目「${entry.name}」实际体积超过安全上限 (${maxBytes / (1024 * 1024)} MB)")
                }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    fun extractZipEntryToSandbox(
        zipFile: ZipFile,
        entry: ZipEntry,
        sandboxDir: File,
        maxFileBytes: Long,
        sessionRemainingBytes: AtomicLong
    ): File {
        val normPath = normalizeZipEntryPath(entry.name)
            ?: throw SecurityException("已拦截非法压缩包路径：${entry.name}")
        val sandboxCanonical = sandboxDir.canonicalPath.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        val target = File(sandboxDir, normPath)
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith(sandboxCanonical)) {
            throw SecurityException("已拦截路径穿越目标：$normPath")
        }
        target.parentFile?.mkdirs()
        val buf = ByteArray(32 * 1024)
        var fileRead = 0L
        var deductedFromSession = 0L
        try {
            zipFile.getInputStream(entry).use { inp ->
                FileOutputStream(target).use { out ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        fileRead += n
                        if (fileRead > maxFileBytes) {
                            throw SecurityException("单文件解压体积超过上限 (${maxFileBytes / (1024 * 1024)} MB)")
                        }
                        val nextRem = sessionRemainingBytes.addAndGet(-n.toLong())
                        deductedFromSession += n.toLong()
                        if (nextRem < 0L) {
                            throw SecurityException("本会话临时解压总体积超过 150 MB 安全上限")
                        }
                        out.write(buf, 0, n)
                    }
                }
            }
            return target
        } catch (t: Throwable) {
            if (deductedFromSession > 0L) {
                sessionRemainingBytes.addAndGet(deductedFromSession)
            }
            runCatching { target.delete() }
            throw t
        }
    }

    fun resolveSafeLocalFile(context: Context, fileUrl: String): File? {
        val raw = fileUrl.trim()
        if (!raw.startsWith("file://", ignoreCase = true)) return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("file", ignoreCase = true)) return null
        if (!uri.host.isNullOrEmpty()) return null
        if (!uri.query.isNullOrEmpty()) return null
        if (!uri.fragment.isNullOrEmpty()) return null
        val rawPath = uri.path?.takeIf { it.isNotBlank() } ?: return null
        val file = runCatching { File(rawPath).canonicalFile }.getOrNull() ?: return null
        if (!file.exists() || !file.isFile) return null
        val cacheCanonical = runCatching { context.cacheDir.canonicalFile }.getOrNull() ?: return null
        val cachePrefix = cacheCanonical.canonicalPath.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        val targetPath = file.canonicalPath
        if (!targetPath.startsWith(cachePrefix)) return null
        val rel = targetPath.removePrefix(cachePrefix)
        if (!rel.contains(File.separatorChar)) return null
        val topDir = rel.substringBefore(File.separatorChar)
        val isAllowedDir = topDir == "nas_offline_cache" ||
            topDir == "doc_cache" ||
            topDir.startsWith("zip_session_")
        return if (isAllowedDir) file else null
    }

    fun isPublicSafeIpAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return false
        }
        return when (addr) {
            is Inet4Address -> isPublicSafeIpv4Bytes(addr.address)
            is Inet6Address -> {
                val b = addr.address
                if (b.size != 16) return false
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                val b2 = b[2].toInt() and 0xFF
                val b3 = b[3].toInt() and 0xFF
                val b4 = b[4].toInt() and 0xFF
                val b5 = b[5].toInt() and 0xFF
                // 仅白名单放行全球单播 2000::/3
                if ((b0 and 0xE0) != 0x20) return false
                // 剔除 2001::/32 (Teredo)
                if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return false
                // 剔除 2001:2::/48 (Benchmarking)
                if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x02 && b4 == 0x00 && b5 == 0x00) return false
                // 剔除 2001:10::/28 (ORCHID)
                if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && (b3 and 0xF0) == 0x10) return false
                // 剔除 2001:db8::/32 (Documentation)
                if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return false
                // 剔除 2002::/16 (6to4)
                if (b0 == 0x20 && b1 == 0x02) return false
                true
            }
            else -> false
        }
    }

    private fun isPublicSafeIpv4Bytes(b: ByteArray): Boolean {
        if (b.size != 4) return false
        val o0 = b[0].toInt() and 0xFF
        val o1 = b[1].toInt() and 0xFF
        val o2 = b[2].toInt() and 0xFF
        if (o0 == 0 || o0 == 10 || o0 == 127) return false
        if (o0 == 100 && o1 in 64..127) return false
        if (o0 == 169 && o1 == 254) return false
        if (o0 == 172 && o1 in 16..31) return false
        if (o0 == 192 && o1 == 168) return false
        if (o0 == 192 && o1 == 0 && (o2 == 0 || o2 == 2)) return false
        if (o0 == 198 && (o1 in 18..19 || (o1 == 51 && o2 == 100))) return false
        if (o0 == 203 && o1 == 0 && o2 == 113) return false
        if (o0 >= 224) return false
        return true
    }

    private val ALLOWED_RASTER_IMAGE_MIMES = setOf(
        "image/png",
        "image/jpeg",
        "image/jpg",
        "image/webp",
        "image/gif",
        "image/avif",
        "image/bmp",
        "image/x-icon",
        "image/vnd.microsoft.icon"
    )

    private val BLOCKED_HOST_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".internal",
        ".lan",
        ".home",
        ".corp",
        ".intranet",
        ".localdomain",
        ".home.arpa"
    )

    private fun isBlockedHostName(host: String): Boolean {
        val h = host.trim().trim('[', ']').trimEnd('.').lowercase(Locale.ROOT)
        if (h.isBlank()) return true
        if (h == "localhost" || h == "home.arpa") return true
        return BLOCKED_HOST_SUFFIXES.any { h.endsWith(it) }
    }

    private fun isIpLiteral(host: String): Boolean {
        val h = host.trim().trim('[', ']')
        if (h.isEmpty()) return false
        if (h.contains(':')) return true
        return h.all { it in '0'..'9' || it == '.' }
    }

    private val ssrfSafeDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (isBlockedHostName(hostname)) {
                throw UnknownHostException("已拦截内网域名访问: $hostname")
            }
            val all = Dns.SYSTEM.lookup(hostname)
            val safe = all.filter { isPublicSafeIpAddress(it) }
            if (safe.isEmpty() || safe.size != all.size) {
                throw UnknownHostException("已拦截非公网 IP 访问: $hostname")
            }
            return safe
        }
    }

    // 独立无凭据、无连接池注入的公网图片拉取客户端，绝不向外部图片服务器泄露 NAS 认证头
    private val publicImageHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ssrfSafeDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    data class FetchedImagePayload(
        val mimeType: String,
        val bytes: ByteArray
    )

    fun fetchPublicImageSafely(
        rawUrl: String,
        maxBytes: Long = MAX_EXTERNAL_IMAGE_BYTES
    ): FetchedImagePayload? {
        var currentUrl = rawUrl.toHttpUrlOrNull() ?: return null
        for (hop in 0..3) {
            val scheme = currentUrl.scheme.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (currentUrl.username.isNotEmpty() || currentUrl.password.isNotEmpty()) return null
            if (isBlockedHostName(currentUrl.host)) return null
            if (isIpLiteral(currentUrl.host)) {
                val literalAddr = runCatching { InetAddress.getByName(currentUrl.host) }.getOrNull() ?: return null
                if (!isPublicSafeIpAddress(literalAddr)) return null
            }

            val req = Request.Builder()
                .url(currentUrl)
                .header("Accept", "image/*,*/*;q=0.5")
                .build()
            publicImageHttpClient.newCall(req).execute().use { resp ->
                if (resp.isRedirect) {
                    val location = resp.header("Location") ?: return null
                    currentUrl = currentUrl.resolve(location) ?: return null
                    return@use
                }
                if (!resp.isSuccessful) return null
                val rawCt = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
                if (rawCt !in ALLOWED_RASTER_IMAGE_MIMES) return null
                val declaredLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                if (declaredLen > maxBytes) return null
                val bodyStream = resp.body?.byteStream() ?: return null
                val out = ByteArrayOutputStream(32 * 1024)
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = bodyStream.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                return FetchedImagePayload(rawCt, out.toByteArray())
            }
        }
        return null
    }

    fun compareNatural(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                var ea = ia
                while (ea < a.length && a[ea].isDigit()) ea++
                var eb = ib
                while (eb < b.length && b[eb].isDigit()) eb++
                val numA = a.substring(ia, ea).trimStart('0')
                val numB = b.substring(ib, eb).trimStart('0')
                if (numA.length != numB.length) return numA.length.compareTo(numB.length)
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
                // 数值相等时，前导零少的排前面，保证确定性排序
                val lenCmp = (ea - ia).compareTo(eb - ib)
                if (lenCmp != 0) return lenCmp
                ia = ea
                ib = eb
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return a.length.compareTo(b.length)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
    }
}
