package io.github.auconputer.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 轻 NAS 扩展本地持久化存储：
 * 1. 音视频断点续播位置记忆
 * 2. 回收站原路径映射（支持一键还原）与异常待核对操作队列
 * 3. 手机相册自动备份开关与增量去重记录
 */
class NasExtrasStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nas_extras_v1", Context.MODE_PRIVATE)
    private val trashLock = Any()

    // --- 断点续播 ---
    fun savePlaybackPosition(mediaKey: String, positionMs: Long, durationMs: Long) {
        if (mediaKey.isBlank() || durationMs <= 0L) return
        val key = "pos_${mediaKey.hashCode()}"
        // 播到 95% 以上或不足 3 秒则清空续播记录
        if (positionMs < 3_000L || positionMs.toDouble() / durationMs.toDouble() >= 0.95) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putLong(key, positionMs).apply()
        }
    }

    fun getPlaybackPosition(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        return prefs.getLong("pos_${mediaKey.hashCode()}", 0L)
    }

    // --- 回收站原路径 ---
    fun recordTrashOrigin(
        trashName: String,
        originalDir: String,
        originalName: String,
        deletedAt: Long = System.currentTimeMillis()
    ) {
        synchronized(trashLock) {
            val raw = prefs.getString("trash_origins", "{}") ?: "{}"
            val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
            root.put(trashName, JSONObject().apply {
                put("dir", originalDir)
                put("name", originalName)
                put("deletedAt", deletedAt)
            })
            prefs.edit().putString("trash_origins", root.toString()).apply()
        }
    }

    fun getTrashOrigin(trashName: String): TrashOriginRecord? = synchronized(trashLock) {
        val raw = prefs.getString("trash_origins", "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val o = root.optJSONObject(trashName) ?: return null
        val dir = o.optString("dir", "").ifBlank { "/Inbox" }
        val name = o.optString("name", "").ifBlank { trashName }
        TrashOriginRecord(
            originalDir = dir,
            originalName = name,
            deletedAt = o.optLong("deletedAt", 0L)
        )
    }

    fun removeTrashOrigin(trashName: String) {
        synchronized(trashLock) {
            val raw = prefs.getString("trash_origins", "{}") ?: "{}"
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
            root.remove(trashName)
            prefs.edit().putString("trash_origins", root.toString()).apply()
        }
    }

    fun clearTrashOrigins() {
        synchronized(trashLock) {
            prefs.edit().remove("trash_origins").apply()
        }
    }

    fun clearTrashOriginsExcept(keepTrashNames: Set<String>) {
        synchronized(trashLock) {
            if (keepTrashNames.isEmpty()) {
                prefs.edit().remove("trash_origins").apply()
                return
            }
            val raw = prefs.getString("trash_origins", "{}") ?: "{}"
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
            val kept = JSONObject()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k in keepTrashNames) {
                    val obj = root.optJSONObject(k)
                    if (obj != null) kept.put(k, obj)
                }
            }
            prefs.edit().putString("trash_origins", kept.toString()).apply()
        }
    }

    // --- 回收站异常待核对操作队列 ---
    fun recordPendingTrashOp(op: PendingTrashOp) {
        synchronized(trashLock) {
            val current = readPendingTrashOpsLocked().filterNot { it.opId == op.opId }.toMutableList()
            current.add(op)
            writePendingTrashOpsLocked(current)
        }
    }

    fun getPendingTrashOps(): List<PendingTrashOp> = synchronized(trashLock) {
        readPendingTrashOpsLocked()
    }

    fun removePendingTrashOp(opId: String) {
        synchronized(trashLock) {
            val filtered = readPendingTrashOpsLocked().filterNot { it.opId == opId }
            writePendingTrashOpsLocked(filtered)
        }
    }

    fun getPendingStagingNames(): Set<String> = synchronized(trashLock) {
        readPendingTrashOpsLocked()
            .mapNotNull { op -> op.stagingName.takeIf { it.isNotBlank() } }
            .toSet()
    }

    fun asTrashStatePort(): TrashStatePort = object : TrashStatePort {
        override fun recordOrigin(trashName: String, originalDir: String, originalName: String, deletedAt: Long) =
            recordTrashOrigin(trashName, originalDir, originalName, deletedAt)

        override fun getOrigin(trashName: String): TrashOriginRecord? =
            getTrashOrigin(trashName)

        override fun removeOrigin(trashName: String) =
            removeTrashOrigin(trashName)

        override fun recordPending(op: PendingTrashOp) =
            recordPendingTrashOp(op)

        override fun getPendings(): List<PendingTrashOp> =
            getPendingTrashOps()

        override fun removePending(opId: String) =
            removePendingTrashOp(opId)
    }

    private fun readPendingTrashOpsLocked(): List<PendingTrashOp> {
        val raw = prefs.getString("pending_trash_ops_json", "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = ArrayList<PendingTrashOp>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val opId = o.optString("opId", "")
            if (opId.isBlank()) continue
            list += PendingTrashOp(
                opId = opId,
                opType = o.optString("opType", ""),
                srcDir = o.optString("srcDir", ""),
                originalName = o.optString("originalName", ""),
                dstDir = o.optString("dstDir", ""),
                targetName = o.optString("targetName", ""),
                stagingName = o.optString("stagingName", ""),
                stagePhase = o.optString("stagePhase", ""),
                createdAtMs = o.optLong("createdAtMs", 0L),
                detail = o.optString("detail", "")
            )
        }
        return list
    }

    private fun writePendingTrashOpsLocked(list: List<PendingTrashOp>) {
        if (list.isEmpty()) {
            prefs.edit().remove("pending_trash_ops_json").commit()
            return
        }
        val arr = JSONArray()
        for (op in list) {
            arr.put(JSONObject().apply {
                put("opId", op.opId)
                put("opType", op.opType)
                put("srcDir", op.srcDir)
                put("originalName", op.originalName)
                put("dstDir", op.dstDir)
                put("targetName", op.targetName)
                put("stagingName", op.stagingName)
                put("stagePhase", op.stagePhase)
                put("createdAtMs", op.createdAtMs)
                put("detail", op.detail)
            })
        }
        prefs.edit().putString("pending_trash_ops_json", arr.toString()).commit()
    }

    // --- 相册自动备份 ---
    var photoAutoBackupEnabled: Boolean
        get() = prefs.getBoolean("photo_auto_enabled", false)
        set(v) = prefs.edit().putBoolean("photo_auto_enabled", v).apply()

    var photoWifiOnly: Boolean
        get() = prefs.getBoolean("photo_wifi_only", true)
        set(v) = prefs.edit().putBoolean("photo_wifi_only", v).apply()

    var photoBackupDir: String
        get() = prefs.getString("photo_backup_dir", "/Backups/Photos") ?: "/Backups/Photos"
        set(v) = prefs.edit().putString("photo_backup_dir", v.ifBlank { "/Backups/Photos" }).apply()

    /** 备份筛选：all=全部(图片+视频), image=仅图片, video=仅视频 */
    var photoBackupFilter: String
        get() = prefs.getString("photo_backup_filter", "all") ?: "all"
        set(v) = prefs.edit().putString("photo_backup_filter", v).apply()

    /** 是否按中文子目录「图片」「视频」分类归档 */
    var photoSplitByType: Boolean
        get() = prefs.getBoolean("photo_split_by_type", true)
        set(v) = prefs.edit().putBoolean("photo_split_by_type", v).apply()

    /** B08: 排除截图目录 */
    var photoExcludeScreenshots: Boolean
        get() = prefs.getBoolean("photo_exclude_screenshots", false)
        set(v) = prefs.edit().putBoolean("photo_exclude_screenshots", v).apply()

    /** B08: 仅在充电时自动备份 */
    var photoChargingOnly: Boolean
        get() = prefs.getBoolean("photo_charging_only", false)
        set(v) = prefs.edit().putBoolean("photo_charging_only", v).apply()

    /** B08: 相册白名单（逗号分隔，留空代表全部相册） */
    var photoAlbumWhitelist: String
        get() = prefs.getString("photo_album_whitelist", "") ?: ""
        set(v) = prefs.edit().putString("photo_album_whitelist", v.trim()).apply()

    /** B08: 计划备份时段（如 23:00-07:00，留空代表不限） */
    var photoScheduleWindow: String
        get() = prefs.getString("photo_schedule_window", "") ?: ""
        set(v) = prefs.edit().putString("photo_schedule_window", v.trim()).apply()

    var lastBackupTimeMs: Long
        get() = prefs.getLong("photo_last_backup_ms", 0L)
        set(v) = prefs.edit().putLong("photo_last_backup_ms", v).apply()

    fun getBackedUpSignatures(): MutableSet<String> {
        return prefs.getStringSet("photo_backed_sigs", emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    fun addBackedUpSignature(sig: String) {
        synchronized(trashLock) {
            val set = getBackedUpSignatures()
            set.add(sig)
            prefs.edit().putStringSet("photo_backed_sigs", set).apply()
        }
    }

    fun getBackedUpCount(): Int = prefs.getStringSet("photo_backed_sigs", emptySet())?.size ?: 0
}
