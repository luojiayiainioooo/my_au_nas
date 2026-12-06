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
    val tasks: List<OfflineTaskItem>,
    val ytdlpAvailable: Boolean = false
)

data class SuiteServiceItem(
    val id: String,
    val name: String,
    val desc: String,
    val port: Int,
    val webPort: Int,
    val installed: Boolean,
    val enabled: Boolean,
    val running: Boolean,
    val rssMb: Double
)

data class SuiteStatusResult(
    val ytdlpAvailable: Boolean = false,
    val totalRssMb: Double = 0.0,
    val musicDir: String = "/Music",
    val items: List<SuiteServiceItem> = emptyList()
)

data class RemoteBleDevice(
    val address: String,
    val name: String,
    val rssi: Int = -60,
    val isLedLikely: Boolean = false
)

data class RemoteBleState(
    val ok: Boolean = false,
    val running: Boolean = false,
    val boundAddress: String = "",
    val boundName: String = "",
    val lastResult: String = "",
    val scanning: Boolean = false,
    val discovered: List<RemoteBleDevice> = emptyList(),
    val error: String = ""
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

data class AiToolLog(
    val name: String,
    val ok: Boolean,
    val detail: String
)

data class AiMessageItem(
    val id: Int,
    val ts: Long,
    val source: String,
    val role: String,
    val content: String,
    val tools: List<AiToolLog> = emptyList(),
    val audioUrl: String = "",
    val engine: String = ""
)

data class AiChatResult(
    val id: Int,
    val userText: String,
    val reply: String,
    val tools: List<AiToolLog>,
    val audioUrl: String,
    val voiceEngine: String,
    val elapsedMs: Int,
    val pcVoiceOnline: Boolean = true
)

data class BatteryPolicyResult(
    val rootSupported: Boolean = false,
    val hasRoot: Boolean = false,
    val chargeNode: String = "",
    val enabled: Boolean = true,
    val minCap: Int = 45,
    val maxCap: Int = 60,
    val maxTempC: Double = 41.0,
    val liveCapacity: Int = -1,
    val liveTempC: Double = 0.0,
    val chargingEnabled: Boolean = true,
    val guardAction: String = ""
)

data class AiStatusResult(
    val baseUrl: String,
    val apiKeyMasked: String,
    val model: String,
    val reasoningEffort: String,
    val fastChatBaseUrl: String = "",
    val fastChatApiKeyMasked: String = "",
    val fastChatModel: String = "",
    val disableThinking: Boolean = false,
    val wsAsrUrl: String = "",
    val wakeWord: String,
    val voiceOnline: Boolean,
    val voiceMode: String,
    val gpuName: String,
    val vramUsedMb: Int,
    val vramTotalMb: Int,
    val avoidGpu: Boolean,
    val bleDirectReady: Boolean,
    val wakeTemplateCount: Int = 0,
    val xasrWsReady: Boolean = false,
    val ttsStreamReady: Boolean = false,
    val speakerLockActive: Boolean = false,
    val memoryCount: Int = 0
)

data class AsrVerifyResult(
    val ok: Boolean,
    val text: String,
    val speakerOk: Boolean,
    val speakerScore: Double
)

data class WakeCheckResult(
    val matched: Boolean,
    val mode: String,
    val score: Double,
    val text: String,
    val command: String,
    val enrolledCount: Int
)

data class AiBenchItem(
    val model: String,
    val ok: Boolean,
    val ms: Int,
    val error: String = ""
)

data class ArchiveProgressResult(
    val active: Boolean = false,
    val op: String = "",
    val currentFile: String = "",
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val percent: Double = 0.0,
    val speedMbps: Double = 0.0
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
                    OfflineTaskListResult(
                        aria2Available = j.optBoolean("aria2_available", false),
                        tasks = list,
                        ytdlpAvailable = j.optBoolean("ytdlp_available", false)
                    )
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
        targetDir: String = "",
        password: String = ""
    ): Result<Pair<Int, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("target_dir", targetDir)
                if (password.isNotEmpty()) put("password", password)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/archive/extract")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    val err = j.optString("error", "在线解压失败")
                    if (j.optBoolean("need_password", false)) {
                        error("NEED_PASSWORD:$err")
                    }
                    error(err)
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
        outputName: String = "",
        password: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray()
            names.forEach { arr.put(it) }
            val body = JSONObject().apply {
                put("dir", srcDir)
                put("names", arr)
                put("output_name", outputName)
                if (password.isNotEmpty()) put("password", password)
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

    suspend fun fetchArchiveProgress(
        host: String,
        port: Int,
        token: String
    ): Result<ArchiveProgressResult> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/archive/progress")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .get()
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) error("查询进度失败")
                ArchiveProgressResult(
                    active = j.optBoolean("active", false),
                    op = j.optString("op", ""),
                    currentFile = j.optString("current_file", ""),
                    doneBytes = j.optLong("done_bytes", 0L),
                    totalBytes = j.optLong("total_bytes", 0L),
                    percent = j.optDouble("percent", 0.0),
                    speedMbps = j.optDouble("speed_mbps", 0.0)
                )
            }
        }
    }

    suspend fun fetchPrivateFolders(
        host: String,
        port: Int,
        token: String
    ): Result<Set<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/private/list")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .get()
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) error("读取隐私目录失败")
                val arr = j.optJSONArray("paths")
                val set = LinkedHashSet<String>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val p = arr.optString(i).trim()
                        if (p.isNotEmpty()) set.add(p)
                    }
                }
                set
            }
        }
    }

    suspend fun setPrivateFolder(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("password", password)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/private/lock")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "设置隐私文件夹失败"))
                }
                j.optString("path", relPath)
            }
        }
    }

    suspend fun verifyPrivateFolder(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        password: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("password", password)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/private/verify")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "隐私密码错误"))
                }
                true
            }
        }
    }

    suspend fun removePrivateFolder(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        password: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("password", password)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/private/unlock")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "取消隐私保护失败"))
                }
                true
            }
        }
    }

    suspend fun lockFolderVault(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        password: String,
        removeSource: Boolean = true
    ): Result<Pair<String, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("password", password)
                put("remove_source", removeSource)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/vault/lock")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "文件夹加密失败"))
                }
                j.optString("vault_path", "") to j.optInt("file_count", 0)
            }
        }
    }

    suspend fun unlockFolderVault(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        password: String,
        removeVault: Boolean = false
    ): Result<Pair<Int, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("path", relPath)
                put("password", password)
                put("remove_vault", removeVault)
            }.toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/vault/unlock")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "保险箱解锁失败"))
                }
                j.optInt("extracted_count", 0) to j.optString("target_dir", "")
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

    private fun parseAiTools(arr: JSONArray?): List<AiToolLog> {
        if (arr == null) return emptyList()
        val out = ArrayList<AiToolLog>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val res = o.optJSONObject("result")
            val ok = res?.optBoolean("ok", true) ?: true
            val detail = res?.optString("detail", "")
                ?.ifBlank { res.optString("channel", "") }
                ?.ifBlank { res.optString("error", "") }
                ?: ""
            out.add(AiToolLog(name = o.optString("name", ""), ok = ok, detail = detail))
        }
        return out
    }

    suspend fun fetchAiStatus(host: String, port: Int, token: String): Result<AiStatusResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("http://$host:$port/api/ai/status").apply {
                    if (token.isNotBlank()) header("X-Hub-Token", token)
                }.build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    val cfg = j.optJSONObject("config") ?: JSONObject()
                    val ve = j.optJSONObject("voice_engine") ?: JSONObject()
                    val devs = j.optJSONArray("devices")
                    var bleReady = false
                    if (devs != null) {
                        for (i in 0 until devs.length()) {
                            val d = devs.optJSONObject(i)
                            if (d?.optString("driver") == "desk_led") {
                                bleReady = d.optBoolean("ble_direct_ready", false)
                            }
                        }
                    }
                    AiStatusResult(
                        baseUrl = cfg.optString("base_url", ""),
                        apiKeyMasked = cfg.optString("api_key", ""),
                        model = cfg.optString("model", "deepseek-v4-flash"),
                        reasoningEffort = cfg.optString("reasoning_effort", ""),
                        fastChatBaseUrl = cfg.optString("fast_chat_base_url", ""),
                        fastChatApiKeyMasked = cfg.optString("fast_chat_api_key", ""),
                        fastChatModel = cfg.optString("fast_chat_model", ""),
                        disableThinking = cfg.optBoolean("disable_thinking", false),
                        wsAsrUrl = cfg.optString("ws_asr_url", ""),
                        wakeWord = cfg.optString("wake_word", "流萤流萤"),
                        voiceOnline = ve.optBoolean("online", false),
                        voiceMode = ve.optString("mode", "pc_offline"),
                        gpuName = ve.optString("gpu_name", ""),
                        vramUsedMb = ve.optInt("vram_used_mb", 0),
                        vramTotalMb = ve.optInt("vram_total_mb", 0),
                        avoidGpu = ve.optBoolean("avoid_gpu", false),
                        bleDirectReady = bleReady,
                        wakeTemplateCount = ve.optJSONObject("wake_templates")?.optInt("count", 0) ?: 0,
                        xasrWsReady = ve.optBoolean("xasr_ws_ready", false),
                        ttsStreamReady = ve.optBoolean("tts_stream_ready", false),
                        speakerLockActive = ve.optBoolean("speaker_lock_active", false),
                        memoryCount = j.optInt("memory_count", 0)
                    )
                }
            }
        }

    suspend fun fetchAiModels(host: String, port: Int, token: String): Result<Pair<List<String>, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("http://$host:$port/api/ai/models").apply {
                    if (token.isNotBlank()) header("X-Hub-Token", token)
                }.build()
                streamHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    if (!j.optBoolean("ok", false)) error(j.optString("error", "拉取模型失败"))
                    val arr = j.optJSONArray("models") ?: JSONArray()
                    val list = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) list.add(arr.optString(i))
                    list to j.optString("current", "")
                }
            }
        }

    suspend fun saveAiConfig(
        host: String,
        port: Int,
        token: String,
        baseUrl: String? = null,
        apiKey: String? = null,
        model: String? = null,
        reasoningEffort: String? = null,
        fastChatBaseUrl: String? = null,
        fastChatApiKey: String? = null,
        fastChatModel: String? = null,
        disableThinking: Boolean? = null,
        wakeWord: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val j = JSONObject()
            if (baseUrl != null) j.put("base_url", baseUrl.trim())
            if (apiKey != null) j.put("api_key", apiKey.trim())
            if (model != null) j.put("model", model.trim())
            if (reasoningEffort != null) j.put("reasoning_effort", reasoningEffort.trim())
            if (fastChatBaseUrl != null) j.put("fast_chat_base_url", fastChatBaseUrl.trim())
            if (fastChatApiKey != null) j.put("fast_chat_api_key", fastChatApiKey.trim())
            if (fastChatModel != null) j.put("fast_chat_model", fastChatModel.trim())
            if (disableThinking != null) j.put("disable_thinking", disableThinking)
            if (wakeWord != null) j.put("wake_word", wakeWord.trim())
            val body = j.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/config")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
            }
        }
    }

    suspend fun triggerWakeJump(host: String, port: Int, token: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/ui/wake_jump")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    j.optString("saved_pkg", "")
                }
            }
        }

    suspend fun triggerReturnPrev(host: String, port: Int, token: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/ui/return_prev")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    j.optBoolean("returned", false)
                }
            }
        }

    /**
     * 命中唤醒词瞬间静默通知中枢尝试预热 PC 流萤原声引擎（PC 关机时秒速无感跳过）
     */
    suspend fun triggerPcWarmup(host: String, port: Int, token: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/warmup_pc")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp -> resp.isSuccessful }
            }
        }

    suspend fun benchmarkAiModels(host: String, port: Int, token: String): Result<List<AiBenchItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/bench")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                streamHttp.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    val arr = j.optJSONArray("results") ?: JSONArray()
                    val out = ArrayList<AiBenchItem>(arr.length())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        out.add(
                            AiBenchItem(
                                model = o.optString("model", ""),
                                ok = o.optBoolean("ok", false),
                                ms = o.optInt("ms", 0),
                                error = o.optString("error", "")
                            )
                        )
                    }
                    out
                }
            }
        }

    suspend fun synthesizeMessageAudio(host: String, port: Int, token: String, msgId: Int): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().put("id", msgId).toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/tts_msg")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                streamHttp.newCall(req).execute().use { resp ->
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    j.optString("audio_url", "")
                }
            }
        }

    suspend fun saveAiModel(host: String, port: Int, token: String, model: String): Result<Unit> =
        saveAiConfig(host, port, token, model = model)

    suspend fun fetchAiHistory(host: String, port: Int, token: String, limit: Int = 50): Result<List<AiMessageItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("http://$host:$port/api/ai/history?limit=$limit").apply {
                    if (token.isNotBlank()) header("X-Hub-Token", token)
                }.build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    val arr = j.optJSONArray("items") ?: JSONArray()
                    val out = ArrayList<AiMessageItem>(arr.length())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        out.add(
                            AiMessageItem(
                                id = o.optInt("id", i),
                                ts = o.optLong("ts", 0L),
                                source = o.optString("source", "k80u"),
                                role = o.optString("role", "assistant"),
                                content = o.optString("content", ""),
                                tools = parseAiTools(o.optJSONArray("tools")),
                                audioUrl = o.optString("audio_url", ""),
                                engine = o.optString("engine", "")
                            )
                        )
                    }
                    out
                }
            }
        }

    suspend fun clearAiHistory(host: String, port: Int, token: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/clear")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                }
            }
        }

    suspend fun checkPersonalWake(
        host: String,
        port: Int,
        token: String,
        wavBytes: ByteArray
    ): Result<WakeCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP)
            val body = JSONObject()
                .put("audio_b64", b64)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/wake/check")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                WakeCheckResult(
                    matched = j.optBoolean("matched", false),
                    mode = j.optString("mode", ""),
                    score = j.optDouble("score", 0.0),
                    text = j.optString("text", "").trim(),
                    command = j.optString("command", "").trim(),
                    enrolledCount = j.optInt("enrolled_count", 0)
                )
            }
        }
    }

    suspend fun enrollPersonalWake(
        host: String,
        port: Int,
        token: String,
        wavBytes: ByteArray
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP)
            val body = JSONObject()
                .put("audio_b64", b64)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/wake/enroll")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!j.optBoolean("ok", false)) error(j.optString("error", "录入失败"))
                j.optInt("count", 0)
            }
        }
    }

    suspend fun clearPersonalWake(host: String, port: Int, token: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("http://$host:$port/api/ai/wake/clear")
                    .post(body)
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                }
            }
        }

    suspend fun transcribeWithOwnerLock(
        host: String,
        port: Int,
        token: String,
        wavBytes: ByteArray
    ): Result<AsrVerifyResult> = withContext(Dispatchers.IO) {
        runCatching {
            val b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP)
            val body = JSONObject()
                .put("audio_b64", b64)
                .put("verify_owner", true)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/asr")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            streamHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                AsrVerifyResult(
                    ok = j.optBoolean("ok", false),
                    text = j.optString("text", "").trim(),
                    speakerOk = j.optBoolean("speaker_ok", true),
                    speakerScore = j.optDouble("speaker_score", 1.0)
                )
            }
        }
    }

    suspend fun transcribeWakeClip(
        host: String,
        port: Int,
        token: String,
        wavBytes: ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP)
            val body = JSONObject()
                .put("audio_b64", b64)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/asr")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                j.optString("text", "").trim()
            }
        }
    }

    suspend fun sendAiVoiceChat(
        host: String,
        port: Int,
        token: String,
        wavBytes: ByteArray,
        source: String = "k80u",
        wantAudio: Boolean = true,
        asyncAudio: Boolean = true
    ): Result<AiChatResult> = withContext(Dispatchers.IO) {
        runCatching {
            val b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP)
            val body = JSONObject()
                .put("audio_b64", b64)
                .put("source", source)
                .put("want_audio", wantAudio)
                .put("async_audio", asyncAudio)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/chat")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            streamHttp.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val j = JSONObject(raw)
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "HTTP ${resp.code}"))
                }
                AiChatResult(
                    id = j.optInt("id", 0),
                    userText = j.optString("user_text", ""),
                    reply = j.optString("reply", ""),
                    tools = parseAiTools(j.optJSONArray("tools")),
                    audioUrl = j.optString("audio_url", ""),
                    voiceEngine = j.optString("voice_engine", ""),
                    elapsedMs = j.optInt("elapsed_ms", 0)
                )
            }
        }
    }

    suspend fun sendAiChat(
        host: String,
        port: Int,
        token: String,
        text: String,
        source: String = "k80u",
        wantAudio: Boolean = true,
        asyncAudio: Boolean = true
    ): Result<AiChatResult> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("text", text)
                .put("source", source)
                .put("want_audio", wantAudio)
                .put("async_audio", asyncAudio)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/ai/chat")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            streamHttp.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val j = JSONObject(raw)
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "HTTP ${resp.code}"))
                }
                AiChatResult(
                    id = j.optInt("id", 0),
                    userText = j.optString("user_text", text),
                    reply = j.optString("reply", ""),
                    tools = parseAiTools(j.optJSONArray("tools")),
                    audioUrl = j.optString("audio_url", ""),
                    voiceEngine = j.optString("voice_engine", ""),
                    elapsedMs = j.optInt("elapsed_ms", 0),
                    pcVoiceOnline = j.optBoolean("pc_voice_online", true)
                )
            }
        }
    }

    suspend fun fetchBatteryPolicy(
        host: String,
        port: Int,
        token: String
    ): Result<BatteryPolicyResult> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("http://$host:$port/api/hub/battery_policy")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val j = JSONObject(resp.body?.string() ?: "{}")
                parseBatteryPolicy(j)
            }
        }
    }

    suspend fun saveBatteryPolicy(
        host: String,
        port: Int,
        token: String,
        enabled: Boolean,
        minCap: Int,
        maxCap: Int,
        maxTempC: Double = 41.0
    ): Result<BatteryPolicyResult> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("enabled", enabled)
                .put("min_cap", minCap)
                .put("max_cap", maxCap)
                .put("max_temp_c", maxTempC)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("http://$host:$port/api/hub/battery_policy")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val j = JSONObject(raw)
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "HTTP ${resp.code}"))
                }
                parseBatteryPolicy(j)
            }
        }
    }

    suspend fun fetchSuiteStatus(host: String, port: Int, token: String): Result<SuiteStatusResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("http://$host:$port/api/suite/status")
                    .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                    .build()
                statusHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val j = JSONObject(resp.body?.string() ?: "{}")
                    val arr = j.optJSONArray("items") ?: JSONArray()
                    val list = mutableListOf<SuiteServiceItem>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        list += SuiteServiceItem(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            desc = o.optString("desc"),
                            port = o.optInt("port", 0),
                            webPort = o.optInt("web_port", 0),
                            installed = o.optBoolean("installed", false),
                            enabled = o.optBoolean("enabled", false),
                            running = o.optBoolean("running", false),
                            rssMb = o.optDouble("rss_mb", 0.0)
                        )
                    }
                    SuiteStatusResult(
                        ytdlpAvailable = j.optBoolean("ytdlp_available", false),
                        totalRssMb = j.optDouble("total_rss_mb", 0.0),
                        musicDir = j.optString("music_dir", "/Music"),
                        items = list
                    )
                }
            }
        }

    suspend fun toggleSuiteService(
        host: String,
        port: Int,
        token: String,
        serviceId: String,
        enabled: Boolean
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("id", serviceId)
                .put("enabled", enabled)
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("http://$host:$port/api/suite/toggle")
                .post(body)
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "HTTP ${resp.code}"))
                }
                j.optBoolean("running", enabled)
            }
        }
    }

    suspend fun fetchBleState(
        host: String,
        port: Int,
        token: String
    ): Result<RemoteBleState> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://$host:$port/api/ble/state")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .get()
                .build()
            statusHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful) error(j.optString("error", "HTTP ${resp.code}"))
                val arr = j.optJSONArray("discovered")
                val list = ArrayList<RemoteBleDevice>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        list.add(
                            RemoteBleDevice(
                                address = item.optString("address", ""),
                                name = item.optString("name", ""),
                                rssi = item.optInt("rssi", -60),
                                isLedLikely = item.optBoolean("is_led_likely", false)
                            )
                        )
                    }
                }
                RemoteBleState(
                    ok = j.optBoolean("ok", false),
                    running = j.optBoolean("running", false),
                    boundAddress = j.optString("bound_address", ""),
                    boundName = j.optString("bound_name", ""),
                    lastResult = j.optString("last_result", ""),
                    scanning = j.optBoolean("scanning", false),
                    discovered = list,
                    error = j.optString("error", "")
                )
            }
        }
    }

    suspend fun scanBleDevices(
        host: String,
        port: Int,
        token: String,
        timeoutMs: Long = 3500L
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("timeout_ms", timeoutMs)
                .toString()
                .toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/ble/scan")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "触发服务端蓝牙扫描失败"))
                }
                true
            }
        }
    }

    suspend fun bindBleDevice(
        host: String,
        port: Int,
        token: String,
        address: String,
        name: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("address", address)
                .put("name", name)
                .toString()
                .toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/ble/bind")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "绑定蓝牙设备失败"))
                }
                true
            }
        }
    }

    suspend fun controlBleLight(
        host: String,
        port: Int,
        token: String,
        power: Boolean? = null,
        rgb: Triple<Int, Int, Int>? = null,
        brightness: Int? = null,
        modeCode: Int? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                if (power != null) put("power", power)
                if (brightness != null) put("brightness", brightness)
                if (modeCode != null) put("mode_code", modeCode)
                if (rgb != null) {
                    put("rgb", JSONArray().put(rgb.first).put(rgb.second).put(rgb.third))
                }
            }
            val req = Request.Builder()
                .url("http://$host:$port/api/ble/ctrl")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                val j = JSONObject(resp.body?.string() ?: "{}")
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    error(j.optString("error", "服务端控灯失败"))
                }
                j.optString("detail", "已下发灯光指令")
            }
        }
    }

    suspend fun warmupDirThumbs(
        host: String,
        port: Int,
        token: String,
        relDir: String
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("path", relDir).toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("http://$host:$port/api/nas/thumb/warmup")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body)
                .build()
            statusHttp.newCall(req).execute().close()
        }
    }

    private fun parseBatteryPolicy(j: JSONObject): BatteryPolicyResult {
        val pol = j.optJSONObject("policy")
        val live = j.optJSONObject("live_battery")
        return BatteryPolicyResult(
            rootSupported = j.optBoolean("root_supported", false),
            hasRoot = j.optBoolean("has_root", false),
            chargeNode = j.optString("charge_node", ""),
            enabled = pol?.optBoolean("enabled", true) ?: true,
            minCap = pol?.optInt("min_cap", 45) ?: 45,
            maxCap = pol?.optInt("max_cap", 60) ?: 60,
            maxTempC = pol?.optDouble("max_temp_c", 41.0) ?: 41.0,
            liveCapacity = live?.optInt("capacity", -1) ?: -1,
            liveTempC = live?.optDouble("temp_c", 0.0) ?: 0.0,
            chargingEnabled = (live?.optInt("charging_enabled", 1) ?: 1) == 1,
            guardAction = live?.optString("guard_action", "") ?: ""
        )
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
