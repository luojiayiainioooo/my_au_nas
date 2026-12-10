package io.github.auconputer.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class NasFileItem(
    val name: String,
    val size: Long,
    val isDir: Boolean,
    val modified: String,
    val sign: String = "",
    val thumb: String = ""
)

/**
 * 原生 OpenList API 客户端：
 * - 复用 SharedHttpPool 全局连接池与全局 Token 缓存，切 Tab 零重复登录与握手
 * - 内置 60 目录 SWR 内存缓存，切目录/返回上级 0ms 秒出
 * - 支持基于 item.sign 的 0 RTT 直链构造
 */
class OpenListClient {
    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val sharedHttp = SharedHttpPool.newClient(connectSec = 10, readSec = 120, writeSec = 300)
        private val tokenCache = ConcurrentHashMap<String, String>()
        private const val MAX_DIR_CACHE = 60

        private val dirCacheLock = Any()
        private val dirCache = object : LinkedHashMap<String, List<NasFileItem>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<NasFileItem>>?): Boolean {
                return size > MAX_DIR_CACHE
            }
        }

        private fun normPath(path: String): String {
            val trimmed = path.trim()
            return if (trimmed.isBlank() || trimmed == "/") "/" else trimmed.trimEnd('/')
        }

        private fun dirKey(host: String, port: Int, path: String) = "$host:$port:${normPath(path)}"

        fun getCachedDir(host: String, port: Int, path: String): List<NasFileItem>? = synchronized(dirCacheLock) {
            dirCache[dirKey(host, port, path)]
        }

        private fun putCachedDir(host: String, port: Int, path: String, items: List<NasFileItem>) = synchronized(dirCacheLock) {
            dirCache[dirKey(host, port, path)] = items
        }

        fun invalidateDir(host: String, port: Int, path: String) = synchronized(dirCacheLock) {
            dirCache.remove(dirKey(host, port, path))
        }

        fun invalidateParentOf(host: String, port: Int, fullPath: String) {
            val norm = normPath(fullPath)
            val parent = norm.substringBeforeLast("/", "").ifBlank { "/" }
            invalidateDir(host, port, parent)
            invalidateDir(host, port, norm)
        }

        private fun encodePathSegments(fullPath: String): String {
            val norm = if (fullPath.startsWith("/")) fullPath else "/$fullPath"
            return norm.split("/").joinToString("/") { seg ->
                if (seg.isEmpty()) "" else URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
            }
        }

        /**
         * 0 RTT 直链构造：当 listDir 已返回有效 sign 时直接本地拼接 /d/<path>?sign=<sign>，
         * 跳过一次 /api/fs/get 网络往返。
         */
        fun buildDirectUrl(host: String, port: Int, fullPath: String, sign: String): String? {
            if (host.isBlank() || sign.isBlank()) return null
            val encPath = encodePathSegments(fullPath)
            val encSign = URLEncoder.encode(sign, "UTF-8")
            return "${SharedHttpPool.buildUrlFor(host, port, isNas = true)}/d$encPath?sign=$encSign"
        }
    }

    private fun baseUrl(host: String, port: Int) = SharedHttpPool.buildUrlFor(host, port, isNas = true)

    suspend fun ensureToken(host: String, port: Int, user: String, pass: String, forceRefresh: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val key = "$host:$port:$user:$pass"
            if (!forceRefresh) tokenCache[key]?.takeIf { it.isNotBlank() }?.let {
                SharedHttpPool.setNasAuthToken(it)
                return@withContext it
            }

            val body = JSONObject().put("username", user).put("password", pass).toString().toRequestBody(JSON_TYPE)
            val req = Request.Builder().url("${baseUrl(host, port)}/api/auth/login").post(body).build()
            sharedHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: error("OpenList 登录无响应"))
                if (j.optInt("code") != 200) error("网盘登录失败: ${j.optString("message", "请检查账号密码")}")
                val tok = j.getJSONObject("data").getString("token")
                tokenCache[key] = tok
                SharedHttpPool.setNasAuthToken(tok)
                tok
            }
        }

    private suspend fun authedPostJson(
        host: String,
        port: Int,
        user: String,
        pass: String,
        apiPath: String,
        payload: JSONObject,
        defaultErr: String
    ): JSONObject = withContext(Dispatchers.IO) {
        val rawBody = payload.toString()
        repeat(2) { attempt ->
            val tok = ensureToken(host, port, user, pass, forceRefresh = attempt > 0)
            val req = Request.Builder()
                .url("${baseUrl(host, port)}$apiPath")
                .header("Authorization", tok)
                .post(rawBody.toRequestBody(JSON_TYPE))
                .build()
            sharedHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                val code = j.optInt("code")
                if (code == 401 && attempt == 0) return@use
                if (code != 200) error(j.optString("message", defaultErr))
                return@withContext j
            }
        }
        error(defaultErr)
    }

    suspend fun listDir(
        host: String,
        port: Int,
        user: String,
        pass: String,
        path: String,
        refresh: Boolean = false
    ): Result<List<NasFileItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("path", path.ifBlank { "/" })
                .put("password", "")
                .put("page", 1)
                .put("per_page", 0)
                .put("refresh", refresh)
            val j = authedPostJson(host, port, user, pass, "/api/fs/list", payload, "列目录失败")
            val arr = j.optJSONObject("data")?.optJSONArray("content") ?: JSONArray()
            val items = ArrayList<NasFileItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items += NasFileItem(
                    name = o.optString("name"),
                    size = o.optLong("size", 0L),
                    isDir = o.optBoolean("is_dir", false),
                    modified = o.optString("modified", ""),
                    sign = o.optString("sign", ""),
                    thumb = o.optString("thumb", "")
                )
            }
            val sorted = items.sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenBy { it.name.lowercase() })
            putCachedDir(host, port, path, sorted)
            sorted
        }
    }

    suspend fun mkdir(host: String, port: Int, user: String, pass: String, fullPath: String): Result<Unit> =
        runCatching {
            authedPostJson(host, port, user, pass, "/api/fs/mkdir", JSONObject().put("path", fullPath), "新建文件夹失败")
            invalidateParentOf(host, port, fullPath)
        }

    suspend fun rename(host: String, port: Int, user: String, pass: String, fullPath: String, newName: String): Result<Unit> =
        runCatching {
            val payload = JSONObject().put("path", fullPath).put("name", newName)
            authedPostJson(host, port, user, pass, "/api/fs/rename", payload, "重命名失败")
            invalidateParentOf(host, port, fullPath)
        }

    suspend fun remove(host: String, port: Int, user: String, pass: String, dir: String, name: String): Result<Unit> =
        removeBatch(host, port, user, pass, dir, listOf(name))

    suspend fun removeBatch(host: String, port: Int, user: String, pass: String, dir: String, names: List<String>): Result<Unit> =
        runCatching {
            val arr = JSONArray().apply { names.forEach { put(it) } }
            val payload = JSONObject().put("dir", dir.ifBlank { "/" }).put("names", arr)
            authedPostJson(host, port, user, pass, "/api/fs/remove", payload, "删除失败")
            invalidateDir(host, port, dir)
        }

    private suspend fun moveOrCopy(
        host: String, port: Int, user: String, pass: String,
        apiPath: String, defaultErr: String, srcDir: String, dstDir: String, names: List<String>
    ): Result<Unit> = runCatching {
        val arr = JSONArray().apply { names.forEach { put(it) } }
        val payload = JSONObject()
            .put("src_dir", srcDir.ifBlank { "/" })
            .put("dst_dir", dstDir.ifBlank { "/" })
            .put("names", arr)
        authedPostJson(host, port, user, pass, apiPath, payload, defaultErr)
        invalidateDir(host, port, srcDir)
        invalidateDir(host, port, dstDir)
    }

    suspend fun move(host: String, port: Int, user: String, pass: String, srcDir: String, dstDir: String, names: List<String>) =
        moveOrCopy(host, port, user, pass, "/api/fs/move", "移动文件失败", srcDir, dstDir, names)

    suspend fun copy(host: String, port: Int, user: String, pass: String, srcDir: String, dstDir: String, names: List<String>) =
        moveOrCopy(host, port, user, pass, "/api/fs/copy", "复制文件失败", srcDir, dstDir, names)

    suspend fun downloadToShareCache(
        context: Context,
        host: String,
        port: Int,
        user: String,
        pass: String,
        fullPath: String,
        fileName: String,
        sign: String = "",
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val rawUrl = buildDirectUrl(host, port, fullPath, sign)
                ?: getDownloadUrl(host, port, user, pass, fullPath).getOrThrow()
            val tok = ensureToken(host, port, user, pass)
            val req = Request.Builder().url(rawUrl).header("Authorization", tok).build()
            val cacheDir = File(context.cacheDir, "share_cache").apply { mkdirs() }
            val expireBefore = System.currentTimeMillis() - 2 * 3600 * 1000L
            cacheDir.listFiles()?.forEach { if (it.lastModified() < expireBefore) it.delete() }
            val target = File(cacheDir, fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_"))

            sharedHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("拉取文件失败 HTTP ${resp.code}")
                val body = resp.body ?: error("空文件流")
                val total = body.contentLength()
                target.outputStream().use { out ->
                    body.byteStream().use { input -> copyWithProgress(input, out, total, onProgress) }
                }
                onProgress(1f)
                target
            }
        }
    }

    suspend fun uploadFile(
        context: Context,
        host: String,
        port: Int,
        user: String,
        pass: String,
        remoteDir: String,
        fileName: String,
        uri: Uri,
        totalBytes: Long,
        onProgress: (Float) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tok = ensureToken(host, port, user, pass)
            val targetPath = if (remoteDir == "/" || remoteDir.isBlank()) "/$fileName" else "${remoteDir.trimEnd('/')}/$fileName"
            val encodedPath = URLEncoder.encode(targetPath, "UTF-8").replace("+", "%20")

            val streamBody = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength(): Long = if (totalBytes > 0) totalBytes else -1L
                override fun writeTo(sink: BufferedSink) {
                    val input: InputStream = context.contentResolver.openInputStream(uri) ?: error("无法读取本地文件")
                    input.use { stream ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            sink.write(buf, 0, read)
                            sent += read
                            if (totalBytes > 0) onProgress((sent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }

            val req = Request.Builder()
                .url("${baseUrl(host, port)}/api/fs/put")
                .header("Authorization", tok)
                .header("File-Path", encodedPath)
                .header("As-Task", "false")
                .put(streamBody)
                .build()

            sharedHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (j.optInt("code") != 200) error(j.optString("message", "上传失败"))
                invalidateDir(host, port, remoteDir)
                onProgress(1f)
            }
        }
    }

    suspend fun getDownloadUrl(host: String, port: Int, user: String, pass: String, fullPath: String): Result<String> =
        runCatching {
            val payload = JSONObject().put("path", fullPath).put("password", "")
            val j = authedPostJson(host, port, user, pass, "/api/fs/get", payload, "获取下载链接失败")
            val raw = j.getJSONObject("data").optString("raw_url").trim()
            val fallback = "${baseUrl(host, port)}/d${encodePathSegments(fullPath)}"
            if (raw.isBlank()) return@runCatching fallback
            // 当 OpenList 绑定在 127.0.0.1 / 内网端口并经由 Rust TLS 网关 /nas/* 反代时，
            // 其返回的 raw_url 会指向 http://127.0.0.1:5244/d/...，必须重写回当前加密基址。
            // 注意：使用 OkHttp toHttpUrlOrNull() 而非 java.net.URI，完美兼容含空格/方括号/中文的文件名。
            val parsed = raw.toHttpUrlOrNull()
            if (parsed != null) {
                val h = parsed.host.lowercase()
                val encPath = parsed.encodedPath
                val isLoopbackOrSelfNas = h == "127.0.0.1" || h == "localhost" || h == "0.0.0.0" || h == "::1" ||
                    (parsed.port == port && (encPath.startsWith("/d/") || encPath.startsWith("/p/")))
                if (isLoopbackOrSelfNas && encPath.isNotBlank()) {
                    val encQuery = parsed.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
                    return@runCatching "${baseUrl(host, port)}$encPath$encQuery"
                }
            } else if (raw.startsWith("http://127.0.0.1:") || raw.startsWith("http://localhost:")) {
                val idx = raw.indexOf("/d/").takeIf { it > 0 } ?: raw.indexOf("/p/")
                if (idx > 0) {
                    val rest = raw.substring(idx)
                    val qIdx = rest.indexOf('?')
                    val rawPath = if (qIdx >= 0) rest.substring(0, qIdx) else rest
                    val rawQuery = if (qIdx >= 0) rest.substring(qIdx) else ""
                    return@runCatching "${baseUrl(host, port)}${encodePathSegments(rawPath)}$rawQuery"
                }
            }
            raw
        }

    suspend fun downloadToDownloads(
        context: Context,
        host: String,
        port: Int,
        user: String,
        pass: String,
        fullPath: String,
        fileName: String,
        sign: String = "",
        onProgress: (Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawUrl = buildDirectUrl(host, port, fullPath, sign)
                ?: getDownloadUrl(host, port, user, pass, fullPath).getOrThrow()
            val tok = ensureToken(host, port, user, pass)
            val req = Request.Builder().url(rawUrl).header("Authorization", tok).build()

            sharedHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败 HTTP ${resp.code}")
                val body = resp.body ?: error("空文件流")
                val total = body.contentLength()
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/my_au_conputer")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val dstUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建本地下载文件")

                try {
                    resolver.openOutputStream(dstUri)?.use { out ->
                        body.byteStream().use { input -> copyWithProgress(input, out, total, onProgress) }
                    } ?: error("输出流打开失败")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(dstUri, values, null, null)
                    onProgress(1f)
                    "Download/my_au_conputer/$fileName"
                } catch (e: Exception) {
                    resolver.delete(dstUri, null, null)
                    throw e
                }
            }
        }
    }

    private fun copyWithProgress(input: InputStream, out: java.io.OutputStream, total: Long, onProgress: (Float) -> Unit) {
        val buf = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val r = input.read(buf)
            if (r <= 0) break
            out.write(buf, 0, r)
            copied += r
            if (total > 0) onProgress((copied.toFloat() / total.toFloat()).coerceIn(0f, 1f))
        }
    }
}
