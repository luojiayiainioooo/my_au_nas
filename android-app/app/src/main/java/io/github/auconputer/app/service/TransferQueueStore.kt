package io.github.auconputer.app.service

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CancellationException

enum class TransferDirection {
    UPLOAD_URI,
    UPLOAD_CACHE,
    DOWNLOAD_FILE,
    DOWNLOAD_BATCH
}

enum class TransferTaskStatus {
    QUEUED,
    PREPARING,
    RUNNING,
    VERIFYING,
    PAUSED,
    PENDING_RESUME,
    COMPLETED,
    FAILED,
    CANCELED
}

/**
 * Range 分片进度：[start, end] 闭区间内已确切落盘写入的连续字节数 written。
 */
data class RangeSegmentState(
    val index: Int,
    val start: Long,
    val end: Long,
    val written: Long
) {
    val length: Long
        get() = if (end >= start) (end - start + 1L) else 0L

    val isComplete: Boolean
        get() = start >= 0L && end >= start && written == (end - start + 1L)

    val remaining: Long
        get() = (length - written).coerceAtLeast(0L)

    val nextOffset: Long
        get() = start + written
}

/**
 * 持久化传输队列任务记录（严禁写入直链 URL、密码、Token 或 Authorization 头）。
 */
data class TransferTaskRecord(
    val taskId: String,
    val batchId: String,
    val accountScope: String,
    val direction: TransferDirection,
    val sourceRef: String,
    val targetPath: String,
    val fileName: String,
    val relativeSubDir: String = "",
    val totalBytes: Long = -1L,
    val transferredBytes: Long = 0L,
    val versionTag: String = "",
    val status: TransferTaskStatus = TransferTaskStatus.QUEUED,
    val segments: List<RangeSegmentState> = emptyList(),
    val partFileName: String = "",
    val errorCategory: String = "",
    val errorMessage: String = "",
    val retryCount: Int = 0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

data class BatchEntrySpec(
    val remotePath: String,
    val name: String,
    val isDir: Boolean
)

/**
 * 断点续传与队列调度纯函数引擎（无 Android Context 依赖，支持离线 JVM 单测）。
 */
object TransferResumePlanner {
    const val DEFAULT_MIN_MULTIPART_BYTES = 4L * 1024L * 1024L
    const val DEFAULT_MAX_PARTS = 4
    private val CONTENT_RANGE_REGEX = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)

    fun planSegments(
        totalBytes: Long,
        minMultiPartBytes: Long = DEFAULT_MIN_MULTIPART_BYTES,
        maxParts: Int = DEFAULT_MAX_PARTS
    ): List<RangeSegmentState> {
        if (totalBytes <= 0L) return emptyList()
        if (totalBytes < minMultiPartBytes || maxParts <= 1) {
            return listOf(RangeSegmentState(index = 0, start = 0L, end = totalBytes - 1L, written = 0L))
        }
        val parts = maxParts.toLong().coerceAtMost(totalBytes).toInt()
        val baseSize = totalBytes / parts
        val list = ArrayList<RangeSegmentState>(parts)
        for (i in 0 until parts) {
            val start = i.toLong() * baseSize
            val end = if (i == parts - 1) totalBytes - 1L else (i + 1L) * baseSize - 1L
            list.add(RangeSegmentState(index = i, start = start, end = end, written = 0L))
        }
        return list
    }

    fun validateRangeResponse(
        httpCode: Int,
        contentRangeHeader: String?,
        expectedStart: Long,
        expectedEnd: Long,
        expectedTotal: Long
    ): Result<Long> {
        if (httpCode == 200) {
            return Result.failure(IllegalStateException("服务端未响应分段请求，请从头重新下载"))
        }
        if (httpCode != 206) {
            return Result.failure(IllegalStateException("分段请求失败 HTTP $httpCode"))
        }
        val raw = contentRangeHeader?.trim().orEmpty()
        val match = CONTENT_RANGE_REGEX.matchEntire(raw)
            ?: return Result.failure(IllegalStateException("服务端未返回有效的 Content-Range 头"))
        val actualStart = match.groupValues[1].toLongOrNull()
            ?: return Result.failure(IllegalStateException("Content-Range 起始偏移无效"))
        val actualEnd = match.groupValues[2].toLongOrNull()
            ?: return Result.failure(IllegalStateException("Content-Range 结束偏移无效"))
        val totalToken = match.groupValues[3]
        val actualTotal = if (totalToken == "*") {
            return Result.failure(IllegalStateException("服务端未返回明确文件总长度"))
        } else {
            totalToken.toLongOrNull()
                ?: return Result.failure(IllegalStateException("Content-Range 总长度无效"))
        }
        if (actualStart > actualEnd || actualEnd >= actualTotal) {
            return Result.failure(IllegalStateException("Content-Range 区间越界"))
        }
        if (actualStart != expectedStart || actualEnd != expectedEnd) {
            return Result.failure(IllegalStateException("Content-Range 区间不匹配"))
        }
        if (expectedTotal >= 0L && actualTotal != expectedTotal) {
            return Result.failure(IllegalStateException("Content-Range 总长度不一致"))
        }
        return Result.success(actualTotal)
    }

    fun canResumeWithVersion(
        savedVersionTag: String,
        currentVersionTag: String,
        savedTotalBytes: Long,
        currentTotalBytes: Long
    ): Boolean {
        val saved = savedVersionTag.trim()
        val current = currentVersionTag.trim()
        if (saved.isEmpty() || current.isEmpty()) return false
        if (savedTotalBytes < 0L || currentTotalBytes < 0L) return false
        return saved == current && savedTotalBytes == currentTotalBytes
    }

    fun isAllSegmentsComplete(segments: List<RangeSegmentState>, totalBytes: Long): Boolean {
        if (totalBytes < 0L) return false
        if (totalBytes == 0L) return true
        if (segments.isEmpty()) return false
        val sorted = segments.sortedBy { it.start }
        var expectedStart = 0L
        for (seg in sorted) {
            if (seg.start != expectedStart) return false
            if (seg.end < seg.start) return false
            val expectedLen = seg.end - seg.start + 1L
            if (seg.written != expectedLen) return false
            expectedStart = seg.end + 1L
        }
        return expectedStart == totalBytes
    }

    fun recoverTasksAfterRestart(tasks: List<TransferTaskRecord>, nowMs: Long): List<TransferTaskRecord> {
        return tasks.map { task ->
            when (task.status) {
                TransferTaskStatus.RUNNING,
                TransferTaskStatus.PREPARING,
                TransferTaskStatus.VERIFYING -> {
                    val isUpload = task.direction == TransferDirection.UPLOAD_URI ||
                        task.direction == TransferDirection.UPLOAD_CACHE
                    task.copy(
                        status = TransferTaskStatus.PENDING_RESUME,
                        errorCategory = "INTERRUPTED",
                        errorMessage = if (isUpload) "上次中断，可重传" else "上次中断，可继续",
                        updatedAtMs = nowMs
                    )
                }
                else -> task
            }
        }
    }

    fun computeNextRunnableTask(
        tasks: List<TransferTaskRecord>,
        activeAccountScope: String
    ): TransferTaskRecord? {
        return tasks
            .asSequence()
            .filter { it.status == TransferTaskStatus.QUEUED }
            .filter { it.accountScope.isBlank() || it.accountScope == activeAccountScope }
            .minWithOrNull(compareBy<TransferTaskRecord> { it.createdAtMs })
    }

    fun buildVersionTag(
        etag: String?,
        lastModified: String?,
        totalBytes: Long,
        metaModified: String? = null,
        metaSize: Long = -1L
    ): String {
        val cleanEtag = etag?.trim().orEmpty()
        val cleanLm = lastModified?.trim().orEmpty()
        val cleanMetaMod = metaModified?.trim().orEmpty()
        val effectiveSize = if (totalBytes >= 0L) totalBytes else metaSize
        if (effectiveSize < 0L) return ""
        if (cleanEtag.isNotEmpty() || cleanLm.isNotEmpty()) {
            return "http|e=$cleanEtag|lm=$cleanLm|len=$effectiveSize"
        }
        if (cleanMetaMod.isNotEmpty() && metaSize >= 0L && effectiveSize == metaSize) {
            return "meta|m=$cleanMetaMod|len=$effectiveSize"
        }
        return ""
    }

    fun sanitizeSourceRef(sourceRef: String): String {
        val trimmed = sourceRef.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        return trimmed
    }

    fun isTerminalStatus(status: TransferTaskStatus): Boolean {
        return status == TransferTaskStatus.COMPLETED || status == TransferTaskStatus.CANCELED
    }
}

/**
 * Range 分片通道写入器：严格校验实际写入字节数并支持随时中断。
 */
object RangeSegmentWriter {
    fun copyStreamToChannel(
        input: InputStream,
        channel: FileChannel,
        startOffset: Long,
        expectedBytes: Long,
        isAborted: () -> Boolean,
        onChunkWritten: (deltaBytes: Long, totalWrittenInCall: Long) -> Unit
    ): Long {
        val buf = ByteArray(64 * 1024)
        var writePos = startOffset
        var writtenInCall = 0L
        while (writtenInCall < expectedBytes) {
            if (isAborted()) throw CancellationException("Transfer aborted")
            val toRead = minOf(buf.size.toLong(), expectedBytes - writtenInCall).toInt()
            val read = input.read(buf, 0, toRead)
            if (read < 0) break
            if (read == 0) continue
            val bb = ByteBuffer.wrap(buf, 0, read)
            while (bb.hasRemaining()) {
                val w = channel.write(bb, writePos)
                if (w <= 0) throw IOException("写入续传分片失败")
                writePos += w
            }
            writtenInCall += read
            onChunkWritten(read.toLong(), writtenInCall)
        }
        if (writtenInCall < expectedBytes) {
            throw IOException("分段数据流提前结束 ($writtenInCall/$expectedBytes)")
        }
        return writtenInCall
    }
}

/**
 * 纯 Kotlin JSON 编解码（无 Android / org.json 依赖）。
 */
internal object TransferQueueJsonCodec {
    private const val SCHEMA_VERSION = 1

    fun encodeTasks(tasks: List<TransferTaskRecord>): String {
        val sb = StringBuilder(512)
        sb.append("{\"version\":").append(SCHEMA_VERSION).append(",\"tasks\":[")
        tasks.forEachIndexed { idx, task ->
            if (idx > 0) sb.append(',')
            appendTaskJson(sb, task)
        }
        sb.append("]}")
        return sb.toString()
    }

    fun decodeTasks(raw: String): List<TransferTaskRecord> {
        if (raw.isBlank()) return emptyList()
        val parsed = MiniJsonParser(raw).parseValue() as? Map<*, *> ?: return emptyList()
        val list = parsed["tasks"] as? List<*> ?: return emptyList()
        val out = ArrayList<TransferTaskRecord>(list.size)
        for (entry in list) {
            val map = entry as? Map<*, *> ?: continue
            parseTask(map)?.let { out.add(it) }
        }
        return out
    }

    fun encodeBatchEntries(entries: List<BatchEntrySpec>): String {
        val sb = StringBuilder()
        sb.append('[')
        entries.forEachIndexed { idx, e ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            appendStringField(sb, "p", TransferResumePlanner.sanitizeSourceRef(e.remotePath))
            sb.append(',')
            appendStringField(sb, "n", e.name)
            sb.append(",\"d\":").append(e.isDir)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeBatchEntries(raw: String): List<BatchEntrySpec> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { MiniJsonParser(raw).parseValue() as? List<*> }.getOrNull() ?: return emptyList()
        val out = ArrayList<BatchEntrySpec>(arr.size)
        for (item in arr) {
            val map = item as? Map<*, *> ?: continue
            val path = (map["p"] as? String).orEmpty()
            val name = (map["n"] as? String).orEmpty()
            val isDir = (map["d"] as? Boolean) ?: false
            if (path.isNotBlank()) {
                out.add(BatchEntrySpec(path, name.ifBlank { path.substringAfterLast('/') }, isDir))
            }
        }
        return out
    }

    private fun appendTaskJson(sb: StringBuilder, t: TransferTaskRecord) {
        val safeSource = if (t.direction == TransferDirection.DOWNLOAD_BATCH) {
            t.sourceRef
        } else {
            TransferResumePlanner.sanitizeSourceRef(t.sourceRef)
        }
        sb.append('{')
        appendStringField(sb, "taskId", t.taskId); sb.append(',')
        appendStringField(sb, "batchId", t.batchId); sb.append(',')
        appendStringField(sb, "accountScope", t.accountScope); sb.append(',')
        appendStringField(sb, "direction", t.direction.name); sb.append(',')
        appendStringField(sb, "sourceRef", safeSource); sb.append(',')
        appendStringField(sb, "targetPath", t.targetPath); sb.append(',')
        appendStringField(sb, "fileName", t.fileName); sb.append(',')
        appendStringField(sb, "relativeSubDir", t.relativeSubDir); sb.append(',')
        sb.append("\"totalBytes\":").append(t.totalBytes).append(',')
        sb.append("\"transferredBytes\":").append(t.transferredBytes).append(',')
        appendStringField(sb, "versionTag", t.versionTag); sb.append(',')
        appendStringField(sb, "status", t.status.name); sb.append(',')
        sb.append("\"segments\":[")
        t.segments.forEachIndexed { sIdx, s ->
            if (sIdx > 0) sb.append(',')
            sb.append("{\"index\":").append(s.index)
                .append(",\"start\":").append(s.start)
                .append(",\"end\":").append(s.end)
                .append(",\"written\":").append(s.written).append('}')
        }
        sb.append("],")
        appendStringField(sb, "partFileName", t.partFileName); sb.append(',')
        appendStringField(sb, "errorCategory", t.errorCategory); sb.append(',')
        appendStringField(sb, "errorMessage", t.errorMessage); sb.append(',')
        sb.append("\"retryCount\":").append(t.retryCount).append(',')
        sb.append("\"createdAtMs\":").append(t.createdAtMs).append(',')
        sb.append("\"updatedAtMs\":").append(t.updatedAtMs)
        sb.append('}')
    }

    private fun parseTask(map: Map<*, *>): TransferTaskRecord? {
        val taskId = (map["taskId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val dirName = (map["direction"] as? String) ?: return null
        val direction = runCatching { TransferDirection.valueOf(dirName) }.getOrNull() ?: return null
        val statusName = (map["status"] as? String) ?: TransferTaskStatus.QUEUED.name
        val status = runCatching { TransferTaskStatus.valueOf(statusName) }.getOrNull()
            ?: TransferTaskStatus.QUEUED
        val segList = (map["segments"] as? List<*>)?.mapNotNull { segAny ->
            val seg = segAny as? Map<*, *> ?: return@mapNotNull null
            RangeSegmentState(
                index = (seg["index"] as? Number)?.toInt() ?: return@mapNotNull null,
                start = (seg["start"] as? Number)?.toLong() ?: return@mapNotNull null,
                end = (seg["end"] as? Number)?.toLong() ?: return@mapNotNull null,
                written = (seg["written"] as? Number)?.toLong() ?: 0L
            )
        }.orEmpty()
        return TransferTaskRecord(
            taskId = taskId,
            batchId = (map["batchId"] as? String).orEmpty(),
            accountScope = (map["accountScope"] as? String).orEmpty(),
            direction = direction,
            sourceRef = (map["sourceRef"] as? String).orEmpty(),
            targetPath = (map["targetPath"] as? String).orEmpty(),
            fileName = (map["fileName"] as? String).orEmpty(),
            relativeSubDir = (map["relativeSubDir"] as? String).orEmpty(),
            totalBytes = (map["totalBytes"] as? Number)?.toLong() ?: -1L,
            transferredBytes = (map["transferredBytes"] as? Number)?.toLong() ?: 0L,
            versionTag = (map["versionTag"] as? String).orEmpty(),
            status = status,
            segments = segList,
            partFileName = (map["partFileName"] as? String).orEmpty(),
            errorCategory = (map["errorCategory"] as? String).orEmpty(),
            errorMessage = (map["errorMessage"] as? String).orEmpty(),
            retryCount = (map["retryCount"] as? Number)?.toInt() ?: 0,
            createdAtMs = (map["createdAtMs"] as? Number)?.toLong() ?: 0L,
            updatedAtMs = (map["updatedAtMs"] as? Number)?.toLong() ?: 0L
        )
    }

    private fun appendStringField(sb: StringBuilder, key: String, value: String) {
        appendJsonString(sb, key)
        sb.append(':')
        appendJsonString(sb, value)
    }

    private fun appendJsonString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) return null
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') break
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') break
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == '}') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == ']') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\' && pos < src.length) {
                    val esc = src[pos++]
                    when (esc) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= src.length) {
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    pos += 4
                                }
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else if (src.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                pos++
                false
            }
        }

        private fun parseNull(): Any? {
            if (src.startsWith("null", pos)) pos += 4 else pos++
            return null
        }

        private fun parseNumber(): Number {
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: 0.0
            } else {
                token.toLongOrNull() ?: 0L
            }
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}

/**
 * 传输队列原子磁盘存储（纯 File 依赖，支持离线 JVM 单测）。
 */
class TransferQueueStorage(private val rootDir: File) {
    private val queueFile = File(rootDir, QUEUE_FILE_NAME)
    private val tempFile = File(rootDir, "$QUEUE_FILE_NAME.tmp")
    private val partsDir = File(rootDir, PARTS_DIR_NAME)
    private val lock = Any()

    fun load(
        recoverInterrupted: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): List<TransferTaskRecord> = synchronized(lock) {
        val raw = if (queueFile.exists()) {
            runCatching { queueFile.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        val parsed = runCatching { TransferQueueJsonCodec.decodeTasks(raw) }.getOrDefault(emptyList())
        if (!recoverInterrupted) return@synchronized parsed
        val recovered = TransferResumePlanner.recoverTasksAfterRestart(parsed, nowMs)
        if (recovered != parsed) {
            writeAtomically(TransferQueueJsonCodec.encodeTasks(recovered))
        }
        recovered
    }

    fun save(tasks: List<TransferTaskRecord>): Unit = synchronized(lock) {
        writeAtomically(TransferQueueJsonCodec.encodeTasks(tasks))
    }

    fun mutate(transform: (List<TransferTaskRecord>) -> List<TransferTaskRecord>): List<TransferTaskRecord> =
        synchronized(lock) {
            val current = loadNoLock()
            val updated = transform(current)
            if (updated != current) {
                writeAtomically(TransferQueueJsonCodec.encodeTasks(updated))
            }
            updated
        }

    fun enqueue(newTasks: List<TransferTaskRecord>): List<TransferTaskRecord> {
        if (newTasks.isEmpty()) return load(recoverInterrupted = false)
        return mutate { current -> current + newTasks }
    }

    fun updateTask(taskId: String, transform: (TransferTaskRecord) -> TransferTaskRecord): List<TransferTaskRecord> {
        return mutate { current ->
            current.map { if (it.taskId == taskId) transform(it) else it }
        }
    }

    fun replaceTaskWithSubtasks(taskId: String, subtasks: List<TransferTaskRecord>): List<TransferTaskRecord> {
        return mutate { current ->
            val out = ArrayList<TransferTaskRecord>(current.size + subtasks.size)
            for (t in current) {
                if (t.taskId == taskId) {
                    out.addAll(subtasks)
                } else {
                    out.add(t)
                }
            }
            out
        }
    }

    fun cancelTask(taskId: String, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> {
        val updated = mutate { current ->
            current.map { t ->
                if (t.taskId == taskId && !TransferResumePlanner.isTerminalStatus(t.status)) {
                    t.copy(
                        status = TransferTaskStatus.CANCELED,
                        errorCategory = "CANCELED",
                        errorMessage = "已取消",
                        updatedAtMs = nowMs
                    )
                } else {
                    t
                }
            }
        }
        deletePartFile(taskId)
        return updated
    }

    fun pauseTask(
        taskId: String,
        reason: String = "已暂停，可继续",
        nowMs: Long = System.currentTimeMillis()
    ): List<TransferTaskRecord> {
        return mutate { current ->
            current.map { t ->
                if (t.taskId == taskId &&
                    (t.status == TransferTaskStatus.RUNNING ||
                        t.status == TransferTaskStatus.PREPARING ||
                        t.status == TransferTaskStatus.VERIFYING ||
                        t.status == TransferTaskStatus.QUEUED)
                ) {
                    t.copy(
                        status = TransferTaskStatus.PAUSED,
                        errorCategory = "PAUSED",
                        errorMessage = reason,
                        updatedAtMs = nowMs
                    )
                } else {
                    t
                }
            }
        }
    }

    fun resumeTask(taskId: String, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> {
        return mutate { current ->
            current.map { t ->
                if (t.taskId == taskId &&
                    (t.status == TransferTaskStatus.PAUSED ||
                        t.status == TransferTaskStatus.PENDING_RESUME ||
                        t.status == TransferTaskStatus.FAILED)
                ) {
                    t.copy(
                        status = TransferTaskStatus.QUEUED,
                        errorCategory = "",
                        errorMessage = "",
                        updatedAtMs = nowMs
                    )
                } else {
                    t
                }
            }
        }
    }

    fun retryTask(taskId: String, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> {
        return mutate { current ->
            current.map { t ->
                if (t.taskId == taskId &&
                    (t.status == TransferTaskStatus.FAILED ||
                        t.status == TransferTaskStatus.CANCELED ||
                        t.status == TransferTaskStatus.PENDING_RESUME ||
                        t.status == TransferTaskStatus.PAUSED)
                ) {
                    t.copy(
                        status = TransferTaskStatus.QUEUED,
                        errorCategory = "",
                        errorMessage = "",
                        retryCount = t.retryCount + 1,
                        updatedAtMs = nowMs
                    )
                } else {
                    t
                }
            }
        }
    }

    fun removeTask(taskId: String): List<TransferTaskRecord> {
        val updated = mutate { current -> current.filterNot { it.taskId == taskId } }
        deletePartFile(taskId)
        return updated
    }

    fun clearFinishedHistory(): List<TransferTaskRecord> {
        val removedIds = ArrayList<String>()
        val updated = mutate { current ->
            current.filter { t ->
                val keep = !TransferResumePlanner.isTerminalStatus(t.status)
                if (!keep) removedIds.add(t.taskId)
                keep
            }
        }
        removedIds.forEach { deletePartFile(it) }
        return updated
    }

    fun pauseOtherAccountActiveTasks(
        activeAccountScope: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<TransferTaskRecord> {
        return mutate { current ->
            current.map { t ->
                val mismatch = t.accountScope.isNotBlank() && t.accountScope != activeAccountScope
                val isActive = t.status == TransferTaskStatus.RUNNING ||
                    t.status == TransferTaskStatus.PREPARING ||
                    t.status == TransferTaskStatus.VERIFYING
                if (mismatch && isActive) {
                    t.copy(
                        status = TransferTaskStatus.PAUSED,
                        errorCategory = "ACCOUNT_SWITCHED",
                        errorMessage = "已切换账号，任务已暂停",
                        updatedAtMs = nowMs
                    )
                } else {
                    t
                }
            }
        }
    }

    fun partFileFor(taskId: String): File {
        val safeId = taskId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('.')
            .ifBlank { "task_part" }
        if (!partsDir.exists()) partsDir.mkdirs()
        return File(partsDir, "$safeId.part")
    }

    fun deletePartFile(taskId: String): Boolean {
        val f = partFileFor(taskId)
        return !f.exists() || f.delete()
    }

    private fun loadNoLock(): List<TransferTaskRecord> {
        if (!queueFile.exists()) return emptyList()
        val raw = runCatching { queueFile.readText(Charsets.UTF_8) }.getOrDefault("")
        return runCatching { TransferQueueJsonCodec.decodeTasks(raw) }.getOrDefault(emptyList())
    }

    private fun writeAtomically(jsonText: String) {
        if (!rootDir.exists()) rootDir.mkdirs()
        if (tempFile.exists()) tempFile.delete()
        tempFile.outputStream().use { out ->
            out.write(jsonText.toByteArray(Charsets.UTF_8))
            runCatching { out.fd.sync() }
        }
        if (!tempFile.renameTo(queueFile)) {
            if (queueFile.exists()) queueFile.delete()
            if (!tempFile.renameTo(queueFile)) {
                queueFile.writeText(jsonText, Charsets.UTF_8)
                tempFile.delete()
            }
        }
    }

    companion object {
        const val QUEUE_FILE_NAME = "transfer_queue_v1.json"
        const val PARTS_DIR_NAME = "transfer_parts"
    }
}

/**
 * Android 上下文绑定的传输队列持久化仓库。
 */
class TransferQueueStore(context: Context) {
    private val storage = TransferQueueStorage(context.applicationContext.filesDir)

    fun load(recoverInterrupted: Boolean = true, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> =
        storage.load(recoverInterrupted, nowMs)

    fun save(tasks: List<TransferTaskRecord>) = storage.save(tasks)

    fun mutate(transform: (List<TransferTaskRecord>) -> List<TransferTaskRecord>): List<TransferTaskRecord> =
        storage.mutate(transform)

    fun enqueue(newTasks: List<TransferTaskRecord>): List<TransferTaskRecord> = storage.enqueue(newTasks)

    fun updateTask(taskId: String, transform: (TransferTaskRecord) -> TransferTaskRecord): List<TransferTaskRecord> =
        storage.updateTask(taskId, transform)

    fun replaceTaskWithSubtasks(taskId: String, subtasks: List<TransferTaskRecord>): List<TransferTaskRecord> =
        storage.replaceTaskWithSubtasks(taskId, subtasks)

    fun cancelTask(taskId: String, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> =
        storage.cancelTask(taskId, nowMs)

    fun pauseTask(
        taskId: String,
        reason: String = "已暂停，可继续",
        nowMs: Long = System.currentTimeMillis()
    ): List<TransferTaskRecord> = storage.pauseTask(taskId, reason, nowMs)

    fun resumeTask(taskId: String, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> =
        storage.resumeTask(taskId, nowMs)

    fun retryTask(taskId: String, nowMs: Long = System.currentTimeMillis()): List<TransferTaskRecord> =
        storage.retryTask(taskId, nowMs)

    fun removeTask(taskId: String): List<TransferTaskRecord> = storage.removeTask(taskId)

    fun clearFinishedHistory(): List<TransferTaskRecord> = storage.clearFinishedHistory()

    fun pauseOtherAccountActiveTasks(
        activeAccountScope: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<TransferTaskRecord> = storage.pauseOtherAccountActiveTasks(activeAccountScope, nowMs)

    fun partFileFor(taskId: String): File = storage.partFileFor(taskId)

    fun deletePartFile(taskId: String): Boolean = storage.deletePartFile(taskId)
}
