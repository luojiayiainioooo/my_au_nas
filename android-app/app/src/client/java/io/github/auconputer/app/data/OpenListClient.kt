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

/**
 * OpenList 客户端的数据边界。目录项是列表快照，sign 可用于生成下载直链，缺失时再查元数据。
 * 业务调用通常返回 Result，调用方应区分“成功但目录为空”和“请求失败”，不要凭空列表判断删除成功。
 */
data class NasFileItem(
    val name: String,
    val size: Long,
    val isDir: Boolean,
    val modified: String,
    val sign: String = "",
    val thumb: String = ""
)

data class NasFileMeta(
    val name: String,
    val size: Long,
    val modified: String,
    val rawUrl: String,
    val sign: String = ""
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

        // 访问顺序型 LinkedHashMap 在读取时也会改顺序，因此读写都要持同一把锁。
        // 缓存键包含地址、端口、目录和用户名，切换账号时不能直接复用另一个用户的清单。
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

        private fun normUser(user: String): String = user.trim()

        private fun dirKeyPrefix(host: String, port: Int, path: String) =
            "${host.trim()}:$port:${normPath(path)}\u0000"

        private fun dirKey(host: String, port: Int, user: String, path: String) =
            "${dirKeyPrefix(host, port, path)}${normUser(user)}"

        fun getCachedDir(host: String, port: Int, path: String): List<NasFileItem>? =
            getCachedDir(host, port, "", path)

        fun getCachedDir(host: String, port: Int, user: String, path: String): List<NasFileItem>? =
            synchronized(dirCacheLock) {
                dirCache[dirKey(host, port, user, path)]
            }

        internal fun putCachedDir(host: String, port: Int, user: String, path: String, items: List<NasFileItem>) =
            synchronized(dirCacheLock) {
                dirCache[dirKey(host, port, user, path)] = items
            }

        fun invalidateDir(host: String, port: Int, path: String) {
            invalidateDir(host, port, "", path)
        }

        fun invalidateDir(host: String, port: Int, user: String, path: String) = synchronized(dirCacheLock) {
            val u = normUser(user)
            if (u.isEmpty()) {
                val prefix = dirKeyPrefix(host, port, path)
                val iter = dirCache.keys.iterator()
                while (iter.hasNext()) {
                    if (iter.next().startsWith(prefix)) iter.remove()
                }
            } else {
                dirCache.remove(dirKey(host, port, u, path))
            }
        }

        fun invalidateParentOf(host: String, port: Int, fullPath: String) {
            invalidateParentOf(host, port, "", fullPath)
        }

        fun invalidateParentOf(host: String, port: Int, user: String, fullPath: String) {
            val norm = normPath(fullPath)
            val parent = norm.substringBeforeLast("/", "").ifBlank { "/" }
            invalidateDir(host, port, user, parent)
            invalidateDir(host, port, user, norm)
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

    /** 登录命中缓存时也需更新共享请求层。缓存键包含凭据，禁止将键、请求体或响应令牌写入日志。 */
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
                if (resp.code == 429) error("当前设备已触发服务端防爆破保护（HTTP 429）")
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) error(if (!resp.isSuccessful) "网盘登录失败: HTTP ${resp.code}" else "OpenList 登录无响应")
                val j = runCatching { JSONObject(raw) }.getOrElse { error("网盘登录响应异常 (HTTP ${resp.code})") }
                if (j.optInt("code") != 200) error("网盘登录失败: ${j.optString("message", "请检查账号密码")}")
                val tok = j.getJSONObject("data").getString("token")
                tokenCache[key] = tok
                SharedHttpPool.setNasAuthToken(tok)
                tok
            }
        }

    /**
     * JSON 接口有两层状态：HTTP 是传输结果，响应体 code 是 OpenList 业务结果。
     * 429 立即停止；首次 HTTP 或业务 401 才强制刷新令牌并重试一次，不进行无限登录。
     * 空响应或解析失败按缺少业务码处理；HTTP 出错且无有效业务码时报告 HTTP 状态，
     * 其余情况按业务码判定，只有 code == 200 才交回 JSON。此重试分支不用于流式 PUT。
     */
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
                if (resp.code == 429) error("当前设备已触发服务端防爆破保护（HTTP 429）")
                val raw = resp.body?.string().orEmpty()
                val j = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                val code = j.optInt("code")
                if ((resp.code == 401 || code == 401) && attempt == 0) return@use
                if (!resp.isSuccessful && code == 0) error("$defaultErr (HTTP ${resp.code})")
                if (code != 200) error(j.optString("message", defaultErr))
                return@withContext j
            }
        }
        error(defaultErr)
    }

    /** 这里实际请求服务器，成功后更新缓存。先展示旧快照、再按请求序号提交新列表由文件页负责。 */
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
            putCachedDir(host, port, user, path, sorted)
            sorted
        }
    }

    suspend fun getFileItemMeta(
        host: String,
        port: Int,
        user: String,
        pass: String,
        fullPath: String
    ): Result<NasFileItem> = withContext(Dispatchers.IO) {
        runCatching {
            val norm = normPath(fullPath)
            val payload = JSONObject().put("path", norm).put("password", "")
            val j = authedPostJson(host, port, user, pass, "/api/fs/get", payload, "获取文件信息失败")
            val o = j.optJSONObject("data") ?: error("文件信息为空")
            NasFileItem(
                name = o.optString("name").ifBlank { norm.substringAfterLast('/').ifBlank { "/" } },
                size = o.optLong("size", 0L),
                isDir = o.optBoolean("is_dir", false),
                modified = o.optString("modified", ""),
                sign = o.optString("sign", ""),
                thumb = o.optString("thumb", "")
            )
        }
    }

    suspend fun mkdir(host: String, port: Int, user: String, pass: String, fullPath: String): Result<Unit> =
        runCatching {
            authedPostJson(host, port, user, pass, "/api/fs/mkdir", JSONObject().put("path", fullPath), "新建文件夹失败")
            invalidateParentOf(host, port, user, fullPath)
        }

    suspend fun rename(host: String, port: Int, user: String, pass: String, fullPath: String, newName: String): Result<Unit> =
        runCatching {
            val payload = JSONObject().put("path", fullPath).put("name", newName)
            authedPostJson(host, port, user, pass, "/api/fs/rename", payload, "重命名失败")
            invalidateParentOf(host, port, user, fullPath)
        }

    suspend fun remove(host: String, port: Int, user: String, pass: String, dir: String, name: String): Result<Unit> =
        removeBatch(host, port, user, pass, dir, listOf(name))

    suspend fun removeBatch(host: String, port: Int, user: String, pass: String, dir: String, names: List<String>): Result<Unit> =
        runCatching {
            val arr = JSONArray().apply { names.forEach { put(it) } }
            val payload = JSONObject().put("dir", dir.ifBlank { "/" }).put("names", arr)
            authedPostJson(host, port, user, pass, "/api/fs/remove", payload, "删除失败")
            invalidateDir(host, port, user, dir)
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
        invalidateDir(host, port, user, srcDir)
        invalidateDir(host, port, user, dstDir)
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

    /**
     * 直接把系统文档 URI 的输入流写进请求体，不把整个视频或 PDF 读入内存。
     * 长度未知时向 OkHttp 报告 -1，不伪造百分比；已知长度时进度仅表示送入请求缓冲区的比例。
     * 最后一块写完并不等于服务端保存成功，调用方必须等待返回的 Result。
     */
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
                // 提供方可能只允许读取一次，且部分内容可能已抵达服务端。isOneShot=true 告知
                // OkHttp 不应自动重放已经发出的请求体；用户主动重试时必须重新获取可读输入流。
                override fun isOneShot(): Boolean = true
                override fun writeTo(sink: BufferedSink) {
                    val input: InputStream = context.contentResolver.openInputStream(uri) ?: error("无法读取本地文件")
                    // 仅负责关闭自己打开的流；64 KiB 缓冲区反复使用，网络 sink 由 OkHttp 管理。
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
                if (resp.code == 429) error("当前设备已触发服务端防爆破保护（HTTP 429）")
                val raw = resp.body?.string().orEmpty()
                val j = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                // 不把 HTTP 2xx 当成业务成功；未返回 code=200 时不使目录缓存失效，也不在这里重传。
                if (!resp.isSuccessful && j.optInt("code") == 0) error("上传失败 (HTTP ${resp.code})")
                if (j.optInt("code") != 200) error(j.optString("message", "上传失败"))
                invalidateDir(host, port, user, remoteDir)
                onProgress(1f)
            }
        }
    }

    /**
     * A01: 在远端目录严格新建文件（先刷新目录校验大小写不敏感同名冲突，重名绝不覆盖）。
     */
    suspend fun createNewFileIfAbsent(
        host: String,
        port: Int,
        user: String,
        pass: String,
        remoteDir: String,
        fileName: String,
        initialBytes: ByteArray = ByteArray(0)
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanDir = if (remoteDir.isBlank() || remoteDir == "/") "/" else remoteDir.trimEnd('/')
            val existing = listDir(host, port, user, pass, cleanDir, refresh = true).getOrThrow()
            if (existing.any { it.name.equals(fileName, ignoreCase = true) }) {
                throw IllegalStateException("同名项目已存在：$fileName")
            }
            val tok = ensureToken(host, port, user, pass)
            val targetPath = if (cleanDir == "/") "/$fileName" else "$cleanDir/$fileName"
            val encodedPath = URLEncoder.encode(targetPath, "UTF-8").replace("+", "%20")
            val body = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength(): Long = initialBytes.size.toLong()
                override fun writeTo(sink: BufferedSink) {
                    if (initialBytes.isNotEmpty()) sink.write(initialBytes)
                }
            }
            val req = Request.Builder()
                .url("${baseUrl(host, port)}/api/fs/put")
                .header("Authorization", tok)
                .header("File-Path", encodedPath)
                .header("As-Task", "false")
                .put(body)
                .build()
            sharedHttp.newCall(req).execute().use { resp ->
                if (resp.code == 429) error("当前设备已触发服务端防爆破保护（HTTP 429）")
                val raw = resp.body?.string().orEmpty()
                val j = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                if (!resp.isSuccessful && j.optInt("code") == 0) error("创建文件失败 (HTTP ${resp.code})")
                if (j.optInt("code") != 200) error(j.optString("message", "创建文件失败"))
                invalidateDir(host, port, user, cleanDir)
            }
            targetPath
        }
    }

    /** 保留网关地址和已编码的签名参数。返回值可能包含临时授权信息，不应用于日志或错误提示。 */
    private fun resolveSafeDownloadUrl(host: String, port: Int, fullPath: String, rawUrl: String): String {
        val raw = rawUrl.trim()
        val fallback = "${baseUrl(host, port)}/d${encodePathSegments(fullPath)}"
        if (raw.isBlank()) return fallback
        // 当 OpenList 绑定在 127.0.0.1 / 内网端口并经由 Rust TLS 网关 /nas/* 反代时，
        // 其返回的 raw_url 会指向 http://127.0.0.1:5244/d/...，必须重写回当前加密基址。
        // 注意：使用 OkHttp toHttpUrlOrNull() 而非 java.net.URI，完美兼容含空格/方括号/中文的文件名。
        val parsed = raw.toHttpUrlOrNull()
            ?: throw SecurityException("已拦截非法或非 HTTP(S) 下载链接")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw SecurityException("已拦截非网络协议下载链接: ${parsed.scheme}")
        }
        val h = parsed.host.lowercase()
        val encPath = parsed.encodedPath
        val isLoopbackOrSelfNas = h == "127.0.0.1" || h == "localhost" || h == "0.0.0.0" || h == "::1" ||
            (parsed.port == port && (encPath.startsWith("/d/") || encPath.startsWith("/p/")))
        if (isLoopbackOrSelfNas && encPath.isNotBlank()) {
            val encQuery = parsed.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            return "${baseUrl(host, port)}$encPath$encQuery"
        }
        return parsed.toString()
    }

    suspend fun getFileMeta(host: String, port: Int, user: String, pass: String, fullPath: String): Result<NasFileMeta> =
        runCatching {
            val payload = JSONObject().put("path", fullPath).put("password", "")
            val j = authedPostJson(host, port, user, pass, "/api/fs/get", payload, "获取下载链接失败")
            val data = j.getJSONObject("data")
            val rawUrl = resolveSafeDownloadUrl(host, port, fullPath, data.optString("raw_url"))
            NasFileMeta(
                name = data.optString("name", fullPath.substringAfterLast('/')),
                size = data.optLong("size", -1L),
                modified = data.optString("modified", ""),
                rawUrl = rawUrl,
                sign = data.optString("sign", "")
            )
        }

    suspend fun getDownloadUrl(host: String, port: Int, user: String, pass: String, fullPath: String): Result<String> =
        getFileMeta(host, port, user, pass, fullPath).map { it.rawUrl }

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
