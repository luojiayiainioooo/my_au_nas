package io.github.auconputer.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Preset folder colors (Apple-like hues).
 */
enum class FolderColorTag(val key: String, val label: String, val argb: Long) {
    BLUE("blue", "蓝", 0xFF0A84FF),
    GREEN("green", "绿", 0xFF30D158),
    ORANGE("orange", "橙", 0xFFFF9F0A),
    PURPLE("purple", "紫", 0xFFBF5AF2),
    PINK("pink", "粉", 0xFFFF375F),
    TEAL("teal", "青", 0xFF64D2FF),
    YELLOW("yellow", "黄", 0xFFFFD60A);

    companion object {
        fun fromKey(key: String?): FolderColorTag? {
            if (key == null) return null
            for (v in values()) {
                if (v.key.equals(key, ignoreCase = true)) return v
            }
            return null
        }
    }
}

/**
 * Thread-safe persistent store for folder colors and file tags, partitioned by account scope.
 *
 * Storage layout: one JSON blob per scope in SharedPreferences:
 * {
 *   "dirColors": { "/path": "blue", ... },
 *   "fileTags":  { "/path": ["tag1", "tag2"], ... }
 * }
 *
 * Every mutation bumps [version], which callers can observe to refresh their views.
 */
class FileTagAndColorStore private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _version = MutableStateFlow(0)

    /** Monotonically increasing counter, incremented after every successful mutation. */
    val version: StateFlow<Int> = _version.asStateFlow()

    // ---------------------------------------------------------------------
    // Folder colors
    // ---------------------------------------------------------------------

    @Synchronized
    fun setDirColor(
        scope: String,
        dirPath: String,
        colorKey: String?,
        protectedPrefixes: Set<String> = emptySet()
    ): Boolean {
        val path = normalizePath(dirPath) ?: return false
        if (isBlockedPath(path, protectedPrefixes)) return false

        val store = loadScope(scope)
        val dirColors = store.optJSONObject(KEY_DIR_COLORS) ?: JSONObject()

        if (colorKey == null || colorKey.isBlank()) {
            if (!dirColors.has(path)) return true
            dirColors.remove(path)
            store.put(KEY_DIR_COLORS, dirColors)
            saveScope(scope, store)
            bumpVersion()
            return true
        }

        val color = FolderColorTag.fromKey(colorKey) ?: return false
        val existing = if (dirColors.has(path)) dirColors.optString(path) else null
        if (existing != null && existing == color.key) return true

        dirColors.put(path, color.key)
        store.put(KEY_DIR_COLORS, dirColors)
        saveScope(scope, store)
        bumpVersion()
        return true
    }

    @Synchronized
    fun getDirColor(
        scope: String,
        dirPath: String,
        protectedPrefixes: Set<String> = emptySet()
    ): FolderColorTag? {
        val path = normalizePath(dirPath) ?: return null
        if (isBlockedPath(path, protectedPrefixes)) return null

        val store = loadScope(scope)
        val dirColors = store.optJSONObject(KEY_DIR_COLORS) ?: return null
        if (!dirColors.has(path)) return null
        return FolderColorTag.fromKey(dirColors.optString(path))
    }

    @Synchronized
    fun getAllDirColors(
        scope: String,
        protectedPrefixes: Set<String> = emptySet()
    ): Map<String, FolderColorTag> {
        val store = loadScope(scope)
        val dirColors = store.optJSONObject(KEY_DIR_COLORS) ?: return emptyMap()

        val out = LinkedHashMap<String, FolderColorTag>()
        val keys = dirColors.keys()
        while (keys.hasNext()) {
            val path = keys.next()
            if (isBlockedPath(path, protectedPrefixes)) continue
            val color = FolderColorTag.fromKey(dirColors.optString(path)) ?: continue
            out[path] = color
        }
        return out
    }

    // ---------------------------------------------------------------------
    // File tags
    // ---------------------------------------------------------------------

    @Synchronized
    fun setFileTags(
        scope: String,
        relPath: String,
        tags: List<String>,
        protectedPrefixes: Set<String> = emptySet()
    ): Boolean {
        val path = normalizePath(relPath) ?: return false
        if (isBlockedPath(path, protectedPrefixes)) return false

        val sanitized = dedupeTags(tags)
        val store = loadScope(scope)
        val fileTags = store.optJSONObject(KEY_FILE_TAGS) ?: JSONObject()

        if (sanitized.isEmpty()) {
            if (!fileTags.has(path)) return true
            fileTags.remove(path)
            store.put(KEY_FILE_TAGS, fileTags)
            saveScope(scope, store)
            bumpVersion()
            return true
        }

        val newJson = JSONArray(sanitized).toString()
        val oldJson = fileTags.optJSONArray(path)?.toString()
        if (oldJson == newJson) return true

        fileTags.put(path, JSONArray(sanitized))
        store.put(KEY_FILE_TAGS, fileTags)
        saveScope(scope, store)
        bumpVersion()
        return true
    }

    @Synchronized
    fun addFileTag(
        scope: String,
        relPath: String,
        tag: String,
        protectedPrefixes: Set<String> = emptySet()
    ): Boolean {
        val path = normalizePath(relPath) ?: return false
        if (isBlockedPath(path, protectedPrefixes)) return false

        val cleaned = sanitizeTag(tag) ?: return false
        val store = loadScope(scope)
        val fileTags = store.optJSONObject(KEY_FILE_TAGS) ?: JSONObject()

        val existing = fileTags.optJSONArray(path)
        val list = ArrayList<String>(if (existing != null) existing.length() else 0)
        if (existing != null) {
            for (i in 0 until existing.length()) {
                val e = existing.optString(i, "")
                if (e.isNotEmpty()) list.add(e)
            }
        }

        val lower = cleaned.lowercase(Locale.ROOT)
        for (e in list) {
            if (e.lowercase(Locale.ROOT) == lower) return true
        }

        if (list.size >= MAX_TAGS_PER_FILE) return false

        list.add(cleaned)
        fileTags.put(path, JSONArray(list))
        store.put(KEY_FILE_TAGS, fileTags)
        saveScope(scope, store)
        bumpVersion()
        return true
    }

    @Synchronized
    fun removeFileTag(scope: String, relPath: String, tag: String): Boolean {
        val path = normalizePath(relPath) ?: return false
        if (isBlockedPath(path, emptySet())) return false

        val cleaned = sanitizeTag(tag) ?: return false
        val store = loadScope(scope)
        val fileTags = store.optJSONObject(KEY_FILE_TAGS) ?: return false

        val existing = fileTags.optJSONArray(path) ?: return false
        val lower = cleaned.lowercase(Locale.ROOT)

        val list = ArrayList<String>(existing.length())
        var removed = false
        for (i in 0 until existing.length()) {
            val e = existing.optString(i, "")
            if (e.isEmpty()) continue
            if (!removed && e.lowercase(Locale.ROOT) == lower) {
                removed = true
                continue
            }
            list.add(e)
        }
        if (!removed) return false

        if (list.isEmpty()) {
            fileTags.remove(path)
        } else {
            fileTags.put(path, JSONArray(list))
        }
        store.put(KEY_FILE_TAGS, fileTags)
        saveScope(scope, store)
        bumpVersion()
        return true
    }

    @Synchronized
    fun getFileTags(
        scope: String,
        relPath: String,
        protectedPrefixes: Set<String> = emptySet()
    ): List<String> {
        val path = normalizePath(relPath) ?: return emptyList()
        if (isBlockedPath(path, protectedPrefixes)) return emptyList()

        val store = loadScope(scope)
        val fileTags = store.optJSONObject(KEY_FILE_TAGS) ?: return emptyList()
        val arr = fileTags.optJSONArray(path) ?: return emptyList()

        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.optString(i, "")
            if (e.isNotEmpty()) out.add(e)
        }
        return out
    }

    @Synchronized
    fun getAllTagsInScope(
        scope: String,
        protectedPrefixes: Set<String> = emptySet()
    ): List<String> {
        val store = loadScope(scope)
        val fileTags = store.optJSONObject(KEY_FILE_TAGS) ?: return emptyList()

        val seen = LinkedHashMap<String, String>() // lowercase -> original
        val keys = fileTags.keys()
        while (keys.hasNext()) {
            val path = keys.next()
            if (isBlockedPath(path, protectedPrefixes)) continue
            val arr = fileTags.optJSONArray(path) ?: continue
            for (i in 0 until arr.length()) {
                val e = arr.optString(i, "")
                if (e.isEmpty()) continue
                val lower = e.lowercase(Locale.ROOT)
                if (!seen.containsKey(lower)) seen[lower] = e
            }
        }
        return seen.values.sorted()
    }

    @Synchronized
    fun filterPathsByTag(
        scope: String,
        tag: String,
        protectedPrefixes: Set<String> = emptySet()
    ): Set<String> {
        val cleaned = sanitizeTag(tag) ?: return emptySet()
        val lower = cleaned.lowercase(Locale.ROOT)

        val store = loadScope(scope)
        val fileTags = store.optJSONObject(KEY_FILE_TAGS) ?: return emptySet()

        val out = HashSet<String>()
        val keys = fileTags.keys()
        while (keys.hasNext()) {
            val path = keys.next()
            if (isBlockedPath(path, protectedPrefixes)) continue
            val arr = fileTags.optJSONArray(path) ?: continue
            for (i in 0 until arr.length()) {
                val e = arr.optString(i, "")
                if (e.isNotEmpty() && e.lowercase(Locale.ROOT) == lower) {
                    out.add(path)
                    break
                }
            }
        }
        return out
    }

    // ---------------------------------------------------------------------
    // Maintenance
    // ---------------------------------------------------------------------

    @Synchronized
    fun purgeProtectedPaths(scope: String, protectedPrefixes: Set<String>) {
        val store = loadScope(scope)
        var changed = false

        val dirColors = store.optJSONObject(KEY_DIR_COLORS)
        if (dirColors != null) {
            val toRemove = ArrayList<String>()
            val keys = dirColors.keys()
            while (keys.hasNext()) {
                val path = keys.next()
                if (isBlockedPath(path, protectedPrefixes)) toRemove.add(path)
            }
            for (p in toRemove) {
                dirColors.remove(p)
                changed = true
            }
            store.put(KEY_DIR_COLORS, dirColors)
        }

        val fileTags = store.optJSONObject(KEY_FILE_TAGS)
        if (fileTags != null) {
            val toRemove = ArrayList<String>()
            val keys = fileTags.keys()
            while (keys.hasNext()) {
                val path = keys.next()
                if (isBlockedPath(path, protectedPrefixes)) toRemove.add(path)
            }
            for (p in toRemove) {
                fileTags.remove(p)
                changed = true
            }
            store.put(KEY_FILE_TAGS, fileTags)
        }

        if (changed) {
            saveScope(scope, store)
            bumpVersion()
        }
    }

    // ---------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------

    private fun bumpVersion() {
        _version.value = _version.value + 1
    }

    private fun normalizeScope(scope: String?): String =
        if (scope.isNullOrBlank()) DEFAULT_SCOPE else scope

    private fun scopeKey(scope: String?): String = SCOPE_PREFIX + normalizeScope(scope)

    private fun loadScope(scope: String?): JSONObject {
        val raw = prefs.getString(scopeKey(scope), null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    private fun saveScope(scope: String?, obj: JSONObject) {
        prefs.edit().putString(scopeKey(scope), obj.toString()).apply()
    }

    private fun normalizePath(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.indexOf('\u0000') >= 0) return null
        var p = trimmed.replace('\\', '/')
        val segments = p.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == ".." || it == "." }) return null
        p = if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
        return p
    }

    private fun isBlockedPath(path: String, protectedPrefixes: Set<String>): Boolean {
        val lower = path.lowercase(Locale.ROOT)

        for (blocked in PROTECTED_PATHS) {
            if (matchesPrefix(lower, blocked)) return true
        }

        if (protectedPrefixes.isNotEmpty()) {
            for (prefix in protectedPrefixes) {
                val normPrefix = normalizePath(prefix) ?: continue
                if (matchesPrefix(lower, normPrefix.lowercase(Locale.ROOT))) return true
            }
        }
        return false
    }

    private fun matchesPrefix(pathLower: String, prefixLower: String): Boolean {
        if (pathLower == prefixLower) return true
        val withSeparator =
            if (prefixLower.endsWith("/")) prefixLower else "$prefixLower/"
        return pathLower.startsWith(withSeparator)
    }

    private fun sanitizeTag(tag: String?): String? {
        if (tag == null) return null
        val sb = StringBuilder(tag.length)
        for (c in tag) {
            if (!c.isISOControl()) sb.append(c)
        }
        val cleaned = sb.toString().trim()
        if (cleaned.length !in 1..MAX_TAG_LEN) return null
        return cleaned
    }

    private fun dedupeTags(tags: List<String>): List<String> {
        val out = ArrayList<String>(minOf(tags.size, MAX_TAGS_PER_FILE))
        val seen = HashSet<String>(MAX_TAGS_PER_FILE * 2)
        for (raw in tags) {
            val cleaned = sanitizeTag(raw) ?: continue
            val lower = cleaned.lowercase(Locale.ROOT)
            if (!seen.add(lower)) continue
            out.add(cleaned)
            if (out.size >= MAX_TAGS_PER_FILE) break
        }
        return out
    }

    companion object {
        @Volatile
        private var INSTANCE: FileTagAndColorStore? = null

        fun get(context: Context): FileTagAndColorStore {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: FileTagAndColorStore(context.applicationContext).also { INSTANCE = it }
            }
        }

        private const val PREFS_NAME = "file_tag_color_store_v1"
        private const val SCOPE_PREFIX = "scope:"
        private const val DEFAULT_SCOPE = "default"
        private const val KEY_DIR_COLORS = "dirColors"
        private const val KEY_FILE_TAGS = "fileTags"

        private const val MAX_TAGS_PER_FILE = 6
        private const val MAX_TAG_LEN = 16

        /** Normalized (lowercase) built-in protected prefixes. */
        private val PROTECTED_PATHS = listOf(
            "/.trash",
            "/.versions",
            "/.nas_private",
            "/.fts_index"
        )
    }
}
