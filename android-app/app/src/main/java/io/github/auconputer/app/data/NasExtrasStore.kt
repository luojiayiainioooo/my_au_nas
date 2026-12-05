package io.github.auconputer.app.data

import android.content.Context
import org.json.JSONObject

data class TrashOriginRecord(
    val originalDir: String,
    val originalName: String
)

/**
 * 轻 NAS 扩展本地持久化存储：
 * 1. 音视频断点续播位置记忆
 * 2. 回收站原路径映射（支持一键还原）
 * 3. 手机相册自动备份开关与增量去重记录
 */
class NasExtrasStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nas_extras_v1", Context.MODE_PRIVATE)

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
    fun recordTrashOrigin(trashName: String, originalDir: String, originalName: String) {
        val raw = prefs.getString("trash_origins", "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        root.put(trashName, JSONObject().apply {
            put("dir", originalDir)
            put("name", originalName)
        })
        prefs.edit().putString("trash_origins", root.toString()).apply()
    }

    fun getTrashOrigin(trashName: String): TrashOriginRecord? {
        val raw = prefs.getString("trash_origins", "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val o = root.optJSONObject(trashName) ?: return null
        return TrashOriginRecord(
            originalDir = o.optString("dir", "/Inbox"),
            originalName = o.optString("name", trashName)
        )
    }

    fun removeTrashOrigin(trashName: String) {
        val raw = prefs.getString("trash_origins", "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        root.remove(trashName)
        prefs.edit().putString("trash_origins", root.toString()).apply()
    }

    fun clearTrashOrigins() {
        prefs.edit().remove("trash_origins").apply()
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

    var lastBackupTimeMs: Long
        get() = prefs.getLong("photo_last_backup_ms", 0L)
        set(v) = prefs.edit().putLong("photo_last_backup_ms", v).apply()

    fun getBackedUpSignatures(): MutableSet<String> {
        return prefs.getStringSet("photo_backed_sigs", emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    fun addBackedUpSignature(sig: String) {
        val set = getBackedUpSignatures()
        set.add(sig)
        prefs.edit().putStringSet("photo_backed_sigs", set).apply()
    }

    fun getBackedUpCount(): Int = prefs.getStringSet("photo_backed_sigs", emptySet())?.size ?: 0
}
