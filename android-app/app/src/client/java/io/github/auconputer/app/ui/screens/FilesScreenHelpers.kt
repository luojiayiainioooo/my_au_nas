package io.github.auconputer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.ui.graphics.Color
import io.github.auconputer.app.data.*
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.MediaQueueItem
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.ClientMediaHostState
import io.github.auconputer.app.ui.glass.LiquidPalette
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文件页共用的排序、路径、图标与文件操作。前半部分处理展示数据，后半部分通过 FilesSession
 * 访问当前账号，集中处理回收站、媒体队列、预览地址与编辑写回，不持有全局页面状态。
 */
internal const val TRASH_DIR = "/.Trash"

internal data class NasClipboard(
    val srcDir: String,
    val names: List<String>,
    val isCut: Boolean,
    val dirNames: Set<String> = emptySet()
)

internal enum class FileSortMode(val chipLabel: String, val menuLabel: String, val a11yDesc: String) {
    NAME_ASC("名称↑", "名称升序", "当前排序：名称升序"),
    NAME_DESC("名称↓", "名称降序", "当前排序：名称降序"),
    TIME_DESC("时间↓", "最新优先", "当前排序：最新优先"),
    TIME_ASC("时间↑", "最早优先", "当前排序：最早优先"),
    SIZE_DESC("大小↓", "从大到小", "当前排序：从大到小"),
    SIZE_ASC("大小↑", "从小到大", "当前排序：从小到大")
}

private val MODIFIED_SPACE_MS_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
private val MODIFIED_SPACE_SEC_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
private val MODIFIED_SPACE_MIN_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
private val MODIFIED_COMPACT_OFFSET_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT)

/** 接受常见的时区、毫秒和本地日期格式；无法解析的值保留为未知，不制造一个虚假的时间。 */
internal fun parseModifiedEpochMillis(raw: String): Long? {
    val s = raw.trim()
    if (s.isEmpty()) return null
    runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
    runCatching { return Instant.parse(s).toEpochMilli() }
    val tNormalized = if (s.length > 10 && s[10] == ' ') s.substring(0, 10) + "T" + s.substring(11) else s
    runCatching { return OffsetDateTime.parse(tNormalized).toInstant().toEpochMilli() }
    runCatching { return OffsetDateTime.parse(tNormalized, MODIFIED_COMPACT_OFFSET_FMT).toInstant().toEpochMilli() }
    runCatching {
        return LocalDateTime.parse(tNormalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val spaceNormalized = s.replace('T', ' ')
    runCatching {
        return LocalDateTime.parse(spaceNormalized, MODIFIED_SPACE_MS_FMT)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    runCatching {
        return LocalDateTime.parse(spaceNormalized, MODIFIED_SPACE_SEC_FMT)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    runCatching {
        return LocalDateTime.parse(spaceNormalized, MODIFIED_SPACE_MIN_FMT)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    runCatching {
        return LocalDate.parse(s, DateTimeFormatter.ISO_LOCAL_DATE)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    return null
}

private fun compareNasNameAsc(a: NasFileItem, b: NasFileItem): Int {
    val lc = a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
    return if (lc != 0) lc else a.name.compareTo(b.name)
}

private fun compareNasNameDesc(a: NasFileItem, b: NasFileItem): Int {
    val lc = b.name.lowercase(Locale.ROOT).compareTo(a.name.lowercase(Locale.ROOT))
    return if (lc != 0) lc else b.name.compareTo(a.name)
}

/** 目录始终在前；时间或大小未知的项目排在同类末尾，同值用名称打破平局，避免刷新时跳动。 */
internal fun sortNasFileItems(items: List<NasFileItem>, sortMode: FileSortMode): List<NasFileItem> {
    val needTime = sortMode == FileSortMode.TIME_DESC || sortMode == FileSortMode.TIME_ASC
    val keyed = items.map { it to if (needTime) parseModifiedEpochMillis(it.modified) else null }
    return keyed.sortedWith { (a, ta), (b, tb) ->
        val dirCmp = b.isDir.compareTo(a.isDir)
        if (dirCmp != 0) return@sortedWith dirCmp
        when (sortMode) {
            FileSortMode.NAME_ASC -> compareNasNameAsc(a, b)
            FileSortMode.NAME_DESC -> compareNasNameDesc(a, b)
            FileSortMode.TIME_DESC -> when {
                ta == null && tb == null -> compareNasNameAsc(a, b)
                ta == null -> 1
                tb == null -> -1
                else -> tb.compareTo(ta).let { if (it != 0) it else compareNasNameAsc(a, b) }
            }
            FileSortMode.TIME_ASC -> when {
                ta == null && tb == null -> compareNasNameAsc(a, b)
                ta == null -> 1
                tb == null -> -1
                else -> ta.compareTo(tb).let { if (it != 0) it else compareNasNameAsc(a, b) }
            }
            FileSortMode.SIZE_DESC -> {
                if (a.isDir && b.isDir) {
                    compareNasNameAsc(a, b)
                } else {
                    val sa = a.size
                    val sb = b.size
                    when {
                        sa < 0L && sb < 0L -> compareNasNameAsc(a, b)
                        sa < 0L -> 1
                        sb < 0L -> -1
                        else -> sb.compareTo(sa).let { if (it != 0) it else compareNasNameAsc(a, b) }
                    }
                }
            }
            FileSortMode.SIZE_ASC -> {
                if (a.isDir && b.isDir) {
                    compareNasNameAsc(a, b)
                } else {
                    val sa = a.size
                    val sb = b.size
                    when {
                        sa < 0L && sb < 0L -> compareNasNameAsc(a, b)
                        sa < 0L -> 1
                        sb < 0L -> -1
                        else -> sa.compareTo(sb).let { if (it != 0) it else compareNasNameAsc(a, b) }
                    }
                }
            }
        }
    }.map { it.first }
}

internal enum class FileTypeFilter(val label: String) {
    ALL("全部"),
    IMAGE("图片"),
    VIDEO("视频"),
    AUDIO("音频"),
    DOC("文档")
}

internal enum class FileViewMode(val label: String) {
    LIST("列表"),
    GRID("九宫格"),
    TIMELINE("时间轴")
}

/** 只编码路径和尺寸，令牌不能进入图片 URL、磁盘键或日志。 */
internal fun buildThumbUrl(host: String, hubPort: Int, @Suppress("UNUSED_PARAMETER") token: String, fullPath: String, maxWidth: Int = 360): String {
    if (host.isBlank()) return ""
    val pEnc = URLEncoder.encode(fullPath, "UTF-8")
    return buildString {
        append("${SharedHttpPool.buildUrlFor(host, hubPort, isNas = false)}/api/nas/thumb?path=$pEnc")
        if (maxWidth != 360) append("&w=$maxWidth")
    }
}

internal data class PhotoDateInfo(
    val dayKey: String,          // yyyy-MM-dd，用于精确按天分组与排序
    val sortMillis: Long,        // 毫秒时间戳，用于同一天内精确按时间倒序
    val displayDateTime: String  // 如 "2026年9月18日 14:23"
)

private val FILENAME_EPOCH_MS_REGEX = Regex("""(?<!\d)(1[5-9]\d{11})(?!\d)""")
private val FILENAME_YMD_HMS_REGEX = Regex("""(?<!\d)(20\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])(?:[-_ T]?([01]\d|2[0-3])[-_:.]?([0-5]\d))?""")
private val ISO_MODIFIED_REGEX = Regex("""(20\d{2})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})""")

/** 时间轴和画廊共用拍摄日推断，点开的图片顺序应与当前看到的一致。 */
internal fun extractPhotoDateInfo(name: String, modified: String): PhotoDateInfo {
    val cal = java.util.Calendar.getInstance()
    // 1. 优先识别文件名中的 13 位毫秒时间戳（如 IMG_0486_1790335069495.jpg / mmexport1726640590123.jpg）
    FILENAME_EPOCH_MS_REGEX.find(name)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { ms ->
        if (ms in 1_400_000_000_000L..2_100_000_000_000L) {
            cal.timeInMillis = ms
            val y = cal.get(java.util.Calendar.YEAR)
            val m = cal.get(java.util.Calendar.MONTH) + 1
            val d = cal.get(java.util.Calendar.DAY_OF_MONTH)
            val hh = cal.get(java.util.Calendar.HOUR_OF_DAY)
            val mm = cal.get(java.util.Calendar.MINUTE)
            return PhotoDateInfo(
                dayKey = String.format(Locale.US, "%04d-%02d-%02d", y, m, d), sortMillis = ms,
                displayDateTime = String.format(Locale.US, "%d年%d月%d日 %02d:%02d", y, m, d, hh, mm)
            )
        }
    }
    // 2. 识别文件名中的拍摄日期（如 IMG_20260918_142310.jpg / Screenshot_2026-09-18-14-23.png）
    FILENAME_YMD_HMS_REGEX.find(name)?.let { m ->
        val y = m.groupValues[1].toIntOrNull() ?: 0
        val mo = m.groupValues[2].toIntOrNull() ?: 0
        val d = m.groupValues[3].toIntOrNull() ?: 0
        val hh = m.groupValues.getOrNull(4)?.toIntOrNull()
        val mi = m.groupValues.getOrNull(5)?.toIntOrNull()
        if (y in 2005..2035 && mo in 1..12 && d in 1..31) {
            cal.clear()
            cal.set(y, mo - 1, d, hh ?: 12, mi ?: 0, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            val label = if (hh != null && mi != null) {
                String.format(Locale.US, "%d年%d月%d日 %02d:%02d", y, mo, d, hh, mi)
            } else {
                String.format(Locale.US, "%d年%d月%d日", y, mo, d)
            }
            return PhotoDateInfo(
                dayKey = String.format(Locale.US, "%04d-%02d-%02d", y, mo, d), sortMillis = cal.timeInMillis,
                displayDateTime = label
            )
        }
    }
    // 3. 解析服务端 modified ISO 时间
    val clean = modified.trim()
    ISO_MODIFIED_REGEX.find(clean)?.let { m ->
        val y = m.groupValues[1].toIntOrNull() ?: 0
        val mo = m.groupValues[2].toIntOrNull() ?: 0
        val d = m.groupValues[3].toIntOrNull() ?: 0
        val hh = m.groupValues[4].toIntOrNull() ?: 0
        val mi = m.groupValues[5].toIntOrNull() ?: 0
        if (y in 2000..2099 && mo in 1..12 && d in 1..31) {
            cal.clear()
            cal.set(y, mo - 1, d, hh, mi, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            return PhotoDateInfo(
                dayKey = String.format(Locale.US, "%04d-%02d-%02d", y, mo, d), sortMillis = cal.timeInMillis,
                displayDateTime = String.format(Locale.US, "%d年%d月%d日 %02d:%02d", y, mo, d, hh, mi)
            )
        }
    }
    if (clean.length >= 10 && clean[4] == '-' && clean[7] == '-') {
        val day = clean.substring(0, 10)
        return PhotoDateInfo(dayKey = day, sortMillis = 0L, displayDateTime = day)
    }
    return PhotoDateInfo(dayKey = "未知日期", sortMillis = 0L, displayDateTime = "")
}

internal fun formatAlbumDayHeader(dayKey: String): String {
    if (dayKey.length != 10 || dayKey[4] != '-' || dayKey[7] != '-') return dayKey
    val y = dayKey.substring(0, 4).toIntOrNull() ?: return dayKey
    val m = dayKey.substring(5, 7).toIntOrNull() ?: return dayKey
    val d = dayKey.substring(8, 10).toIntOrNull() ?: return dayKey

    val now = java.util.Calendar.getInstance()
    val nowY = now.get(java.util.Calendar.YEAR)
    val nowDoy = now.get(java.util.Calendar.DAY_OF_YEAR)

    val target = java.util.Calendar.getInstance().apply {
        clear()
        set(y, m - 1, d, 0, 0, 0)
    }
    val targetDoy = target.get(java.util.Calendar.DAY_OF_YEAR)
    val weekNames = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    val week = weekNames[(target.get(java.util.Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)]

    return when {
        y == nowY && targetDoy == nowDoy -> "今天 · ${m}月${d}日 $week"
        y == nowY && targetDoy == nowDoy - 1 -> "昨天 · ${m}月${d}日 $week"
        y == nowY -> "${m}月${d}日 $week"
        else -> "${y}年${m}月${d}日 $week"
    }
}

internal fun isVaultFile(name: String): Boolean {
    return name.lowercase(Locale.US).endsWith(".vault.zip")
}

internal fun isArchiveFile(name: String): Boolean {
    val l = name.lowercase(Locale.US)
    return l.endsWith(".zip") || l.endsWith(".tar") || l.endsWith(".tar.gz") || l.endsWith(".tgz")
}

/** 根目录不重复添加斜杠；路径拼接不代替服务端的权限判断。 */
internal fun FilesSession.childPath(name: String) = "${currentPath.trimEnd('/')}/$name"

/**
 * 先取名称、类型、标签三者的交集，再排序。类型筛选保留文件夹，标签只匹配实际文件。
 */
internal fun FilesSession.filteredDirectory(tagPaths: Set<String>?): List<NasFileItem> {
    val q = searchQuery.trim().lowercase(Locale.US)
    val filtered = files.filter { item ->
        val matchQuery = q.isBlank() || item.name.lowercase(Locale.US).contains(q)
        val matchType = when (typeFilter) {
            FileTypeFilter.ALL -> true
            FileTypeFilter.IMAGE -> item.isDir || detectPreviewKind(item.name) == PreviewKind.IMAGE
            FileTypeFilter.VIDEO -> item.isDir || detectPreviewKind(item.name) == PreviewKind.VIDEO
            FileTypeFilter.AUDIO -> item.isDir || detectPreviewKind(item.name) == PreviewKind.AUDIO
            FileTypeFilter.DOC -> item.isDir || detectPreviewKind(item.name) in setOf(PreviewKind.TEXT, PreviewKind.PDF, PreviewKind.OFFICE, PreviewKind.HTML, PreviewKind.EPUB, PreviewKind.DOC_EXTERNAL)
        }
        val matchTag = if (tagPaths == null) true else {
            val full = childPath(item.name)
            !item.isDir && full in tagPaths
        }
        matchQuery && matchType && matchTag
    }
    return sortNasFileItems(filtered, sortMode)
}

internal fun countLabel(label: String, count: Int) = if (count > 0) "$label ($count)" else label

internal fun FilesSession.canSaveDirPreference() = DirPreferenceEngine.isEligibleDirectory(
    normPath = currentPath, isProtected = protectedPath(currentPath), isTrash = isTrashMode,
    isSearchOrFilterActive = searchQuery.isNotBlank() || typeFilter != FileTypeFilter.ALL || globalSearchResults != null
)

internal fun FilesSession.thumbnail(item: NasFileItem, kind: PreviewKind): String {
    if (item.isDir || (kind != PreviewKind.IMAGE && kind != PreviewKind.VIDEO)) return ""
    val width = if (activeRouteType == RouteType.TAILSCALE) 220 else 360
    return buildThumbUrl(activeHost, config.hubPort, config.hubToken, childPath(item.name), width)
}

internal fun pickFileIcon(item: NasFileItem) = when {
    item.isDir -> Icons.Rounded.Folder to LiquidPalette.FireflyGold
    isVaultFile(item.name) -> Icons.Rounded.Lock to LiquidPalette.FireflyGold
    isArchiveFile(item.name) || item.name.endsWith(".cbz", true) -> Icons.Rounded.FolderZip to Color(0xFFA78BFA)
    item.name.endsWith(".png", true) || item.name.endsWith(".jpg", true) || item.name.endsWith(".jpeg", true) || item.name.endsWith(".webp", true) ->
        Icons.Rounded.Image to LiquidPalette.FireflyTeal
    item.name.endsWith(".mp4", true) || item.name.endsWith(".mkv", true) || item.name.endsWith(".mov", true) ->
        Icons.Rounded.Movie to LiquidPalette.SkyCyan
    item.name.endsWith(".mp3", true) || item.name.endsWith(".flac", true) || item.name.endsWith(".wav", true) ->
        Icons.Rounded.MusicNote to LiquidPalette.SoftViolet
    else -> Icons.Rounded.Description to LiquidPalette.TextSecondary
}

internal fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

/** 仅匹配当前目录中的非隐私同伴文档；重名或不明确时由用户手动选择。 */
internal fun FilesSession.matchingDoc(path: String): CompanionDocMatch? {
    if (path.substringBeforeLast('/').ifBlank { "/" } != currentPath || protectedPath(path)) return null
    val source = files.firstOrNull { it.name == path.substringAfterLast('/') } ?: return null
    return findUniqueCompanionDoc(source, currentPath, files, this::protectedPath)
}
internal fun FilesSession.mediaCache(path: String, item: NasFileItem) = studyStore.inspectCachedFile(
    path, item.size, item.modified.takeIf { it.isNotBlank() }
).takeIf { it.freshness == CacheFreshness.FRESH }?.file

/** 优先复用签名直链，缺少签名才向 OpenList 查询；切网后使用解析出的新地址。 */
internal suspend fun FilesSession.resolveDirectOrFetchUrl(item: NasFileItem, fullPath: String): Result<String> {
    val ep = runCatching { SmartEndpointResolver.resolve(config, forceRefresh = false) }.getOrNull()
    val liveHost = ep?.host?.takeIf { it.isNotBlank() } ?: activeHost
    if (liveHost != activeHost && liveHost.isNotBlank()) {
        activeHost = liveHost
    }
    OpenListClient.buildDirectUrl(liveHost, config.nasPort, fullPath, item.sign)?.let { return Result.success(it) }
    return client.getDownloadUrl(liveHost, config.nasPort, config.nasUsername, config.nasPassword, fullPath)
}

internal fun FilesSession.copyToClipboardSafe(
    label: String,
    text: String,
    successToast: String,
    failureToast: String = "复制失败，请重试"
): Boolean {
    return runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }.onSuccess {
        toast(successToast)
    }.onFailure {
        toast(failureToast)
    }.isSuccess
}

/** 回收站变更串行执行；遇到中断或结果不明确，只提示核对，不假定删除或恢复已成功。 */
private fun FilesSession.trashPort() = OpenListTrashPort(client, activeHost, config)

private suspend fun FilesSession.runTrashOperation(action: suspend (OpenListTrashPort, TrashStatePort) -> List<TrashOpItemResult>) {
    if (activeHost.isBlank() || !config.isConfigured) return
    if (!trashMutex.tryLock()) {
        toast("正在核对回收站，请稍后重试")
        return
    }
    val dir = currentPath
    try {
        val port = trashPort()
        val state = trashState
        val results = withContext(Dispatchers.IO) { action(port, state) }
        trashReport = results.map { row ->
            val hide = !privatePathsLoaded || (dir != TRASH_DIR && protectedPath(dir))
            val title = if (hide) "文件" else row.originalName
            val status = when (row.status) {
                TrashItemStatus.SUCCESS -> "成功"
                TrashItemStatus.NOT_EXECUTED -> "已跳过"
                TrashItemStatus.FAILED -> "失败"
                TrashItemStatus.PENDING_VERIFY -> "待核对"
            }
            "$title · $status " + if (hide) "" else row.message
        }
        if (dir == currentPath) loadDir(dir, true)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        trashReport = listOf("操作未确认，请刷新后核对")
    } finally {
        pending = trashState.getPendings()
        trashMutex.unlock()
    }
}

internal suspend fun FilesSession.reconcileTrash() {
    if (trashState.getPendings().isEmpty()) return
    runTrashOperation { fs, state ->
        state.getPendings().map { TrashRecoveryEngine.reconcilePendingOp(it, TRASH_DIR, fs, state) }
    }
}

internal suspend fun FilesSession.deleteItemsWithTrash(names: List<String>) {
    val dir = currentPath
    val targets = files.filter { it.name in names }.map { it.name to it.isDir }
    if (targets.isEmpty()) return
    runTrashOperation { fs, state ->
        if (dir != TRASH_DIR) {
            TrashRecoveryEngine.safeMoveToTrash(dir, targets, TRASH_DIR, System.currentTimeMillis(), fs, state)
        } else {
            val (safe, blocked) = TrashRecoveryEngine.filterProtectedTrashDeletes(targets.map { it.first }, state.getPendings())
            val deleted = if (safe.isEmpty()) false else fs.removeBatch(TRASH_DIR, safe).isSuccess
            if (deleted) safe.forEach { state.removeOrigin(it) }
            blocked.map { TrashOpItemResult(it, null, TrashItemStatus.NOT_EXECUTED, "仍待核对，已保留") } +
                safe.map { if (deleted) TrashOpItemResult(it, null, TrashItemStatus.SUCCESS, "已永久删除")
                    else TrashOpItemResult(it, null, TrashItemStatus.FAILED, "删除未确认，请刷新核对") }
        }
    }
}

internal suspend fun FilesSession.restoreFromTrash(itemName: String) {
    val item = files.firstOrNull { it.name == itemName } ?: return
    runTrashOperation { fs, state ->
        val blocked = TrashRecoveryEngine.filterProtectedTrashDeletes(listOf(itemName), state.getPendings()).second
        if (blocked.isNotEmpty()) listOf(TrashOpItemResult(itemName, null, TrashItemStatus.NOT_EXECUTED, "请先核对"))
        else listOf(TrashRecoveryEngine.safeRestoreFromTrash(itemName, item.isDir, TRASH_DIR, System.currentTimeMillis(), fs, state))
    }
}


/** 启动同目录播放列表连播 + 自动断点续播（优先 0 RTT 本地缓存/sign 直链，零串行等待） */
internal fun FilesSession.playMediaWithDirQueue(
    clickedItem: NasFileItem,
    isVideo: Boolean,
    orderedList: List<NasFileItem>,
    dirPathOverride: String? = null,
    siblingFilesOverride: List<NasFileItem>? = null
) {
    val targetDir = dirPathOverride ?: currentPath
    val dirFilesSnapshot = siblingFilesOverride ?: files
    val hostSnapshot = activeHost
    val clickedPath = if (targetDir == "/") "/${clickedItem.name}" else "${targetDir.trimEnd('/')}/${clickedItem.name}"
    playingRequest = null
    val sameKind = orderedList.filter { !it.isDir && detectPreviewKind(it.name) == if (isVideo) PreviewKind.VIDEO else PreviewKind.AUDIO }
    val targetList = if (sameKind.any { it.name == clickedItem.name }) sameKind else listOf(clickedItem)
    val startIdx = targetList.indexOfFirst { it.name == clickedItem.name }.coerceAtLeast(0)

    val openHostOverlay: () -> Unit = {
        if (isVideo) {
            ClientMediaHostState.openVideoPlayer(
                siblingFiles = dirFilesSnapshot, currentDirPath = targetDir,
                onResolveUrl = { subOrEp ->
                    val fp = if (targetDir == "/") "/${subOrEp.name}" else "${targetDir.trimEnd('/')}/${subOrEp.name}"
                    val cached = withContext(Dispatchers.IO) { mediaCache(fp, subOrEp) }
                    if (cached != null && cached.length() > 0L) {
                        Uri.fromFile(cached).toString()
                    } else {
                        OpenListClient.buildDirectUrl(hostSnapshot, config.nasPort, fp, subOrEp.sign)
                            ?: client.getDownloadUrl(hostSnapshot, config.nasPort, config.nasUsername, config.nasPassword, fp).getOrNull()
                    }
                },
                onSelectEpisode = { ep ->
                    playMediaWithDirQueue(
                        clickedItem = ep, isVideo = true, orderedList = dirFilesSnapshot, dirPathOverride = targetDir,
                        siblingFilesOverride = dirFilesSnapshot
                    )
                }
            )
        } else {
            ClientMediaHostState.openMusicOverlay(dirFiles = dirFilesSnapshot, activeHost = hostSnapshot)
        }
    }

    // 若全部已有本地离线缓存或 sign，0ms 本地同步拼完直接起播，无需转圈
    val instantQueue = targetList.mapNotNull { f ->
        val fp = if (targetDir == "/") "/${f.name}" else "${targetDir.trimEnd('/')}/${f.name}"
        val cached = mediaCache(fp, f)
        val resolvedUrl = if (cached != null && cached.length() > 0L) {
            Uri.fromFile(cached).toString()
        } else {
            OpenListClient.buildDirectUrl(hostSnapshot, config.nasPort, fp, f.sign)
        }
        resolvedUrl?.let { url ->
            MediaQueueItem(remotePath = fp, title = f.name, url = url, isVideo = isVideo)
        }
    }
    if (instantQueue.size == targetList.size && instantQueue.isNotEmpty()) {
        playingRequest = clickedPath to clickedItem.size
        MediaPlaybackService.playQueue(context, instantQueue, startIdx.coerceIn(0, instantQueue.lastIndex))
        openHostOverlay()
        return
    }
    busyLabel = "正在加载播放列表..."
    scope.launch {
        val queue = mutableListOf<MediaQueueItem>()
        for (f in targetList) {
            val fp = if (targetDir == "/") "/${f.name}" else "${targetDir.trimEnd('/')}/${f.name}"
            val cached = withContext(Dispatchers.IO) { mediaCache(fp, f) }
            if (cached != null && cached.length() > 0L) {
                queue += MediaQueueItem(remotePath = fp, title = f.name, url = Uri.fromFile(cached).toString(), isVideo = isVideo)
            } else {
                val urlRes = OpenListClient.buildDirectUrl(hostSnapshot, config.nasPort, fp, f.sign)?.let { Result.success(it) }
                    ?: client.getDownloadUrl(hostSnapshot, config.nasPort, config.nasUsername, config.nasPassword, fp)
                urlRes.onSuccess { url ->
                    queue += MediaQueueItem(remotePath = fp, title = f.name, url = url, isVideo = isVideo)
                }
            }
        }
        busyLabel = null
        if (queue.any { it.remotePath == clickedPath }) {
            playingRequest = clickedPath to clickedItem.size
            MediaPlaybackService.playQueue(context, queue, queue.indexOfFirst { it.remotePath == clickedPath })
            openHostOverlay()
        } else {
            toast("获取播放链接失败")
        }
    }
}

/** 由当前展示顺序构造图片队列，远程隧道使用更小的缩略图和预览尺寸。 */
internal fun FilesSession.openGalleryAt(clickedName: String) {
    val rawImgs = displayedFiles.filter { !it.isDir && detectPreviewKind(it.name) == PreviewKind.IMAGE }
    if (rawImgs.isEmpty()) return
    openJob?.cancel()
    closeReaders()
    val pairs = rawImgs.map { it to extractPhotoDateInfo(it.name, it.modified) }
    val sortedPairs = if (viewMode == FileViewMode.TIMELINE) {
        pairs.sortedWith(
            compareByDescending<Pair<NasFileItem, PhotoDateInfo>> { it.second.sortMillis }
                .thenBy { it.first.name }
        )
    } else {
        pairs
    }
    val items = sortedPairs.map { (img, dateInfo) ->
        val fp = childPath(img.name)
        val thumbW = if (activeRouteType == RouteType.TAILSCALE) 220 else 360
        val previewW = if (activeRouteType == RouteType.TAILSCALE) 1200 else 1600
        GalleryPhotoItem(
            name = img.name, fullPath = fp, thumbUrl = buildThumbUrl(activeHost, config.hubPort, config.hubToken, fp, thumbW),
            previewUrl = buildThumbUrl(activeHost, config.hubPort, config.hubToken, fp, previewW),
            dateTimeLabel = dateInfo.displayDateTime
        )
    }
    val idx = items.indexOfFirst { it.name == clickedName }.coerceAtLeast(0)
    previewGallery = items to idx
}

/** 写回编辑结果前复核账号、同名与远端版本，成功后再同步缓存和当前目录。 */
internal suspend fun FilesSession.saveEditedFileToNas(fullPath: String, fileName: String, editedFile: File,
    overwrite: Boolean, original: NasFileItem?): Result<String> {
    val parent = fullPath.substringBeforeLast('/', "").ifBlank { "/" }
    val host = activeHost
    if (host.isBlank() || account != studyStore.currentScopeKey()) return Result.failure(Exception("请重新连接网盘"))
    val directory = client.listDir(host, config.nasPort, config.nasUsername, config.nasPassword, parent, true)
        .getOrElse { return Result.failure(Exception("无法核对目录，未写入")) }
    val target = if (overwrite) {
        val remote = directory.firstOrNull { it.name == fileName && !it.isDir }
        if (remote == null || original == null || original.modified.isBlank() ||
            remote.size != original.size || remote.modified != original.modified) {
            return Result.failure(Exception("原件已变化或版本未知，请另存副本"))
        }
        if (!protectedPath(fullPath)) {
            val snapRes = hubClient.createFileVersionSnapshot(
                host = host, port = config.hubPort, token = config.hubToken, relPath = fullPath, deviceName = localDeviceName,
                note = "覆盖保存前自动备份"
            )
            if (snapRes.isFailure) {
                return Result.failure(Exception("覆盖前历史版本备份失败，已中止覆盖：${snapRes.exceptionOrNull()?.message ?: "服务端未响应"}"))
            }
            if (snapRes.getOrDefault(false)) {
                withContext(Dispatchers.Main) {
                    longToast("历史版本库已超过 512 MB 建议上限，可按需清理旧版")
                }
            }
        }
        fileName
    } else {
        val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
        val stem = fileName.take(dot)
        val ext = fileName.drop(dot)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val copy = "${stem}_副本_$stamp$ext"
        if (directory.any { it.name.equals(copy, true) }) return Result.failure(Exception("副本重名，请重试"))
        copy
    }
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    return client.uploadFile(context, host, config.nasPort, config.nasUsername, config.nasPassword,
        parent, target, Uri.fromFile(editedFile), editedFile.length(), onProgress = {}).map {
        if (overwrite) {
            val fresh = client.getFileItemMeta(host, config.nasPort, config.nasUsername, config.nasPassword, fullPath).getOrNull()
            if (openedItem?.name == fileName) openedItem = fresh
            if (fileName.endsWith(".pdf", ignoreCase = true) && !protectedPath(fullPath)) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        studyStore.putCacheFile(fullPath = fullPath, sourceFile = editedFile,
                            pin = studyStore.isPinned(fullPath), name = fileName, remoteSize = editedFile.length(),
                            remoteModified = fresh?.modified.orEmpty())
                    }.onFailure { studyStore.invalidateCache(fullPath) }
                }
            }
        }
        if (parent == currentPath) scope.launch { loadDir(parent, true) }
        target
    }
}

/** 新的打开动作会取消上一个；挂起点返回后再次检查取消状态，避免迟到的结果抢走阅读器。 */
internal fun FilesSession.openFileFromWorkspace(fullPath: String, name: String, size: Long, known: NasFileItem? = null) {
    val kind = detectPreviewKind(name)
    val parent = fullPath.substringBeforeLast('/').ifBlank { "/" }
    val locked = findLockedPrivateRoot(fullPath)
    if (locked != null) {
        privateEnterTarget = locked to parent
        return
    }
    openJob?.cancel()
    openJob = scope.launch {
        val host = activeHost
        val local = withContext(Dispatchers.IO) { studyStore.resolveCachedFile(fullPath) }
        val item = if (host.isNotBlank() && (known == null || local != null)) {
            client.getFileItemMeta(host, config.nasPort, config.nasUsername, config.nasPassword, fullPath).getOrNull() ?: known
        } else known
        val meta = item ?: NasFileItem(name, -1, false, "")
        val resolved = if (host.isBlank()) null else resolveDirectOrFetchUrl(meta, fullPath).getOrNull()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val url = resolved ?: local?.let { Uri.fromFile(it).toString() }
        if (url == null) {
            toast("无法获取文件，且没有可用的离线副本")
            return@launch
        }
        closeReaders()
        openedItem = item ?: meta.copy(size = size)
        val doc = Triple(name, url, fullPath)
        when (kind) {
            PreviewKind.TEXT -> previewText = doc
            PreviewKind.PDF -> previewPdf = doc
            PreviewKind.OFFICE -> previewOffice = doc
            PreviewKind.HTML -> previewHtml = doc
            PreviewKind.EPUB -> previewEpub = doc
            PreviewKind.ARCHIVE -> previewArchive = doc
            PreviewKind.IMAGE -> previewGallery = listOf(GalleryPhotoItem(name, fullPath, url, url)) to 0
            PreviewKind.VIDEO, PreviewKind.AUDIO -> {
                val video = kind == PreviewKind.VIDEO
                val siblings = if (parent == currentPath) files else emptyList()
                playingRequest = fullPath to size
                MediaPlaybackService.playQueue(context, listOf(MediaQueueItem(remotePath = fullPath,
                    title = name, url = url, isVideo = video)), 0)
                if (video) ClientMediaHostState.openVideoPlayer(
                    siblingFiles = siblings, currentDirPath = parent,
                    onResolveUrl = { ep -> resolveDirectOrFetchUrl(ep, TrashRecoveryEngine.joinPath(parent, ep.name)).getOrNull() }
                ) else ClientMediaHostState.openMusicOverlay(dirFiles = siblings, activeHost = host)
            }
            else -> openStreamInExternalApp(context, url, kind, name)
        }
    }
}

internal fun FilesSession.switchDoc(match: CompanionDocMatch) {
    val item = match.targetItem
    openFileFromWorkspace(match.targetFullPath, item.name, item.size, item)
}

/** 常驻副本只允许保存非隐私文件；普通下载交给传输服务，不绑定预览弹窗的生命周期。 */
internal fun FilesSession.pinFileOffline(item: NasFileItem, fullPath: String) {
    if (!privatePathsLoaded || StudyWorkspaceStore.isPathProtected(fullPath, privatePaths)) return
    if (studyStore.isPinned(fullPath)) {
        studyStore.unpinOffline(fullPath)
        toast("已取消离线常驻: ${item.name}")
        return
    }
    scope.launch {
        val cached = withContext(Dispatchers.IO) { studyStore.resolveCachedFile(fullPath) }
        if (cached != null && cached.length() > 0L) {
            withContext(Dispatchers.IO) { studyStore.pinOffline(fullPath, item.name, cached) }
            toast("已标为离线常驻: ${item.name}")
            return@launch
        }
        busyLabel = "正在离线缓存：${item.name}"
        runCatching {
            val url = resolveDirectOrFetchUrl(item, fullPath).getOrThrow()
            val fetched = withContext(Dispatchers.IO) { OfficeDocumentCodec.fetchFileMultiThread(context, url, item.name) }
            require(fetched.isFile && fetched.length() > 0L) { "下载文件为空" }
            withContext(Dispatchers.IO) {
                studyStore.putCacheFile(fullPath, fetched, pin = true, name = item.name)
            }
        }.onSuccess {
            toast("已标为离线常驻: ${item.name}")
        }.onFailure { longToast("离线缓存失败: ${it.message}") }
        busyLabel = null
    }
}


internal fun FilesSession.downloadPreview(fullPath: String, name: String, requestClose: () -> Unit) {
    requestClose()
    TransferService.startDownload(context, fullPath, name)
    toast("已转入后台下载: $name")
}
