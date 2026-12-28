package io.github.auconputer.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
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

data class BatteryStatus(
    val capacity: Int = 0,
    val tempC: Double = 0.0,
    val status: String = "Unknown",
    val currentNow: Int = 0,
    val guardAction: String = "unknown",
    val minCap: Int = 45,
    val maxCap: Int = 60,
    /** v6.0 服务端新增：停充掉电异常标识（如 "stalled"），空串表示正常 */
    val chargeAnomaly: String = "",
    /** 异常已持续分钟数（配合 chargeAnomaly 展示「请重插线」） */
    val stalledMinutes: Int = 0
)

data class StorageStatus(
    val path: String = "/storage/emulated/0/NAS",
    val totalGb: Double = 0.0,
    val usedGb: Double = 0.0,
    val freeGb: Double = 0.0,
    val percent: Double = 0.0
)

data class AiAssistantEvent(
    val id: String,
    val source: String,
    val kind: String,
    val title: String,
    val summary: String,
    val detail: String = "",
    val project: String = "",
    val createdAtMs: Long = 0L,
    val acked: Boolean = false,
    val decision: String = ""
) {
    val isApproval: Boolean get() = kind == "approval" || kind == "error"
    val sourceLabel: String
        get() = when (source.lowercase()) {
            "codex" -> "Codex"
            "antigravity" -> "Antigravity"
            "claude_code" -> "Claude Code"
            "dsh" -> "dsh"
            else -> source.ifBlank { "AI 助手" }
        }
}

data class AiEventListResult(
    val events: List<AiAssistantEvent> = emptyList(),
    val unreadCount: Int = 0,
    val pendingApprovalCount: Int = 0
)

data class FileVersionEntry(
    val versionId: String,
    val originalName: String,
    val relPath: String,
    val size: Long,
    val sha256: String,
    val createdAtMs: Long,
    val deviceName: String,
    val note: String
)

data class FileVersionListResult(
    val relPath: String,
    val versions: List<FileVersionEntry>,
    val maxPerFile: Int = 10,
    val totalVersionBytes: Long = 0L,
    val budgetBytes: Long = 512L * 1024L * 1024L,
    val overBudgetWarning: Boolean = false
)

data class CloudReadingProgress(
    val scopeKey: String,
    val path: String,
    val kind: String,
    val position: Long,
    val total: Long,
    val ratio: Double,
    val versionFingerprint: String,
    val deviceId: String,
    val deviceName: String,
    val updatedAtMs: Long
)

data class FtsStatusResult(
    val building: Boolean = false,
    val dirs: List<String> = emptyList(),
    val indexedDocs: Int = 0,
    val skippedScannedPdf: Int = 0,
    val skippedLargeOrBinary: Int = 0,
    val indexBytes: Long = 0L,
    val updatedAtMs: Long = 0L
)

data class FtsSearchHit(
    val relPath: String,
    val name: String,
    val kind: String,
    val size: Long,
    val pageNum: Int,
    val lineNum: Int,
    val snippet: String
)

data class FtsSearchResult(
    val hits: List<FtsSearchHit> = emptyList(),
    val indexedDocs: Int = 0,
    val updatedAtMs: Long = 0L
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

data class PowerStageEvent(val stage: String, val seconds: String, val extra: String)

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

/** GitHub Releases 最新版本检查结果（仅用户手动点击时请求，零静默遥测） */
data class LatestReleaseResult(
    val tag: String,
    val name: String,
    val htmlUrl: String,
    val body: String,
    val publishedAt: String
)

data class SuiteStatusResult(
    val ytdlpAvailable: Boolean = false,
    val totalRssMb: Double = 0.0,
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

data class CategoryStat(val count: Int = 0, val size: Long = 0L)
data class ExtCount(val ext: String, val count: Int)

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

data class ArchiveProgressResult(
    val active: Boolean = false,
    val op: String = "",
    val currentFile: String = "",
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val percent: Double = 0.0,
    val speedMbps: Double = 0.0
)

/**
 * 分享管理页的一条记录。ref 用来撤销分享，不是访客的下载地址。
 * used 是已经消耗的下载次数；只记录是否设了密码，不把密码保存到列表中。
 */
data class ShareLinkItem(
    val ref: String,
    val relPath: String,
    val expiresAt: Long,
    val maxDownloads: Int,
    val used: Int,
    val hasPassword: Boolean,
    val revoked: Boolean
)

/** 创建时返回的 pathUrl 是给访客的相对路径，可能包含访问凭据，不要写入日志。 */
data class ShareCreateResult(
    val ref: String,
    val pathUrl: String,
    val expiresAt: Long
)

/**
 * 收件箱的配额与使用情况。acceptedFiles 是已接收的文件数，committedBytes 是已提交的字节数。
 * 创建时按 MB 设置上限，列表中服务端已经换算成字节；大文件计数必须保留为 Long。
 */
data class DropBoxItem(
    val ref: String,
    val expiresAt: Long,
    val maxFiles: Int,
    val acceptedFiles: Int,
    val maxFileBytes: Long,
    val maxTotalBytes: Long,
    val committedBytes: Long,
    val revoked: Boolean
)

/** ref 留给管理端撤销收件箱，pathUrl 才是可交给访客的匿名投递入口。 */
data class DropBoxCreateResult(
    val ref: String,
    val pathUrl: String,
    val expiresAt: Long
)

/**
 * present：目标已有相同内容；reusable：可凭本次票据复用；upload：需要正常上传。
 * 票据只属于这次探测，不能跨文件共用，也不要把整个结果打印到日志中。
 */
data class UploadProbeResult(
    val status: String,
    val ticket: String
)

class HomeHubClient {
    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        internal val statusHttp = SharedHttpPool.newClient(connectSec = 5, readSec = 8, writeSec = 10)
        // 更新请求与家庭服务的鉴权拦截器完全隔离，不随跨域重定向转发请求。
        private val releaseHttp by lazy {
            OkHttpClient.Builder().followRedirects(false)
                .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        }
        private val streamHttp = SharedHttpPool.newClient(connectSec = 8, readSec = 90, writeSec = 15)
        internal val opsHttp = SharedHttpPool.newClient(connectSec = 10, readSec = 180, writeSec = 30)

        private const val PRIVATE_CACHE_TTL_MS = 30_000L
        @Volatile private var privateCacheKey: String = ""
        @Volatile private var privateCacheValue: Set<String>? = null
        @Volatile private var privateCacheAtMs: Long = 0L

        fun getCachedPrivateFolders(host: String, port: Int): Set<String>? {
            val key = "$host:$port"
            return if (key == privateCacheKey && System.currentTimeMillis() - privateCacheAtMs < PRIVATE_CACHE_TTL_MS) {
                privateCacheValue
            } else null
        }

        fun invalidatePrivateFoldersCache() {
            privateCacheValue = null
            privateCacheAtMs = 0L
        }
    }

    internal suspend fun requestJson(
        http: OkHttpClient,
        host: String,
        port: Int,
        path: String,
        token: String,
        postBody: JSONObject? = null,
        checkOk: Boolean = true,
        defaultErr: String = "请求失败"
    ): JSONObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url("${SharedHttpPool.buildUrlFor(host, port, isNas = false)}$path")
        if (token.isNotBlank()) builder.header("X-Hub-Token", token)
        if (postBody != null) {
            builder.post(postBody.toString().toRequestBody(JSON_TYPE))
        }
        http.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 401) error("控制令牌 (Hub Token) 校验失败，请在设置中核对")
            if (resp.code == 429) error("当前设备已触发服务端防爆破保护（HTTP 429），请在 OPPO 服务端重启 Hub 立即解封，或稍后再试")
            val text = resp.body?.string() ?: "{}"
            if (resp.code == 404 && text.isBlank() && path.startsWith("/api/")) {
                error("公网鉴权或 HMAC 签名校验失败（HTTP 404），请核对设置中的 Hub Token 与 HMAC 密钥")
            }
            val j = runCatching { JSONObject(text.ifBlank { "{}" }) }.getOrElse { JSONObject() }
            if (!resp.isSuccessful || (checkOk && !j.optBoolean("ok", false))) {
                error(j.optString("error").ifBlank { if (!resp.isSuccessful) "HTTP ${resp.code}" else defaultErr })
            }
            j
        }
    }

    /**
     * 管理分享、收件箱和秒传都必须由当前调用方提供令牌，不能因传入空串而借用连接池里的其他身份。
     * requestJson 在没有请求体时发送 GET，有请求体时发送 JSON POST，并检查 HTTP 状态和 ok。
     * 取消并发任务时继续向外传播取消信号，避免调用方把取消当成探测失败又发起一次完整上传。
     */
    private suspend inline fun <T> authenticatedOperation(token: String, block: () -> T): Result<T> =
        try {
            require(token.isNotBlank()) { "缺少 Hub 令牌，无法执行管理操作" }
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    // Android 的 getString 可能把 JSON null 转成字面量 "null"；管理标识和票据不能这样兜底。
    private fun JSONObject.requiredText(key: String): String =
        (opt(key) as? String)?.takeIf { it.isNotBlank() } ?: error("服务端未返回有效的 $key")

    /** 创建限时分享。密码只放在请求体里，未设置时省略该字段，不拼入网址或查询参数。 */
    suspend fun createShareLink(
        host: String, port: Int, token: String, path: String, ttlSec: Long,
        maxDownloads: Int, password: String? = null
    ): Result<ShareCreateResult> = authenticatedOperation(token) {
        val body = JSONObject().put("path", path).put("ttl_sec", ttlSec).put("max_downloads", maxDownloads)
        if (!password.isNullOrEmpty()) body.put("password", password)
        val j = requestJson(opsHttp, host, port, "/api/share/create", token, body, defaultErr = "创建分享链接失败")
        ShareCreateResult(j.requiredText("ref"), j.requiredText("path_url"), j.getLong("expires_at"))
    }

    /** 列出分享记录。缺少列表或关键字段属于协议错误，不能误报为没有分享或尚未撤销。 */
    suspend fun listShareLinks(
        host: String, port: Int, token: String
    ): Result<List<ShareLinkItem>> = authenticatedOperation(token) {
        val j = requestJson(opsHttp, host, port, "/api/share/list", token, defaultErr = "读取分享列表失败")
        val items = j.getJSONArray("items")
        List(items.length()) { index ->
            val item = items.getJSONObject(index)
            ShareLinkItem(
                ref = item.requiredText("ref"),
                relPath = item.requiredText("rel_path"),
                expiresAt = item.getLong("expires_at"),
                maxDownloads = item.getInt("max_downloads"),
                used = item.getInt("used"),
                hasPassword = item.getBoolean("has_password"),
                revoked = item.getBoolean("revoked")
            )
        }
    }

    /** 只提交管理标识，不把公开下载地址或提取密码当作撤销凭据。 */
    suspend fun revokeShareLink(
        host: String, port: Int, token: String, ref: String
    ): Result<Boolean> = authenticatedOperation(token) {
        require(ref.isNotBlank()) { "缺少分享标识" }
        val body = JSONObject().put("ref", ref)
        requestJson(opsHttp, host, port, "/api/share/revoke", token, body, defaultErr = "撤销分享失败")
            .optBoolean("revoked", true)
    }

    /** 创建匿名投递入口。有效期按秒、单文件和总容量按 MB 发送，不在客户端重复换算。 */
    suspend fun createDropBox(
        host: String, port: Int, token: String, ttlSec: Long, maxFiles: Int, maxFileMb: Int, maxTotalMb: Int
    ): Result<DropBoxCreateResult> = authenticatedOperation(token) {
        val body = JSONObject().put("ttl_sec", ttlSec).put("max_files", maxFiles)
            .put("max_file_mb", maxFileMb).put("max_total_mb", maxTotalMb)
        val j = requestJson(opsHttp, host, port, "/api/drop/create", token, body, defaultErr = "创建收件箱失败")
        DropBoxCreateResult(j.requiredText("ref"), j.requiredText("path_url"), j.getLong("expires_at"))
    }

    /** 读取收件箱实际用量，不根据已选文件数推算服务端已经收到了多少内容。 */
    suspend fun listDropBoxes(
        host: String, port: Int, token: String
    ): Result<List<DropBoxItem>> = authenticatedOperation(token) {
        val j = requestJson(opsHttp, host, port, "/api/drop/list", token, defaultErr = "读取收件箱列表失败")
        val items = j.getJSONArray("items")
        List(items.length()) { index ->
            val item = items.getJSONObject(index)
            DropBoxItem(
                ref = item.requiredText("ref"),
                expiresAt = item.getLong("expires_at"),
                maxFiles = item.getInt("max_files"),
                acceptedFiles = item.getInt("accepted_files"),
                maxFileBytes = item.getLong("max_file_bytes"),
                maxTotalBytes = item.getLong("max_total_bytes"),
                committedBytes = item.getLong("committed_bytes"),
                revoked = item.getBoolean("revoked")
            )
        }
    }

    /** 撤销收件箱走管理接口，不向访客投递入口发送令牌。 */
    suspend fun revokeDropBox(
        host: String, port: Int, token: String, ref: String
    ): Result<Boolean> = authenticatedOperation(token) {
        require(ref.isNotBlank()) { "缺少收件箱标识" }
        val body = JSONObject().put("ref", ref)
        requestJson(opsHttp, host, port, "/api/drop/revoke", token, body, defaultErr = "撤销收件箱失败")
            .optBoolean("revoked", true)
    }

    /** 只发送目标路径、字节数和摘要。探测本身不代表已写入，只有 reusable 可以进入复用步骤。 */
    suspend fun probeUploadDedup(
        host: String, port: Int, token: String, destPath: String, size: Long, sha256: String
    ): Result<UploadProbeResult> = authenticatedOperation(token) {
        val body = JSONObject().put("dest_path", destPath).put("size", size).put("sha256", sha256)
        val j = requestJson(opsHttp, host, port, "/api/nas/upload/probe", token, body, defaultErr = "探测秒传失败")
        val status = j.requiredText("status")
        // 未知状态或缺失复用票据时不能报告成功，否则上层可能跳过真正的上传。
        val ticket = when (status) {
            "reusable" -> j.requiredText("ticket")
            "present", "upload" -> ""
            else -> error("服务端返回了未知的秒传状态")
        }
        UploadProbeResult(status, ticket)
    }

    /** 只提交当前文件的探测票据，由服务端核对绑定的目标路径和内容，不另传可变路径。 */
    suspend fun reuseUploadDedup(
        host: String, port: Int, token: String, ticket: String
    ): Result<Boolean> = authenticatedOperation(token) {
        require(ticket.isNotBlank()) { "缺少秒传复用票据" }
        val body = JSONObject().put("ticket", ticket)
        requestJson(opsHttp, host, port, "/api/nas/upload/reuse", token, body, defaultErr = "复用上传内容失败")
            .optBoolean("reused", true)
    }

    suspend fun fetchStatus(host: String, port: Int, token: String): Result<TerminalStatus> = runCatching {
        parseStatus(requestJson(statusHttp, host, port, "/api/status", token, checkOk = false, defaultErr = "空响应"))
    }

    suspend fun streamPowerAction(
        host: String,
        port: Int,
        token: String,
        action: String,
        onEvent: (PowerStageEvent) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${SharedHttpPool.buildUrlFor(host, port, isNas = false)}/api/stream?action=$action"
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

    suspend fun listOfflineTasks(host: String, port: Int, token: String): Result<OfflineTaskListResult> = runCatching {
        val j = requestJson(statusHttp, host, port, "/api/nas/offline/list", token, checkOk = false)
        val arr = j.optJSONArray("tasks") ?: JSONArray()
        val list = ArrayList<OfflineTaskItem>(arr.length())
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

    suspend fun addOfflineTask(
        host: String, port: Int, token: String, url: String,
        targetDir: String = "/Inbox/Downloads", customName: String = ""
    ): Result<Unit> = runCatching {
        val body = JSONObject().put("url", url).put("target_dir", targetDir).put("name", customName)
        requestJson(statusHttp, host, port, "/api/nas/offline/add", token, body, defaultErr = "添加离线任务失败")
    }

    suspend fun cancelOfflineTask(host: String, port: Int, token: String, id: String): Result<Unit> = runCatching {
        requestJson(statusHttp, host, port, "/api/nas/offline/cancel", token, JSONObject().put("id", id), checkOk = false)
    }

    suspend fun extractArchive(
        host: String, port: Int, token: String, relPath: String, targetDir: String = "", password: String = ""
    ): Result<Pair<Int, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("path", relPath).put("target_dir", targetDir).apply {
                if (password.isNotEmpty()) put("password", password)
            }
            val req = Request.Builder()
                .url("${SharedHttpPool.buildUrlFor(host, port, isNas = false)}/api/nas/archive/extract")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(body.toString().toRequestBody(JSON_TYPE))
                .build()
            opsHttp.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("控制令牌 (Hub Token) 校验失败，请在设置中核对")
                if (resp.code == 429) error("当前设备已触发服务端防爆破保护（HTTP 429），请在服务端重启 Hub 或稍后再试")
                val raw = resp.body?.string().orEmpty()
                val j = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }
                if (!resp.isSuccessful || !j.optBoolean("ok", false)) {
                    val err = j.optString("error").ifBlank { if (!resp.isSuccessful) "HTTP ${resp.code}" else "在线解压失败" }
                    if (j.optBoolean("need_password", false)) error("NEED_PASSWORD:$err")
                    error(err)
                }
                j.optInt("extracted_count", 0) to j.optString("target_dir", "")
            }
        }
    }

    suspend fun compressItems(
        host: String, port: Int, token: String, srcDir: String,
        names: List<String>, outputName: String = "", password: String = ""
    ): Result<String> = runCatching {
        val body = JSONObject()
            .put("dir", srcDir)
            .put("names", JSONArray().apply { names.forEach { put(it) } })
            .put("output_name", outputName)
            .apply { if (password.isNotEmpty()) put("password", password) }
        requestJson(opsHttp, host, port, "/api/nas/archive/compress", token, body, defaultErr = "在线压缩失败")
            .optString("output_path", "")
    }

    suspend fun fetchArchiveProgress(host: String, port: Int, token: String): Result<ArchiveProgressResult> = runCatching {
        val j = requestJson(opsHttp, host, port, "/api/nas/archive/progress", token, defaultErr = "查询进度失败")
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

    suspend fun fetchPrivateFolders(
        host: String, port: Int, token: String, forceRefresh: Boolean = false
    ): Result<Set<String>> = runCatching {
        if (!forceRefresh) getCachedPrivateFolders(host, port)?.let { return@runCatching it }
        val j = requestJson(statusHttp, host, port, "/api/nas/private/list", token, defaultErr = "读取隐私目录失败")
        val arr = j.optJSONArray("paths")
        val set = LinkedHashSet<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val p = arr.optString(i).trim()
                if (p.isNotEmpty()) set.add(p)
            }
        }
        privateCacheKey = "$host:$port"
        privateCacheValue = set
        privateCacheAtMs = System.currentTimeMillis()
        set
    }

    suspend fun setPrivateFolder(host: String, port: Int, token: String, relPath: String, password: String): Result<String> =
        runCatching {
            val body = JSONObject().put("path", relPath).put("password", password)
            val p = requestJson(opsHttp, host, port, "/api/nas/private/lock", token, body, defaultErr = "设置隐私文件夹失败")
                .optString("path", relPath)
            invalidatePrivateFoldersCache()
            p
        }

    suspend fun verifyPrivateFolder(host: String, port: Int, token: String, relPath: String, password: String): Result<Boolean> =
        runCatching {
            val body = JSONObject().put("path", relPath).put("password", password)
            val j = requestJson(opsHttp, host, port, "/api/nas/private/verify", token, body, defaultErr = "隐私密码错误")
            j.optString("vault_token").takeIf { it.isNotBlank() }?.let {
                SharedHttpPool.addVaultSession(it)
            }
            true
        }

    suspend fun removePrivateFolder(host: String, port: Int, token: String, relPath: String, password: String): Result<Boolean> =
        runCatching {
            val body = JSONObject().put("path", relPath).put("password", password)
            requestJson(opsHttp, host, port, "/api/nas/private/unlock", token, body, defaultErr = "取消隐私保护失败")
            invalidatePrivateFoldersCache()
            true
        }

    suspend fun lockFolderVault(
        host: String, port: Int, token: String, relPath: String, password: String, removeSource: Boolean = true
    ): Result<Pair<String, Int>> = runCatching {
        val body = JSONObject().put("path", relPath).put("password", password).put("remove_source", removeSource)
        val j = requestJson(opsHttp, host, port, "/api/nas/vault/lock", token, body, defaultErr = "文件夹加密失败")
        j.optString("vault_path", "") to j.optInt("file_count", 0)
    }

    suspend fun unlockFolderVault(
        host: String, port: Int, token: String, relPath: String, password: String, removeVault: Boolean = false
    ): Result<Pair<Int, String>> = runCatching {
        val body = JSONObject().put("path", relPath).put("password", password).put("remove_vault", removeVault)
        val j = requestJson(opsHttp, host, port, "/api/nas/vault/unlock", token, body, defaultErr = "保险箱解锁失败")
        j.optInt("extracted_count", 0) to j.optString("target_dir", "")
    }

    suspend fun searchGlobal(
        host: String, port: Int, token: String, query: String, baseDir: String = "/"
    ): Result<List<GlobalSearchItem>> = runCatching {
        val qEnc = URLEncoder.encode(query, "UTF-8")
        val dEnc = URLEncoder.encode(baseDir, "UTF-8")
        val j = requestJson(statusHttp, host, port, "/api/nas/search?q=$qEnc&dir=$dEnc", token, defaultErr = "搜索失败")
        val arr = j.optJSONArray("items") ?: JSONArray()
        val out = ArrayList<GlobalSearchItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += GlobalSearchItem(
                name = o.optString("name"),
                dir = o.optString("dir", ""),
                path = o.optString("path", ""),
                isDir = o.optBoolean("is_dir", false),
                size = o.optLong("size", 0L),
                modified = o.optString("modified", "")
            )
        }
        out
    }

    suspend fun fetchPathStats(host: String, port: Int, token: String, relPath: String): Result<PathStatsResult> = runCatching {
        val pEnc = URLEncoder.encode(relPath.ifBlank { "/" }, "UTF-8")
        val j = requestJson(opsHttp, host, port, "/api/nas/stats?path=$pEnc", token)
        val cats = j.optJSONObject("categories") ?: JSONObject()
        fun cat(key: String) = cats.optJSONObject(key).let {
            CategoryStat(it?.optInt("count", 0) ?: 0, it?.optLong("size", 0L) ?: 0L)
        }
        val extArr = j.optJSONArray("top_exts") ?: JSONArray()
        val exts = ArrayList<ExtCount>(extArr.length())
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
            image = cat("image"), video = cat("video"), audio = cat("audio"),
            doc = cat("doc"), archive = cat("archive"), other = cat("other"),
            topExts = exts
        )
    }

    suspend fun fetchBatteryPolicy(host: String, port: Int, token: String): Result<BatteryPolicyResult> = runCatching {
        parseBatteryPolicy(requestJson(statusHttp, host, port, "/api/hub/battery_policy", token, checkOk = false))
    }

    suspend fun saveBatteryPolicy(
        host: String, port: Int, token: String,
        enabled: Boolean, minCap: Int, maxCap: Int, maxTempC: Double = 41.0
    ): Result<BatteryPolicyResult> = runCatching {
        val body = JSONObject().put("enabled", enabled).put("min_cap", minCap)
            .put("max_cap", maxCap).put("max_temp_c", maxTempC)
        parseBatteryPolicy(requestJson(statusHttp, host, port, "/api/hub/battery_policy", token, body))
    }

    suspend fun fetchSuiteStatus(host: String, port: Int, token: String): Result<SuiteStatusResult> = runCatching {
        val j = requestJson(statusHttp, host, port, "/api/suite/status", token, checkOk = false)
        val arr = j.optJSONArray("items") ?: JSONArray()
        val list = ArrayList<SuiteServiceItem>(arr.length())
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
            items = list
        )
    }

    /**
     * 手动检查更新：仅在用户点击「检查新版本」时访问 GitHub Releases API，
     * 绝不在后台静默请求，不携带任何 Token / 设备标识。
     */
    suspend fun checkLatestRelease(): Result<LatestReleaseResult> = runCatching {
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://api.github.com/repos/luojiayiainioooo/my_au_nas/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .build()
            releaseHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("检查更新失败（HTTP ${resp.code}），可稍后重试或访问国内镜像")
                val j = JSONObject(resp.body?.string() ?: "{}")
                LatestReleaseResult(
                    tag = j.optString("tag_name"),
                    name = j.optString("name"),
                    htmlUrl = j.optString("html_url"),
                    body = j.optString("body"),
                    publishedAt = j.optString("published_at")
                )
            }
        }
    }

    /** 调用服务端 /api/hub/backup/export 导出服务端配置备份 JSON（需 Hub Token） */
    suspend fun backupExport(host: String, port: Int, token: String): Result<JSONObject> = runCatching {
        requestJson(opsHttp, host, port, "/api/hub/backup/export", token, checkOk = false)
    }

    suspend fun toggleSuiteService(host: String, port: Int, token: String, serviceId: String, enabled: Boolean): Result<Boolean> =
        runCatching {
            val body = JSONObject().put("id", serviceId).put("enabled", enabled)
            requestJson(statusHttp, host, port, "/api/suite/toggle", token, body).optBoolean("running", enabled)
        }

    suspend fun fetchBleState(host: String, port: Int, token: String): Result<RemoteBleState> = runCatching {
        val j = requestJson(statusHttp, host, port, "/api/ble/state", token, checkOk = false)
        val arr = j.optJSONArray("discovered")
        val list = ArrayList<RemoteBleDevice>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                list += RemoteBleDevice(
                    address = item.optString("address", ""),
                    name = item.optString("name", ""),
                    rssi = item.optInt("rssi", -60),
                    isLedLikely = item.optBoolean("is_led_likely", false)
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

    suspend fun scanBleDevices(host: String, port: Int, token: String, timeoutMs: Long = 3500L): Result<Boolean> = runCatching {
        requestJson(opsHttp, host, port, "/api/ble/scan", token, JSONObject().put("timeout_ms", timeoutMs), defaultErr = "触发服务端蓝牙扫描失败")
        true
    }

    suspend fun bindBleDevice(host: String, port: Int, token: String, address: String, name: String): Result<Boolean> = runCatching {
        val body = JSONObject().put("address", address).put("name", name)
        requestJson(opsHttp, host, port, "/api/ble/bind", token, body, defaultErr = "绑定蓝牙设备失败")
        true
    }

    suspend fun controlBleLight(
        host: String, port: Int, token: String,
        power: Boolean? = null, rgb: Triple<Int, Int, Int>? = null,
        brightness: Int? = null, modeCode: Int? = null
    ): Result<String> = runCatching {
        val payload = JSONObject().apply {
            if (power != null) put("power", power)
            if (brightness != null) put("brightness", brightness)
            if (modeCode != null) put("mode_code", modeCode)
            if (rgb != null) put("rgb", JSONArray().put(rgb.first).put(rgb.second).put(rgb.third))
        }
        requestJson(opsHttp, host, port, "/api/ble/ctrl", token, payload, defaultErr = "服务端控灯失败")
            .optString("detail", "已下发灯光指令")
    }

    suspend fun warmupDirThumbs(host: String, port: Int, token: String, relDir: String) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${SharedHttpPool.buildUrlFor(host, port, isNas = false)}/api/nas/thumb/warmup")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .post(JSONObject().put("path", relDir).toString().toRequestBody(JSON_TYPE))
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

    private fun parseAiEvent(o: JSONObject): AiAssistantEvent = AiAssistantEvent(
        id = o.optString("id", ""),
        source = o.optString("source", "custom"),
        kind = o.optString("kind", "info"),
        title = o.optString("title", ""),
        summary = o.optString("summary", ""),
        detail = if (o.isNull("detail")) "" else o.optString("detail", ""),
        project = if (o.isNull("project")) "" else o.optString("project", ""),
        createdAtMs = o.optLong("created_at_ms", 0L),
        acked = o.optBoolean("acked", false),
        decision = if (o.isNull("decision")) "" else o.optString("decision", "")
    )

    suspend fun fetchAiEvents(host: String, port: Int, token: String): Result<AiEventListResult> = runCatching {
        val j = requestJson(statusHttp, host, port, "/api/ai/list", token, defaultErr = "获取 AI 助手动态失败")
        val arr = j.optJSONArray("events")
        val list = ArrayList<AiAssistantEvent>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list += parseAiEvent(it) }
            }
        }
        AiEventListResult(
            events = list,
            unreadCount = j.optInt("unread_count", list.count { !it.acked }),
            pendingApprovalCount = j.optInt("pending_approval_count", list.count { !it.acked && it.isApproval })
        )
    }

    suspend fun ackAiEvent(host: String, port: Int, token: String, id: String? = null, all: Boolean = false): Result<Boolean> = runCatching {
        val body = JSONObject().put("all", all).apply { if (!id.isNullOrBlank()) put("id", id) }
        requestJson(statusHttp, host, port, "/api/ai/ack", token, body, defaultErr = "标记 AI 动态已处理失败")
        true
    }

    suspend fun deleteAiEvent(host: String, port: Int, token: String, id: String? = null, all: Boolean = false): Result<Boolean> = runCatching {
        val body = JSONObject().put("all", all).apply { if (!id.isNullOrBlank()) put("id", id) }
        requestJson(statusHttp, host, port, "/api/ai/delete", token, body, defaultErr = "删除 AI 动态失败")
        true
    }

    suspend fun decideAiEvent(host: String, port: Int, token: String, id: String, action: String): Result<Boolean> = runCatching {
        val body = JSONObject().put("id", id).put("action", action)
        requestJson(statusHttp, host, port, "/api/ai/decide", token, body, defaultErr = "提交 AI 审批决策失败")
        true
    }

    /**
     * 订阅服务端 /api/ai/events SSE 实时流（0 轮询耗电，由调用方协程控制生命周期与退避重连）
     */
    suspend fun streamAiEvents(
        host: String,
        port: Int,
        token: String,
        onSnapshot: (List<AiAssistantEvent>) -> Unit,
        onCreated: (AiAssistantEvent) -> Unit,
        onAcked: (List<String>, Boolean) -> Unit,
        onDeleted: (List<String>, Boolean) -> Unit,
        onResync: () -> Unit,
        onDecided: (id: String, action: String) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${SharedHttpPool.buildUrlFor(host, port, isNas = false)}/api/ai/events"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .apply { if (token.isNotBlank()) header("X-Hub-Token", token) }
                .build()
            val call = streamHttp.newCall(req)
            val job = currentCoroutineContext()[Job]
            val cancelHandle = job?.invokeOnCompletion { runCatching { call.cancel() } }
            try {
                call.execute().use { resp ->
                    if (resp.code == 401) error("Hub Token 鉴权失败")
                    if (resp.code == 429) error("服务端限流或防爆破拦截（HTTP 429）")
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val stream = resp.body?.byteStream() ?: error("无 SSE 流")
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        var currentEvent = ""
                        while (currentCoroutineContext().isActive) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) {
                                currentEvent = ""
                                continue
                            }
                            if (line.startsWith("event:")) {
                                currentEvent = line.removePrefix("event:").trim()
                                continue
                            }
                            if (!line.startsWith("data:")) continue
                            val payload = line.removePrefix("data:").trim()
                            if (payload.isEmpty() || payload == "ping") continue
                            val j = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                            val op = j.optString("op").ifBlank { currentEvent }
                            when (op) {
                                "snapshot" -> {
                                    val arr = j.optJSONArray("events")
                                    val list = ArrayList<AiAssistantEvent>()
                                    if (arr != null) {
                                        for (i in 0 until arr.length()) {
                                            arr.optJSONObject(i)?.let { list += parseAiEvent(it) }
                                        }
                                    }
                                    onSnapshot(list)
                                }
                                "created" -> j.optJSONObject("event")?.let { onCreated(parseAiEvent(it)) }
                                "acked" -> {
                                    val ids = mutableListOf<String>()
                                    val arr = j.optJSONArray("ids")
                                    if (arr != null) for (i in 0 until arr.length()) ids += arr.optString(i)
                                    onAcked(ids, j.optBoolean("all", false))
                                }
                                "deleted" -> {
                                    val ids = mutableListOf<String>()
                                    val arr = j.optJSONArray("ids")
                                    if (arr != null) for (i in 0 until arr.length()) ids += arr.optString(i)
                                    onDeleted(ids, j.optBoolean("all", false))
                                }
                                "decided" -> {
                                    val id = j.optString("id", "")
                                    val action = j.optString("action", "")
                                    if (id.isNotBlank()) onDecided(id, action)
                                }
                                "resync" -> onResync()
                            }
                        }
                    }
                }
            } finally {
                cancelHandle?.dispose()
            }
        }
    }

    // ---------------- 文件历史版本 (B4b) ----------------

    suspend fun createFileVersionSnapshot(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        deviceName: String,
        note: String = ""
    ): Result<Boolean> = runCatching {
        val body = JSONObject()
            .put("path", relPath)
            .put("device_name", deviceName)
            .put("note", note)
        val j = requestJson(opsHttp, host, port, "/api/nas/versions/snapshot", token, body, defaultErr = "创建历史版本快照失败")
        j.optBoolean("over_budget_warning", false)
    }

    suspend fun listFileVersions(
        host: String,
        port: Int,
        token: String,
        relPath: String
    ): Result<FileVersionListResult> = runCatching {
        val enc = URLEncoder.encode(relPath, "UTF-8")
        val j = requestJson(statusHttp, host, port, "/api/nas/versions/list?path=$enc", token, defaultErr = "获取历史版本列表失败")
        val arr = j.optJSONArray("versions")
        val list = ArrayList<FileVersionEntry>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list += FileVersionEntry(
                    versionId = o.optString("version_id", ""),
                    originalName = o.optString("original_name", ""),
                    relPath = o.optString("rel_path", relPath),
                    size = o.optLong("size", 0L),
                    sha256 = o.optString("sha256", ""),
                    createdAtMs = o.optLong("created_at_ms", 0L),
                    deviceName = o.optString("device_name", ""),
                    note = o.optString("note", "")
                )
            }
        }
        FileVersionListResult(
            relPath = j.optString("rel_path", relPath),
            versions = list,
            maxPerFile = j.optInt("max_per_file", 10),
            totalVersionBytes = j.optLong("total_version_bytes", 0L),
            budgetBytes = j.optLong("budget_bytes", 512L * 1024L * 1024L),
            overBudgetWarning = j.optBoolean("over_budget_warning", false)
        )
    }

    suspend fun restoreFileVersionCopy(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        versionId: String
    ): Result<String> = runCatching {
        val body = JSONObject().put("path", relPath).put("version_id", versionId)
        val j = requestJson(opsHttp, host, port, "/api/nas/versions/restore_copy", token, body, defaultErr = "恢复历史版本副本失败")
        j.optString("restored_name", "").ifBlank { "已恢复副本" }
    }

    suspend fun deleteFileVersion(
        host: String,
        port: Int,
        token: String,
        relPath: String,
        versionId: String
    ): Result<Unit> = runCatching {
        val body = JSONObject().put("path", relPath).put("version_id", versionId)
        requestJson(statusHttp, host, port, "/api/nas/versions/delete", token, body, defaultErr = "删除历史版本失败")
    }

    /**
     * B01/C2: 通过 SharedHttpPool (自动 TLS/HMAC) + MediaStore.Downloads 下载历史版本（兼容 Android 12-16 Scoped Storage，不修改 NAS 原件）。
     */
    suspend fun downloadFileVersionToDownloads(
        context: android.content.Context,
        host: String,
        port: Int,
        token: String,
        relPath: String,
        versionId: String,
        fileName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val encPath = URLEncoder.encode(relPath, "UTF-8")
            val encId = URLEncoder.encode(versionId, "UTF-8")
            val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").ifBlank { "version_${System.currentTimeMillis()}" }
            val pathAndQuery = "/api/nas/versions/download?path=$encPath&version_id=$encId"
            val url = "${SharedHttpPool.buildUrlFor(host, port, isNas = false)}$pathAndQuery"
            val reqBuilder = Request.Builder().url(url).get()
            if (token.isNotBlank()) {
                reqBuilder.header("X-Hub-Token", token)
            }
            opsHttp.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) error("下载历史版本失败 (HTTP ${resp.code})")
                val body = resp.body ?: error("响应体为空")
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/my_au_conputer")
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val dstUri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建系统下载文件")
                try {
                    resolver.openOutputStream(dstUri)?.use { output ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                            }
                            output.flush()
                        }
                    } ?: error("输出流打开失败")
                    values.clear()
                    values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(dstUri, values, null, null)
                    "Download/my_au_conputer/$safeName"
                } catch (e: Throwable) {
                    runCatching { resolver.delete(dstUri, null, null) }
                    throw e
                }
            }
        }
    }

    // ---------------- 跨设备阅读同步 (D6e) ----------------

    suspend fun fetchReadingProgress(
        host: String,
        port: Int,
        token: String,
        scopeKey: String,
        relPath: String
    ): Result<CloudReadingProgress?> = runCatching {
        val encScope = URLEncoder.encode(scopeKey, "UTF-8")
        val encPath = URLEncoder.encode(relPath, "UTF-8")
        val j = requestJson(statusHttp, host, port, "/api/nas/reading/get?scope=$encScope&path=$encPath", token, defaultErr = "读取跨设备进度失败")
        val o = j.optJSONObject("record") ?: return@runCatching null
        CloudReadingProgress(
            scopeKey = o.optString("scope_key", scopeKey),
            path = o.optString("path", relPath),
            kind = o.optString("kind", ""),
            position = o.optLong("position", 0L),
            total = o.optLong("total", 0L),
            ratio = o.optDouble("ratio", 0.0),
            versionFingerprint = o.optString("version_fingerprint", ""),
            deviceId = o.optString("device_id", ""),
            deviceName = o.optString("device_name", ""),
            updatedAtMs = o.optLong("updated_at_ms", 0L)
        )
    }

    suspend fun pushReadingProgress(
        host: String,
        port: Int,
        token: String,
        progress: CloudReadingProgress
    ): Result<Boolean> = runCatching {
        val body = JSONObject()
            .put("scope_key", progress.scopeKey)
            .put("path", progress.path)
            .put("kind", progress.kind)
            .put("position", progress.position)
            .put("total", progress.total)
            .put("ratio", progress.ratio)
            .put("version_fingerprint", progress.versionFingerprint)
            .put("device_id", progress.deviceId)
            .put("device_name", progress.deviceName)
            .put("updated_at_ms", progress.updatedAtMs)
        val j = requestJson(statusHttp, host, port, "/api/nas/reading/push", token, body, defaultErr = "同步阅读进度失败")
        j.optBoolean("accepted", true)
    }

    // ---------------- 六科学习资料全文搜索 (D4) ----------------

    suspend fun fetchFtsStatus(host: String, port: Int, token: String): Result<FtsStatusResult> = runCatching {
        val j = requestJson(statusHttp, host, port, "/api/nas/fts/status", token, defaultErr = "获取全文索引状态失败")
        val arr = j.optJSONArray("dirs")
        val dirs = ArrayList<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val d = arr.optString(i, "")
                if (d.isNotBlank()) dirs += d
            }
        }
        FtsStatusResult(
            building = j.optBoolean("building", false),
            dirs = dirs,
            indexedDocs = j.optInt("indexed_docs", 0),
            skippedScannedPdf = j.optInt("skipped_scanned_pdf", 0),
            skippedLargeOrBinary = j.optInt("skipped_large_or_binary", 0),
            indexBytes = j.optLong("index_bytes", 0L),
            updatedAtMs = j.optLong("updated_at_ms", 0L)
        )
    }

    suspend fun saveFtsConfig(host: String, port: Int, token: String, dirs: List<String>): Result<List<String>> = runCatching {
        val arr = JSONArray()
        dirs.forEach { arr.put(it) }
        val body = JSONObject().put("dirs", arr)
        val j = requestJson(statusHttp, host, port, "/api/nas/fts/config", token, body, defaultErr = "保存全文索引目录失败")
        val resArr = j.optJSONArray("dirs")
        val out = ArrayList<String>()
        if (resArr != null) {
            for (i in 0 until resArr.length()) {
                val d = resArr.optString(i, "")
                if (d.isNotBlank()) out += d
            }
        }
        out
    }

    suspend fun rebuildFtsIndex(host: String, port: Int, token: String, forceFull: Boolean = false): Result<FtsStatusResult> = runCatching {
        val body = JSONObject().put("force_full", forceFull)
        val j = requestJson(opsHttp, host, port, "/api/nas/fts/rebuild", token, body, defaultErr = "刷新全文索引失败")
        FtsStatusResult(
            building = false,
            dirs = emptyList(),
            indexedDocs = j.optInt("indexed_docs", 0),
            skippedScannedPdf = j.optInt("skipped_scanned_pdf", 0),
            skippedLargeOrBinary = j.optInt("skipped_large_or_binary", 0),
            indexBytes = j.optLong("index_bytes", 0L),
            updatedAtMs = j.optLong("updated_at_ms", 0L)
        )
    }

    suspend fun searchFtsContent(
        host: String,
        port: Int,
        token: String,
        query: String,
        dir: String = "",
        limit: Int = 40
    ): Result<FtsSearchResult> = runCatching {
        val encQ = URLEncoder.encode(query, "UTF-8")
        val encDir = URLEncoder.encode(dir, "UTF-8")
        val j = requestJson(
            statusHttp,
            host,
            port,
            "/api/nas/fts/search?q=$encQ&dir=$encDir&limit=$limit",
            token,
            defaultErr = "全文搜索失败"
        )
        val arr = j.optJSONArray("hits")
        val hits = ArrayList<FtsSearchHit>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                hits += FtsSearchHit(
                    relPath = o.optString("rel_path", ""),
                    name = o.optString("name", ""),
                    kind = o.optString("kind", ""),
                    size = o.optLong("size", 0L),
                    pageNum = o.optInt("page_num", 1),
                    lineNum = o.optInt("line_num", 1),
                    snippet = o.optString("snippet", "")
                )
            }
        }
        FtsSearchResult(
            hits = hits,
            indexedDocs = j.optInt("indexed_docs", 0),
            updatedAtMs = j.optLong("updated_at_ms", 0L)
        )
    }

    // ===== 户外边缘连接网关（Edge Gateway：TCP 隧道 & HTTP 子路径反代） =====

    suspend fun fetchEdgeApps(host: String, port: Int, token: String): Result<EdgeGatewayState> = runCatching {
        val j = requestJson(statusHttp, host, port, "/api/edge/apps", token, defaultErr = "获取户外连接网关列表失败")
        val arr = j.optJSONArray("apps")
        val list = ArrayList<EdgeAppItem>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list += EdgeAppItem(
                    id = o.optString("id", ""),
                    name = o.optString("name", ""),
                    kind = o.optString("kind", "http_proxy"),
                    upstream = o.optString("upstream", ""),
                    publicMode = o.optBoolean("public_mode", false),
                    enabled = o.optBoolean("enabled", true),
                    maxConns = o.optInt("max_conns", 4),
                    createdAt = o.optLong("created_at", 0L),
                    publicUrl = o.optString("public_url", ""),
                    activeConns = o.optInt("active_conns", 0),
                    totalRequests = o.optLong("total_requests", 0L),
                    bytesIn = o.optLong("bytes_in", 0L),
                    bytesOut = o.optLong("bytes_out", 0L)
                )
            }
        }
        EdgeGatewayState(
            ddnsHost = j.optString("ddns_host", ""),
            tlsPort = j.optInt("tls_port", 29443),
            certPin = j.optString("cert_pin", ""),
            localBizPortRange = j.optString("local_biz_port_range", "18000-19999"),
            apps = list
        )
    }

    suspend fun createEdgeApp(
        host: String,
        port: Int,
        token: String,
        id: String,
        name: String,
        kind: String,
        upstream: String,
        publicMode: Boolean,
        maxConns: Int
    ): Result<EdgeCreateResult> = runCatching {
        val body = JSONObject()
            .put("id", id.trim())
            .put("name", name.trim())
            .put("kind", kind)
            .put("upstream", upstream.trim())
            .put("public_mode", publicMode)
            .put("max_conns", maxConns)
        val j = requestJson(statusHttp, host, port, "/api/edge/apps/create", token, body, defaultErr = "创建户外接入应用失败")
        EdgeCreateResult(
            id = j.optString("id", id),
            kind = j.optString("kind", kind),
            upstream = j.optString("upstream", upstream),
            publicMode = j.optBoolean("public_mode", publicMode),
            token = j.optString("token", ""),
            publicUrl = j.optString("public_url", ""),
            certPin = j.optString("cert_pin", "")
        )
    }

    suspend fun toggleEdgeApp(host: String, port: Int, token: String, id: String, enabled: Boolean): Result<Boolean> = runCatching {
        val body = JSONObject().put("id", id).put("enabled", enabled)
        requestJson(statusHttp, host, port, "/api/edge/apps/toggle", token, body, defaultErr = "切换应用启停状态失败")
        true
    }

    suspend fun deleteEdgeApp(host: String, port: Int, token: String, id: String): Result<Boolean> = runCatching {
        val body = JSONObject().put("id", id)
        requestJson(statusHttp, host, port, "/api/edge/apps/delete", token, body, defaultErr = "删除户外接入应用失败")
        true
    }

    suspend fun rotateEdgeAppToken(host: String, port: Int, token: String, id: String): Result<String> = runCatching {
        val body = JSONObject().put("id", id)
        val j = requestJson(statusHttp, host, port, "/api/edge/apps/rotate_token", token, body, defaultErr = "轮换应用令牌失败")
        j.optString("token", "").ifBlank { error("服务端未返回新令牌") }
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
                maxCap = b?.optInt("max_cap", 60) ?: 60,
                // 兼容未提供字段和显式 JSON null；不能把字符串 "null" 当成停充告警。
                chargeAnomaly = if (b == null || b.isNull("charge_anomaly")) "" else b.optString("charge_anomaly").trim(),
                stalledMinutes = b?.optInt("stalled_minutes", 0) ?: 0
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

/** 户外边缘连接网关单个接入应用状态 */
data class EdgeAppItem(
    val id: String,
    val name: String,
    val kind: String,
    val upstream: String,
    val publicMode: Boolean,
    val enabled: Boolean,
    val maxConns: Int,
    val createdAt: Long,
    val publicUrl: String,
    val activeConns: Int,
    val totalRequests: Long,
    val bytesIn: Long,
    val bytesOut: Long
)

/** 户外边缘连接网关整体快照 */
data class EdgeGatewayState(
    val ddnsHost: String,
    val tlsPort: Int,
    val certPin: String,
    val localBizPortRange: String,
    val apps: List<EdgeAppItem>
)

/** 创建户外接入应用时一次性返回的明文凭据结果 */
data class EdgeCreateResult(
    val id: String,
    val kind: String,
    val upstream: String,
    val publicMode: Boolean,
    val token: String,
    val publicUrl: String,
    val certPin: String
)
