package io.github.auconputer.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

data class RecentItem(
    val fullPath: String,
    val name: String,
    val kind: String,
    val size: Long,
    val lastOpenMs: Long
)

data class FavoriteItem(
    val fullPath: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val addedMs: Long,
    val pinned: Boolean = false
)

data class PinnedItem(
    val fullPath: String,
    val name: String,
    val size: Long,
    val localFileName: String,
    val pinnedMs: Long,
    val entityExists: Boolean = true
)

data class CacheStats(
    val totalBytes: Long,
    val pinnedBytes: Long,
    val lruBytes: Long,
    val pinnedCount: Int,
    val cachedCount: Int
)

data class CacheEntryMeta(
    val fullPath: String,
    val scopeKey: String,
    val remoteSize: Long,
    val remoteModified: String,
    val cachedAtMs: Long,
    val lastVerifiedMs: Long,
    val pinned: Boolean
)

enum class CacheFreshness {
    FRESH,
    STALE,
    UNVERIFIED,
    MISSING
}

data class CacheInspectResult(
    val file: File?,
    val freshness: CacheFreshness,
    val meta: CacheEntryMeta?
)

/**
 * 纯逻辑与原子文件工具：无 Android Context/SharedPreferences 依赖，支持离线 JVM 单测。
 */
object StudyCacheLogic {
    const val SCOPE_LEGACY = "legacy"

    fun normalizeNasPath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return "/"
        val withLeading = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        val collapsed = withLeading.replace(Regex("/+"), "/")
        return if (collapsed == "/") "/" else collapsed.trimEnd('/')
    }

    fun isPathProtected(path: String, privatePrefixes: Set<String>): Boolean {
        if (path.isBlank()) return false
        val norm = normalizeNasPath(path)
        val lower = norm.lowercase(Locale.ROOT)
        if (lower == "/.trash" || lower.startsWith("/.trash/") ||
            lower == "/.nas_trash" || lower.startsWith("/.nas_trash/")
        ) {
            return true
        }
        if (lower.endsWith(".vault.zip") || lower.endsWith(".auvault")) {
            return true
        }
        for (rawPrefix in privatePrefixes) {
            if (rawPrefix.isBlank()) continue
            val p = normalizeNasPath(rawPrefix).lowercase(Locale.ROOT)
            if (p == "/" || lower == p || lower.startsWith("$p/")) {
                return true
            }
        }
        return false
    }

    fun normalizeScopeKey(scopeKey: String): String {
        val clean = scopeKey.trim()
        return if (clean.isBlank()) SCOPE_LEGACY else clean
    }

    /**
     * 基于稳定逻辑配置生成账号/服务隔离命名空间标识（换线路不分裂）：
     * 优先取 lanHost，其次 tailscaleHost，再其次 directHost，联合 nasPort 与 nasUsername 计算短哈希；
     * 绝不纳入密码、Token 或瞬时当前连接 IP。
     */
    fun computeAccountScopeKey(
        lanHost: String,
        directHost: String,
        tailscaleHost: String,
        nasPort: Int,
        nasUsername: String
    ): String {
        val cleanLan = lanHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        val cleanTailscale = tailscaleHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        val cleanDirect = directHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        val primaryHost = cleanLan.ifBlank { cleanTailscale }.ifBlank { cleanDirect }
        val cleanUser = nasUsername.trim()
        val raw = "$primaryHost|$nasPort|$cleanUser"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun cacheFileNameFor(fullPath: String, scopeKey: String = SCOPE_LEGACY): String {
        val norm = normalizeNasPath(fullPath)
        val normScope = normalizeScopeKey(scopeKey)
        val hashInput = if (normScope == SCOPE_LEGACY) norm else "$normScope\u0000$norm"
        val digest = MessageDigest.getInstance("SHA-256").digest(hashInput.toByteArray(Charsets.UTF_8))
        val hex16 = digest.take(8).joinToString("") { "%02x".format(it) }
        val rawExt = norm.substringAfterLast('/', "").substringAfterLast('.', "")
        val cleanExt = rawExt.replace(Regex("[^A-Za-z0-9]"), "").take(12).lowercase(Locale.ROOT)
        return if (cleanExt.isNotEmpty()) "${hex16}.$cleanExt" else hex16
    }

    fun evaluateCacheFreshness(
        fileExistsAndNonEmpty: Boolean,
        isProtected: Boolean,
        meta: CacheEntryMeta?,
        remoteSize: Long?,
        remoteModified: String?
    ): CacheFreshness {
        if (isProtected || !fileExistsAndNonEmpty) return CacheFreshness.MISSING
        val hasRemoteSize = remoteSize != null && remoteSize >= 0L
        val cleanRemoteMod = remoteModified?.trim().orEmpty()
        val hasRemoteMod = cleanRemoteMod.isNotEmpty()
        if (!hasRemoteSize && !hasRemoteMod) {
            return CacheFreshness.UNVERIFIED
        }
        if (meta == null) {
            return CacheFreshness.UNVERIFIED
        }
        if (meta.remoteSize >= 0L && hasRemoteSize && meta.remoteSize != remoteSize) {
            return CacheFreshness.STALE
        }
        val cleanMetaMod = meta.remoteModified.trim()
        if (cleanMetaMod.isNotEmpty() && hasRemoteMod && cleanMetaMod != cleanRemoteMod) {
            return CacheFreshness.STALE
        }
        if (meta.remoteSize >= 0L && cleanMetaMod.isNotEmpty() &&
            hasRemoteSize && hasRemoteMod &&
            meta.remoteSize == remoteSize && cleanMetaMod == cleanRemoteMod
        ) {
            return CacheFreshness.FRESH
        }
        return CacheFreshness.UNVERIFIED
    }

    fun atomicWriteStream(target: File, tempDir: File, input: InputStream) {
        tempDir.mkdirs()
        val tmp = File(tempDir, ".tmp_${target.name}_${System.nanoTime()}")
        try {
            FileOutputStream(tmp).use { out ->
                input.copyTo(out, 64 * 1024)
                out.flush()
                runCatching { out.fd.sync() }
            }
            var moved = false
            if (!target.exists() && tmp.renameTo(target)) {
                moved = true
            }
            if (!moved) {
                moved = runCatching {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                    true
                }.getOrElse { false }
            }
            if (!moved) {
                moved = runCatching {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                    true
                }.getOrElse { false }
            }
            if (!moved) {
                if (tmp.renameTo(target)) {
                    moved = true
                } else {
                    if (target.exists()) target.delete()
                    moved = tmp.renameTo(target)
                    if (!moved) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                        moved = true
                    }
                }
            }
            check(moved && target.exists()) { "原子替换缓存文件失败" }
        } finally {
            if (tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
    }
}

/**
 * 学习办公工作区本地持久化与 2 GB LRU 离线缓存管理器（零外部依赖）
 * - 多账号/多服务命名空间隔离（换线路不分裂，legacy 数据兼容保留）
 * - 最近打开（上限 50 条，按 lastOpenMs 降序去重，支持关闭记录不清空历史）
 * - 收藏夹（支持文件与目录）
 * - 阅读/播放进度（PDF 页码、PDF 书签、预留 EPUB / 音视频进度）
 * - 2 GB 自动 LRU 离线缓存 + 原子替换 + 远端版本校验 + 常驻离线白名单保护
 */
class StudyWorkspaceStore private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "study_workspace_v1"
        private const val KEY_RECENTS = "recents_json"
        private const val KEY_FAVORITES = "favorites_json"
        private const val KEY_PDF_PAGES = "pdf_pages_json"
        private const val KEY_PDF_BOOKMARKS = "pdf_bookmarks_json"
        private const val KEY_EPUB_PROGRESS = "epub_progress_json"
        private const val KEY_MEDIA_PROGRESS = "media_progress_json"
        private const val KEY_PINNED_PATHS = "pinned_paths_set"
        private const val KEY_PINNED_ITEMS = "pinned_items_json"
        private const val KEY_CACHE_META = "cache_meta_json"
        private const val KEY_PRIVATE_PREFIXES = "private_prefixes_set"
        private const val KEY_RECENT_RECORDING_ENABLED = "recent_recording_enabled"
        private const val KEY_KNOWN_SCOPES = "known_scope_keys_set"
        private const val KEY_DIR_PREFS = "dir_view_prefs_json"
        private const val KEY_EDIT_DRAFTS = "edit_drafts_json"

        const val SCOPE_LEGACY = StudyCacheLogic.SCOPE_LEGACY
        const val MAX_RECENTS = 50
        const val DEFAULT_MAX_CACHE_BYTES = 2L * 1024 * 1024 * 1024 // 2 GB

        fun normalizeNasPath(path: String): String = StudyCacheLogic.normalizeNasPath(path)

        fun isPathProtected(path: String, privatePrefixes: Set<String>): Boolean =
            StudyCacheLogic.isPathProtected(path, privatePrefixes)

        fun computeAccountScopeKey(
            lanHost: String,
            directHost: String,
            tailscaleHost: String,
            nasPort: Int,
            nasUsername: String
        ): String = StudyCacheLogic.computeAccountScopeKey(
            lanHost = lanHost,
            directHost = directHost,
            tailscaleHost = tailscaleHost,
            nasPort = nasPort,
            nasUsername = nasUsername
        )

        @Volatile
        private var instance: StudyWorkspaceStore? = null

        fun get(context: Context): StudyWorkspaceStore {
            return instance ?: synchronized(this) {
                instance ?: StudyWorkspaceStore(context.applicationContext).also { instance = it }
            }
        }

        internal fun createForTest(context: Context): StudyWorkspaceStore =
            StudyWorkspaceStore(context.applicationContext)
    }

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cacheRoot: File = File(appContext.cacheDir, "nas_offline_cache").apply { mkdirs() }
    private val pinnedRoot: File = File(appContext.filesDir, "nas_pinned_offline").apply { mkdirs() }
    private val stateLock = Any()
    private val cacheIoLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var privatePrefixes: Set<String> = loadPrivatePrefixes()

    @Volatile
    private var privatePathsSynced: Boolean = false

    @Volatile
    private var activeScopeKey: String = SCOPE_LEGACY

    private val _activeScope = MutableStateFlow(SCOPE_LEGACY)
    val activeScope: StateFlow<String> = _activeScope.asStateFlow()

    private var cacheMetaMap: MutableMap<String, CacheEntryMeta> = loadCacheMetaLocked(SCOPE_LEGACY)

    private val _recents = MutableStateFlow(loadRecentsLocked(SCOPE_LEGACY))
    val recents: StateFlow<List<RecentItem>> = _recents.asStateFlow()

    private val _favorites = MutableStateFlow(loadFavoritesLocked(SCOPE_LEGACY))
    val favorites: StateFlow<List<FavoriteItem>> = _favorites.asStateFlow()

    private val _pinnedItems = MutableStateFlow(resolvePinnedEntities(loadRawPinnedItemsLocked(SCOPE_LEGACY)))
    val pinnedItems: StateFlow<List<PinnedItem>> = _pinnedItems.asStateFlow()

    private val _pdfBookmarkEntries = MutableStateFlow(loadAllPdfBookmarkEntriesLocked(SCOPE_LEGACY))
    val pdfBookmarkEntries: StateFlow<Map<String, List<PdfBookmarkEntry>>> = _pdfBookmarkEntries.asStateFlow()

    private val _pdfBookmarks = MutableStateFlow(toLegacyBookmarkPageMap(_pdfBookmarkEntries.value))
    val pdfBookmarks: StateFlow<Map<String, Set<Int>>> = _pdfBookmarks.asStateFlow()

    private val _cacheStats = MutableStateFlow(computeCacheStats())
    val cacheStats: StateFlow<CacheStats> = _cacheStats.asStateFlow()

    var recentRecordingEnabled: Boolean
        get() = synchronized(stateLock) {
            prefs.getBoolean(KEY_RECENT_RECORDING_ENABLED, true)
        }
        set(value) {
            synchronized(stateLock) {
                prefs.edit().putBoolean(KEY_RECENT_RECORDING_ENABLED, value).apply()
            }
        }

    fun currentScopeKey(): String = activeScopeKey

    fun setActiveScope(scopeKey: String) {
        val targetScope = StudyCacheLogic.normalizeScopeKey(scopeKey)
        val rawPinned: List<PinnedItem>
        synchronized(stateLock) {
            if (targetScope != SCOPE_LEGACY) {
                registerKnownScopeLocked(targetScope)
            }
            if (targetScope == activeScopeKey) {
                return
            }
            activeScopeKey = targetScope
            _activeScope.value = targetScope
            cacheMetaMap = loadCacheMetaLocked(targetScope)
            _recents.value = loadRecentsLocked(targetScope)
            _favorites.value = loadFavoritesLocked(targetScope)
            rawPinned = loadRawPinnedItemsLocked(targetScope)
            val loadedEntries = loadAllPdfBookmarkEntriesLocked(targetScope)
            _pdfBookmarkEntries.value = loadedEntries
            _pdfBookmarks.value = toLegacyBookmarkPageMap(loadedEntries)
        }
        val resolvedPinned = resolvePinnedEntities(rawPinned)
        synchronized(stateLock) {
            if (activeScopeKey == targetScope) {
                _pinnedItems.value = resolvedPinned
            }
        }
        refreshCacheStats()
    }

    fun isPathProtected(path: String): Boolean {
        if (path.isBlank()) return false
        if (!privatePathsSynced && privatePrefixes.isEmpty()) return true
        return isPathProtected(path, privatePrefixes)
    }

    fun updatePrivatePathsAndPurge(prefixes: Set<String>) {
        val normalizedSet = prefixes.asSequence()
            .filter { it.isNotBlank() }
            .map { normalizeNasPath(it) }
            .toSet()
        privatePrefixes = normalizedSet
        privatePathsSynced = true
        prefs.edit().putStringSet(KEY_PRIVATE_PREFIXES, normalizedSet.toSet()).apply()

        val pathsToPurgeFiles = HashSet<String>()
        val localNamesToPurge = HashSet<String>()
        var cacheMutated = false
        val scopeSnapshot: String

        synchronized(stateLock) {
            scopeSnapshot = activeScopeKey
            val allScopes = readKnownScopesLocked() + SCOPE_LEGACY + scopeSnapshot
            val jsonKeysAll = listOf(
                KEY_PDF_PAGES,
                KEY_PDF_BOOKMARKS,
                KEY_EPUB_PROGRESS,
                KEY_MEDIA_PROGRESS,
                KEY_DIR_PREFS,
                KEY_EDIT_DRAFTS
            )
            for (sc in allScopes) {
                val scRecents = if (sc == scopeSnapshot) _recents.value else loadRecentsLocked(sc)
                val keptRecents = scRecents.filterNot { item ->
                    val hit = isPathProtected(item.fullPath, normalizedSet)
                    if (hit) {
                        pathsToPurgeFiles.add(item.fullPath)
                        localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(item.fullPath, sc))
                    }
                    hit
                }
                if (keptRecents.size != scRecents.size) {
                    saveRecentsLocked(keptRecents, sc)
                    if (sc == scopeSnapshot) _recents.value = keptRecents
                }

                val scFavs = if (sc == scopeSnapshot) _favorites.value else loadFavoritesLocked(sc)
                val keptFavs = scFavs.filterNot { item ->
                    val hit = isPathProtected(item.fullPath, normalizedSet)
                    if (hit) {
                        pathsToPurgeFiles.add(item.fullPath)
                        localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(item.fullPath, sc))
                    }
                    hit
                }
                if (keptFavs.size != scFavs.size) {
                    saveFavoritesLocked(keptFavs, sc)
                    if (sc == scopeSnapshot) _favorites.value = keptFavs
                }

                val scPinnedSet = readPinnedPathSetLocked(sc)
                val keptPinnedSet = scPinnedSet.filterNot { path ->
                    val hit = isPathProtected(path, normalizedSet)
                    if (hit) {
                        pathsToPurgeFiles.add(path)
                        localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(path, sc))
                    }
                    hit
                }.toSet()
                val scPinnedItems = if (sc == scopeSnapshot) _pinnedItems.value else loadRawPinnedItemsLocked(sc)
                val keptPinnedItems = scPinnedItems.filterNot { item ->
                    val hit = isPathProtected(item.fullPath, normalizedSet)
                    if (hit) {
                        pathsToPurgeFiles.add(item.fullPath)
                        localNamesToPurge.add(item.localFileName)
                        localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(item.fullPath, sc))
                    }
                    hit
                }
                if (keptPinnedSet.size != scPinnedSet.size || keptPinnedItems.size != scPinnedItems.size) {
                    savePinnedStateLocked(keptPinnedSet, keptPinnedItems, sc)
                    if (sc == scopeSnapshot) _pinnedItems.value = keptPinnedItems
                    cacheMutated = true
                }

                val scMeta = if (sc == scopeSnapshot) cacheMetaMap else loadCacheMetaLocked(sc)
                val metaRemoved = scMeta.keys.filter { isPathProtected(it, normalizedSet) }
                if (metaRemoved.isNotEmpty()) {
                    metaRemoved.forEach {
                        pathsToPurgeFiles.add(it)
                        localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(it, sc))
                        scMeta.remove(it)
                    }
                    saveCacheMetaLocked(scMeta, sc)
                    cacheMutated = true
                }

                for (jk in jsonKeysAll) {
                    val key = scopedKey(jk, sc)
                    val obj = readJsonObject(key)
                    val purgedForScope = HashSet<String>()
                    if (removeProtectedKeys(obj, normalizedSet, purgedForScope)) {
                        prefs.edit().putString(key, obj.toString()).apply()
                        purgedForScope.forEach { p ->
                            pathsToPurgeFiles.add(p)
                            localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(p, sc))
                        }
                        if (sc == scopeSnapshot && jk == KEY_PDF_BOOKMARKS) {
                            val entriesMap = parseAllPdfBookmarkEntries(obj)
                            _pdfBookmarkEntries.value = entriesMap
                            _pdfBookmarks.value = toLegacyBookmarkPageMap(entriesMap)
                        }
                    }
                }
            }
        }

        if (pathsToPurgeFiles.isNotEmpty() || localNamesToPurge.isNotEmpty()) {
            pathsToPurgeFiles.forEach { p ->
                if (p.isNotBlank()) localNamesToPurge.add(StudyCacheLogic.cacheFileNameFor(p, scopeSnapshot))
            }
            synchronized(cacheIoLock) {
                for (fileName in localNamesToPurge) {
                    val f1 = File(cacheRoot, fileName)
                    if (f1.exists() && f1.delete()) cacheMutated = true
                    val f2 = File(pinnedRoot, fileName)
                    if (f2.exists() && f2.delete()) cacheMutated = true
                }
            }
        }
        if (cacheMutated) {
            refreshCacheStats()
        }
    }

    private fun removeProtectedKeys(
        obj: JSONObject,
        prefixes: Set<String>,
        purgedPathsOut: MutableSet<String>
    ): Boolean {
        val toRemove = ArrayList<String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (isPathProtected(k, prefixes)) {
                toRemove.add(k)
            }
        }
        if (toRemove.isEmpty()) return false
        toRemove.forEach { k ->
            purgedPathsOut.add(k)
            obj.remove(k)
        }
        return true
    }

    // ---------------- 最近打开 ----------------

    fun recordRecent(fullPath: String, name: String, kind: String, size: Long = 0L) {
        if (!recentRecordingEnabled) return
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || name.isBlank() || isPathProtected(norm)) return
        synchronized(stateLock) {
            val now = System.currentTimeMillis()
            val updated = _recents.value
                .filterNot { it.fullPath == norm }
                .toMutableList()
            updated.add(0, RecentItem(norm, name, kind, size.coerceAtLeast(0L), now))
            val trimmed = if (updated.size > MAX_RECENTS) updated.take(MAX_RECENTS) else updated
            saveRecentsLocked(trimmed, activeScopeKey)
            _recents.value = trimmed
        }
    }

    fun removeRecent(fullPath: String) {
        val norm = normalizePath(fullPath)
        synchronized(stateLock) {
            val updated = _recents.value.filterNot { it.fullPath == norm }
            saveRecentsLocked(updated, activeScopeKey)
            _recents.value = updated
        }
    }

    fun clearRecent() {
        synchronized(stateLock) {
            prefs.edit().remove(scopedKey(KEY_RECENTS, activeScopeKey)).apply()
            _recents.value = emptyList()
        }
    }

    // ---------------- 收藏夹 ----------------

    fun toggleFavorite(fullPath: String, name: String, isDir: Boolean, size: Long = 0L): Boolean {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return false
        synchronized(stateLock) {
            val current = _favorites.value
            val exists = current.any { it.fullPath == norm }
            val updated = FavoriteOrderingAndProbeEngine.sortPinnedFirst(
                if (exists) {
                    current.filterNot { it.fullPath == norm }
                } else {
                    listOf(FavoriteItem(norm, name, isDir, size.coerceAtLeast(0L), System.currentTimeMillis(), pinned = false)) + current
                }
            ) { it.pinned }
            saveFavoritesLocked(updated, activeScopeKey)
            _favorites.value = updated
            return !exists
        }
    }

    fun toggleFavoritePinned(fullPath: String): Boolean {
        val norm = normalizePath(fullPath)
        if (norm.isBlank()) return false
        synchronized(stateLock) {
            var nextPinned = false
            val mapped = _favorites.value.map { item ->
                if (item.fullPath == norm) {
                    nextPinned = !item.pinned
                    item.copy(pinned = nextPinned)
                } else {
                    item
                }
            }
            val updated = FavoriteOrderingAndProbeEngine.sortPinnedFirst(mapped) { it.pinned }
            saveFavoritesLocked(updated, activeScopeKey)
            _favorites.value = updated
            return nextPinned
        }
    }

    fun removeFavorite(fullPath: String) {
        val norm = normalizePath(fullPath)
        synchronized(stateLock) {
            val updated = _favorites.value.filterNot { it.fullPath == norm }
            saveFavoritesLocked(updated, activeScopeKey)
            _favorites.value = updated
        }
    }

    fun relocateFavorite(oldPath: String, newPath: String, newName: String, isDir: Boolean, size: Long = 0L) {
        val oldNorm = normalizePath(oldPath)
        val newNorm = normalizePath(newPath)
        if (oldNorm.isBlank() || newNorm.isBlank() || isPathProtected(newNorm)) return
        synchronized(stateLock) {
            val existingOld = _favorites.value.firstOrNull { it.fullPath == oldNorm }
            val pinnedFlag = existingOld?.pinned ?: false
            val addedMs = existingOld?.addedMs ?: System.currentTimeMillis()
            val cleaned = _favorites.value.filterNot { it.fullPath == oldNorm || it.fullPath == newNorm }.toMutableList()
            cleaned.add(0, FavoriteItem(newNorm, newName, isDir, size.coerceAtLeast(0L), addedMs, pinned = pinnedFlag))
            val updated = FavoriteOrderingAndProbeEngine.sortPinnedFirst(cleaned) { it.pinned }
            saveFavoritesLocked(updated, activeScopeKey)
            _favorites.value = updated
        }
    }

    // ---------------- 按目录记忆排序和视图 (A03) ----------------

    fun getDirPreference(dirPath: String): DirViewPreference? {
        val norm = normalizePath(dirPath)
        if (norm.isBlank() || isPathProtected(norm)) return null
        synchronized(stateLock) {
            val root = readJsonObject(scopedKey(KEY_DIR_PREFS, activeScopeKey))
            val obj = root.optJSONObject(norm) ?: return null
            val sort = obj.optString("sort", "").ifBlank { null }
            val view = obj.optString("view", "").ifBlank { null }
            val ts = obj.optLong("updatedMs", 0L)
            return if (sort == null && view == null) null else DirViewPreference(sort, view, ts)
        }
    }

    fun saveDirPreference(dirPath: String, sortModeName: String? = null, viewModeName: String? = null) {
        val norm = normalizePath(dirPath)
        if (norm.isBlank() || isPathProtected(norm) || norm == "/.Trash" || norm.startsWith("/.Trash/")) return
        synchronized(stateLock) {
            val key = scopedKey(KEY_DIR_PREFS, activeScopeKey)
            val root = readJsonObject(key)
            val cur = root.optJSONObject(norm) ?: JSONObject()
            if (sortModeName != null) cur.put("sort", sortModeName)
            if (viewModeName != null) cur.put("view", viewModeName)
            cur.put("updatedMs", System.currentTimeMillis())
            root.put(norm, cur)
            prefs.edit().putString(key, root.toString()).apply()
        }
    }

    // ---------------- B04: 编辑草稿与异常恢复 ----------------

    fun saveEditDraft(
        fullPath: String,
        fileName: String,
        content: String,
        baseRemoteSize: Long,
        baseRemoteModified: String
    ) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return
        synchronized(stateLock) {
            val key = scopedKey(KEY_EDIT_DRAFTS, activeScopeKey)
            val root = readJsonObject(key)
            root.put(norm, JSONObject().apply {
                put("fileName", fileName)
                put("content", content)
                put("baseSize", baseRemoteSize)
                put("baseMod", baseRemoteModified)
                put("savedAtMs", System.currentTimeMillis())
            })
            prefs.edit().putString(key, root.toString()).apply()
        }
    }

    fun getEditDraft(fullPath: String): EditDraftRecord? {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return null
        synchronized(stateLock) {
            val root = readJsonObject(scopedKey(KEY_EDIT_DRAFTS, activeScopeKey))
            val obj = root.optJSONObject(norm) ?: return null
            return EditDraftRecord(
                scopeKey = activeScopeKey,
                fullPath = norm,
                fileName = obj.optString("fileName", norm.substringAfterLast('/')),
                content = obj.optString("content", ""),
                baseRemoteSize = obj.optLong("baseSize", -1L),
                baseRemoteModified = obj.optString("baseMod", ""),
                savedAtMs = obj.optLong("savedAtMs", 0L)
            )
        }
    }

    fun clearEditDraft(fullPath: String) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank()) return
        synchronized(stateLock) {
            val key = scopedKey(KEY_EDIT_DRAFTS, activeScopeKey)
            val root = readJsonObject(key)
            if (root.has(norm)) {
                root.remove(norm)
                prefs.edit().putString(key, root.toString()).apply()
            }
        }
    }

    // ---------------- B03: 路径变更后维护本地记录（含缓存与隐私实体清理） ----------------

    fun migrateRecordsOnPathChange(moves: List<PathMoveRecord>) {
        if (moves.isEmpty()) return
        val filesToDelete = HashSet<String>()
        val filesToRename = ArrayList<Pair<String, String>>()
        val scopeSnapshot: String
        synchronized(stateLock) {
            scopeSnapshot = activeScopeKey
            val scope = scopeSnapshot
            fun remapOrNull(path: String): Pair<Boolean, String?> {
                for (m in moves) {
                    val mapped = PathMigrationEngine.remapPath(path, m)
                    if (mapped != null) {
                        return if (isPathProtected(mapped)) true to null else true to mapped
                    }
                }
                return false to path
            }

            // 1. 最近记录
            val nextRecents = _recents.value.mapNotNull { r ->
                val (changed, mapped) = remapOrNull(r.fullPath)
                if (!changed) r else mapped?.let { r.copy(fullPath = it, name = it.substringAfterLast('/').ifBlank { r.name }) }
            }
            saveRecentsLocked(nextRecents, scope)
            _recents.value = nextRecents

            // 2. 收藏夹
            val nextFavs = FavoriteOrderingAndProbeEngine.sortPinnedFirst(
                _favorites.value.mapNotNull { f ->
                    val (changed, mapped) = remapOrNull(f.fullPath)
                    if (!changed) f else mapped?.let { f.copy(fullPath = it, name = it.substringAfterLast('/').ifBlank { f.name }) }
                }
            ) { it.pinned }
            saveFavoritesLocked(nextFavs, scope)
            _favorites.value = nextFavs

            // 3. 常驻离线与缓存元数据（若目标受保护则彻底移除并安排删本地实体）
            val curPinnedPaths = readPinnedPathSetLocked(scope)
            val nextPinnedPaths = HashSet<String>(curPinnedPaths.size)
            var pinnedDirty = false
            for (p in curPinnedPaths) {
                val (changed, mapped) = remapOrNull(p)
                if (!changed) {
                    nextPinnedPaths.add(p)
                } else {
                    pinnedDirty = true
                    val oldLocal = StudyCacheLogic.cacheFileNameFor(p, scope)
                    if (mapped == null) {
                        filesToDelete.add(oldLocal)
                    } else {
                        nextPinnedPaths.add(mapped)
                        val newLocal = StudyCacheLogic.cacheFileNameFor(mapped, scope)
                        if (oldLocal != newLocal) filesToRename.add(oldLocal to newLocal)
                    }
                }
            }
            val nextPinnedItems = _pinnedItems.value.mapNotNull { item ->
                val (changed, mapped) = remapOrNull(item.fullPath)
                if (!changed) item else {
                    pinnedDirty = true
                    if (mapped == null) {
                        filesToDelete.add(item.localFileName)
                        null
                    } else {
                        val newLocal = StudyCacheLogic.cacheFileNameFor(mapped, scope)
                        if (item.localFileName != newLocal) filesToRename.add(item.localFileName to newLocal)
                        item.copy(
                            fullPath = mapped,
                            name = mapped.substringAfterLast('/').ifBlank { item.name },
                            localFileName = newLocal
                        )
                    }
                }
            }
            if (pinnedDirty) {
                savePinnedStateLocked(nextPinnedPaths, nextPinnedItems, scope)
                _pinnedItems.value = nextPinnedItems
            }

            val nextMeta = LinkedHashMap<String, CacheEntryMeta>(cacheMetaMap.size)
            var metaDirty = false
            for ((k, meta) in cacheMetaMap) {
                val (changed, mapped) = remapOrNull(k)
                if (!changed) {
                    nextMeta[k] = meta
                } else {
                    metaDirty = true
                    val oldLocal = StudyCacheLogic.cacheFileNameFor(k, scope)
                    if (mapped == null) {
                        filesToDelete.add(oldLocal)
                    } else {
                        nextMeta[mapped] = meta.copy(fullPath = mapped)
                        val newLocal = StudyCacheLogic.cacheFileNameFor(mapped, scope)
                        if (oldLocal != newLocal) filesToRename.add(oldLocal to newLocal)
                    }
                }
            }
            if (metaDirty) {
                cacheMetaMap = nextMeta
                saveCacheMetaLocked(cacheMetaMap, scope)
            }

            // 4. JSON 键值类记录（PDF 进度/书签、EPUB、音视频、目录偏好、草稿）
            val jsonKeys = listOf(KEY_PDF_PAGES, KEY_PDF_BOOKMARKS, KEY_EPUB_PROGRESS, KEY_MEDIA_PROGRESS, KEY_DIR_PREFS, KEY_EDIT_DRAFTS)
            for (baseKey in jsonKeys) {
                val sk = scopedKey(baseKey, scope)
                val src = readJsonObject(sk)
                val dst = JSONObject()
                var dirty = false
                val itKeys = src.keys()
                while (itKeys.hasNext()) {
                    val k = itKeys.next()
                    val v = src.opt(k) ?: continue
                    val (changed, mapped) = remapOrNull(k)
                    if (!changed) {
                        dst.put(k, v)
                    } else {
                        dirty = true
                        if (mapped != null) dst.put(mapped, v)
                    }
                }
                if (dirty) {
                    prefs.edit().putString(sk, dst.toString()).apply()
                    if (baseKey == KEY_PDF_BOOKMARKS) {
                        val entriesMap = parseAllPdfBookmarkEntries(dst)
                        _pdfBookmarkEntries.value = entriesMap
                        _pdfBookmarks.value = toLegacyBookmarkPageMap(entriesMap)
                    }
                }
            }
        }
        if (filesToDelete.isNotEmpty() || filesToRename.isNotEmpty()) {
            synchronized(cacheIoLock) {
                for (name in filesToDelete) {
                    runCatching { File(cacheRoot, name).delete() }
                    runCatching { File(pinnedRoot, name).delete() }
                }
                for ((oldName, newName) in filesToRename) {
                    for (dir in listOf(pinnedRoot, cacheRoot)) {
                        val oldF = File(dir, oldName)
                        val newF = File(dir, newName)
                        if (oldF.isFile) {
                            if (newF.exists()) runCatching { newF.delete() }
                            runCatching { oldF.renameTo(newF) }
                        }
                    }
                }
            }
            refreshCacheStats()
        }
    }

    fun isFavorite(fullPath: String): Boolean {
        val norm = normalizePath(fullPath)
        return _favorites.value.any { it.fullPath == norm }
    }

    // ---------------- PDF 阅读进度 & 书签 ----------------

    fun savePdfPage(fullPath: String, pageIndex: Int, totalPages: Int) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || totalPages <= 0 || isPathProtected(norm)) return
        val clamped = pageIndex.coerceIn(0, totalPages - 1)
        synchronized(stateLock) {
            val key = scopedKey(KEY_PDF_PAGES, activeScopeKey)
            val root = readJsonObject(key)
            root.put(norm, JSONObject().apply {
                put("page", clamped)
                put("total", totalPages)
                put("updatedMs", System.currentTimeMillis())
            })
            prefs.edit().putString(key, root.toString()).apply()
        }
    }

    fun getPdfPage(fullPath: String): Int {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return 0
        synchronized(stateLock) {
            val root = readJsonObject(scopedKey(KEY_PDF_PAGES, activeScopeKey))
            val item = root.optJSONObject(norm) ?: return 0
            return item.optInt("page", 0).coerceAtLeast(0)
        }
    }

    fun togglePdfBookmark(
        fullPath: String,
        pageIndex: Int,
        versionFingerprint: String = ""
    ): Boolean {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || pageIndex < 0 || isPathProtected(norm)) return false
        synchronized(stateLock) {
            val key = scopedKey(KEY_PDF_BOOKMARKS, activeScopeKey)
            val root = readJsonObject(key)
            val currentEntries = parsePdfBookmarkArray(root.optJSONArray(norm))
            val (nextEntries, added) = PdfBookmarkEngine.toggleBookmark(
                entries = currentEntries,
                pageIndex = pageIndex,
                versionFingerprint = versionFingerprint,
                nowMs = System.currentTimeMillis()
            )
            if (nextEntries.isEmpty()) {
                root.remove(norm)
            } else {
                root.put(norm, encodePdfBookmarkArray(nextEntries))
            }
            prefs.edit().putString(key, root.toString()).apply()
            val allEntries = parseAllPdfBookmarkEntries(root)
            _pdfBookmarkEntries.value = allEntries
            _pdfBookmarks.value = toLegacyBookmarkPageMap(allEntries)
            return added
        }
    }

    fun setPdfBookmarkNote(
        fullPath: String,
        pageIndex: Int,
        note: String,
        versionFingerprint: String = ""
    ) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || pageIndex < 0 || isPathProtected(norm)) return
        synchronized(stateLock) {
            val key = scopedKey(KEY_PDF_BOOKMARKS, activeScopeKey)
            val root = readJsonObject(key)
            val currentEntries = parsePdfBookmarkArray(root.optJSONArray(norm))
            val nextEntries = PdfBookmarkEngine.updateNote(
                entries = currentEntries,
                pageIndex = pageIndex,
                newNote = note,
                versionFingerprint = versionFingerprint,
                nowMs = System.currentTimeMillis()
            )
            root.put(norm, encodePdfBookmarkArray(nextEntries))
            prefs.edit().putString(key, root.toString()).apply()
            val allEntries = parseAllPdfBookmarkEntries(root)
            _pdfBookmarkEntries.value = allEntries
            _pdfBookmarks.value = toLegacyBookmarkPageMap(allEntries)
        }
    }

    fun getPdfBookmarkEntries(fullPath: String): List<PdfBookmarkEntry> {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return emptyList()
        return _pdfBookmarkEntries.value[norm] ?: emptyList()
    }

    fun getPdfBookmarks(fullPath: String): Set<Int> {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return emptySet()
        return _pdfBookmarks.value[norm] ?: emptySet()
    }

    // ---------------- 预留 EPUB & 视频续播接口 ----------------

    fun saveEpubProgress(fullPath: String, chapterIndex: Int, scrollRatio: Float) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return
        synchronized(stateLock) {
            val key = scopedKey(KEY_EPUB_PROGRESS, activeScopeKey)
            val root = readJsonObject(key)
            root.put(norm, JSONObject().apply {
                put("chapter", chapterIndex.coerceAtLeast(0))
                put("ratio", scrollRatio.coerceIn(0f, 1f).toDouble())
                put("updatedMs", System.currentTimeMillis())
            })
            prefs.edit().putString(key, root.toString()).apply()
        }
    }

    fun getEpubProgress(fullPath: String): Pair<Int, Float> {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return 0 to 0f
        synchronized(stateLock) {
            val obj = readJsonObject(scopedKey(KEY_EPUB_PROGRESS, activeScopeKey)).optJSONObject(norm) ?: return 0 to 0f
            return obj.optInt("chapter", 0).coerceAtLeast(0) to obj.optDouble("ratio", 0.0).toFloat().coerceIn(0f, 1f)
        }
    }

    fun saveMediaProgress(fullPath: String, positionMs: Long, durationMs: Long) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || durationMs <= 0L || isPathProtected(norm)) return
        synchronized(stateLock) {
            val key = scopedKey(KEY_MEDIA_PROGRESS, activeScopeKey)
            val root = readJsonObject(key)
            if (positionMs < 3_000L || positionMs.toDouble() / durationMs.toDouble() >= 0.95) {
                root.remove(norm)
            } else {
                root.put(norm, JSONObject().apply {
                    put("pos", positionMs)
                    put("dur", durationMs)
                    put("updatedMs", System.currentTimeMillis())
                })
            }
            prefs.edit().putString(key, root.toString()).apply()
        }
    }

    fun getMediaProgress(fullPath: String): Long {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return 0L
        synchronized(stateLock) {
            val obj = readJsonObject(scopedKey(KEY_MEDIA_PROGRESS, activeScopeKey)).optJSONObject(norm) ?: return 0L
            return obj.optLong("pos", 0L).coerceAtLeast(0L)
        }
    }

    // ---------------- 2 GB LRU 离线缓存 + 版本一致 + 常驻离线保护 ----------------

    fun cacheFileNameFor(fullPath: String): String {
        return StudyCacheLogic.cacheFileNameFor(fullPath, activeScopeKey)
    }

    fun resolveCachedFile(fullPath: String): File? {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return null
        val fileName = cacheFileNameFor(norm)
        synchronized(cacheIoLock) {
            val pinned = File(pinnedRoot, fileName)
            if (pinned.isFile && pinned.length() > 0L) {
                runCatching { pinned.setLastModified(System.currentTimeMillis()) }
                return pinned
            }
            val target = File(cacheRoot, fileName)
            if (!target.isFile || target.length() <= 0L) return null
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            return target
        }
    }

    fun inspectCachedFile(
        fullPath: String,
        remoteSize: Long? = null,
        remoteModified: String? = null
    ): CacheInspectResult {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) {
            return CacheInspectResult(file = null, freshness = CacheFreshness.MISSING, meta = null)
        }
        val scopeSnapshot = activeScopeKey
        val fileName = StudyCacheLogic.cacheFileNameFor(norm, scopeSnapshot)
        val target: File
        val existsAndNonEmpty: Boolean
        synchronized(cacheIoLock) {
            val pinned = File(pinnedRoot, fileName)
            target = if (pinned.isFile && pinned.length() > 0L) pinned else File(cacheRoot, fileName)
            existsAndNonEmpty = target.isFile && target.length() > 0L
            if (existsAndNonEmpty) {
                runCatching { target.setLastModified(System.currentTimeMillis()) }
            }
        }
        val freshness: CacheFreshness
        val resultMeta: CacheEntryMeta?
        synchronized(stateLock) {
            val currentMeta = if (activeScopeKey == scopeSnapshot) {
                cacheMetaMap[norm]
            } else {
                loadCacheMetaLocked(scopeSnapshot)[norm]
            }
            freshness = StudyCacheLogic.evaluateCacheFreshness(
                fileExistsAndNonEmpty = existsAndNonEmpty,
                isProtected = false,
                meta = currentMeta,
                remoteSize = remoteSize,
                remoteModified = remoteModified
            )
            if (freshness == CacheFreshness.FRESH && currentMeta != null) {
                val updated = currentMeta.copy(lastVerifiedMs = System.currentTimeMillis())
                if (activeScopeKey == scopeSnapshot) {
                    cacheMetaMap[norm] = updated
                    saveCacheMetaLocked(cacheMetaMap, scopeSnapshot)
                } else {
                    val map = loadCacheMetaLocked(scopeSnapshot)
                    map[norm] = updated
                    saveCacheMetaLocked(map, scopeSnapshot)
                }
                resultMeta = updated
            } else {
                resultMeta = currentMeta
            }
        }
        return CacheInspectResult(
            file = if (freshness == CacheFreshness.MISSING) null else target,
            freshness = freshness,
            meta = resultMeta
        )
    }

    fun putCacheFile(
        fullPath: String,
        sourceFile: File,
        pin: Boolean = false,
        name: String? = null,
        remoteSize: Long = -1L,
        remoteModified: String = ""
    ): File {
        val norm = normalizePath(fullPath)
        require(sourceFile.isFile) { "源文件不存在" }
        if (norm.isBlank() || isPathProtected(norm)) {
            return sourceFile
        }
        val scopeSnapshot = activeScopeKey
        val localName = StudyCacheLogic.cacheFileNameFor(norm, scopeSnapshot)
        val targetRoot = if (pin) pinnedRoot else cacheRoot
        val target = File(targetRoot, localName)
        synchronized(cacheIoLock) {
            targetRoot.mkdirs()
            if (sourceFile.canonicalPath != target.canonicalPath) {
                sourceFile.inputStream().use { inp ->
                    StudyCacheLogic.atomicWriteStream(target, targetRoot, inp)
                }
            }
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            if (pin) {
                runCatching { File(cacheRoot, localName).delete() }
            }
        }
        val displayName = name?.takeIf { it.isNotBlank() } ?: norm.substringAfterLast('/').ifBlank { localName }
        recordWrittenCacheMeta(norm, scopeSnapshot, target, pin, remoteSize, remoteModified)
        if (pin) {
            pinOffline(norm, displayName, target)
        } else {
            refreshStatsAndEnforceAsync()
        }
        return target
    }

    fun putCacheFile(
        fullPath: String,
        bytes: ByteArray,
        pin: Boolean = false,
        name: String? = null,
        remoteSize: Long = -1L,
        remoteModified: String = ""
    ): File {
        return bytes.inputStream().use {
            putCacheStream(
                fullPath = fullPath,
                input = it,
                pin = pin,
                name = name,
                remoteSize = remoteSize,
                remoteModified = remoteModified
            )
        }
    }

    fun putCacheStream(
        fullPath: String,
        input: InputStream,
        pin: Boolean = false,
        name: String? = null,
        remoteSize: Long = -1L,
        remoteModified: String = ""
    ): File {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) {
            val ephemDir = File(appContext.cacheDir, "ephemeral_preview").apply { mkdirs() }
            val expireBeforeMs = System.currentTimeMillis() - 60L * 60L * 1000L
            ephemDir.listFiles()?.forEach { old ->
                if (old.isFile && old.name.startsWith("preview_") && old.lastModified() < expireBeforeMs) {
                    runCatching { old.delete() }
                }
            }
            val ephemFile = File(ephemDir, "preview_${System.nanoTime()}")
            StudyCacheLogic.atomicWriteStream(ephemFile, ephemDir, input)
            return ephemFile
        }
        val scopeSnapshot = activeScopeKey
        val localName = StudyCacheLogic.cacheFileNameFor(norm, scopeSnapshot)
        val targetRoot = if (pin) pinnedRoot else cacheRoot
        val target = File(targetRoot, localName)
        synchronized(cacheIoLock) {
            targetRoot.mkdirs()
            StudyCacheLogic.atomicWriteStream(target, targetRoot, input)
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            if (pin) {
                runCatching { File(cacheRoot, localName).delete() }
            }
        }
        val displayName = name?.takeIf { it.isNotBlank() } ?: norm.substringAfterLast('/').ifBlank { localName }
        recordWrittenCacheMeta(norm, scopeSnapshot, target, pin, remoteSize, remoteModified)
        if (pin) {
            pinOffline(norm, displayName, target)
        } else {
            refreshStatsAndEnforceAsync()
        }
        return target
    }

    private fun recordWrittenCacheMeta(
        norm: String,
        scopeKey: String,
        target: File,
        pin: Boolean,
        remoteSize: Long,
        remoteModified: String
    ) {
        val now = System.currentTimeMillis()
        val cleanMod = remoteModified.trim()
        val verifiedNow = if (remoteSize >= 0L && cleanMod.isNotEmpty()) now else 0L
        val targetLen = target.length()
        synchronized(stateLock) {
            val pinnedPaths = readPinnedPathSetLocked(scopeKey)
            val isPinnedNow = pin || norm in pinnedPaths
            val meta = CacheEntryMeta(
                fullPath = norm,
                scopeKey = scopeKey,
                remoteSize = remoteSize,
                remoteModified = cleanMod,
                cachedAtMs = now,
                lastVerifiedMs = verifiedNow,
                pinned = isPinnedNow
            )
            if (activeScopeKey == scopeKey) {
                cacheMetaMap[norm] = meta
                saveCacheMetaLocked(cacheMetaMap, scopeKey)
                if (isPinnedNow && !pin) {
                    val updatedPinned = _pinnedItems.value.map { item ->
                        if (item.fullPath == norm) item.copy(size = targetLen, entityExists = targetLen > 0L) else item
                    }
                    if (updatedPinned != _pinnedItems.value) {
                        savePinnedStateLocked(pinnedPaths, updatedPinned, scopeKey)
                        _pinnedItems.value = updatedPinned
                    }
                }
            } else {
                val map = loadCacheMetaLocked(scopeKey)
                map[norm] = meta
                saveCacheMetaLocked(map, scopeKey)
            }
        }
    }

    fun invalidateCache(fullPath: String) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank()) return
        val scopeSnapshot: String
        val isPinnedNow: Boolean
        synchronized(stateLock) {
            scopeSnapshot = activeScopeKey
            isPinnedNow = norm in readPinnedPathSetLocked(scopeSnapshot) ||
                _pinnedItems.value.any { it.fullPath == norm }
            if (isPinnedNow) {
                val existing = cacheMetaMap[norm]
                cacheMetaMap[norm] = CacheEntryMeta(
                    fullPath = norm,
                    scopeKey = scopeSnapshot,
                    remoteSize = -1L,
                    remoteModified = "",
                    cachedAtMs = existing?.cachedAtMs ?: System.currentTimeMillis(),
                    lastVerifiedMs = 0L,
                    pinned = true
                )
                saveCacheMetaLocked(cacheMetaMap, scopeSnapshot)
                return
            }
        }
        val localName = StudyCacheLogic.cacheFileNameFor(norm, scopeSnapshot)
        synchronized(cacheIoLock) {
            val f1 = File(cacheRoot, localName)
            if (f1.exists()) f1.delete()
            val f2 = File(pinnedRoot, localName)
            if (f2.exists()) f2.delete()
        }
        synchronized(stateLock) {
            if (activeScopeKey == scopeSnapshot) {
                if (cacheMetaMap.remove(norm) != null) {
                    saveCacheMetaLocked(cacheMetaMap, scopeSnapshot)
                }
            } else {
                val map = loadCacheMetaLocked(scopeSnapshot)
                if (map.remove(norm) != null) {
                    saveCacheMetaLocked(map, scopeSnapshot)
                }
            }
        }
        refreshCacheStats()
    }

    fun markCacheVerified(fullPath: String, remoteSize: Long, remoteModified: String) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return
        val scopeSnapshot = activeScopeKey
        val localName = StudyCacheLogic.cacheFileNameFor(norm, scopeSnapshot)
        val existsAndNonEmpty = synchronized(cacheIoLock) {
            val fPinned = File(pinnedRoot, localName)
            val fCache = File(cacheRoot, localName)
            (fPinned.isFile && fPinned.length() > 0L) || (fCache.isFile && fCache.length() > 0L)
        }
        if (!existsAndNonEmpty) return
        val now = System.currentTimeMillis()
        synchronized(stateLock) {
            val pinned = norm in readPinnedPathSetLocked(scopeSnapshot) ||
                _pinnedItems.value.any { it.fullPath == norm }
            val map = if (activeScopeKey == scopeSnapshot) cacheMetaMap else loadCacheMetaLocked(scopeSnapshot)
            val existing = map[norm]
            map[norm] = CacheEntryMeta(
                fullPath = norm,
                scopeKey = scopeSnapshot,
                remoteSize = remoteSize,
                remoteModified = remoteModified.trim(),
                cachedAtMs = existing?.cachedAtMs ?: now,
                lastVerifiedMs = now,
                pinned = pinned
            )
            saveCacheMetaLocked(map, scopeSnapshot)
        }
    }

    fun pinOffline(fullPath: String, name: String, cachedFile: File) {
        val norm = normalizePath(fullPath)
        if (norm.isBlank() || isPathProtected(norm)) return
        val scopeSnapshot = activeScopeKey
        val localFile = ensureInsideCache(norm, cachedFile, scopeSnapshot)
        val exists = localFile.isFile && localFile.length() > 0L
        val now = System.currentTimeMillis()
        synchronized(stateLock) {
            val pinnedPaths = readPinnedPathSetLocked(scopeSnapshot).toMutableSet()
            pinnedPaths.add(norm)
            val baseItems = if (activeScopeKey == scopeSnapshot) {
                _pinnedItems.value
            } else {
                loadRawPinnedItemsLocked(scopeSnapshot)
            }
            val currentItems = baseItems.filterNot { it.fullPath == norm }.toMutableList()
            currentItems.add(
                0,
                PinnedItem(
                    fullPath = norm,
                    name = name.ifBlank { norm.substringAfterLast('/') },
                    size = localFile.length(),
                    localFileName = localFile.name,
                    pinnedMs = now,
                    entityExists = exists
                )
            )
            savePinnedStateLocked(pinnedPaths, currentItems, scopeSnapshot)
            val map = if (activeScopeKey == scopeSnapshot) cacheMetaMap else loadCacheMetaLocked(scopeSnapshot)
            val existingMeta = map[norm]
            map[norm] = existingMeta?.copy(pinned = true) ?: CacheEntryMeta(
                fullPath = norm,
                scopeKey = scopeSnapshot,
                remoteSize = -1L,
                remoteModified = "",
                cachedAtMs = now,
                lastVerifiedMs = 0L,
                pinned = true
            )
            saveCacheMetaLocked(map, scopeSnapshot)
            if (activeScopeKey == scopeSnapshot) {
                _pinnedItems.value = currentItems
            }
        }
        refreshCacheStats()
    }

    fun unpinOffline(fullPath: String) {
        val norm = normalizePath(fullPath)
        val scopeSnapshot: String
        synchronized(stateLock) {
            scopeSnapshot = activeScopeKey
            val pinnedPaths = readPinnedPathSetLocked(scopeSnapshot).toMutableSet()
            pinnedPaths.remove(norm)
            val currentItems = _pinnedItems.value.filterNot { it.fullPath == norm }
            savePinnedStateLocked(pinnedPaths, currentItems, scopeSnapshot)
            _pinnedItems.value = currentItems
            cacheMetaMap[norm]?.let { meta ->
                cacheMetaMap[norm] = meta.copy(pinned = false)
                saveCacheMetaLocked(cacheMetaMap, scopeSnapshot)
            }
        }
        // C3: 取消常驻时将实体从 pinnedRoot 移回 cacheRoot（单副本，不留永久孤儿）
        val localName = StudyCacheLogic.cacheFileNameFor(norm, scopeSnapshot)
        synchronized(cacheIoLock) {
            val pinnedFile = File(pinnedRoot, localName)
            if (pinnedFile.isFile) {
                cacheRoot.mkdirs()
                val cacheFile = File(cacheRoot, localName)
                if (cacheFile.exists()) runCatching { cacheFile.delete() }
                if (!pinnedFile.renameTo(cacheFile)) {
                    runCatching {
                        pinnedFile.inputStream().use { inp ->
                            StudyCacheLogic.atomicWriteStream(cacheFile, cacheRoot, inp)
                        }
                    }
                    runCatching { pinnedFile.delete() }
                }
            }
        }
        refreshStatsAndEnforceAsync()
    }

    fun isPinned(fullPath: String): Boolean {
        val norm = normalizePath(fullPath)
        return _pinnedItems.value.any { it.fullPath == norm }
    }

    fun resolvePinnedState(item: PinnedItem): Boolean {
        if (item.fullPath.isBlank() || item.localFileName.isBlank()) return false
        if (isPathProtected(item.fullPath)) return false
        synchronized(cacheIoLock) {
            val f1 = File(pinnedRoot, item.localFileName)
            if (f1.isFile && f1.length() > 0L) return true
            val f2 = File(cacheRoot, item.localFileName)
            return f2.isFile && f2.length() > 0L
        }
    }

    fun refreshPinnedStates(): List<PinnedItem> {
        val snapshot = synchronized(stateLock) { _pinnedItems.value }
        val resolved = resolvePinnedEntities(snapshot)
        synchronized(stateLock) {
            if (_pinnedItems.value == snapshot && resolved != snapshot) {
                _pinnedItems.value = resolved
            }
        }
        return resolved
    }

    private fun resolvePinnedEntities(items: List<PinnedItem>): List<PinnedItem> {
        if (items.isEmpty()) return emptyList()
        synchronized(cacheIoLock) {
            return items.map { item ->
                val exists = item.fullPath.isNotBlank() &&
                    item.localFileName.isNotBlank() &&
                    !isPathProtected(item.fullPath) &&
                    (File(pinnedRoot, item.localFileName).let { it.isFile && it.length() > 0L } ||
                        File(cacheRoot, item.localFileName).let { it.isFile && it.length() > 0L })
                if (item.entityExists == exists) item else item.copy(entityExists = exists)
            }
        }
    }

    suspend fun enforceLruLimit(maxBytes: Long = DEFAULT_MAX_CACHE_BYTES) = withContext(Dispatchers.IO) {
        enforceLruLimitSync(maxBytes)
    }

    fun enforceLruLimitSync(maxBytes: Long = DEFAULT_MAX_CACHE_BYTES) {
        synchronized(cacheIoLock) {
            if (!cacheRoot.exists()) {
                refreshCacheStats()
                return
            }
            val pinnedLocalNames = synchronized(stateLock) {
                collectAllPinnedLocalFileNamesLocked()
            }
            val allFiles = cacheRoot.listFiles()
                ?.filter { it.isFile && !isTempCacheFile(it.name) }
                ?: emptyList()
            var totalBytes = allFiles.sumOf { it.length() }
            if (totalBytes > maxBytes) {
                val evictable = allFiles
                    .filter { it.name !in pinnedLocalNames }
                    .sortedBy { it.lastModified() }
                for (f in evictable) {
                    if (totalBytes <= maxBytes) break
                    val len = f.length()
                    if (f.delete()) {
                        totalBytes -= len
                    }
                }
            }
        }
        refreshCacheStats()
    }

    fun getCacheStats(): CacheStats {
        refreshPinnedStates()
        val stats = computeCacheStats()
        _cacheStats.value = stats
        return stats
    }

    fun clearUnpinnedCache(): Long {
        var freed = 0L
        synchronized(cacheIoLock) {
            val pinnedLocalNames = synchronized(stateLock) {
                collectAllPinnedLocalFileNamesLocked()
            }
            cacheRoot.listFiles()?.forEach { f ->
                if (f.isFile && !isTempCacheFile(f.name) && f.name !in pinnedLocalNames) {
                    val len = f.length()
                    if (f.delete()) freed += len
                }
            }
        }
        refreshCacheStats()
        return freed
    }

    fun clearAllCache(): Long {
        var freed = 0L
        synchronized(cacheIoLock) {
            cacheRoot.listFiles()?.forEach { f ->
                if (f.isFile) {
                    val len = f.length()
                    if (f.delete()) freed += len
                }
            }
            pinnedRoot.listFiles()?.forEach { f ->
                if (f.isFile) {
                    val len = f.length()
                    if (f.delete()) freed += len
                }
            }
        }
        synchronized(stateLock) {
            val scopes = readKnownScopesLocked() + SCOPE_LEGACY + activeScopeKey
            for (s in scopes) {
                savePinnedStateLocked(emptySet(), emptyList(), s)
                saveCacheMetaLocked(emptyMap(), s)
            }
            cacheMetaMap.clear()
            _pinnedItems.value = emptyList()
        }
        refreshCacheStats()
        return freed
    }

    private fun ensureInsideCache(normPath: String, source: File, scopeKey: String = activeScopeKey): File {
        val localName = StudyCacheLogic.cacheFileNameFor(normPath, scopeKey)
        val target = File(pinnedRoot, localName)
        if (source.canonicalPath == target.canonicalPath && target.isFile) {
            return target
        }
        synchronized(cacheIoLock) {
            pinnedRoot.mkdirs()
            if (source.isFile) {
                source.inputStream().use { inp ->
                    StudyCacheLogic.atomicWriteStream(target, pinnedRoot, inp)
                }
                runCatching { target.setLastModified(System.currentTimeMillis()) }
                // 若源文件位于 cacheRoot 同名临时副本，清理避免双份占空间
                val cacheDup = File(cacheRoot, localName)
                if (cacheDup.isFile && cacheDup.canonicalPath != target.canonicalPath) {
                    runCatching { cacheDup.delete() }
                }
            }
        }
        return target
    }

    private fun refreshStatsAndEnforceAsync() {
        refreshCacheStats()
        ioScope.launch { enforceLruLimitSync() }
    }

    private fun refreshCacheStats() {
        _cacheStats.value = computeCacheStats()
    }

    private fun isTempCacheFile(fileName: String): Boolean {
        return fileName.startsWith(".tmp_") || fileName.contains(".tmp.")
    }

    private fun computeCacheStats(): CacheStats {
        val scopeSnapshot: String
        val pinnedNames: Set<String>
        val activeScopeFileNames: Set<String>
        val otherNonLegacyFileNames: Set<String>
        synchronized(stateLock) {
            scopeSnapshot = activeScopeKey
            val items = _pinnedItems.value
            pinnedNames = items.map { it.localFileName }.toSet()
            val names = HashSet<String>(pinnedNames.size + cacheMetaMap.size)
            names.addAll(pinnedNames)
            cacheMetaMap.keys.forEach { fp ->
                names.add(StudyCacheLogic.cacheFileNameFor(fp, scopeSnapshot))
            }
            activeScopeFileNames = names
            otherNonLegacyFileNames = if (scopeSnapshot == SCOPE_LEGACY) {
                collectNonLegacyScopeFileNamesLocked()
            } else {
                emptySet()
            }
        }
        synchronized(cacheIoLock) {
            // C3: 合并 pinnedRoot 与 cacheRoot（同名去重，优先 pinnedRoot）
            val seen = LinkedHashMap<String, File>()
            pinnedRoot.listFiles()
                ?.filter { it.isFile && it.length() > 0L && !isTempCacheFile(it.name) }
                ?.forEach { seen[it.name] = it }
            cacheRoot.listFiles()
                ?.filter { it.isFile && it.length() > 0L && !isTempCacheFile(it.name) }
                ?.forEach { seen.putIfAbsent(it.name, it) }
            val files = seen.values
            var total = 0L
            var pinnedBytes = 0L
            var validPinnedCount = 0
            var cachedCount = 0
            for (f in files) {
                val belongsToActiveScope = if (scopeSnapshot == SCOPE_LEGACY) {
                    f.name !in otherNonLegacyFileNames
                } else {
                    f.name in activeScopeFileNames
                }
                if (!belongsToActiveScope) continue
                val len = f.length()
                cachedCount++
                total += len
                if (f.name in pinnedNames || f.parentFile == pinnedRoot) {
                    pinnedBytes += len
                    validPinnedCount++
                }
            }
            return CacheStats(
                totalBytes = total,
                pinnedBytes = pinnedBytes,
                lruBytes = (total - pinnedBytes).coerceAtLeast(0L),
                pinnedCount = validPinnedCount,
                cachedCount = cachedCount
            )
        }
    }

    // ---------------- Scope & JSON 序列化辅助 ----------------

    private fun scopedKey(baseKey: String, scopeKey: String = activeScopeKey): String {
        val normScope = StudyCacheLogic.normalizeScopeKey(scopeKey)
        return if (normScope == SCOPE_LEGACY) {
            baseKey
        } else {
            "scope_${normScope}_$baseKey"
        }
    }

    private fun readKnownScopesLocked(): Set<String> {
        return prefs.getStringSet(KEY_KNOWN_SCOPES, emptySet())?.toSet() ?: emptySet()
    }

    private fun registerKnownScopeLocked(scopeKey: String) {
        val normScope = StudyCacheLogic.normalizeScopeKey(scopeKey)
        if (normScope == SCOPE_LEGACY) return
        val existing = readKnownScopesLocked()
        if (normScope !in existing) {
            prefs.edit().putStringSet(KEY_KNOWN_SCOPES, existing + normScope).apply()
        }
    }

    private fun collectAllPinnedLocalFileNamesLocked(): Set<String> {
        val result = HashSet<String>()
        _pinnedItems.value.forEach { result.add(it.localFileName) }
        val scopes = readKnownScopesLocked() + SCOPE_LEGACY + activeScopeKey
        for (scope in scopes) {
            loadRawPinnedItemsLocked(scope).forEach { result.add(it.localFileName) }
        }
        return result
    }

    private fun collectNonLegacyScopeFileNamesLocked(): Set<String> {
        val result = HashSet<String>()
        for (scope in readKnownScopesLocked()) {
            if (scope == SCOPE_LEGACY) continue
            loadRawPinnedItemsLocked(scope).forEach { result.add(it.localFileName) }
            loadCacheMetaLocked(scope).keys.forEach { fp ->
                result.add(StudyCacheLogic.cacheFileNameFor(fp, scope))
            }
        }
        return result
    }

    private fun normalizePath(raw: String): String {
        if (raw.isBlank()) return ""
        return normalizeNasPath(raw)
    }

    private fun loadPrivatePrefixes(): Set<String> {
        val saved = prefs.getStringSet(KEY_PRIVATE_PREFIXES, null) ?: return emptySet()
        return saved.asSequence()
            .filter { it.isNotBlank() }
            .map { normalizeNasPath(it) }
            .toSet()
    }

    private fun readJsonObject(key: String): JSONObject {
        val raw = prefs.getString(key, "{}") ?: "{}"
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    private fun loadCacheMetaLocked(scopeKey: String = activeScopeKey): MutableMap<String, CacheEntryMeta> {
        val raw = prefs.getString(scopedKey(KEY_CACHE_META, scopeKey), "{}") ?: "{}"
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return LinkedHashMap()
        val result = LinkedHashMap<String, CacheEntryMeta>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val o = root.optJSONObject(k) ?: continue
            val fp = o.optString("fullPath", k).ifBlank { k }
            result[fp] = CacheEntryMeta(
                fullPath = fp,
                scopeKey = o.optString("scopeKey", scopeKey).ifBlank { scopeKey },
                remoteSize = o.optLong("remoteSize", -1L),
                remoteModified = o.optString("remoteModified", ""),
                cachedAtMs = o.optLong("cachedAtMs", 0L),
                lastVerifiedMs = o.optLong("lastVerifiedMs", 0L),
                pinned = o.optBoolean("pinned", false)
            )
        }
        return result
    }

    private fun saveCacheMetaLocked(map: Map<String, CacheEntryMeta>, scopeKey: String = activeScopeKey) {
        val root = JSONObject()
        map.forEach { (fp, meta) ->
            root.put(fp, JSONObject().apply {
                put("fullPath", meta.fullPath)
                put("scopeKey", meta.scopeKey)
                put("remoteSize", meta.remoteSize)
                put("remoteModified", meta.remoteModified)
                put("cachedAtMs", meta.cachedAtMs)
                put("lastVerifiedMs", meta.lastVerifiedMs)
                put("pinned", meta.pinned)
            })
        }
        prefs.edit().putString(scopedKey(KEY_CACHE_META, scopeKey), root.toString()).apply()
    }

    private fun loadRecentsLocked(scopeKey: String = activeScopeKey): List<RecentItem> {
        val raw = prefs.getString(scopedKey(KEY_RECENTS, scopeKey), "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = ArrayList<RecentItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val fp = o.optString("fullPath", "")
            val name = o.optString("name", "")
            if (fp.isBlank() || name.isBlank()) continue
            list.add(
                RecentItem(
                    fullPath = fp,
                    name = name,
                    kind = o.optString("kind", "OTHER"),
                    size = o.optLong("size", 0L),
                    lastOpenMs = o.optLong("lastOpenMs", 0L)
                )
            )
        }
        return list.sortedByDescending { it.lastOpenMs }.take(MAX_RECENTS)
    }

    private fun saveRecentsLocked(items: List<RecentItem>, scopeKey: String = activeScopeKey) {
        val arr = JSONArray()
        items.take(MAX_RECENTS).forEach { item ->
            arr.put(JSONObject().apply {
                put("fullPath", item.fullPath)
                put("name", item.name)
                put("kind", item.kind)
                put("size", item.size)
                put("lastOpenMs", item.lastOpenMs)
            })
        }
        prefs.edit().putString(scopedKey(KEY_RECENTS, scopeKey), arr.toString()).apply()
    }

    private fun loadFavoritesLocked(scopeKey: String = activeScopeKey): List<FavoriteItem> {
        val raw = prefs.getString(scopedKey(KEY_FAVORITES, scopeKey), "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = ArrayList<FavoriteItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val fp = o.optString("fullPath", "")
            val name = o.optString("name", "")
            if (fp.isBlank() || name.isBlank()) continue
            list.add(
                FavoriteItem(
                    fullPath = fp,
                    name = name,
                    isDir = o.optBoolean("isDir", false),
                    size = o.optLong("size", 0L),
                    addedMs = o.optLong("addedMs", 0L),
                    pinned = o.optBoolean("pinned", false)
                )
            )
        }
        return FavoriteOrderingAndProbeEngine.sortPinnedFirst(list) { it.pinned }
    }

    private fun saveFavoritesLocked(items: List<FavoriteItem>, scopeKey: String = activeScopeKey) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("fullPath", item.fullPath)
                put("name", item.name)
                put("isDir", item.isDir)
                put("size", item.size)
                put("addedMs", item.addedMs)
                put("pinned", item.pinned)
            })
        }
        prefs.edit().putString(scopedKey(KEY_FAVORITES, scopeKey), arr.toString()).apply()
    }

    private fun readPinnedPathSetLocked(scopeKey: String = activeScopeKey): Set<String> {
        return prefs.getStringSet(scopedKey(KEY_PINNED_PATHS, scopeKey), emptySet())?.toSet() ?: emptySet()
    }

    private fun loadRawPinnedItemsLocked(scopeKey: String = activeScopeKey): List<PinnedItem> {
        val raw = prefs.getString(scopedKey(KEY_PINNED_ITEMS, scopeKey), "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = ArrayList<PinnedItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val fp = o.optString("fullPath", "")
            val name = o.optString("name", "")
            val localFileName = o.optString("localFileName", "")
            if (fp.isBlank() || localFileName.isBlank()) continue
            list.add(
                PinnedItem(
                    fullPath = fp,
                    name = name.ifBlank { fp.substringAfterLast('/') },
                    size = o.optLong("size", 0L),
                    localFileName = localFileName,
                    pinnedMs = o.optLong("pinnedMs", 0L),
                    entityExists = true
                )
            )
        }
        return list.sortedByDescending { it.pinnedMs }
    }

    private fun savePinnedStateLocked(
        paths: Set<String>,
        items: List<PinnedItem>,
        scopeKey: String = activeScopeKey
    ) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("fullPath", item.fullPath)
                put("name", item.name)
                put("size", item.size)
                put("localFileName", item.localFileName)
                put("pinnedMs", item.pinnedMs)
            })
        }
        prefs.edit()
            .putStringSet(scopedKey(KEY_PINNED_PATHS, scopeKey), paths.toSet())
            .putString(scopedKey(KEY_PINNED_ITEMS, scopeKey), arr.toString())
            .apply()
    }

    private fun loadAllPdfBookmarkEntriesLocked(scopeKey: String = activeScopeKey): Map<String, List<PdfBookmarkEntry>> {
        return parseAllPdfBookmarkEntries(readJsonObject(scopedKey(KEY_PDF_BOOKMARKS, scopeKey)))
    }

    private fun parsePdfBookmarkArray(arr: JSONArray?): List<PdfBookmarkEntry> {
        if (arr == null) return emptyList()
        val legacyPages = ArrayList<Int>()
        val entries = LinkedHashMap<Int, PdfBookmarkEntry>()
        for (i in 0 until arr.length()) {
            val raw = arr.opt(i) ?: continue
            when (raw) {
                is JSONObject -> {
                    val page = raw.optInt("page", -1)
                    if (page >= 0) {
                        entries[page] = PdfBookmarkEntry(
                            pageIndex = page,
                            note = PdfBookmarkEngine.normalizeNote(raw.optString("note", "")),
                            savedVersionFingerprint = raw.optString("ver", ""),
                            updatedAtMs = raw.optLong("ts", 0L)
                        )
                    }
                }
                is Number -> {
                    val p = raw.toInt()
                    if (p >= 0) legacyPages.add(p)
                }
            }
        }
        if (legacyPages.isNotEmpty()) {
            PdfBookmarkEngine.upgradeLegacyPages(legacyPages).forEach { upgraded ->
                entries.putIfAbsent(upgraded.pageIndex, upgraded)
            }
        }
        return entries.values.sortedBy { it.pageIndex }
    }

    private fun encodePdfBookmarkArray(entries: List<PdfBookmarkEntry>): JSONArray {
        val arr = JSONArray()
        entries.sortedBy { it.pageIndex }.forEach { e ->
            arr.put(JSONObject().apply {
                put("page", e.pageIndex)
                if (e.note.isNotBlank()) put("note", e.note)
                if (e.savedVersionFingerprint.isNotBlank()) put("ver", e.savedVersionFingerprint)
                if (e.updatedAtMs > 0L) put("ts", e.updatedAtMs)
            })
        }
        return arr
    }

    private fun parseAllPdfBookmarkEntries(root: JSONObject): Map<String, List<PdfBookmarkEntry>> {
        val result = LinkedHashMap<String, List<PdfBookmarkEntry>>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val list = parsePdfBookmarkArray(root.optJSONArray(k))
            if (list.isNotEmpty()) result[k] = list
        }
        return result
    }

    private fun toLegacyBookmarkPageMap(map: Map<String, List<PdfBookmarkEntry>>): Map<String, Set<Int>> {
        val out = LinkedHashMap<String, Set<Int>>()
        map.forEach { (k, v) ->
            if (v.isNotEmpty()) out[k] = v.map { it.pageIndex }.toSortedSet()
        }
        return out
    }
}
