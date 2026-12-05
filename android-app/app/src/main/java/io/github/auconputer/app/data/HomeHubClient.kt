package io.github.auconputer.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class BatteryStatus(
    val capacity: Int = 0,
    val tempC: Double = 0.0,
    val status: String = "Unknown",
    val currentNow: Int = 0,
    val guardAction: String = "unknown",
    val minCap: Int = 45,
    val maxCap: Int = 60
)

data class StorageStatus(
    val path: String = "/storage/emulated/0/NAS",
    val totalGb: Double = 0.0,
    val usedGb: Double = 0.0,
    val freeGb: Double = 0.0,
    val percent: Double = 0.0
)

data class ServicesStatus(
    val wolSshd8022: Boolean = false,
    val sftpSshd8023: Boolean = false,
    val openlist5244: Boolean = false,
    val homeHub5245: Boolean = false
)

data class TerminalStatus(
    val pcIp: String = "",
    val pcState: String = "OFFLINE",
    val pingOk: Boolean = false,
    val pingMs: Double? = null,
    val sshReady: Boolean = false,
    val battery: BatteryStatus = BatteryStatus(),
    val storage: StorageStatus = StorageStatus(),
    val services: ServicesStatus = ServicesStatus(),
    val timestamp: Long = 0L
)

data class PowerStageEvent(
    val stage: String,
    val seconds: String,
    val extra: String
)

data class OfflineTaskItem(
    val id: String,
    val url: String,
    val name: String,
    val targetDir: String,
    val status: String,
    val progress: Float,
    val downloaded: Long,
    val total: Long,
    val speedBps: Long,
    val error: String,
    val engine: String
)

data class OfflineTaskListResult(
    val aria2Available: Boolean,
    val tasks: List<OfflineTaskItem>
)

data class GlobalSearchItem(
    val name: String,
    val dir: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: String
)

data class CategoryStat(
    val count: Int = 0,
    val size: Long = 0L
)

data class ExtCount(
    val ext: String,
    val count: Int
)

data class PathStatsResult(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val totalSize: Long,
    val fileCount: Int,
    val dirCount: Int,
    val modified: String,
    val image: CategoryStat,
    val video: CategoryStat,
    val audio: CategoryStat,
    val doc: CategoryStat,
    val archive: CategoryStat,
    val other: CategoryStat,
    val topExts: List<ExtCount>
)

class HomeHubClient {
    private val statusHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val streamHttp = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    suspend fun fetchStatus(host: String, port: Int, token: String): Result<TerminalStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "http://$host:$port/api/status"
                val req = Request.Builder().url(url).apply {
                    if (token.isNotBlank()) header("X-Hub-Token", token)
                }.build()

                statusHttp.newCall(req).execute().use { resp ->
                    if (resp.code == 401) error("控制令牌 (Hub Token) 校验失败，请在设置中核对")
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body?.string() ?: error("空响应")
                    parseStatus(JSONObject(body))
                }
            }
        }

    suspend fun streamPowerAction(
        host: String,
        port: Int,
        token: String,
        action: String,
        onEvent: (PowerStageEvent) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedTok = URLEncoder.encode(token, "UTF-8")
            val url = buildString {
                append("http://$host:$port/api/stream?action=$action")
                if (token.isNotBlank()) append("&token=$encodedTok")
            }
            val req = Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()

            streamHttp.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("控制令牌 (Hub Token) 校验失败")
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val stream = resp.body?.byteStream() ?: error("无事件流")
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload == "DONE") break
                        if (payload.startsWith("STAGE:")) {
                            val parts = payload.split("|")
                            onEvent(
                                PowerStageEvent(
                                    stage = parts.getOrElse(0) { "" },
                                    seconds = parts.getOrElse(1) { "0" },
                                    extra = parts.getOrElse(2) { "" }
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val opsHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun listOfflineTasks(host: String, port: Int, token: String): Result<OfflineTaskListResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("http://$host:$port/api/nas/offline/list")
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    val arr = j.optJSONArray("tasks") ?: JSONArray()
                    val list = mutableListOf<OfflineTaskItem>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        list += OfflineTaskItem(
                            id = o.optString("id"),
                            url = o.optString("url"),
                            name = o.optString("name"),
                            targetDir = o.optString("target_dir", "/Inbox/Downloads"),
                            status = o.optString("status", "unknown"),
                            progress = o.optDouble("progress", 0.0).toFloat(),
                            downloaded = o.optLong("downloaded", 0L),
                            total = o.optLong("total", 0L),
                            speedBps = o.optLong("speed_bps", 0L),
                            error = o.optString("error", ""),
                            engine = o.optString("engine", "http")
                        )
                    }
                    OfflineTaskListResult(j.optBoolean("aria2_available", false), list)
                }
            }
        }

    suspend fun addOfflineTask(
        host: String,
        port: Int,
        token: String,
        url: String,
        targetDir: String = "/Inbox/Downloads",
        customName: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("url", url)
                put("target_dir", targetDir)
                put("name", customName)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/offline/add")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "添加离线任务失败"))
                }
            }
        }
    }

    suspend fun cancelOfflineTask(host: String, port: Int, token: String, id: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().put("id", id).toString().toRequestBody(jsonType)
                val req = Request.Builder()
                    .url("http://$host:$port/api/nas/offline/cancel")
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .post(body)
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                }
            }
        }

    suspend fun extractArchive(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        targetDir: String = ""
    ): Result<Pair<Int, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("target_dir", targetDir)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/archive/extract")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "在线解压失败"))
                }
                j.optInt("extracted_count", 0) to j.optString("target_dir", "")
            }
        }
    }

    suspend fun compressItems(
        host: String,
        port: Int,
        token: String,
        srcDir: String,
        names: List<String>,
        outputName: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray()
            names.forEach { arr.put(it) }
            val body = JSONObject().apply {
                put("dir", srcDir)
                put("names", arr)
                put("output_name", outputName)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/archive/compress")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "在线压缩失败"))
                }
                j.optString("output_path", "")
            }
        }
    }

    suspend fun searchGlobal(
        host: String,
        port: Int,
        token: String,
        query: String,
        baseDir: String = "/"
    ): Result<List<GlobalSearchItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val qEnc = URLEncoder.encode(query, "UTF-8")
            val dEnc = URLEncoder.encode(baseDir, "UTF-8")
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/search?q=$qEnc&dir=$dEnc")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "搜索失败"))
                }
                val arr = j.optJSONArray("items") ?: JSONArray()
                val out = mutableListOf<GlobalSearchItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out += GlobalSearchItem(
                        name = o.optString("name"),
                        dir = o.optString("dir", "/"),
                        path = o.optString("path", ""),
                        isDir = o.optBoolean("is_dir", false),
                        size = o.optLong("size", 0L),
                        modified = o.optString("modified", "")
                    )
                }
                out
            }
        }
    }

    suspend fun fetchPathStats(
        host: String,
        port: Int,
        token: String,
        relPath: String
    ): Result<PathStatsResult> = withContext(Dispatchers.IO) {
        runCatching {
            val pEnc = URLEncoder.encode(relPath.ifBlank { "/" }, "UTF-8")
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/stats?path=$pEnc")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "HTTP ${resp.code}"))
                }
                val cats = j.optJSONObject("categories") ?: JSONObject()
                fun cat(key: String): CategoryStat {
                    val o = cats.optJSONObject(key)
                    return CategoryStat(
                        count = o?.optInt("count", 0) ?: 0,
                        size = o?.optLong("size", 0L) ?: 0L
                    )
                }
                val extArr = j.optJSONArray("top_exts") ?: JSONArray()
                val exts = mutableListOf<ExtCount>()
                for (i in 0 until extArr.length()) {
                    val o = extArr.getJSONObject(i)
                    exts += ExtCount(o.optString("ext"), o.optInt("count", 0))
                }
                PathStatsResult(
                    path = j.optString("path", relPath),
                    name = j.optString("name", ""),
                    isDir = j.optBoolean("is_dir", true),
                    totalSize = j.optLong("total_size", 0L),
                    fileCount = j.optInt("file_count", 0),
                    dirCount = j.optInt("dir_count", 0),
                    modified = j.optString("modified", ""),
                    image = cat("image"),
                    video = cat("video"),
                    audio = cat("audio"),
                    doc = cat("doc"),
                    archive = cat("archive"),
                    other = cat("other"),
                    topExts = exts
                )
            }
        }
    }

    private fun parseStatus(j: JSONObject): TerminalStatus {
        val b = j.optJSONObject("battery")
        val s = j.optJSONObject("storage")
        val sv = j.optJSONObject("services")
        return TerminalStatus(
            pcIp = j.optString("pc_ip", ""),
            pcState = j.optString("pc_state", "OFFLINE"),
            pingOk = j.optBoolean("ping_ok", false),
            pingMs = if (j.isNull("ping_ms")) null else j.optDouble("ping_ms"),
            sshReady = j.optBoolean("ssh_ready", false),
            battery = BatteryStatus(
                capacity = b?.optInt("capacity", 0) ?: 0,
                tempC = b?.optDouble("temp_c", 0.0) ?: 0.0,
                status = b?.optString("status", "Unknown") ?: "Unknown",
                currentNow = b?.optInt("current_now", 0) ?: 0,
                guardAction = b?.optString("guard_action", "unknown") ?: "unknown",
                minCap = b?.optInt("min_cap", 45) ?: 45,
                maxCap = b?.optInt("max_cap", 60) ?: 60
            ),
            storage = StorageStatus(
                path = s?.optString("path", "/storage/emulated/0/NAS") ?: "/storage/emulated/0/NAS",
                totalGb = s?.optDouble("total_gb", 0.0) ?: 0.0,
                usedGb = s?.optDouble("used_gb", 0.0) ?: 0.0,
                freeGb = s?.optDouble("free_gb", 0.0) ?: 0.0,
                percent = s?.optDouble("percent", 0.0) ?: 0.0
            ),
            services = ServicesStatus(
                wolSshd8022 = sv?.optBoolean("wol_sshd_8022", false) ?: false,
                sftpSshd8023 = sv?.optBoolean("sftp_sshd_8023", false) ?: false,
                openlist5244 = sv?.optBoolean("openlist_5244", false) ?: false,
                homeHub5245 = sv?.optBoolean("home_hub_5245", false) ?: false
            ),
            timestamp = j.optLong("timestamp", 0L)
        )
    }
}
