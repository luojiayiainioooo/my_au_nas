package io.github.auconputer.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class NasFileItem(
    val name: String,
    val size: Long,
    val isDir: Boolean,
    val modified: String,
    val sign: String = "",
    val thumb: String = ""
)

/**
 * 原生 OpenList API 客户端（支持目录浏览、新建文件夹、重命名、删除、流式分片上传、系统下载）
 */
class OpenListClient {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedToken: String = ""
    @Volatile
    private var cachedKey: String = ""

    private fun baseUrl(host: String, port: Int) = "http://$host:$port"

    suspend fun ensureToken(host: String, port: Int, user: String, pass: String, forceRefresh: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val key = "$host:$port:$user:$pass"
            if (!forceRefresh && cachedToken.isNotBlank() && cachedKey == key) {
                return@withContext cachedToken
            }
            val body = JSONObject().apply {
                put("username", user)
                put("password", pass)
            }.toString().toRequestBody(jsonType)

            val req = Request.Builder()
                .url("${baseUrl(host, port)}/api/auth/login")
                .post(body)
                .build()

            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string() ?: error("OpenList 登录无响应")
                val j = JSONObject(text)
                if (j.optInt("code") != 200) {
                    error("网盘登录失败: ${j.optString("message", "请检查账号密码")}")
                }
                val tok = j.getJSONObject("data").getString("token")
                cachedToken = tok
                cachedKey = key
                tok
            }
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
            val tok = ensureToken(host, port, user, pass)
            val body = JSONObject().apply {
                put("path", path.ifBlank { "/" })
                put("password", "")
                put("page", 1)
                put("per_page", 0)
                put("refresh", refresh)
            }.toString().toRequestBody(jsonType)

            val req = Request.Builder()
                .url("${baseUrl(host, port)}/api/fs/list")
                .header("Authorization", tok)
                .post(body)
                .build()

            http.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: error("空响应"))
                if (j.optInt("code") == 401) {
                    ensureToken(host, port, user, pass, forceRefresh = true)
                    error("登录态已刷新，请重试")
                }
                if (j.optInt("code") != 200) error(j.optString("message", "列目录失败"))
                val arr = j.optJSONObject("data")?.optJSONArray("content") ?: JSONArray()
                val items = mutableListOf<NasFileItem>()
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
                items.sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenBy { it.name.lowercase() })
            }
        }
    }

    suspend fun mkdir(host: String, port: Int, user: String, pass: String, fullPath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tok = ensureToken(host, port, user, pass)
                val body = JSONObject().put("path", fullPath).toString().toRequestBody(jsonType)
                val req = Request.Builder()
                    .url("${baseUrl(host, port)}/api/fs/mkdir")
                    .header("Authorization", tok)
                    .post(body)
                    .build()
                http.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (j.optInt("code") != 200) error(j.optString("message", "新建文件夹失败"))
                }
            }
        }

    suspend fun rename(host: String, port: Int, user: String, pass: String, fullPath: String, newName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tok = ensureToken(host, port, user, pass)
                val body = JSONObject().apply {
                    put("path", fullPath)
                    put("name", newName)
                }.toString().toRequestBody(jsonType)
                val req = Request.Builder()
                    .url("${baseUrl(host, port)}/api/fs/rename")
                    .header("Authorization", tok)
                    .post(body)
                    .build()
                http.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (j.optInt("code") != 200) error(j.optString("message", "重命名失败"))
                }
            }
        }

    suspend fun remove(host: String, port: Int, user: String, pass: String, dir: String, name: String): Result<Unit> =
        removeBatch(host, port, user, pass, dir, listOf(name))

    suspend fun removeBatch(host: String, port: Int, user: String, pass: String, dir: String, names: List<String>): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tok = ensureToken(host, port, user, pass)
                val arr = JSONArray()
                names.forEach { arr.put(it) }
                val body = JSONObject().apply {
                    put("dir", dir.ifBlank { "/" })
                    put("names", arr)
                }.toString().toRequestBody(jsonType)
                val req = Request.Builder()
                    .url("${baseUrl(host, port)}/api/fs/remove")
                    .header("Authorization", tok)
                    .post(body)
                    .build()
                http.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (j.optInt("code") != 200) error(j.optString("message", "删除失败"))
                }
            }
        }

    suspend fun move(
        host: String,
        port: Int,
        user: String,
        pass: String,
        srcDir: String,
        dstDir: String,
        names: List<String>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tok = ensureToken(host, port, user, pass)
            val arr = JSONArray()
            names.forEach { arr.put(it) }
            val body = JSONObject().apply {
                put("src_dir", srcDir.ifBlank { "/" })
                put("dst_dir", dstDir.ifBlank { "/" })
                put("names", arr)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("${baseUrl(host, port)}/api/fs/move")
                .header("Authorization", tok)
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (j.optInt("code") != 200) error(j.optString("message", "移动文件失败"))
            }
        }
    }

    suspend fun copy(
        host: String,
        port: Int,
        user: String,
        pass: String,
        srcDir: String,
        dstDir: String,
        names: List<String>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tok = ensureToken(host, port, user, pass)
            val arr = JSONArray()
            names.forEach { arr.put(it) }
            val body = JSONObject().apply {
                put("src_dir", srcDir.ifBlank { "/" })
                put("dst_dir", dstDir.ifBlank { "/" })
                put("names", arr)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("${baseUrl(host, port)}/api/fs/copy")
                .header("Authorization", tok)
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (j.optInt("code") != 200) error(j.optString("message", "复制文件失败"))
            }
        }
    }

    /**
     * 拉取文件到应用私有分享缓存目录，供 FileProvider 转发给其他 App
     */
    suspend fun downloadToShareCache(
        context: Context,
        host: String,
        port: Int,
        user: String,
        pass: String,
        fullPath: String,
        fileName: String,
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val rawUrl = getDownloadUrl(host, port, user, pass, fullPath).getOrThrow()
            val tok = ensureToken(host, port, user, pass)
            val req = Request.Builder().url(rawUrl).header("Authorization", tok).build()
            val cacheDir = File(context.cacheDir, "share_cache").apply { mkdirs() }
            // 清理超过 2 小时的旧分享缓存，避免占空间
            val expireBefore = System.currentTimeMillis() - 2 * 3600 * 1000L
            cacheDir.listFiles()?.forEach { if (it.lastModified() < expireBefore) it.delete() }
            val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val target = File(cacheDir, safeName)

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("拉取文件失败 HTTP ${resp.code}")
                val body = resp.body ?: error("空文件流")
                val total = body.contentLength()
                target.outputStream().use { out ->
                    body.byteStream().use { input ->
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
                    val input: InputStream = context.contentResolver.openInputStream(uri)
                        ?: error("无法读取本地文件")
                    input.use { stream ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            sink.write(buf, 0, read)
                            sent += read
                            if (totalBytes > 0) {
                                onProgress((sent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            }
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

            http.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (j.optInt("code") != 200) error(j.optString("message", "上传失败"))
                onProgress(1f)
            }
        }
    }

    suspend fun getDownloadUrl(host: String, port: Int, user: String, pass: String, fullPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tok = ensureToken(host, port, user, pass)
                val body = JSONObject().apply {
                    put("path", fullPath)
                    put("password", "")
                }.toString().toRequestBody(jsonType)
                val req = Request.Builder()
                    .url("${baseUrl(host, port)}/api/fs/get")
                    .header("Authorization", tok)
                    .post(body)
                    .build()
                http.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (j.optInt("code") != 200) error(j.optString("message", "获取下载链接失败"))
                    j.getJSONObject("data").optString("raw_url").ifBlank {
                        val enc = fullPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                        "${baseUrl(host, port)}/d$enc"
                    }
                }
            }
        }

    /**
     * 流式下载到系统公共 Download/my_au_conputer 目录（适配 Android 12–17 MediaStore 无需危险存储权限）
     */
    suspend fun downloadToDownloads(
        context: Context,
        host: String,
        port: Int,
        user: String,
        pass: String,
        fullPath: String,
        fileName: String,
        onProgress: (Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawUrl = getDownloadUrl(host, port, user, pass, fullPath).getOrThrow()
            val tok = ensureToken(host, port, user, pass)
            val req = Request.Builder().url(rawUrl).header("Authorization", tok).build()

            http.newCall(req).execute().use { resp ->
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
                        body.byteStream().use { input ->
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
}
