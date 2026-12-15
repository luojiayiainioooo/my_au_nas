package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.key
import io.github.auconputer.app.data.*
import kotlinx.coroutines.sync.Mutex
import androidx.compose.ui.input.nestedscroll.nestedScroll

import android.content.ClipData
import kotlinx.coroutines.ensureActive
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import java.net.URLEncoder
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.heightIn
import io.github.auconputer.app.data.ArchiveProgressResult
import io.github.auconputer.app.data.GlobalSearchItem
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.NasFileItem
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.MediaQueueItem
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.ClientMediaHostState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.auconputer.app.ui.glass.AnimatedPreviewDialogHost
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleDockRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import io.github.auconputer.app.ui.glass.iosBouncySpring
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import io.github.auconputer.app.ui.glass.predictiveBackGraphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private const val TRASH_DIR = "/.Trash"

private data class NasClipboard(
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

private enum class FileTypeFilter(val label: String) {
    ALL("全部"),
    IMAGE("图片"),
    VIDEO("视频"),
    AUDIO("音频"),
    DOC("文档")
}

private enum class FileViewMode(val label: String) {
    LIST("列表"),
    GRID("九宫格"),
    TIMELINE("时间轴")
}

private fun buildThumbUrl(host: String, hubPort: Int, @Suppress("UNUSED_PARAMETER") token: String, fullPath: String, maxWidth: Int = 360): String {
    if (host.isBlank()) return ""
    val pEnc = URLEncoder.encode(fullPath, "UTF-8")
    return buildString {
        append("${SharedHttpPool.buildUrlFor(host, hubPort, isNas = false)}/api/nas/thumb?path=$pEnc")
        if (maxWidth != 360) append("&w=$maxWidth")
    }
}

private data class PhotoDateInfo(
    val dayKey: String,          // yyyy-MM-dd，用于精确按天分组与排序
    val sortMillis: Long,        // 毫秒时间戳，用于同一天内精确按时间倒序
    val displayDateTime: String  // 如 "2026年9月18日 14:23"
)

private val FILENAME_EPOCH_MS_REGEX = Regex("""(?<!\d)(1[5-9]\d{11})(?!\d)""")
private val FILENAME_YMD_HMS_REGEX = Regex("""(?<!\d)(20\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])(?:[-_ T]?([01]\d|2[0-3])[-_:.]?([0-5]\d))?""")
private val ISO_MODIFIED_REGEX = Regex("""(20\d{2})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})""")

private fun extractPhotoDateInfo(name: String, modified: String): PhotoDateInfo {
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
                dayKey = String.format(Locale.US, "%04d-%02d-%02d", y, m, d),
                sortMillis = ms,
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
                dayKey = String.format(Locale.US, "%04d-%02d-%02d", y, mo, d),
                sortMillis = cal.timeInMillis,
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
                dayKey = String.format(Locale.US, "%04d-%02d-%02d", y, mo, d),
                sortMillis = cal.timeInMillis,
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

private fun formatAlbumDayHeader(dayKey: String): String {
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

private fun isVaultFile(name: String): Boolean {
    return name.lowercase(Locale.US).endsWith(".vault.zip")
}

private fun isArchiveFile(name: String): Boolean {
    val l = name.lowercase(Locale.US)
    return l.endsWith(".zip") || l.endsWith(".tar") || l.endsWith(".tar.gz") || l.endsWith(".tgz")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(
    config: ServerConfig,
    onBackToHome: () -> Unit = {},
    isActiveTab: Boolean = true,
    onInternalBackActiveChange: (Boolean) -> Unit = {}
) {
    val account = remember(config) { StudyWorkspaceStore.computeAccountScopeKey(
        config.lanHost, config.directHost, config.tailscaleHost, config.nasPort, config.nasUsername
    ) }
    key(account) {
        AccountFilesScreen(config, account, onBackToHome, isActiveTab, onInternalBackActiveChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AccountFilesScreen(
    config: ServerConfig, account: String, onBackToHome: () -> Unit, isActiveTab: Boolean,
    onInternalBackActiveChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { OpenListClient() }
    val hubClient = remember { HomeHubClient() }
    val extrasStore = remember { NasExtrasStore(context) }
    val studyStore = remember { StudyWorkspaceStore.get(context) }
    val configuration = LocalConfiguration.current
    val tablet = configuration.smallestScreenWidthDp >= 600 ||
        (context.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) / it.density } >= 600f) ||
        (android.os.Build.VERSION.SDK_INT >= 30 && context.getSystemService(android.view.WindowManager::class.java)?.maximumWindowMetrics?.bounds?.let {
            minOf(it.width(), it.height()) / context.resources.displayMetrics.density >= 600f
        } == true)
    val wide = configuration.screenWidthDp >= 840

    var showPending by remember { mutableStateOf(false) }
    var showTransfers by remember { mutableStateOf(false) }
    var showRenamePlan by remember { mutableStateOf(false) }
    var trashReport by remember { mutableStateOf<List<String>>(emptyList()) }
    val trashState = remember(account, config.isConfigured) {
        AccountTrashState(context, account, config.isConfigured, extrasStore.asTrashStatePort())
    }
    var pending by remember(trashState) { mutableStateOf(trashState.getPendings()) }
    val trashMutex = remember { Mutex() }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(account) {
        withContext(Dispatchers.IO) { studyStore.setActiveScope(account) }
        ready = true
    }
    if (!ready) return
    val recentItems by studyStore.recents.collectAsState()
    val favoriteItems by studyStore.favorites.collectAsState()
    val pinnedItems by studyStore.pinnedItems.collectAsState()
    var showRecentsSheet by remember { mutableStateOf(false) }
    var showFavoritesSheet by remember { mutableStateOf(false) }
    var showPinnedSheet by remember { mutableStateOf(false) }

    var activeHost by remember { mutableStateOf("") }
    var activeRouteType by remember { mutableStateOf(RouteType.NONE) }
    var currentPath by remember { mutableStateOf("/") }
    var files by remember { mutableStateOf<List<NasFileItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // 搜索、排序、类型筛选
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var globalSearchResults by remember { mutableStateOf<List<GlobalSearchItem>?>(null) }
    var searchingGlobal by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(FileSortMode.NAME_ASC) }
    var showSortMenu by remember { mutableStateOf(false) }
    var typeFilter by remember { mutableStateOf(FileTypeFilter.ALL) }
    var viewMode by remember { mutableStateOf(FileViewMode.LIST) }
    val tagStore = remember { io.github.auconputer.app.data.FileTagAndColorStore.get(context) }
    val tagVersion by tagStore.version.collectAsState()
    val activeTagScope by studyStore.activeScope.collectAsState()
    var studyPairMode by remember { mutableStateOf(false) }
    var activeTagFilter by remember { mutableStateOf<String?>(null) }
    var tagEditTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var colorPickTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showTagFilterMenu by remember { mutableStateOf(false) }

    // 离线下载 & 相册备份面板
    var showOfflineDialog by remember { mutableStateOf(false) }
    var showPhotoBackupDialog by remember { mutableStateOf(false) }

    val transferState by TransferService.state.collectAsState()

    // 多选与剪贴板状态
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboard by remember { mutableStateOf<NasClipboard?>(null) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

    var selectedItem by remember { mutableStateOf<NasFileItem?>(null) }
    var propertiesTarget by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    var showMkdirDialog by remember { mutableStateOf(false) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var createItemKind by remember { mutableStateOf(io.github.auconputer.app.data.NewItemKind.FOLDER) }
    var mkdirName by remember { mutableStateOf("") }
    var mkdirError by remember { mutableStateOf<String?>(null) }
    var isCreatingItem by remember { mutableStateOf(false) }
    var createInitialBytes by remember { mutableStateOf<ByteArray>(ByteArray(0)) }
    var pendingCreatedFileToOpen by remember { mutableStateOf<Pair<String, String>?>(null) }
    var textStartInEditMode by remember { mutableStateOf(false) }
    var textInitialHighlightLine by remember { mutableStateOf<Int?>(null) }
    var textInitialSearchQuery by remember { mutableStateOf<String?>(null) }
    var invalidFavoritePaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var relocateFavTarget by remember { mutableStateOf<FavoriteItem?>(null) }
    var relocateInputPath by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<NasFileItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var moveTargets by remember { mutableStateOf<List<String>?>(null) }
    var compressPromptTargets by remember { mutableStateOf<List<String>?>(null) }
    var compressPasswordInput by remember { mutableStateOf("") }
    var extractPasswordTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var extractPasswordInput by remember { mutableStateOf("") }
    var vaultLockTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var vaultLockPwd1 by remember { mutableStateOf("") }
    var vaultLockPwd2 by remember { mutableStateOf("") }
    var vaultLockRemoveSrc by remember { mutableStateOf(true) }
    var vaultUnlockTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var vaultUnlockPwd by remember { mutableStateOf("") }
    var vaultUnlockRemoveVault by remember { mutableStateOf(false) }
    // 0ms 瞬时隐私文件夹锁（不压缩，点文件夹输密码直接进入）
    var privatePaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var privatePathsLoaded by remember { mutableStateOf(false) }
    var unlockedPrivatePaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var privateEnterTarget by remember { mutableStateOf<Pair<String, String>?>(null) } // lockRoot to targetPath
    var privateEnterPwd by remember { mutableStateOf("") }
    var privateSetupTarget by remember { mutableStateOf<Pair<String, String>?>(null) } // fullPath to dirName
    var privateSetupPwd1 by remember { mutableStateOf("") }
    var privateSetupPwd2 by remember { mutableStateOf("") }
    var privateRemoveTarget by remember { mutableStateOf<Pair<String, String>?>(null) } // fullPath to dirName
    var privateRemovePwd by remember { mutableStateOf("") }
    var archiveProgress by remember { mutableStateOf<ArchiveProgressResult?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var previewGallery by remember { mutableStateOf<Pair<List<GalleryPhotoItem>, Int>?>(null) }
    var previewText by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var previewPdf by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var previewOffice by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var previewHtml by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var previewEpub by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var previewArchive by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var dualSplitSession by remember { mutableStateOf<io.github.auconputer.app.data.DualSplitSession?>(null) }

    // 历史版本 (B4b) 状态
    var versionTarget by remember { mutableStateOf<Pair<String, String>?>(null) } // fullPath to fileName
    var versionLoading by remember { mutableStateOf(false) }
    var versionResult by remember { mutableStateOf<FileVersionListResult?>(null) }
    var versionError by remember { mutableStateOf<String?>(null) }
    var versionBusyId by remember { mutableStateOf<String?>(null) }

    // 跨设备阅读同步 (D6e) 状态
    val localDeviceId = remember {
        android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
            ?.ifBlank { android.os.Build.MODEL } ?: android.os.Build.MODEL
    }
    val localDeviceName = remember {
        val m = android.os.Build.MODEL.orEmpty().trim()
        val b = android.os.Build.BRAND.orEmpty().trim()
        if (m.startsWith(b, ignoreCase = true) || b.isBlank()) m.ifBlank { "Android 设备" } else "$b $m"
    }
    var pdfInitialPageOverride by remember { mutableStateOf<Int?>(null) }
    var pdfCloudRelay by remember { mutableStateOf<Pair<String, Int>?>(null) } // label to zeroBasedPage

    // 六科学习资料全文搜索 (D4) 状态
    var ftsContentMode by remember { mutableStateOf(false) }
    var ftsSearching by remember { mutableStateOf(false) }
    var ftsHits by remember { mutableStateOf<List<FtsSearchHit>?>(null) }
    var showFtsManager by remember { mutableStateOf(false) }
    var ftsStatus by remember { mutableStateOf<FtsStatusResult?>(null) }
    var ftsStatusLoading by remember { mutableStateOf(false) }
    var ftsRebuilding by remember { mutableStateOf(false) }
    var ftsError by remember { mutableStateOf<String?>(null) }

    var openedItem by remember { mutableStateOf<NasFileItem?>(null) }
    var openJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun closeReaders() {
        previewGallery = null
        previewPdf = null
        previewText = null
        previewOffice = null
        previewHtml = null
        previewEpub = null
        previewArchive = null
        dualSplitSession = null
    }
    fun protectedPath(path: String) = !privatePathsLoaded || StudyWorkspaceStore.isPathProtected(path, privatePaths)
    fun record(path: String, name: String, kind: PreviewKind, size: Long) {
        if (studyStore.currentScopeKey() == account && !protectedPath(path)) {
            studyStore.recordRecent(path, name, kind.name, size)
        }
    }
    var playingRequest by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(account) {
        MediaPlaybackService.uiState.collect { state ->
            val request = playingRequest ?: return@collect
            if (request.first == state.remotePath && state.isPlaying && state.active) {
                playingRequest = null
                record(state.remotePath, state.remotePath.substringAfterLast('/'),
                    if (state.isVideo) PreviewKind.VIDEO else PreviewKind.AUDIO, request.second)
            } else if (state.errorMessage != null && state.remotePath == request.first) playingRequest = null
        }
    }
    fun matchingDoc(path: String): CompanionDocMatch? {
        if (path.substringBeforeLast('/').ifBlank { "/" } != currentPath || protectedPath(path)) return null
        val source = files.firstOrNull { it.name == path.substringAfterLast('/') } ?: return null
        return findUniqueCompanionDoc(source, currentPath, files, ::protectedPath)
    }
    fun mediaCache(path: String, item: NasFileItem) = studyStore.inspectCachedFile(
        path, item.size, item.modified.takeIf { it.isNotBlank() }
    ).takeIf { it.freshness == CacheFreshness.FRESH }?.file

    val isTrashMode = currentPath == TRASH_DIR

    fun exitMultiSelect() {
        multiSelectMode = false
        selectedNames = emptySet()
    }

    fun findLockedPrivateRoot(path: String): String? {
        val norm = if (path == "/") "/" else path.trimEnd('/')
        return privatePaths.firstOrNull { locked ->
            (norm == locked || norm.startsWith("$locked/")) && locked !in unlockedPrivatePaths
        }
    }

    suspend fun resolveDirectOrFetchUrl(item: NasFileItem, fullPath: String): Result<String> {
        OpenListClient.buildDirectUrl(activeHost, config.nasPort, fullPath, item.sign)?.let {
            return Result.success(it)
        }
        return client.getDownloadUrl(activeHost, config.nasPort, config.nasUsername, config.nasPassword, fullPath)
    }

    fun copyToClipboardSafe(
        label: String,
        text: String,
        successToast: String,
        failureToast: String = "复制失败，请重试"
    ): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        }.onSuccess {
            Toast.makeText(context, successToast, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, failureToast, Toast.LENGTH_SHORT).show()
        }.isSuccess
    }

    fun applyDirListing(host: String, routeType: RouteType, path: String, list: List<NasFileItem>) {
        files = when (path) {
            "/" -> list.filter { it.name != ".Trash" }
            TRASH_DIR -> list.filter { !it.name.startsWith(".staging_") }
            else -> list
        }
        val enteredDirectory = currentPath != path
        if (currentPath != path) {
            openJob?.cancel()
            closeReaders()
            showRenamePlan = false
        }
        currentPath = path
        errorMsg = null
        selectedNames = emptySet()
        globalSearchResults = null
        val fileOnly = list.filter { !it.isDir }
        val imgCount = fileOnly.count { detectPreviewKind(it.name) == PreviewKind.IMAGE }
        if (enteredDirectory) {
            val isEligible = io.github.auconputer.app.data.DirPreferenceEngine.isEligibleDirectory(
                normPath = path,
                isProtected = protectedPath(path),
                isTrash = path == TRASH_DIR || path.startsWith("$TRASH_DIR/"),
                isSearchOrFilterActive = false
            )
            val savedPref = if (isEligible) studyStore.getDirPreference(path) else null
            val resolvedSortName = io.github.auconputer.app.data.DirPreferenceEngine.resolveSortMode(savedPref, FileSortMode.NAME_ASC.name)
            sortMode = FileSortMode.entries.firstOrNull { it.name == resolvedSortName } ?: FileSortMode.NAME_ASC
            val resolvedViewName = io.github.auconputer.app.data.DirPreferenceEngine.resolveViewMode(
                saved = savedPref,
                enteredDirectory = true,
                imageCount = imgCount,
                fileCount = fileOnly.size,
                defaultViewModeName = FileViewMode.LIST.name
            )
            viewMode = FileViewMode.entries.firstOrNull { it.name == resolvedViewName } ?: FileViewMode.LIST
        }
        if (imgCount > 0) {
            // 仅局域网触发全目录服务端预热，避免户外弱网抢占前景带宽
            if (routeType == RouteType.LAN) {
                scope.launch { hubClient.warmupDirThumbs(host, config.hubPort, config.hubToken, path) }
            }
        }
    }

    suspend fun loadDir(path: String = currentPath, forceRefresh: Boolean = false) {
        if (!config.isConfigured) {
            errorMsg = "请先在「设置」页填写服务器 IP 与网盘密码"
            return
        }
        val lockedRoot = findLockedPrivateRoot(path)
        if (lockedRoot != null) {
            privateEnterPwd = ""
            privateEnterTarget = lockedRoot to path
            return
        }
        val ep = SmartEndpointResolver.resolve(config, forceRefresh = forceRefresh)
        activeHost = ep.host
        activeRouteType = ep.routeType
        if (ep.host.isBlank()) {
            errorMsg = "无法连接服务器"
            loading = false
            return
        }
        // 隐私目录列表优先命中缓存；进入非根目录前若仍未加载则同步拉取一次，确保权限判定 Fail-Closed
        HomeHubClient.getCachedPrivateFolders(ep.host, config.hubPort)?.let { cachedPrivate ->
            privatePaths = cachedPrivate
            privatePathsLoaded = true
            studyStore.updatePrivatePathsAndPurge(cachedPrivate)
        }
        val normTargetPath = StudyWorkspaceStore.normalizeNasPath(path)
        var syncedPrivateThisLoad = false
        if (normTargetPath != "/" && !privatePathsLoaded) {
            hubClient.fetchPrivateFolders(ep.host, config.hubPort, config.hubToken, forceRefresh = forceRefresh)
                .onSuccess { latest ->
                    privatePaths = latest
                    privatePathsLoaded = true
                    studyStore.updatePrivatePathsAndPurge(latest)
                    syncedPrivateThisLoad = true
                }
        }
        val postSyncLockedRoot = findLockedPrivateRoot(path)
        if (postSyncLockedRoot != null) {
            loading = false
            privateEnterPwd = ""
            privateEnterTarget = postSyncLockedRoot to path
            return
        }
        // SWR 目录秒开：命中内存缓存立即渲染 0ms 出列表，后台静默拉取最新列表
        val cachedList = if (!forceRefresh) OpenListClient.getCachedDir(ep.host, config.nasPort, config.nasUsername, path) else null
        if (cachedList != null) {
            applyDirListing(ep.host, ep.routeType, path, cachedList)
            loading = false
        } else {
            loading = true
        }
        if (!syncedPrivateThisLoad) {
            scope.launch {
                hubClient.fetchPrivateFolders(ep.host, config.hubPort, config.hubToken, forceRefresh = forceRefresh)
                    .onSuccess { latest ->
                        privatePaths = latest
                        privatePathsLoaded = true
                        studyStore.updatePrivatePathsAndPurge(latest)
                        val newlyLocked = findLockedPrivateRoot(currentPath)
                        if (newlyLocked != null) {
                            openJob?.cancel()
                            closeReaders()
                            files = emptyList()
                            privateEnterPwd = ""
                            privateEnterTarget = newlyLocked to currentPath
                        }
                    }
            }
        }
        if (path == TRASH_DIR) {
            client.mkdir(ep.host, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR)
        }
        client.listDir(ep.host, config.nasPort, config.nasUsername, config.nasPassword, path, forceRefresh)
            .onSuccess { list ->
                if (cachedList == null || cachedList != list || currentPath != path) {
                    applyDirListing(ep.host, ep.routeType, path, list)
                }
            }
            .onFailure {
                SmartEndpointResolver.invalidate()
                if (cachedList == null) errorMsg = it.message ?: "读取目录失败"
            }
        loading = false
    }

    // 拦截网盘内部的系统可预测返回手势：优先退出多选/搜索/回收站/返回上级目录；根目录交由主容器可预测返回首页
    val hasInternalBack = dualSplitSession != null || multiSelectMode || showSearchBar || globalSearchResults != null || isTrashMode || currentPath != "/"
    LaunchedEffect(hasInternalBack) {
        onInternalBackActiveChange(hasInternalBack)
    }

    val dirBackProgress = remember { Animatable(0f) }
    var dirBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val dirEntryScale = remember { Animatable(1f) }
    var prevAnimatedPath by remember { mutableStateOf(currentPath) }
    LaunchedEffect(currentPath) {
        if (currentPath != prevAnimatedPath) {
            prevAnimatedPath = currentPath
            dirEntryScale.snapTo(0.955f)
            dirEntryScale.animateTo(1f, animationSpec = iosBouncySpring())
        }
    }

    PredictiveBackHandler(enabled = isActiveTab && hasInternalBack) { progressFlow ->
        try {
            progressFlow.collect { event ->
                dirBackEdge = event.swipeEdge
                dirBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            when {
                dualSplitSession != null -> dualSplitSession = null
                multiSelectMode -> exitMultiSelect()
                showSearchBar || globalSearchResults != null -> {
                    showSearchBar = false
                    searchQuery = ""
                    globalSearchResults = null
                }
                isTrashMode -> scope.launch { loadDir("/", false) }
                currentPath != "/" -> {
                    val parent = currentPath.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
                    scope.launch { loadDir(parent, false) }
                }
                else -> Unit
            }
            scope.launch {
                if (dirBackProgress.value < 0.05f) {
                    dirBackProgress.snapTo(0.42f)
                }
                dirBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
            }
        } catch (e: CancellationException) {
            scope.launch {
                dirBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
            }
        }
    }

    fun trashPort() = OpenListTrashPort(client, activeHost, config)

    suspend fun runTrashOperation(action: suspend (OpenListTrashPort, TrashStatePort) -> List<TrashOpItemResult>) {
        if (activeHost.isBlank() || !config.isConfigured) return
        if (!trashMutex.tryLock()) {
            Toast.makeText(context, "正在核对回收站，请稍后重试", Toast.LENGTH_SHORT).show()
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

    suspend fun reconcileTrash() {
        if (trashState.getPendings().isEmpty()) return
        runTrashOperation { fs, state ->
            state.getPendings().map { TrashRecoveryEngine.reconcilePendingOp(it, TRASH_DIR, fs, state) }
        }
    }

    suspend fun deleteItemsWithTrash(names: List<String>) {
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

    suspend fun restoreFromTrash(itemName: String) {
        val item = files.firstOrNull { it.name == itemName } ?: return
        runTrashOperation { fs, state ->
            val blocked = TrashRecoveryEngine.filterProtectedTrashDeletes(listOf(itemName), state.getPendings()).second
            if (blocked.isNotEmpty()) listOf(TrashOpItemResult(itemName, null, TrashItemStatus.NOT_EXECUTED, "请先核对"))
            else listOf(TrashRecoveryEngine.safeRestoreFromTrash(itemName, item.isDir, TRASH_DIR, System.currentTimeMillis(), fs, state))
        }
    }

    if (trashReport.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { trashReport = emptyList() },
            title = { Text("回收站操作结果") },
            text = { LazyColumn(Modifier.heightIn(max = 420.dp)) { items(trashReport) { Text(it, Modifier.padding(vertical = 6.dp)) } } },
            confirmButton = { TextButton(onClick = { trashReport = emptyList() }) { Text("关闭") } }
        )
    }
    if (showPending) {
        AlertDialog(
            onDismissRequest = { showPending = false },
            title = { Text("待核对项目") },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(pending, key = { it.opId }) { op ->
                        val restore = op.opType == TrashRecoveryEngine.OP_RESTORE_FROM_TRASH
                        val dir = if (restore) op.dstDir else op.srcDir
                        val label = if (protectedPath(dir)) "受保护项目" else op.originalName
                        Text((if (restore) "还原 · " else "移入 · ") + label, Modifier.padding(vertical = 6.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                showPending = false
                scope.launch { reconcileTrash() }
            }) { Text("重新核对") } },
            dismissButton = { TextButton(onClick = { showPending = false }) { Text("关闭") } }
        )
    }
    if (showTransfers) TransferTasksDialog(account, ::protectedPath) { showTransfers = false }

    /** 启动同目录播放列表连播 + 自动断点续播（优先 0 RTT 本地缓存/sign 直链，零串行等待） */
    fun playMediaWithDirQueue(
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
                    siblingFiles = dirFilesSnapshot,
                    currentDirPath = targetDir,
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
                            clickedItem = ep,
                            isVideo = true,
                            orderedList = dirFilesSnapshot,
                            dirPathOverride = targetDir,
                            siblingFilesOverride = dirFilesSnapshot
                        )
                    }
                )
            } else {
                ClientMediaHostState.openMusicOverlay(
                    dirFiles = dirFilesSnapshot,
                    activeHost = hostSnapshot
                )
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
                Toast.makeText(context, "获取播放链接失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun startShareBatch(targetItems: List<NasFileItem>) {
        val onlyFiles = targetItems.filter { !it.isDir }
        if (onlyFiles.isEmpty()) {
            Toast.makeText(context, "文件夹无法直接转发，请选择具体文件", Toast.LENGTH_SHORT).show()
            return
        }
        if (onlyFiles.size < targetItems.size) {
            Toast.makeText(context, "已自动跳过文件夹，准备转发 ${onlyFiles.size} 个文件", Toast.LENGTH_SHORT).show()
        }
        busyLabel = "正在从终端拉取 (1/${onlyFiles.size})：${onlyFiles.first().name}"
        scope.launch {
            val cachedFiles = mutableListOf<File>()
            var failMsg: String? = null
            for ((idx, f) in onlyFiles.withIndex()) {
                val full = if (currentPath == "/") "/${f.name}" else "${currentPath.trimEnd('/')}/${f.name}"
                val res = client.downloadToShareCache(
                    context, activeHost, config.nasPort, config.nasUsername, config.nasPassword,
                    full, f.name, f.sign
                ) { pct ->
                    busyLabel = "正在拉取 (${idx + 1}/${onlyFiles.size}) ${f.name} (${(pct * 100).toInt()}%)"
                }
                res.onSuccess { cachedFiles += it }
                    .onFailure { failMsg = it.message ?: "拉取失败" }
                if (failMsg != null) break
            }
            busyLabel = null
            if (cachedFiles.isNotEmpty()) {
                shareFilesToOtherApp(context, cachedFiles)
            } else {
                Toast.makeText(context, "转发失败: ${failMsg ?: "未知错误"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun startCompress(names: List<String>, password: String = "") {
        if (names.isEmpty()) return
        busyLabel = if (password.isNotEmpty()) {
            "正在服务端 AES-256 加密压缩 (${names.size} 项)..."
        } else {
            "正在服务端在线压缩 (${names.size} 项)..."
        }
        archiveProgress = ArchiveProgressResult(active = true, op = "compress")
        scope.launch {
            val pollJob = launch {
                while (isActive) {
                    delay(350L)
                    hubClient.fetchArchiveProgress(activeHost, config.hubPort, config.hubToken)
                        .onSuccess { p -> archiveProgress = p }
                }
            }
            val res = hubClient.compressItems(activeHost, config.hubPort, config.hubToken, currentPath, names, password = password)
            pollJob.cancel()
            archiveProgress = null
            busyLabel = null
            res.onSuccess { outPath ->
                val tag = if (password.isNotEmpty()) "加密压缩完成" else "压缩完成"
                Toast.makeText(context, "$tag：$outPath", Toast.LENGTH_LONG).show()
                loadDir(currentPath, true)
            }.onFailure {
                Toast.makeText(context, "压缩失败: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun startExtract(fullPath: String, fileName: String, password: String = "") {
        busyLabel = "正在服务端在线解压「$fileName」..."
        archiveProgress = ArchiveProgressResult(active = true, op = "extract")
        scope.launch {
            val pollJob = launch {
                while (isActive) {
                    delay(350L)
                    hubClient.fetchArchiveProgress(activeHost, config.hubPort, config.hubToken)
                        .onSuccess { p -> archiveProgress = p }
                }
            }
            val res = hubClient.extractArchive(activeHost, config.hubPort, config.hubToken, fullPath, password = password)
            pollJob.cancel()
            archiveProgress = null
            busyLabel = null
            res.onSuccess { (cnt, dst) ->
                Toast.makeText(context, "解压完成 ($cnt 个文件) -> $dst", Toast.LENGTH_LONG).show()
                loadDir(currentPath, true)
            }.onFailure { err ->
                val msg = err.message ?: "解压失败"
                if (msg.startsWith("NEED_PASSWORD:")) {
                    extractPasswordTarget = fullPath to fileName
                    extractPasswordInput = ""
                    Toast.makeText(context, msg.removePrefix("NEED_PASSWORD:"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "解压失败: $msg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun startVaultLock(fullPath: String, dirName: String, password: String, removeSource: Boolean) {
        busyLabel = "正在 AES-256 加密文件夹「$dirName」..."
        scope.launch {
            hubClient.lockFolderVault(activeHost, config.hubPort, config.hubToken, fullPath, password, removeSource)
                .onSuccess { (vaultPath, cnt) ->
                    busyLabel = null
                    Toast.makeText(context, "已加密保险箱 ($cnt 个文件)：$vaultPath", Toast.LENGTH_LONG).show()
                    loadDir(currentPath, true)
                }
                .onFailure {
                    busyLabel = null
                    Toast.makeText(context, "加密失败: ${it.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    fun startVaultUnlock(fullPath: String, fileName: String, password: String, removeVault: Boolean) {
        busyLabel = "正在解锁保险箱「$fileName」..."
        scope.launch {
            hubClient.unlockFolderVault(activeHost, config.hubPort, config.hubToken, fullPath, password, removeVault)
                .onSuccess { (cnt, dst) ->
                    busyLabel = null
                    Toast.makeText(context, "已解锁还原 ($cnt 个文件) -> $dst", Toast.LENGTH_LONG).show()
                    loadDir(currentPath, true)
                }
                .onFailure {
                    busyLabel = null
                    Toast.makeText(context, "解锁失败: ${it.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    // 计算当前过滤与排序后的展示列表
    val displayedFiles = remember(files, searchQuery, sortMode, typeFilter, activeTagFilter, tagVersion, currentPath, activeTagScope, privatePaths) {
        val q = searchQuery.trim().lowercase(Locale.US)
        val tagPaths = activeTagFilter?.let { tagStore.filterPathsByTag(activeTagScope, it, privatePaths) }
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
                val full = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                !item.isDir && full in tagPaths
            }
            matchQuery && matchType && matchTag
        }
        sortNasFileItems(filtered, sortMode)
    }
    val visibleNames = remember(displayedFiles) { displayedFiles.map { it.name }.toSet() }
    val effectiveSelected = remember(selectedNames, visibleNames) { selectedNames.intersect(visibleNames) }
    val allSelected = visibleNames.isNotEmpty() && visibleNames.all { it in selectedNames }

    val connKey = remember(
        config.lanHost, config.directHost, config.directTlsPort, config.directUseHttps,
        config.tailscaleHost, config.hubPort, config.hubToken,
        config.nasPort, config.nasUsername, config.nasPassword
    ) {
        listOf(
            config.lanHost, config.directHost, config.directTlsPort, config.directUseHttps,
            config.tailscaleHost, config.hubPort, config.hubToken,
            config.nasPort, config.nasUsername, config.nasPassword
        ).joinToString("|")
    }
    LaunchedEffect(connKey) {
        loadDir("/", false)
        if (activeHost.isNotBlank()) reconcileTrash()
    }
    tagEditTarget?.let { (relPath, itemName) ->
        FileTagEditorDialog(
            itemName = itemName,
            currentTags = tagStore.getFileTags(activeTagScope, relPath, privatePaths),
            existingScopeTags = tagStore.getAllTagsInScope(activeTagScope, privatePaths),
            onDismiss = { tagEditTarget = null },
            onSaveTags = { newTags ->
                tagStore.setFileTags(activeTagScope, relPath, newTags, privatePaths)
                tagEditTarget = null
                Toast.makeText(context, "标签已更新", Toast.LENGTH_SHORT).show()
            }
        )
    }
    colorPickTarget?.let { (dirPath, dirName) ->
        FolderColorPickerDialog(
            folderName = dirName,
            currentColor = tagStore.getDirColor(activeTagScope, dirPath, privatePaths),
            onDismiss = { colorPickTarget = null },
            onSelectColor = { picked ->
                tagStore.setDirColor(activeTagScope, dirPath, picked?.key, privatePaths)
                colorPickTarget = null
                Toast.makeText(context, if (picked != null) "目录已标色" else "已清除目录标色", Toast.LENGTH_SHORT).show()
            }
        )
    }
    if (showRenamePlan) RenamePlanDialog(
        selected = displayedFiles.filter { it.name in effectiveSelected },
        directory = files,
        path = currentPath,
        protected = ::protectedPath,
        onRefreshDirectory = {
            if (activeHost.isBlank()) Result.failure(IllegalStateException("未连接到服务器"))
            else client.listDir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, currentPath, refresh = true)
                .onSuccess { fresh -> loadDir(currentPath, false) }
        },
        onRenameOne = { oldN, newN ->
            if (activeHost.isBlank()) Result.failure(IllegalStateException("未连接到服务器"))
            else {
                val full = if (currentPath == "/") "/$oldN" else "${currentPath.trimEnd('/')}/$oldN"
                client.rename(activeHost, config.nasPort, config.nasUsername, config.nasPassword, full, newN)
            }
        },
        onCompletedMoves = { moves ->
            studyStore.migrateRecordsOnPathChange(moves)
        },
        close = {
            showRenamePlan = false
            exitMultiSelect()
        }
    )

    LaunchedEffect(transferState.finishedVersion) {
        val msg = transferState.finishedMessage
        if (transferState.finishedVersion > 0 && !msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            loadDir(currentPath, forceRefresh = true)
        }
    }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        TransferService.startUpload(context, currentPath, uris)
        Toast.makeText(context, "已转入后台上传 (${uris.size} 个文件)", Toast.LENGTH_SHORT).show()
    }

    if (showOfflineDialog) {
        OfflineDownloadDialog(
            config = config,
            defaultTargetDir = if (isTrashMode || currentPath == "/") "/Inbox/Downloads" else currentPath,
            onDismiss = {
                showOfflineDialog = false
                scope.launch { loadDir(currentPath, true) }
            }
        )
    }

    if (showPhotoBackupDialog) {
        PhotoBackupDialog(onDismiss = { showPhotoBackupDialog = false })
    }

    propertiesTarget?.let { (tPath, tName, tIsDir) ->
        val allowCopyProps = !isTrashMode &&
            privatePathsLoaded &&
            !StudyWorkspaceStore.isPathProtected(tPath, privatePaths)
        FolderPropertiesDialog(
            targetPath = tPath,
            targetName = tName,
            isDir = tIsDir,
            activeHost = activeHost,
            config = config,
            hubClient = hubClient,
            openListClient = client,
            allowCopy = allowCopyProps,
            onDismiss = { propertiesTarget = null }
        )
    }

    if (showMkdirDialog) {
        val kindTitle = when (createItemKind) {
            io.github.auconputer.app.data.NewItemKind.FOLDER -> "新建文件夹"
            io.github.auconputer.app.data.NewItemKind.TXT -> "新建文本文档 (.txt)"
            io.github.auconputer.app.data.NewItemKind.MARKDOWN -> "新建 Markdown (.md)"
        }
        val previewName = io.github.auconputer.app.data.TextDocCreationEngine.previewFinalName(mkdirName, createItemKind)
        AlertDialog(
            onDismissRequest = {
                if (!isCreatingItem) {
                    showMkdirDialog = false
                    mkdirError = null
                    createInitialBytes = ByteArray(0)
                }
            },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text(kindTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mkdirName,
                        onValueChange = {
                            mkdirName = it
                            if (mkdirError != null) mkdirError = null
                        },
                        singleLine = true,
                        enabled = !isCreatingItem,
                        isError = mkdirError != null,
                        shape = RoundedCornerShape(AppleInputRadius),
                        placeholder = {
                            Text(
                                when (createItemKind) {
                                    io.github.auconputer.app.data.NewItemKind.FOLDER -> "输入文件夹名称"
                                    io.github.auconputer.app.data.NewItemKind.TXT -> "例如：复习笔记"
                                    io.github.auconputer.app.data.NewItemKind.MARKDOWN -> "例如：错题整理"
                                },
                                color = LiquidPalette.TextMuted
                            )
                        },
                        supportingText = {
                            val errText = mkdirError
                            if (errText != null) {
                                Text(errText, color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                            } else if (previewName.isNotBlank() && createItemKind != io.github.auconputer.app.data.NewItemKind.FOLDER) {
                                Text("最终文件名：$previewName", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            errorBorderColor = LiquidPalette.DangerCoral
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isCreatingItem,
                    onClick = {
                        val check = io.github.auconputer.app.data.TextDocCreationEngine.validateNewName(
                            rawInput = mkdirName,
                            kind = createItemKind,
                            existingNames = files.map { it.name }
                        )
                        when (check) {
                            is io.github.auconputer.app.data.NewNameCheckResult.Invalid -> {
                                mkdirError = check.reason
                                return@TextButton
                            }
                            is io.github.auconputer.app.data.NewNameCheckResult.Conflict -> {
                                mkdirError = check.reason
                                return@TextButton
                            }
                            is io.github.auconputer.app.data.NewNameCheckResult.Valid -> {
                                if (activeHost.isBlank()) {
                                    mkdirError = "当前未连接到服务器"
                                    return@TextButton
                                }
                                val finalName = check.finalName
                                val full = if (currentPath == "/") "/$finalName" else "${currentPath.trimEnd('/')}/$finalName"
                                isCreatingItem = true
                                scope.launch {
                                    val res = if (createItemKind == io.github.auconputer.app.data.NewItemKind.FOLDER) {
                                        client.mkdir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, full)
                                            .map { full }
                                    } else {
                                        client.createNewFileIfAbsent(
                                            host = activeHost,
                                            port = config.nasPort,
                                            user = config.nasUsername,
                                            pass = config.nasPassword,
                                            remoteDir = currentPath,
                                            fileName = finalName,
                                            initialBytes = createInitialBytes
                                        )
                                    }
                                    isCreatingItem = false
                                    res.onSuccess { createdPath ->
                                        val createdKind = createItemKind
                                        showMkdirDialog = false
                                        mkdirName = ""
                                        mkdirError = null
                                        createInitialBytes = ByteArray(0)
                                        loadDir(currentPath, true)
                                        if (createdKind != io.github.auconputer.app.data.NewItemKind.FOLDER) {
                                            textStartInEditMode = true
                                            textInitialHighlightLine = null
                                            textInitialSearchQuery = null
                                            pendingCreatedFileToOpen = createdPath to finalName
                                        }
                                    }.onFailure { e ->
                                        mkdirError = e.message ?: "创建失败"
                                    }
                                }
                            }
                        }
                    }
                ) { Text(if (isCreatingItem) "创建中..." else "创建", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingItem,
                    onClick = {
                        showMkdirDialog = false
                        mkdirName = ""
                        mkdirError = null
                        createInitialBytes = ByteArray(0)
                    }
                ) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        val targets = displayedFiles.filter { it.name in effectiveSelected }.map { it.name }
        val count = targets.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text(if (isTrashMode) "确认永久删除？" else "移入回收站？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (isTrashMode) "即将彻底删除所选的 $count 个项目，无法恢复。"
                    else "将把所选的 $count 个项目移入回收站，随时可以一键还原。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBatchDeleteConfirm = false
                    exitMultiSelect()
                    scope.launch { deleteItemsWithTrash(targets) }
                }) { Text(if (isTrashMode) "永久删除" else "移入回收站", color = LiquidPalette.DangerCoral, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            textContentColor = LiquidPalette.TextSecondary,
            title = { Text("确认清空回收站？", fontWeight = FontWeight.Bold) },
            text = { Text("将永久删除可清理的项目，待核对项会保留。此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val allNames = files.map { it.name }
                    showEmptyTrashConfirm = false
                    scope.launch { deleteItemsWithTrash(allNames) }
                }) { Text("清空", color = LiquidPalette.DangerCoral, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text("重命名", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    shape = RoundedCornerShape(AppleInputRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newN = renameText.trim()
                    renameTarget = null
                    if (newN.isNotBlank() && newN != target.name) {
                        val full = if (currentPath == "/") "/${target.name}" else "${currentPath.trimEnd('/')}/${target.name}"
                        scope.launch {
                            client.rename(activeHost, config.nasPort, config.nasUsername, config.nasPassword, full, newN)
                                .onSuccess {
                                    val newFull = if (currentPath == "/") "/$newN" else "${currentPath.trimEnd('/')}/$newN"
                                    studyStore.migrateRecordsOnPathChange(
                                        listOf(io.github.auconputer.app.data.PathMoveRecord(full, newFull, target.isDir))
                                    )
                                    loadDir(currentPath, true)
                                }
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                        }
                    }
                }) { Text("确定", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    moveTargets?.let { names ->
        val desc = if (names.size == 1) "将「${names.first()}」移动到选定文件夹" else "将已选的 ${names.size} 个项目移动到选定文件夹"
        NasDirectoryPickerDialog(
            title = "移动到其他目录",
            subtitle = desc,
            confirmText = "移动到这里",
            initialPath = if (isTrashMode) "/" else currentPath,
            config = config,
            onConfirm = { dstDir ->
                moveTargets = null
                if (dstDir == currentPath) {
                    Toast.makeText(context, "目标目录与当前目录相同", Toast.LENGTH_SHORT).show()
                } else {
                    exitMultiSelect()
                    val movingSnapshot = files.associateBy { it.name }
                    scope.launch {
                        client.move(activeHost, config.nasPort, config.nasUsername, config.nasPassword, currentPath, dstDir, names)
                            .onSuccess {
                                val moves = names.map { n ->
                                    val oldP = if (currentPath == "/") "/$n" else "${currentPath.trimEnd('/')}/$n"
                                    val newP = if (dstDir == "/") "/$n" else "${dstDir.trimEnd('/')}/$n"
                                    io.github.auconputer.app.data.PathMoveRecord(oldP, newP, movingSnapshot[n]?.isDir == true)
                                }
                                studyStore.migrateRecordsOnPathChange(moves)
                                Toast.makeText(context, "已移动 ${names.size} 项到 $dstDir", Toast.LENGTH_SHORT).show()
                                loadDir(currentPath, true)
                            }
                            .onFailure { Toast.makeText(context, "移动失败: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            },
            onDismiss = { moveTargets = null }
        )
    }

    busyLabel?.let { label ->
        val prog = archiveProgress
        AlertDialog(
            onDismissRequest = {},
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text("正在处理", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                    if (prog != null) {
                        val frac = (prog.percent / 100.0).toFloat().coerceIn(0f, 1f)
                        LiquidProgressBar(progress = frac)
                        val speedStr = if (prog.speedMbps > 0.0) String.format(Locale.US, "%.1f MB/s", prog.speedMbps) else "计算中..."
                        val sizeStr = if (prog.totalBytes > 0L) {
                            "${formatSize(prog.doneBytes)} / ${formatSize(prog.totalBytes)}"
                        } else {
                            formatSize(prog.doneBytes)
                        }
                        Text(
                            text = "${prog.percent.toInt()}% · $speedStr · $sizeStr",
                            color = LiquidPalette.FireflyTeal,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (prog.currentFile.isNotBlank()) {
                            Text(
                                text = "当前：${prog.currentFile}",
                                color = LiquidPalette.TextMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    // 0ms 隐私文件夹进入验证弹窗（不压缩，输对密码直接进目录看原图/原视频）
    privateEnterTarget?.let { (lockedRoot, targetPath) ->
        AlertDialog(
            onDismissRequest = { privateEnterTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("隐私文件夹验证", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("「$lockedRoot」已开启隐私保护，请输入密码直接进入：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(
                        value = privateEnterPwd,
                        onValueChange = { privateEnterPwd = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("隐私密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pwd = privateEnterPwd
                    if (pwd.isEmpty()) return@TextButton
                    scope.launch {
                        hubClient.verifyPrivateFolder(activeHost, config.hubPort, config.hubToken, lockedRoot, pwd)
                            .onSuccess {
                                unlockedPrivatePaths = unlockedPrivatePaths + lockedRoot
                                privateEnterTarget = null
                                privateEnterPwd = ""
                                loadDir(targetPath, false)
                            }
                            .onFailure {
                                Toast.makeText(context, it.message ?: "密码错误", Toast.LENGTH_SHORT).show()
                            }
                    }
                }) { Text("验证进入", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { privateEnterTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    // 设置隐私文件夹密码弹窗（0 秒生效，不压缩文件）
    privateSetupTarget?.let { (fullPath, dirName) ->
        AlertDialog(
            onDismissRequest = { privateSetupTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("设为隐私文件夹「$dirName」", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "无需压缩、0 秒生效！设置后点击该文件夹需输入密码才能直接进入浏览。",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = privateSetupPwd1,
                        onValueChange = { privateSetupPwd1 = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("设置隐私密码（至少 4 位）") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                    OutlinedTextField(
                        value = privateSetupPwd2,
                        onValueChange = { privateSetupPwd2 = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("再次确认密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (privateSetupPwd1.length < 4) {
                        Toast.makeText(context, "密码至少需要 4 位字符", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    if (privateSetupPwd1 != privateSetupPwd2) {
                        Toast.makeText(context, "两次输入的密码不一致", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    val pwd = privateSetupPwd1
                    privateSetupTarget = null
                    privateSetupPwd1 = ""
                    privateSetupPwd2 = ""
                    scope.launch {
                        hubClient.setPrivateFolder(activeHost, config.hubPort, config.hubToken, fullPath, pwd)
                            .onSuccess { normPath ->
                                privatePaths = privatePaths + normPath
                                privatePathsLoaded = true
                                unlockedPrivatePaths = unlockedPrivatePaths - normPath
                                studyStore.updatePrivatePathsAndPurge(privatePaths)
                                Toast.makeText(context, "已将「$dirName」设为隐私文件夹", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure {
                                Toast.makeText(context, "设置失败: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                    }
                }) { Text("立即上锁", color = LiquidPalette.FireflyGold) }
            },
            dismissButton = {
                TextButton(onClick = { privateSetupTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    // 取消隐私文件夹保护弹窗（需验证原密码）
    privateRemoveTarget?.let { (fullPath, dirName) ->
        AlertDialog(
            onDismissRequest = { privateRemoveTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("取消隐私保护「$dirName」", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("请输入原隐私密码以解除该文件夹的密码锁：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(
                        value = privateRemovePwd,
                        onValueChange = { privateRemovePwd = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("原隐私密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pwd = privateRemovePwd
                    if (pwd.isEmpty()) return@TextButton
                    scope.launch {
                        hubClient.removePrivateFolder(activeHost, config.hubPort, config.hubToken, fullPath, pwd)
                            .onSuccess {
                                val norm = if (fullPath == "/") "/" else fullPath.trimEnd('/')
                                privatePaths = privatePaths - norm
                                privatePathsLoaded = true
                                unlockedPrivatePaths = unlockedPrivatePaths - norm
                                studyStore.updatePrivatePathsAndPurge(privatePaths)
                                privateRemoveTarget = null
                                privateRemovePwd = ""
                                Toast.makeText(context, "已取消「$dirName」隐私保护", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure {
                                Toast.makeText(context, it.message ?: "密码错误", Toast.LENGTH_SHORT).show()
                            }
                    }
                }) { Text("解除保护", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { privateRemoveTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    fun openGalleryAt(clickedName: String) {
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
            val fp = if (currentPath == "/") "/${img.name}" else "${currentPath.trimEnd('/')}/${img.name}"
            val thumbW = if (activeRouteType == RouteType.TAILSCALE) 220 else 360
            val previewW = if (activeRouteType == RouteType.TAILSCALE) 1200 else 1600
            GalleryPhotoItem(
                name = img.name,
                fullPath = fp,
                thumbUrl = buildThumbUrl(activeHost, config.hubPort, config.hubToken, fp, thumbW),
                previewUrl = buildThumbUrl(activeHost, config.hubPort, config.hubToken, fp, previewW),
                dateTimeLabel = dateInfo.displayDateTime
            )
        }
        val idx = items.indexOfFirst { it.name == clickedName }.coerceAtLeast(0)
        previewGallery = items to idx
    }



    suspend fun saveEditedFileToNas(fullPath: String, fileName: String, editedFile: java.io.File,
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
                    host = host,
                    port = config.hubPort,
                    token = config.hubToken,
                    relPath = fullPath,
                    deviceName = localDeviceName,
                    note = "覆盖保存前自动备份"
                )
                if (snapRes.isFailure) {
                    return Result.failure(Exception("覆盖前历史版本备份失败，已中止覆盖：${snapRes.exceptionOrNull()?.message ?: "服务端未响应"}"))
                }
                if (snapRes.getOrDefault(false)) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "历史版本库已超过 512 MB 建议上限，可按需清理旧版", Toast.LENGTH_LONG).show()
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

    fun openFileFromWorkspace(fullPath: String, name: String, size: Long, known: NasFileItem? = null) {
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
                Toast.makeText(context, "无法获取文件，且没有可用的离线副本", Toast.LENGTH_SHORT).show()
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

    fun switchDoc(match: CompanionDocMatch) {
        val item = match.targetItem
        openFileFromWorkspace(match.targetFullPath, item.name, item.size, item)
    }

    LaunchedEffect(pendingCreatedFileToOpen) {
        val pair = pendingCreatedFileToOpen ?: return@LaunchedEffect
        pendingCreatedFileToOpen = null
        // C4: 传入 known = null，强制获取远端真实 remoteModified，使新建空文档首次可直接覆盖保存
        openFileFromWorkspace(
            fullPath = pair.first,
            name = pair.second,
            size = 0L,
            known = null
        )
    }


    fun pinFileOffline(item: NasFileItem, fullPath: String) {
        if (!privatePathsLoaded || StudyWorkspaceStore.isPathProtected(fullPath, privatePaths)) {
            return
        }
        if (studyStore.isPinned(fullPath)) {
            studyStore.unpinOffline(fullPath)
            Toast.makeText(context, "已取消离线常驻: ${item.name}", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val cached = withContext(Dispatchers.IO) { studyStore.resolveCachedFile(fullPath) }
            if (cached != null && cached.length() > 0L) {
                withContext(Dispatchers.IO) { studyStore.pinOffline(fullPath, item.name, cached) }
                Toast.makeText(context, "已标为离线常驻: ${item.name}", Toast.LENGTH_SHORT).show()
                return@launch
            }
            busyLabel = "正在离线缓存：${item.name}"
            runCatching {
                val url = resolveDirectOrFetchUrl(item, fullPath).getOrThrow()
                val fetched = withContext(Dispatchers.IO) {
                    OfficeDocumentCodec.fetchFileMultiThread(context, url, item.name)
                }
                require(fetched.isFile && fetched.length() > 0L) { "下载文件为空" }
                withContext(Dispatchers.IO) {
                    studyStore.putCacheFile(fullPath, fetched, pin = true, name = item.name)
                }
            }.onSuccess {
                Toast.makeText(context, "已标为离线常驻: ${item.name}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "离线缓存失败: ${it.message}", Toast.LENGTH_LONG).show()
            }
            busyLabel = null
        }
    }


    AnimatedPreviewDialogHost(
        targetState = previewHtml,
        onDismissRequest = { previewHtml = null }
    ) { (name, url, fullPath), requestClose ->
        HtmlReaderDialog(
            fileName = name,
            fileUrl = url,
            fullPath = fullPath,
            onDocumentLoaded = { record(fullPath, name, PreviewKind.HTML, openedItem?.size ?: 0L) },
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewEpub,
        onDismissRequest = { previewEpub = null }
    ) { (name, url, fullPath), requestClose ->
        EpubReaderDialog(
            fileName = name,
            fileUrl = url,
            fullPath = fullPath,
            onDocumentLoaded = { record(fullPath, name, PreviewKind.EPUB, openedItem?.size ?: 0L) },
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewArchive,
        onDismissRequest = { previewArchive = null }
    ) { (name, url, fullPath), requestClose ->
        ZipBrowserDialog(
            fileName = name,
            fileUrl = url,
            fullPath = fullPath,
            onArchiveLoaded = { record(fullPath, name, PreviewKind.ARCHIVE, openedItem?.size ?: 0L) },
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onDismiss = requestClose
        )
    }

    // 打包压缩弹窗（可选 AES-256 加密密码）
    compressPromptTargets?.let { targets ->
        AlertDialog(
            onDismissRequest = { compressPromptTargets = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("打包压缩（${targets.size} 项）", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "输入密码将生成 AES-256 加密 ZIP（兼容 7-Zip / WinRAR）；留空则普通压缩。",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = compressPasswordInput,
                        onValueChange = { compressPasswordInput = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("可选压缩密码（留空不加密）") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pwd = compressPasswordInput
                    compressPromptTargets = null
                    compressPasswordInput = ""
                    startCompress(targets, pwd)
                }) { Text(if (compressPasswordInput.isNotEmpty()) "加密压缩" else "开始压缩", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { compressPromptTargets = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    // 加密压缩包解压密码弹窗
    extractPasswordTarget?.let { (fullPath, fileName) ->
        AlertDialog(
            onDismissRequest = { extractPasswordTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("输入解压密码", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("「$fileName」受密码保护，请输入密码在线解密解压：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(
                        value = extractPasswordInput,
                        onValueChange = { extractPasswordInput = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("解压密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pwd = extractPasswordInput
                    if (pwd.isEmpty()) return@TextButton
                    extractPasswordTarget = null
                    extractPasswordInput = ""
                    startExtract(fullPath, fileName, pwd)
                }) { Text("解密解压", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { extractPasswordTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    // 文件夹 AES-256 保险箱加密弹窗
    vaultLockTarget?.let { (fullPath, dirName) ->
        AlertDialog(
            onDismissRequest = { vaultLockTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("加密文件夹「$dirName」", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "使用 AES-256 将整个目录打包为「$dirName.vault.zip」保险箱，密码请务必牢记（服务器不存明文密码）。",
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = vaultLockPwd1,
                        onValueChange = { vaultLockPwd1 = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("设置加密密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                    OutlinedTextField(
                        value = vaultLockPwd2,
                        onValueChange = { vaultLockPwd2 = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("再次确认密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = vaultLockRemoveSrc,
                            onCheckedChange = { vaultLockRemoveSrc = it },
                            colors = CheckboxDefaults.colors(checkedColor = LiquidPalette.FireflyTeal)
                        )
                        Text("加密落盘校验后删除原明文文件夹", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (vaultLockPwd1.length < 4) {
                        Toast.makeText(context, "密码至少需要 4 位字符", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    if (vaultLockPwd1 != vaultLockPwd2) {
                        Toast.makeText(context, "两次输入的密码不一致", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    val pwd = vaultLockPwd1
                    val rm = vaultLockRemoveSrc
                    vaultLockTarget = null
                    vaultLockPwd1 = ""
                    vaultLockPwd2 = ""
                    startVaultLock(fullPath, dirName, pwd, rm)
                }) { Text("立即加密", color = LiquidPalette.FireflyGold) }
            },
            dismissButton = {
                TextButton(onClick = { vaultLockTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    // 保险箱解密解锁弹窗
    vaultUnlockTarget?.let { (fullPath, fileName) ->
        AlertDialog(
            onDismissRequest = { vaultUnlockTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text("解锁加密保险箱", color = LiquidPalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("输入密码将「$fileName」解密还原为正常文件夹：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(
                        value = vaultUnlockPwd,
                        onValueChange = { vaultUnlockPwd = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("保险箱密码") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        )
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = vaultUnlockRemoveVault,
                            onCheckedChange = { vaultUnlockRemoveVault = it },
                            colors = CheckboxDefaults.colors(checkedColor = LiquidPalette.FireflyTeal)
                        )
                        Text("解锁还原成功后删除原 .vault.zip 保险箱", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pwd = vaultUnlockPwd
                    if (pwd.isEmpty()) return@TextButton
                    val rm = vaultUnlockRemoveVault
                    vaultUnlockTarget = null
                    vaultUnlockPwd = ""
                    startVaultUnlock(fullPath, fileName, pwd, rm)
                }) { Text("解锁还原", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { vaultUnlockTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    selectedItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { selectedItem = null },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            contentColor = LiquidPalette.TextPrimary
        ) {
            val fullPath = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
            val normFullPath = StudyWorkspaceStore.normalizeNasPath(fullPath)
            val isVaultItem = isVaultFile(item.name) || item.name.lowercase(Locale.ROOT).endsWith(".auvault")
            val isProtectedForPathCopy = isTrashMode ||
                isVaultItem ||
                !privatePathsLoaded ||
                StudyWorkspaceStore.isPathProtected(normFullPath, privatePaths)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(item.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)

                if (isTrashMode) {
                    val origin = trashState.getOrigin(item.name)?.takeUnless { protectedPath(it.originalDir) }
                    if (origin != null && origin.originalName != item.name) {
                        Text("原名称：${origin.originalName}", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                    Text("原目录：${origin?.originalDir ?: "未显示"}", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    LiquidGlassButton(
                        text = "还原到原目录",
                        icon = Icons.Rounded.RestoreFromTrash,
                        accentStart = Color(0xFF0EA5E9),
                        accentEnd = LiquidPalette.FireflyTeal,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            selectedItem = null
                            scope.launch { restoreFromTrash(item.name) }
                        }
                    )
                    LiquidGlassButton(
                        text = "永久彻底删除",
                        icon = Icons.Rounded.DeleteForever,
                        accentStart = Color(0xFFBE123C),
                        accentEnd = Color(0xFF9F1239),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            selectedItem = null
                            scope.launch { deleteItemsWithTrash(listOf(item.name)) }
                        }
                    )
                } else {
                    if (!item.isDir) {
                        val kind = detectPreviewKind(item.name)
                        Text(formatSize(item.size), color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                        if (kind != PreviewKind.OTHER) {
                            val previewLabel = when (kind) {
                                PreviewKind.IMAGE -> "预览原图"
                                PreviewKind.TEXT -> "阅读文档"
                                PreviewKind.VIDEO -> "播放视频"
                                PreviewKind.AUDIO -> "播放音频"
                                PreviewKind.PDF -> "阅读 PDF"
                                PreviewKind.OFFICE -> "查看文档"
                                PreviewKind.HTML -> "阅读网页文章"
                                PreviewKind.EPUB -> "阅读 EPUB"
                                PreviewKind.ARCHIVE -> "浏览压缩包"
                                PreviewKind.DOC_EXTERNAL -> "用外部应用打开"
                                PreviewKind.OTHER -> "在线预览"
                            }
                        matchingDoc(fullPath)?.let { match ->
                            TextButton(onClick = { selectedItem = null; switchDoc(match) }) { Text(match.actionLabel) }
                        }
                            LiquidGlassButton(
                                text = previewLabel,
                                icon = Icons.Rounded.PlayCircle,
                                accentStart = Color(0xFF0EA5E9),
                                accentEnd = LiquidPalette.FireflyTeal,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    if (kind == PreviewKind.IMAGE) {
                                        openGalleryAt(item.name)
                                    } else if (kind == PreviewKind.VIDEO || kind == PreviewKind.AUDIO) {
                                        playMediaWithDirQueue(item, kind == PreviewKind.VIDEO, displayedFiles)
                                    } else {
                                    openFileFromWorkspace(fullPath, item.name, item.size, item)
                                    }
                                }
                            )
                        }
                        if (isVaultFile(item.name)) {
                            LiquidGlassButton(
                                text = "解锁保险箱",
                                icon = Icons.Rounded.LockOpen,
                                accentStart = Color(0xFFD97706),
                                accentEnd = Color(0xFFF59E0B),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    vaultUnlockPwd = ""
                                    vaultUnlockRemoveVault = false
                                    vaultUnlockTarget = fullPath to item.name
                                }
                            )
                        }
                        if (isArchiveFile(item.name)) {
                            LiquidGlassButton(
                                text = "在线解压",
                                icon = Icons.Rounded.Unarchive,
                                accentStart = Color(0xFF7C3AED),
                                accentEnd = Color(0xFF2563EB),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    startExtract(fullPath, item.name)
                                }
                            )
                        }
                        if (kind == PreviewKind.VIDEO || kind == PreviewKind.AUDIO) {
                            LiquidGlassButton(
                                text = "用外部播放器打开",
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                accentStart = Color(0x33475569),
                                accentEnd = Color(0x33334155),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    scope.launch {
                                        resolveDirectOrFetchUrl(item, fullPath)
                                            .onSuccess { url -> openStreamInExternalApp(context, url, kind, item.name) }
                                    }
                                }
                            )
                        }
                        LiquidGlassButton(
                            text = "转发给其他应用",
                            icon = Icons.Rounded.Share,
                            accentStart = Color(0xFF0284C7),
                            accentEnd = Color(0xFF0D9488),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                selectedItem = null
                                startShareBatch(listOf(item))
                            }
                        )
                        LiquidGlassButton(
                            text = "后台下载",
                            icon = Icons.Rounded.Download,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                selectedItem = null
                                TransferService.startDownload(context, fullPath, item.name)
                                Toast.makeText(context, "已转入后台下载", Toast.LENGTH_SHORT).show()
                            }
                        )
                        if (!isProtectedForPathCopy) {
                            LiquidGlassButton(
                                text = "复制直链地址",
                                icon = Icons.Rounded.Link,
                                accentStart = Color(0x3338BDF8),
                                accentEnd = Color(0x332DD4BF),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    scope.launch {
                                        resolveDirectOrFetchUrl(item, fullPath)
                                            .onSuccess { url ->
                                                copyToClipboardSafe("url", url, "直链已复制")
                                            }
                                    }
                                }
                            )
                        }
                    }

                    // 通用：仅非隐私/非回收站/非保险箱时展示复制文件名与复制网盘路径
                    if (!isProtectedForPathCopy) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidGlassButton(
                                text = "复制文件名",
                                icon = Icons.Rounded.ContentCopy,
                                accentStart = Color(0x2E38BDF8),
                                accentEnd = Color(0x2E2DD4BF),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (copyToClipboardSafe("filename", item.name, "已复制文件名")) {
                                        selectedItem = null
                                    }
                                }
                            )
                            LiquidGlassButton(
                                text = "复制网盘路径",
                                icon = Icons.Rounded.ContentCopy,
                                accentStart = Color(0x2E64748B),
                                accentEnd = Color(0x2E475569),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (copyToClipboardSafe("path", normFullPath, "已复制网盘路径")) {
                                        selectedItem = null
                                    }
                                }
                            )
                        }
                    }

                    // 文件夹专属：0 秒瞬时隐私密码锁
                    if (item.isDir) {
                        val normDir = if (fullPath == "/") "/" else fullPath.trimEnd('/')
                        val isPrivate = normDir in privatePaths
                        if (!isPrivate) {
                            LiquidGlassButton(
                                text = "设为隐私文件夹",
                                icon = Icons.Rounded.Lock,
                                accentStart = Color(0xFFD97706),
                                accentEnd = Color(0xFFB45309),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    privateSetupPwd1 = ""
                                    privateSetupPwd2 = ""
                                    privateSetupTarget = normDir to item.name
                                }
                            )
                        } else {
                            if (normDir in unlockedPrivatePaths) {
                                LiquidGlassButton(
                                    text = "重新锁定文件夹",
                                    icon = Icons.Rounded.Lock,
                                    accentStart = Color(0xFFD97706),
                                    accentEnd = Color(0xFFB45309),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        selectedItem = null
                                        unlockedPrivatePaths = unlockedPrivatePaths - normDir
                                        Toast.makeText(context, "已重新锁定「${item.name}」", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                            LiquidGlassButton(
                                text = "取消隐私保护",
                                icon = Icons.Rounded.LockOpen,
                                accentStart = Color(0xFF0284C7),
                                accentEnd = Color(0xFF0D9488),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedItem = null
                                    privateRemovePwd = ""
                                    privateRemoveTarget = normDir to item.name
                                }
                            )
                        }
                    }

                    // 收藏与离线常驻快捷操作（隐私/回收站/保险箱不可写入）
                    if (!isProtectedForPathCopy) {
                        val isFav = favoriteItems.any { it.fullPath == normFullPath }
                        val isPinned = pinnedItems.any { it.fullPath == normFullPath }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(
                                text = if (isFav) "取消收藏" else "收藏",
                                icon = if (isFav) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                accentStart = if (isFav) LiquidPalette.FireflyGold else LiquidPalette.SecondarySurface,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val added = studyStore.toggleFavorite(normFullPath, item.name, item.isDir, item.size)
                                    selectedItem = null
                                    Toast.makeText(
                                        context,
                                        if (added) "已加入收藏夹" else "已移出收藏夹",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                            if (!item.isDir) {
                                LiquidGlassButton(
                                    text = if (isPinned) "取消离线常驻" else "标为离线常驻",
                                    icon = Icons.Rounded.OfflinePin,
                                    accentStart = if (isPinned) LiquidPalette.FireflyTeal else LiquidPalette.SecondarySurface,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        selectedItem = null
                                        pinFileOffline(item, normFullPath)
                                    }
                                )
                            }
                        }
                    }

                    // 属性统计与历史版本
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = "查看属性",
                            icon = Icons.Rounded.Info,
                            accentStart = Color(0x3338BDF8),
                            accentEnd = Color(0x332DD4BF),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                propertiesTarget = Triple(fullPath, item.name, item.isDir)
                            }
                        )
                        if (!item.isDir && !protectedPath(fullPath)) {
                            LiquidGlassButton(
                                text = "历史版本",
                                icon = Icons.Rounded.History,
                                accentStart = Color(0x33A855F7),
                                accentEnd = Color(0x3338BDF8),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    selectedItem = null
                                    versionTarget = fullPath to item.name
                                    versionLoading = true
                                    versionError = null
                                    versionResult = null
                                    scope.launch {
                                        hubClient.listFileVersions(activeHost, config.hubPort, config.hubToken, fullPath)
                                            .onSuccess { versionResult = it }
                                            .onFailure { versionError = it.message ?: "获取历史版本失败" }
                                        versionLoading = false
                                    }
                                }
                            )
                        }
                    }

                    if (!protectedPath(fullPath) && !isTrashMode) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.isDir) {
                                LiquidGlassButton(
                                    text = "目录标色",
                                    icon = Icons.Rounded.Palette,
                                    accentStart = LiquidPalette.SecondarySurface,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        selectedItem = null
                                        colorPickTarget = fullPath to item.name
                                    }
                                )
                            } else {
                                LiquidGlassButton(
                                    text = "文件标签",
                                    icon = Icons.Rounded.Label,
                                    accentStart = LiquidPalette.SecondarySurface,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        selectedItem = null
                                        tagEditTarget = fullPath to item.name
                                    }
                                )
                            }
                        }
                    }

                    // 网盘内文件操作：复制到目录 / 剪切 / 移动
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = "复制到目录",
                            icon = Icons.Rounded.ContentCopy,
                            accentStart = Color(0xFF0369A1),
                            accentEnd = Color(0xFF0284C7),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                clipboard = NasClipboard(currentPath, listOf(item.name), isCut = false)
                                Toast.makeText(context, "已复制，进入目标目录点「粘贴」", Toast.LENGTH_SHORT).show()
                            }
                        )
                        LiquidGlassButton(
                            text = "剪切",
                            icon = Icons.Rounded.ContentCut,
                            accentStart = Color(0xFF4338CA),
                            accentEnd = Color(0xFF6366F1),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                clipboard = NasClipboard(
                                    currentPath,
                                    listOf(item.name),
                                    isCut = true,
                                    dirNames = if (item.isDir) setOf(item.name) else emptySet()
                                )
                                Toast.makeText(context, "已剪切，进入目标目录点「粘贴」", Toast.LENGTH_SHORT).show()
                            }
                        )
                        LiquidGlassButton(
                            text = "移动",
                            icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                            accentStart = Color(0xFF1D4ED8),
                            accentEnd = Color(0xFF0284C7),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                moveTargets = listOf(item.name)
                            }
                        )
                    }

                    // 压缩 / 重命名 / 移入回收站
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = "压缩",
                            icon = Icons.Rounded.FolderZip,
                            accentStart = Color(0xFF6D28D9),
                            accentEnd = Color(0xFF4F46E5),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                compressPasswordInput = ""
                                compressPromptTargets = listOf(item.name)
                            }
                        )
                        LiquidGlassButton(
                            text = "重命名",
                            icon = Icons.Rounded.DriveFileRenameOutline,
                            accentStart = Color(0xFF475569),
                            accentEnd = Color(0xFF334155),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                renameTarget = item
                                renameText = item.name
                            }
                        )
                        LiquidGlassButton(
                            text = "删除",
                            icon = Icons.Rounded.Delete,
                            accentStart = Color(0xFFBE123C),
                            accentEnd = Color(0xFF9F1239),
                            modifier = Modifier.weight(0.95f),
                            onClick = {
                                selectedItem = null
                                scope.launch { deleteItemsWithTrash(listOf(item.name)) }
                            }
                        )
                    }
                }
            }
        }
    }


        Column(
            modifier = Modifier
                .fillMaxSize()
                .predictiveBackGraphicsLayer(
                    progress = dirBackProgress.value,
                    swipeEdge = dirBackEdge,
                    maxCornerDp = 28f
                )
                .graphicsLayer {
                    val s = dirEntryScale.value
                    scaleX = s
                    scaleY = s
                }
                .padding(horizontal = if (wide) 8.dp else if (configuration.screenWidthDp >= 600) 28.dp else 18.dp)
                .padding(top = 14.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // 顶部路径与操作栏（iOS 26 液态玻璃浮层顶栏）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(shape = RoundedCornerShape(AppleButtonRadius))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (multiSelectMode) {
                        IconButton(onClick = { exitMultiSelect() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "退出多选", tint = LiquidPalette.FireflyTeal)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "已选择 ${effectiveSelected.size} 项",
                                color = LiquidPalette.TextPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "点击勾选或操作",
                                color = LiquidPalette.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        if (currentPath != "/") {
                            IconButton(onClick = {
                                val parent = if (isTrashMode) "/" else currentPath.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
                                scope.launch { loadDir(parent, false) }
                            }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回上级", tint = LiquidPalette.FireflyTeal)
                            }
                        }
                        val folderTitle = when {
                            isTrashMode -> "回收站"
                            currentPath == "/" -> "全部文件"
                            else -> currentPath.trimEnd('/').substringAfterLast('/').ifBlank { "全部文件" }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = folderTitle,
                                color = if (isTrashMode) LiquidPalette.FireflyGold else LiquidPalette.TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (currentPath != "/" && !isTrashMode) {
                                Text(
                                    text = currentPath,
                                    color = LiquidPalette.TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (multiSelectMode) {
                        val hasItems = displayedFiles.isNotEmpty()
                    if (!isTrashMode && globalSearchResults == null) {
                        TextButton(enabled = hasItems, onClick = { selectedNames = visibleNames - effectiveSelected }) {
                            Text("反选", maxLines = 1, color = LiquidPalette.FireflyTeal)
                        }
                    }
                    TextButton(enabled = hasItems, onClick = { selectedNames = if (allSelected) emptySet() else visibleNames }) {
                        Text(if (allSelected) "取消全选" else "全选", maxLines = 1, color = LiquidPalette.FireflyTeal)
                    }
                    } else if (isTrashMode) {
                        TextButton(onClick = { if (files.isNotEmpty()) showEmptyTrashConfirm = true }) {
                            Text("清空", color = LiquidPalette.DangerCoral, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = { scope.launch { loadDir(TRASH_DIR, true) } }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = LiquidPalette.TextSecondary)
                        }
                    } else {
                        IconButton(onClick = {
                            val dirName = currentPath.trimEnd('/').substringAfterLast('/').ifBlank { "NAS 根目录" }
                            propertiesTarget = Triple(currentPath, dirName, true)
                        }) {
                            Icon(Icons.Rounded.Info, contentDescription = "当前目录属性", tint = LiquidPalette.FireflyTeal)
                        }

                        Box {
                            IconButton(onClick = { showCreateMenu = true }) {
                                Icon(Icons.Rounded.CreateNewFolder, contentDescription = "新建", tint = LiquidPalette.TextPrimary)
                            }
                            DropdownMenu(
                                expanded = showCreateMenu,
                                onDismissRequest = { showCreateMenu = false },
                                shape = RoundedCornerShape(AppleButtonRadius),
                                containerColor = LiquidPalette.DialogSurface,
                                border = BorderStroke(1.dp, LiquidPalette.CardBorder)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("新建文件夹", color = LiquidPalette.TextPrimary, fontSize = 14.sp) },
                                    leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null, tint = LiquidPalette.FireflyGold, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showCreateMenu = false
                                        createItemKind = io.github.auconputer.app.data.NewItemKind.FOLDER
                                        createInitialBytes = ByteArray(0)
                                        mkdirName = ""
                                        mkdirError = null
                                        showMkdirDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("新建文本文档 (.txt)", color = LiquidPalette.TextPrimary, fontSize = 14.sp) },
                                    leadingIcon = { Icon(Icons.Rounded.Description, null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showCreateMenu = false
                                        createItemKind = io.github.auconputer.app.data.NewItemKind.TXT
                                        createInitialBytes = ByteArray(0)
                                        mkdirName = ""
                                        mkdirError = null
                                        showMkdirDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("新建 Markdown (.md)", color = LiquidPalette.TextPrimary, fontSize = 14.sp) },
                                    leadingIcon = { Icon(Icons.Rounded.EditNote, null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showCreateMenu = false
                                        createItemKind = io.github.auconputer.app.data.NewItemKind.MARKDOWN
                                        createInitialBytes = ByteArray(0)
                                        mkdirName = ""
                                        mkdirError = null
                                        showMkdirDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("从剪贴板新建文本", color = LiquidPalette.TextPrimary, fontSize = 14.sp) },
                                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showCreateMenu = false
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        if (clipText.isBlank()) {
                                            Toast.makeText(context, "剪贴板中没有文本内容", Toast.LENGTH_SHORT).show()
                                        } else {
                                            createItemKind = io.github.auconputer.app.data.NewItemKind.TXT
                                            createInitialBytes = clipText.toByteArray(Charsets.UTF_8)
                                            val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date())
                                            mkdirName = "剪贴板_$ts.txt"
                                            mkdirError = null
                                            showMkdirDialog = true
                                        }
                                    }
                                )
                            }
                        }
                        IconButton(onClick = { uploadPicker.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = "上传", tint = LiquidPalette.FireflyTeal)
                        }
                        IconButton(onClick = { scope.launch { loadDir(currentPath, forceRefresh = true) } }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = LiquidPalette.TextSecondary)
                        }
                    }
                }
            }

            if (pending.isNotEmpty()) {
                TextButton(onClick = { showPending = true }) {
                    Text("回收站待核对 ${pending.size} 项 · 查看", color = LiquidPalette.FireflyTeal)
                }
            }
            // 快捷功能胶囊栏：最近 / 收藏 / 离线 / 视图切换 / 搜索 / 排序 / 相册备份 / 离线下载 / 回收站
            if (!multiSelectMode && !isTrashMode) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (globalSearchResults == null) {
                    Box {
                        ActionChip(
                            label = "排序",
                            icon = Icons.AutoMirrored.Rounded.Sort,
                            highlighted = sortMode != FileSortMode.NAME_ASC || showSortMenu,
                            modifier = Modifier.semantics { contentDescription = sortMode.a11yDesc },
                            onClick = { showSortMenu = true }
                        )
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            shape = RoundedCornerShape(AppleButtonRadius),
                            containerColor = LiquidPalette.DialogSurface,
                            border = BorderStroke(1.dp, LiquidPalette.CardBorder)
                        ) {
                            FileSortMode.entries.forEach { mode ->
                                val isSelected = sortMode == mode
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = mode.menuLabel,
                                            color = if (isSelected) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = LiquidPalette.FireflyTeal,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    } else null,
                                    modifier = Modifier.background(
                                        if (isSelected) LiquidPalette.FireflyTeal.copy(alpha = 0.12f) else Color.Transparent
                                    ),
                                    onClick = {
                                        if (viewMode == FileViewMode.TIMELINE) viewMode = FileViewMode.LIST
                                        sortMode = mode
                                        showSortMenu = false
                                        val eligible = io.github.auconputer.app.data.DirPreferenceEngine.isEligibleDirectory(
                                            normPath = currentPath,
                                            isProtected = protectedPath(currentPath),
                                            isTrash = isTrashMode,
                                            isSearchOrFilterActive = searchQuery.isNotBlank() || typeFilter != FileTypeFilter.ALL || globalSearchResults != null
                                        )
                                        if (eligible) {
                                            studyStore.saveDirPreference(currentPath, sortModeName = mode.name, viewModeName = viewMode.name)
                                        }
                                    }
                                )
                            }
                        }
                    }
                    }
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (globalSearchResults == null) item {
                            ActionChip("多选", Icons.Rounded.Checklist, false) { multiSelectMode = true }
                        }
                    item {
                        ActionChip(
                            label = if (recentItems.isNotEmpty()) "最近 (${recentItems.size})" else "最近",
                            icon = Icons.Rounded.History,
                            highlighted = showRecentsSheet,
                            onClick = { showRecentsSheet = true }
                        )
                    }
                    item {
                        ActionChip(label = "传输队列", icon = Icons.Rounded.Download, highlighted = showTransfers,
                            onClick = { showTransfers = true })
                    }
                    item {
                        ActionChip(
                            label = if (favoriteItems.isNotEmpty()) "收藏 (${favoriteItems.size})" else "收藏",
                            icon = Icons.Rounded.StarOutline,
                            highlighted = showFavoritesSheet,
                            onClick = { showFavoritesSheet = true }
                        )
                    }
                    item {
                        ActionChip(
                            label = if (pinnedItems.isNotEmpty()) "离线 (${pinnedItems.size})" else "离线",
                            icon = Icons.Rounded.OfflinePin,
                            highlighted = showPinnedSheet,
                            onClick = { showPinnedSheet = true }
                        )
                    }
                    item {
                        val vIcon = when (viewMode) {
                            FileViewMode.LIST -> Icons.Rounded.ViewList
                            FileViewMode.GRID -> Icons.Rounded.GridView
                            FileViewMode.TIMELINE -> Icons.Rounded.PhotoLibrary
                        }
                        ActionChip(
                            label = viewMode.label,
                            icon = vIcon,
                            highlighted = viewMode != FileViewMode.LIST,
                            onClick = {
                                val vals = FileViewMode.entries
                                val nextView = vals[(vals.indexOf(viewMode) + 1) % vals.size]
                                viewMode = nextView
                                val eligible = io.github.auconputer.app.data.DirPreferenceEngine.isEligibleDirectory(
                                    normPath = currentPath,
                                    isProtected = protectedPath(currentPath),
                                    isTrash = isTrashMode,
                                    isSearchOrFilterActive = searchQuery.isNotBlank() || typeFilter != FileTypeFilter.ALL || globalSearchResults != null
                                )
                                if (eligible) {
                                    studyStore.saveDirPreference(currentPath, viewModeName = nextView.name)
                                }
                            }
                        )
                    }
                    if (!isTrashMode && !protectedPath(currentPath)) {
                        item {
                            ActionChip(
                                label = if (studyPairMode) "配对中" else "学习配对",
                                icon = Icons.Rounded.AutoStories,
                                highlighted = studyPairMode,
                                onClick = { studyPairMode = !studyPairMode }
                            )
                        }
                        item {
                            Box {
                                ActionChip(
                                    label = activeTagFilter?.let { "#$it" } ?: "标签",
                                    icon = Icons.Rounded.Label,
                                    highlighted = activeTagFilter != null,
                                    onClick = { showTagFilterMenu = true }
                                )
                                DropdownMenu(
                                    expanded = showTagFilterMenu,
                                    onDismissRequest = { showTagFilterMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (activeTagFilter == null) "全部文件（当前）" else "清除标签筛选") },
                                        onClick = {
                                            activeTagFilter = null
                                            showTagFilterMenu = false
                                        }
                                    )
                                    val scopeTags = remember(tagVersion, activeTagScope, privatePaths) {
                                        tagStore.getAllTagsInScope(activeTagScope, privatePaths)
                                    }
                                    if (scopeTags.isEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("暂无标签，可在文件菜单添加", color = LiquidPalette.TextMuted) },
                                            onClick = { showTagFilterMenu = false }
                                        )
                                    } else {
                                        scopeTags.forEach { tg ->
                                            DropdownMenuItem(
                                                text = { Text(if (activeTagFilter == tg) "✓ #$tg" else "#$tg") },
                                                onClick = {
                                                    activeTagFilter = tg
                                                    showTagFilterMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        ActionChip(
                            label = if (showSearchBar) "收起搜索" else "搜索",
                            icon = Icons.Rounded.Search,
                            highlighted = showSearchBar || searchQuery.isNotBlank(),
                            onClick = {
                                showSearchBar = !showSearchBar
                                if (!showSearchBar) {
                                    searchQuery = ""
                                    globalSearchResults = null
                                }
                            }
                        )
                    }

                    item {
                        ActionChip(
                            label = "相册备份",
                            icon = Icons.Rounded.Backup,
                            highlighted = extrasStore.photoAutoBackupEnabled,
                            onClick = { showPhotoBackupDialog = true }
                        )
                    }
                    item {
                        ActionChip(
                            label = "离线下载",
                            icon = Icons.Rounded.CloudDownload,
                            highlighted = false,
                            onClick = { showOfflineDialog = true }
                        )
                    }
                    item {
                        ActionChip(
                            label = "回收站",
                            icon = Icons.Rounded.DeleteOutline,
                            highlighted = false,
                            onClick = { scope.launch { loadDir(TRASH_DIR, true) } }
                        )
                    }
                    }
                }
            }

            // 搜索栏 + 模式切换（文件名 / 六科内容）+ 类型筛选胶囊
            if (showSearchBar && !isTrashMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .liquidGlassSurface(
                                shape = CircleShape,
                                tintColor = if (!ftsContentMode) LiquidPalette.FireflyTeal.copy(alpha = 0.18f) else Color.Transparent
                            )
                            .clickable {
                                ftsContentMode = false
                                ftsHits = null
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("文件名", color = if (!ftsContentMode) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier
                            .liquidGlassSurface(
                                shape = CircleShape,
                                tintColor = if (ftsContentMode) LiquidPalette.FireflyTeal.copy(alpha = 0.18f) else Color.Transparent
                            )
                            .clickable {
                                ftsContentMode = true
                                globalSearchResults = null
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("内容检索", color = if (ftsContentMode) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                    if (ftsContentMode) {
                        Box(
                            modifier = Modifier
                                .liquidGlassSurface(shape = CircleShape, tintColor = Color.White.copy(alpha = 0.08f))
                                .clickable {
                                    showFtsManager = true
                                    ftsStatusLoading = true
                                    ftsError = null
                                    scope.launch {
                                        hubClient.fetchFtsStatus(activeHost, config.hubPort, config.hubToken)
                                            .onSuccess { ftsStatus = it }
                                            .onFailure { ftsError = it.message ?: "读取索引状态失败" }
                                        ftsStatusLoading = false
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("索引目录", color = LiquidPalette.TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .liquidGlassSurface(shape = RoundedCornerShape(AppleButtonRadius))
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                if (it.isBlank()) {
                                    globalSearchResults = null
                                    ftsHits = null
                                }
                            },
                            singleLine = true,
                            placeholder = {
                                Text(
                                    if (ftsContentMode) "搜六科资料正文（如 渐开线齿轮）" else "搜索当前目录或全盘",
                                    color = LiquidPalette.TextMuted,
                                    fontSize = 12.sp
                                )
                            },
                            shape = RoundedCornerShape(AppleButtonRadius),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = LiquidPalette.TextPrimary,
                                unfocusedTextColor = LiquidPalette.TextPrimary,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    LiquidGlassButton(
                        text = if (searchingGlobal || ftsSearching) "..." else if (ftsContentMode) "搜正文" else "全盘搜",
                        icon = Icons.Rounded.Search,
                        enabled = !searchingGlobal && !ftsSearching && searchQuery.isNotBlank(),
                        onClick = {
                            if (ftsContentMode) {
                                ftsSearching = true
                                scope.launch {
                                    hubClient.searchFtsContent(activeHost, config.hubPort, config.hubToken, searchQuery.trim())
                                        .onSuccess { res ->
                                            ftsHits = res.hits
                                            if (res.indexedDocs == 0) {
                                                Toast.makeText(context, "尚未建立全文索引，请先点「索引目录」勾选学习文件夹", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                        .onFailure { Toast.makeText(context, "全文搜索失败: ${it.message}", Toast.LENGTH_SHORT).show() }
                                    ftsSearching = false
                                }
                            } else {
                                searchingGlobal = true
                                scope.launch {
                                    hubClient.searchGlobal(activeHost, config.hubPort, config.hubToken, searchQuery.trim(), "/")
                                        .onSuccess { globalSearchResults = it }
                                        .onFailure { Toast.makeText(context, "全盘搜索失败: ${it.message}", Toast.LENGTH_SHORT).show() }
                                    searchingGlobal = false
                                }
                            }
                        }
                    )
                }
                if (ftsContentMode && ftsHits != null) {
                    val hitsList = ftsHits.orEmpty()
                    LiquidGlassCard(contentPadding = 10.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (hitsList.isEmpty()) "未在已索引目录中找到匹配内容" else "内容命中 ${hitsList.size} 处（点击直达）",
                                color = LiquidPalette.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            if (hitsList.isNotEmpty()) {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(hitsList, key = { "${it.relPath}_${it.pageNum}_${it.lineNum}" }) { hit ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.06f))
                                                .clickable {
                                                    if (hit.kind == "pdf" && hit.pageNum > 0) {
                                                        pdfInitialPageOverride = (hit.pageNum - 1).coerceAtLeast(0)
                                                    } else if (hit.lineNum > 0) {
                                                        textStartInEditMode = false
                                                        textInitialHighlightLine = hit.lineNum
                                                        textInitialSearchQuery = searchQuery.ifBlank { null }
                                                    }
                                                    openFileFromWorkspace(hit.relPath, hit.name, hit.size)
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = hit.name,
                                                    color = LiquidPalette.TextPrimary,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = if (hit.kind == "pdf") "第 ${hit.pageNum} 页" else "第 ${hit.lineNum} 行",
                                                    color = LiquidPalette.FireflyTeal,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            Text(
                                                text = hit.snippet,
                                                color = LiquidPalette.TextSecondary,
                                                fontSize = 12.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = hit.relPath.substringBeforeLast('/', "").ifBlank { "/" },
                                                color = LiquidPalette.TextMuted,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(FileTypeFilter.entries) { f ->
                        val sel = typeFilter == f
                        Box(
                            modifier = Modifier
                                .liquidGlassSurface(
                                    shape = CircleShape,
                                    tintColor = if (sel) LiquidPalette.FireflyTeal.copy(alpha = 0.18f) else Color.Transparent
                                )
                                .clickable { typeFilter = f }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(f.label, color = if (sel) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 多选批量操作栏
            if (multiSelectMode && effectiveSelected.isNotEmpty()) {
                val chosenItems = displayedFiles.filter { it.name in effectiveSelected }
                val chosenNames = chosenItems.map { it.name }
                LiquidGlassCard(contentPadding = 12.dp, tintColor = LiquidPalette.FireflyTeal.copy(alpha = 0.10f)) {
                    if (!isTrashMode && !protectedPath(currentPath)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(
                                text = "批量改名", icon = Icons.Rounded.DriveFileRenameOutline,
                                accentStart = Color(0xFF0A84FF), accentEnd = LiquidPalette.FireflyTeal,
                                modifier = Modifier.weight(1f), onClick = { showRenamePlan = true }
                            )
                            LiquidGlassButton(
                                text = "复制路径", icon = Icons.Rounded.ContentCopy,
                                accentStart = Color(0xFF0284C7), accentEnd = LiquidPalette.FireflyTeal,
                                modifier = Modifier.weight(1f), onClick = {
                                    val paths = chosenItems
                                        .map { if (currentPath == "/") "/${it.name}" else "${currentPath.trimEnd('/')}/${it.name}" }
                                        .filterNot { protectedPath(it) }
                                    if (paths.isEmpty()) {
                                        Toast.makeText(context, "受保护路径不参与批量复制", Toast.LENGTH_SHORT).show()
                                    } else {
                                        copyToClipboardSafe("nas_paths", paths.joinToString("\n"), "已复制 ${paths.size} 条路径", "复制失败")
                                        exitMultiSelect()
                                    }
                                }
                            )
                        }
                        val favPaths = chosenItems
                            .map { if (currentPath == "/") "/${it.name}" else "${currentPath.trimEnd('/')}/${it.name}" }
                            .filter { studyStore.isFavorite(it) }
                        if (favPaths.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            LiquidGlassButton(
                                text = "批量取消收藏 (${favPaths.size})", icon = Icons.Rounded.StarOutline,
                                accentStart = Color(0xFF64748B), accentEnd = Color(0xFF475569),
                                modifier = Modifier.fillMaxWidth(), onClick = {
                                    favPaths.forEach { studyStore.removeFavorite(it) }
                                    Toast.makeText(context, "已取消 ${favPaths.size} 项收藏", Toast.LENGTH_SHORT).show()
                                    exitMultiSelect()
                                }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    LiquidGlassButton(
                        text = "批量下载到手机 (${chosenItems.size} 项)",
                        icon = Icons.Rounded.Download,
                        accentStart = Color(0xFF0EA5E9),
                        accentEnd = LiquidPalette.FireflyTeal,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val batch = chosenItems.map { item ->
                                val full = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                                Triple(full, item.name, item.isDir)
                            }
                            exitMultiSelect()
                            TransferService.startDownloadBatch(context, batch)
                            Toast.makeText(context, "已加入后台批量下载 (${batch.size} 项)", Toast.LENGTH_SHORT).show()
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = "复制",
                            icon = Icons.Rounded.ContentCopy,
                            accentStart = Color(0xFF0369A1),
                            accentEnd = Color(0xFF0284C7),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                clipboard = NasClipboard(currentPath, chosenNames, isCut = false)
                                exitMultiSelect()
                                Toast.makeText(context, "已复制 ${chosenNames.size} 项", Toast.LENGTH_SHORT).show()
                            }
                        )
                        LiquidGlassButton(
                            text = "剪切",
                            icon = Icons.Rounded.ContentCut,
                            accentStart = Color(0xFF4338CA),
                            accentEnd = Color(0xFF6366F1),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                clipboard = NasClipboard(
                                    currentPath,
                                    chosenNames,
                                    isCut = true,
                                    dirNames = chosenItems.filter { it.isDir }.map { it.name }.toSet()
                                )
                                exitMultiSelect()
                                Toast.makeText(context, "已剪切 ${chosenNames.size} 项", Toast.LENGTH_SHORT).show()
                            }
                        )
                        LiquidGlassButton(
                            text = "移动",
                            icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                            accentStart = Color(0xFF1D4ED8),
                            accentEnd = Color(0xFF0284C7),
                            modifier = Modifier.weight(1f),
                            onClick = { moveTargets = chosenNames }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = "压缩",
                            icon = Icons.Rounded.FolderZip,
                            accentStart = Color(0xFF6D28D9),
                            accentEnd = Color(0xFF4F46E5),
                            modifier = Modifier.weight(0.95f),
                            onClick = {
                                exitMultiSelect()
                                compressPasswordInput = ""
                                compressPromptTargets = chosenNames
                            }
                        )
                        LiquidGlassButton(
                            text = "转发 (${chosenItems.count { !it.isDir }})",
                            icon = Icons.Rounded.Share,
                            accentStart = Color(0xFF0284C7),
                            accentEnd = Color(0xFF0D9488),
                            modifier = Modifier.weight(1.1f),
                            onClick = {
                                exitMultiSelect()
                                startShareBatch(chosenItems)
                            }
                        )
                        LiquidGlassButton(
                            text = "删除",
                            icon = Icons.Rounded.Delete,
                            accentStart = Color(0xFFBE123C),
                            accentEnd = Color(0xFF9F1239),
                            modifier = Modifier.weight(0.95f),
                            onClick = { showBatchDeleteConfirm = true }
                        )
                    }
                }
            }

            // 网盘剪贴板粘贴快捷条
            clipboard?.let { clip ->
                if (!isTrashMode) {
                    LiquidGlassCard(contentPadding = 12.dp, tintColor = LiquidPalette.FireflyTeal.copy(alpha = 0.10f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                val modeLabel = if (clip.isCut) "已剪切 ${clip.names.size} 项" else "已复制 ${clip.names.size} 项"
                                Text(modeLabel, color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text("来源：${clip.srcDir}", color = LiquidPalette.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                LiquidGlassButton(
                                    text = "粘贴到此",
                                    icon = Icons.Rounded.ContentPaste,
                                    accentStart = Color(0xFF0EA5E9),
                                    accentEnd = LiquidPalette.FireflyTeal,
                                    onClick = {
                                        if (clip.isCut && clip.srcDir == currentPath) {
                                            Toast.makeText(context, "请先进入其他目标文件夹再粘贴", Toast.LENGTH_SHORT).show()
                                            return@LiquidGlassButton
                                        }
                                        scope.launch {
                                            val res = if (clip.isCut) {
                                                client.move(activeHost, config.nasPort, config.nasUsername, config.nasPassword, clip.srcDir, currentPath, clip.names)
                                            } else {
                                                client.copy(activeHost, config.nasPort, config.nasUsername, config.nasPassword, clip.srcDir, currentPath, clip.names)
                                            }
                                            res.onSuccess {
                                                val verb = if (clip.isCut) "移动" else "复制"
                                                if (clip.isCut) {
                                                    val moves = clip.names.map { n ->
                                                        val oldP = if (clip.srcDir == "/") "/$n" else "${clip.srcDir.trimEnd('/')}/$n"
                                                        val newP = if (currentPath == "/") "/$n" else "${currentPath.trimEnd('/')}/$n"
                                                        io.github.auconputer.app.data.PathMoveRecord(oldP, newP, isDir = n in clip.dirNames)
                                                    }
                                                    studyStore.migrateRecordsOnPathChange(moves)
                                                }
                                                clipboard = null
                                                Toast.makeText(context, "已$verb ${clip.names.size} 项到 $currentPath", Toast.LENGTH_SHORT).show()
                                                loadDir(currentPath, true)
                                            }.onFailure {
                                                Toast.makeText(context, "粘贴失败: ${it.message}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                )
                                IconButton(onClick = { clipboard = null }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "取消", tint = LiquidPalette.TextSecondary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (transferState.active) {
                LiquidGlassCard(contentPadding = 14.dp, tintColor = Color(0x222DD4BF)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val verb = if (transferState.isUpload) "后台上传" else "后台下载"
                        Text(
                            text = "$verb ${transferState.indexLabel}${transferState.fileName}",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { TransferService.cancelCurrent(context) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Cancel, contentDescription = "取消", tint = LiquidPalette.DangerCoral, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    val pctInt = (transferState.progress * 100).toInt()
                    Text(
                        text = "${pctInt}% · ${TransferService.formatSpeed(transferState.speedBytesPerSec)} · ${TransferService.formatEta(transferState.etaSeconds)} (${TransferService.formatBytes(transferState.transferredBytes)} / ${TransferService.formatBytes(transferState.totalBytes)})",
                        color = LiquidPalette.FireflyTeal,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    LiquidProgressBar(progress = transferState.progress)
                }
            }

            if (errorMsg != null) {
                LiquidGlassCard(contentPadding = 14.dp, tintColor = Color(0x26FB7185)) {
                    Text(errorMsg.orEmpty(), color = Color(0xFFFDA4AF), fontSize = 13.sp)
                }
            }

            // 全盘秒搜结果视图 或 当前目录文件列表
            val gResults = globalSearchResults
            if (gResults != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("全盘搜索结果 (${gResults.size})", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { globalSearchResults = null }) {
                        Text("返回当前目录", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (gResults.isEmpty()) {
                        item {
                            Box(modifier = Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                                Text("全盘未找到匹配「$searchQuery」的文件", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                            }
                        }
                    }
                    items(gResults, key = { it.path.ifBlank { "${it.dir}/${it.name}" } }) { hit ->
                        val hasExplicitDir = hit.dir.isNotBlank()
                        val candidateHitPath = when {
                            hit.path.isNotBlank() -> StudyWorkspaceStore.normalizeNasPath(hit.path)
                            hasExplicitDir -> StudyWorkspaceStore.normalizeNasPath(
                                if (hit.dir == "/") "/${hit.name}" else "${hit.dir.trimEnd('/')}/${hit.name}"
                            )
                            else -> ""
                        }
                        val canCopyHitPath = hasExplicitDir &&
                            candidateHitPath.isNotBlank() &&
                            privatePathsLoaded &&
                            !StudyWorkspaceStore.isPathProtected(candidateHitPath, privatePaths)
                        val navigateTarget = if (hit.isDir) {
                            hit.path.ifBlank { null }
                        } else {
                            hit.dir.ifBlank { null }
                        }
                        LiquidGlassCard(
                            cornerRadius = 24.dp,
                            contentPadding = 12.dp,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (navigateTarget != null) {
                                        globalSearchResults = null
                                        showSearchBar = false
                                        searchQuery = ""
                                        scope.launch { loadDir(navigateTarget, false) }
                                    }
                                },
                                onLongClick = {
                                    if (canCopyHitPath) {
                                        copyToClipboardSafe("path", candidateHitPath, "已复制网盘路径")
                                    }
                                }
                            )
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(
                                    imageVector = if (hit.isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
                                    contentDescription = null,
                                    tint = if (hit.isDir) LiquidPalette.FireflyGold else LiquidPalette.FireflyTeal,
                                    modifier = Modifier.size(24.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(hit.name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val dirLabel = if (hasExplicitDir) hit.dir else "未知目录"
                                    Text("$dirLabel · ${if (hit.isDir) "文件夹" else formatSize(hit.size)}", color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (canCopyHitPath) {
                                    IconButton(
                                        onClick = { copyToClipboardSafe("path", candidateHitPath, "已复制网盘路径") },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = "复制网盘路径",
                                            tint = LiquidPalette.TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (viewMode == FileViewMode.GRID || viewMode == FileViewMode.TIMELINE) {
                // 九宫格缩略图视图 / 相册时间轴视图
                val dirItems = displayedFiles.filter { it.isDir }
                val fileItems = displayedFiles.filter { !it.isDir }
                val timelineGroups = remember(fileItems, viewMode) {
                    if (viewMode == FileViewMode.TIMELINE) {
                        val withDate = fileItems.map { it to extractPhotoDateInfo(it.name, it.modified) }
                        withDate
                            .sortedWith(
                                compareByDescending<Pair<NasFileItem, PhotoDateInfo>> { it.second.dayKey }
                                    .thenByDescending { it.second.sortMillis }
                                    .thenBy { it.first.name }
                            )
                            .groupBy({ it.second.dayKey }, { it.first })
                    } else emptyMap()
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (displayedFiles.isEmpty() && !loading && errorMsg == null) {
                        item(span = { GridItemSpan(3) }) {
                            Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                                Text("当前目录无匹配文件", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                            }
                        }
                    }

                    if (dirItems.isNotEmpty()) {
                        if (viewMode == FileViewMode.TIMELINE) {
                            item(span = { GridItemSpan(3) }) {
                                Text("文件夹 (${dirItems.size})", color = LiquidPalette.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        items(dirItems, key = { "dir_${it.name}" }) { dir ->
                            val isChecked = dir.name in selectedNames
                            GridMediaTile(
                                item = dir,
                                thumbUrl = "",
                                isVideo = false,
                                isChecked = isChecked,
                                multiSelectMode = multiSelectMode,
                                onClick = {
                                    if (multiSelectMode) {
                                        selectedNames = if (isChecked) selectedNames - dir.name else selectedNames + dir.name
                                    } else {
                                        val next = if (currentPath == "/") "/${dir.name}" else "${currentPath.trimEnd('/')}/${dir.name}"
                                        scope.launch { loadDir(next, false) }
                                    }
                                },
                                onLongClick = {
                                    if (!isTrashMode) {
                                        multiSelectMode = true
                                        selectedNames = if (isChecked) selectedNames - dir.name else selectedNames + dir.name
                                    }
                                }
                            )
                        }
                    }

                    if (viewMode == FileViewMode.TIMELINE) {
                        timelineGroups.forEach { (dayKey, groupItems) ->
                            val friendlyTitle = formatAlbumDayHeader(dayKey)
                            val dayNames = groupItems.map { it.name }
                            val allDayChecked = dayNames.isNotEmpty() && dayNames.all { it in selectedNames }
                            item(span = { GridItemSpan(3) }, key = "hdr_$dayKey") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp, bottom = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = friendlyTitle,
                                            color = LiquidPalette.TextPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${groupItems.size} 项",
                                            color = LiquidPalette.TextMuted,
                                            fontSize = 12.sp
                                        )
                                    }
                                    if (!isTrashMode) {
                                        Text(
                                            text = if (allDayChecked) "取消全选" else "全选当天",
                                            color = LiquidPalette.FireflyTeal,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                                .clickable {
                                                    if (!multiSelectMode) multiSelectMode = true
                                                    selectedNames = if (allDayChecked) {
                                                        selectedNames - dayNames.toSet()
                                                    } else {
                                                        selectedNames + dayNames
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                            items(groupItems, key = { "tl_${it.name}" }) { item ->
                                val isChecked = item.name in selectedNames
                                val kind = detectPreviewKind(item.name)
                                val full = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                                val thumbW = if (activeRouteType == RouteType.TAILSCALE) 220 else 360
                                val tUrl = if (kind == PreviewKind.IMAGE || kind == PreviewKind.VIDEO) {
                                    buildThumbUrl(activeHost, config.hubPort, config.hubToken, full, thumbW)
                                } else ""
                                GridMediaTile(
                                    item = item,
                                    thumbUrl = tUrl,
                                    isVideo = kind == PreviewKind.VIDEO,
                                    isChecked = isChecked,
                                    multiSelectMode = multiSelectMode,
                                    onClick = {
                                        if (multiSelectMode) {
                                            selectedNames = if (isChecked) selectedNames - item.name else selectedNames + item.name
                                        } else if (!isTrashMode && kind == PreviewKind.IMAGE) {
                                            openGalleryAt(item.name)
                                        } else {
                                                if ((tablet || wide) && !isTrashMode && kind in listOf(PreviewKind.TEXT, PreviewKind.PDF, PreviewKind.OFFICE)) {
                                        openFileFromWorkspace(TrashRecoveryEngine.joinPath(currentPath, item.name), item.name, item.size, item)
                                    } else
                                            selectedItem = item
                                        }
                                    },
                                    onLongClick = {
                                        if (!isTrashMode) {
                                            multiSelectMode = true
                                            selectedNames = if (isChecked) selectedNames - item.name else selectedNames + item.name
                                        }
                                    }
                                )
                            }
                        }
                    } else {
                        items(fileItems, key = { "grid_${it.name}" }) { item ->
                            val isChecked = item.name in selectedNames
                            val kind = detectPreviewKind(item.name)
                            val full = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                            val thumbW = if (activeRouteType == RouteType.TAILSCALE) 220 else 360
                            val tUrl = if (kind == PreviewKind.IMAGE || kind == PreviewKind.VIDEO) {
                                buildThumbUrl(activeHost, config.hubPort, config.hubToken, full, thumbW)
                            } else ""
                            GridMediaTile(
                                item = item,
                                thumbUrl = tUrl,
                                isVideo = kind == PreviewKind.VIDEO,
                                isChecked = isChecked,
                                multiSelectMode = multiSelectMode,
                                onClick = {
                                    if (multiSelectMode) {
                                        selectedNames = if (isChecked) selectedNames - item.name else selectedNames + item.name
                                    } else if (!isTrashMode && kind == PreviewKind.IMAGE) {
                                        openGalleryAt(item.name)
                                    } else {
                                            if ((tablet || wide) && !isTrashMode && kind in listOf(PreviewKind.TEXT, PreviewKind.PDF, PreviewKind.OFFICE)) {
                                        openFileFromWorkspace(TrashRecoveryEngine.joinPath(currentPath, item.name), item.name, item.size, item)
                                    } else
                                        selectedItem = item
                                    }
                                },
                                onLongClick = {
                                    if (!isTrashMode) {
                                        multiSelectMode = true
                                        selectedNames = if (isChecked) selectedNames - item.name else selectedNames + item.name
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    if (displayedFiles.isEmpty() && !loading && errorMsg == null) {
                        item {
                            Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (isTrashMode) "回收站为空" else "当前无匹配文件，点击右上角上传文件",
                                    color = LiquidPalette.TextMuted,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                    val pairEntries = if (
                        studyPairMode &&
                        !multiSelectMode &&
                        io.github.auconputer.app.data.StudyPairCardEngine.isEligibleForPairing(
                            currentPath,
                            protectedPath(currentPath),
                            isTrashMode
                        )
                    ) {
                        io.github.auconputer.app.data.StudyPairCardEngine.buildStudyViewEntries(
                            items = displayedFiles.map { f ->
                                io.github.auconputer.app.data.StudyFileRef(
                                    name = f.name,
                                    fullPath = if (currentPath == "/") "/${f.name}" else "${currentPath.trimEnd('/')}/${f.name}",
                                    isDir = f.isDir,
                                    size = f.size,
                                    modified = f.modified
                                )
                            },
                            dirPath = currentPath,
                            isProtected = protectedPath(currentPath),
                            isTrash = isTrashMode
                        )
                    } else null
                    val pairedNames = pairEntries
                        ?.filterIsInstance<io.github.auconputer.app.data.StudyViewEntry.PairedCard>()
                        ?.flatMap { listOf(it.primary.name, it.secondary.name) }
                        ?.toSet()
                        ?: emptySet()
                    if (pairEntries != null) {
                        val pairedCards = pairEntries.filterIsInstance<io.github.auconputer.app.data.StudyViewEntry.PairedCard>()
                        items(pairedCards, key = { "pair_${it.stem}" }) { pair ->
                            StudyPairedItemCard(
                                pair = pair,
                                onOpenMd = { ref ->
                                    val raw = displayedFiles.firstOrNull { it.name == ref.name }
                                    openFileFromWorkspace(ref.fullPath, ref.name, ref.size, raw)
                                },
                                onOpenPdf = { ref ->
                                    val raw = displayedFiles.firstOrNull { it.name == ref.name }
                                    openFileFromWorkspace(ref.fullPath, ref.name, ref.size, raw)
                                }
                            )
                        }
                    }
                    val listRenderFiles = if (pairedNames.isEmpty()) displayedFiles else displayedFiles.filter { it.name !in pairedNames }
                    items(listRenderFiles, key = { it.name }) { item ->
                        val isChecked = item.name in selectedNames
                        val kind = detectPreviewKind(item.name)
                        val full = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                        val thumbW = if (activeRouteType == RouteType.TAILSCALE) 220 else 360
                        val thumbUrl = if (!item.isDir && (kind == PreviewKind.IMAGE || kind == PreviewKind.VIDEO)) {
                            buildThumbUrl(activeHost, config.hubPort, config.hubToken, full, thumbW)
                        } else ""
                        LiquidGlassCard(
                            cornerRadius = 24.dp,
                            contentPadding = 13.dp,
                            tintColor = if (isChecked) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else Color.Transparent,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (multiSelectMode) {
                                        selectedNames = if (isChecked) selectedNames - item.name else selectedNames + item.name
                                    } else if (item.isDir && !isTrashMode) {
                                        val next = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                                        scope.launch { loadDir(next, false) }
                                    } else if (!item.isDir && !isTrashMode && kind == PreviewKind.IMAGE) {
                                        openGalleryAt(item.name)
                                    } else if ((tablet || wide) && !isTrashMode && kind in listOf(PreviewKind.PDF, PreviewKind.TEXT, PreviewKind.OFFICE)) {
                                        openFileFromWorkspace(TrashRecoveryEngine.joinPath(currentPath, item.name), item.name, item.size, item)
                                    } else {
                                        selectedItem = item
                                    }
                                },
                                onLongClick = {
                                    if (!isTrashMode) {
                                        if (!multiSelectMode) {
                                            multiSelectMode = true
                                            selectedNames = setOf(item.name)
                                        } else {
                                            selectedNames = if (isChecked) selectedNames - item.name else selectedNames + item.name
                                        }
                                    }
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (multiSelectMode) {
                                    Icon(
                                        imageVector = if (isChecked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                        contentDescription = if (isChecked) "已勾选" else "未勾选",
                                        tint = if (isChecked) LiquidPalette.FireflyTeal else LiquidPalette.TextMuted,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                if (thumbUrl.isNotBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0x28000000)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val (fallbackIcon, fallbackTint) = pickFileIcon(item)
                                        val listThumbReq = remember(thumbUrl) {
                                            ImageRequest.Builder(context)
                                                .data(thumbUrl)
                                                .size(128, 128)
                                                .precision(Precision.INEXACT)
                                                .bitmapConfig(Bitmap.Config.RGB_565)
                                                .allowRgb565(true)
                                                .build()
                                        }
                                        SubcomposeAsyncImage(
                                            model = listThumbReq,
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            loading = { Icon(fallbackIcon, contentDescription = null, tint = fallbackTint, modifier = Modifier.size(22.dp)) },
                                            error = { Icon(fallbackIcon, contentDescription = null, tint = fallbackTint, modifier = Modifier.size(22.dp)) },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (kind == PreviewKind.VIDEO) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(2.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xAA000000))
                                                    .padding(2.dp)
                                            ) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(11.dp))
                                            }
                                        }
                                    }
                                } else {
                                    val normItemPath = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                                    val isPrivDir = item.isDir && normItemPath in privatePaths
                                    val (icon, tint) = if (isPrivDir) {
                                        if (normItemPath in unlockedPrivatePaths) {
                                            Icons.Rounded.LockOpen to LiquidPalette.FireflyTeal
                                        } else {
                                            Icons.Rounded.Lock to LiquidPalette.FireflyGold
                                        }
                                    } else if (item.isDir && !isTrashMode) {
                                        val dirColor = remember(tagVersion, activeTagScope, normItemPath, privatePaths) {
                                            tagStore.getDirColor(activeTagScope, normItemPath, privatePaths)
                                        }
                                        val base = pickFileIcon(item)
                                        if (dirColor != null) base.first to Color(dirColor.argb) else base
                                    } else {
                                        pickFileIcon(item)
                                    }
                                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        color = LiquidPalette.TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val normItemPath = if (currentPath == "/") "/${item.name}" else "${currentPath.trimEnd('/')}/${item.name}"
                                    val sub = if (isTrashMode) {
                                        val origin = trashState.getOrigin(item.name)?.takeUnless { protectedPath(it.originalDir) }
                                        val dirStr = origin?.originalDir ?: "未显示"
                                        if (origin != null && origin.originalName != item.name) {
                                            "原名：${origin.originalName} · 原位置：$dirStr"
                                        } else {
                                            "原位置：$dirStr"
                                        }
                                    } else if (item.isDir && normItemPath in privatePaths) {
                                        if (normItemPath in unlockedPrivatePaths) "隐私文件夹 · 已解锁" else "隐私文件夹 · 已锁定"
                                    } else if (item.isDir) {
                                        "文件夹"
                                    } else {
                                        val tags = remember(tagVersion, activeTagScope, normItemPath, privatePaths) {
                                            tagStore.getFileTags(activeTagScope, normItemPath, privatePaths)
                                        }
                                        if (tags.isNotEmpty()) "${formatSize(item.size)} · ${tags.joinToString(" ") { "#$it" }}" else formatSize(item.size)
                                    }
                                    Text(sub, color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (!multiSelectMode) {
                                    if (isTrashMode) {
                                        TextButton(onClick = { scope.launch { restoreFromTrash(item.name) } }) {
                                            Text("还原", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                                        }
                                    } else if (item.isDir) {

                                        TextButton(onClick = { selectedItem = item }) {
                                            Text("管理", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                                        }
                                    } else {
                                        IconButton(onClick = { selectedItem = item }) {
                                            Icon(Icons.Rounded.Download, contentDescription = "操作", tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(20.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }


    AnimatedPreviewDialogHost(
        targetState = previewGallery,
        onDismissRequest = { previewGallery = null }
    ) { (galleryItems, startIdx), requestClose ->
        ImagePreviewDialog(

            onImageDisplayed = { photo ->
                record(photo.fullPath, photo.name, PreviewKind.IMAGE, files.firstOrNull { it.name == photo.name }?.size ?: 0L)
            },
            photos = galleryItems,
            initialIndex = startIdx,
            onResolveOriginalUrl = { fullPath ->
                val matched = files.firstOrNull { f ->
                    val fp = if (currentPath == "/") "/${f.name}" else "${currentPath.trimEnd('/')}/${f.name}"
                    fp == fullPath
                }
                if (matched != null) {
                    resolveDirectOrFetchUrl(matched, fullPath).getOrNull()
                } else {
                    client.getDownloadUrl(activeHost, config.nasPort, config.nasUsername, config.nasPassword, fullPath).getOrNull()
                }
            },
            onDownload = { photo ->
                TransferService.startDownload(context, photo.fullPath, photo.name)
                Toast.makeText(context, "已转入后台下载: ${photo.name}", Toast.LENGTH_SHORT).show()
            },
            onDismiss = requestClose
        )
    }
    fun enterDualSplitFrom(
        name: String,
        url: String,
        fullPath: String,
        kind: io.github.auconputer.app.data.SplitDocKind
    ) {
        val leftItem = openedItem ?: files.firstOrNull { it.name == name }
        val leftSpec = io.github.auconputer.app.data.SplitDocSpec(
            name = name,
            url = url,
            fullPath = fullPath,
            kind = kind,
            remoteSize = leftItem?.size ?: -1L,
            remoteModified = leftItem?.modified.orEmpty(),
            isProtected = protectedPath(fullPath)
        )
        val autoCompanion = matchingDoc(fullPath)
        closeReaders()
        dualSplitSession = io.github.auconputer.app.data.DualSplitSession(
            left = leftSpec,
            right = null,
            ratio = io.github.auconputer.app.data.DualSplitLogic.DEFAULT_RATIO
        )
        if (autoCompanion != null) {
            val rightKind = io.github.auconputer.app.data.DualSplitLogic.detectSplitKind(autoCompanion.targetItem.name)
            if (rightKind != null) {
                scope.launch {
                    val rightPath = autoCompanion.targetFullPath
                    val localCached = withContext(Dispatchers.IO) {
                        studyStore.inspectCachedFile(
                            rightPath,
                            autoCompanion.targetItem.size,
                            autoCompanion.targetItem.modified.takeIf { it.isNotBlank() }
                        ).takeIf { it.freshness == CacheFreshness.FRESH }?.file
                    }
                    val resolvedUrl = localCached?.let { Uri.fromFile(it).toString() }
                        ?: resolveDirectOrFetchUrl(autoCompanion.targetItem, rightPath).getOrNull()
                    if (!resolvedUrl.isNullOrBlank()) {
                        val cur = dualSplitSession
                        if (cur != null && cur.left.fullPath == leftSpec.fullPath && cur.right == null) {
                            dualSplitSession = cur.copy(
                                right = io.github.auconputer.app.data.SplitDocSpec(
                                    name = autoCompanion.targetItem.name,
                                    url = resolvedUrl,
                                    fullPath = rightPath,
                                    kind = rightKind,
                                    remoteSize = autoCompanion.targetItem.size,
                                    remoteModified = autoCompanion.targetItem.modified,
                                    isProtected = protectedPath(rightPath)
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    AnimatedPreviewDialogHost(
        targetState = previewText,
        onDismissRequest = {
            previewText = null
            textStartInEditMode = false
            textInitialHighlightLine = null
            textInitialSearchQuery = null
        }
    ) { (name, url, fullPath), requestClose ->
        val match = matchingDoc(fullPath)
        TextPreviewDialog(
            fileName = name,
            fileUrl = url,
            fullPath = fullPath,
            remoteSize = openedItem?.size ?: -1L,
            remoteModified = openedItem?.modified.orEmpty(),

            onDocumentLoaded = { record(fullPath, name, PreviewKind.TEXT, openedItem?.size ?: 0L) },
            companionLabel = match?.actionLabel,
            onSwitchCompanion = match?.let { { switchDoc(it) } },
            onOpenSplitView = { enterDualSplitFrom(name, url, fullPath, io.github.auconputer.app.data.SplitDocKind.TEXT) },
            startInEditMode = textStartInEditMode,
            initialHighlightLine = textInitialHighlightLine,
            initialSearchQuery = textInitialSearchQuery,
            onSaveToNas = { file, overwrite -> saveEditedFileToNas(fullPath, name, file, overwrite, openedItem) },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewPdf,
        onDismissRequest = {
            previewPdf = null
            pdfInitialPageOverride = null
            pdfCloudRelay = null
        }
    ) { (name, url, fullPath), requestClose ->
        val match = matchingDoc(fullPath)
        val curSize = openedItem?.size ?: -1L
        val curMod = openedItem?.modified.orEmpty()
        val fingerprint = if (curSize >= 0L && curMod.isNotBlank()) "$curSize:$curMod" else ""
        LaunchedEffect(fullPath, activeHost, fingerprint) {
            pdfCloudRelay = null
            if (!protectedPath(fullPath) && activeHost.isNotBlank() && fingerprint.isNotBlank()) {
                val localPage = studyStore.getPdfPage(fullPath)
                hubClient.fetchReadingProgress(activeHost, config.hubPort, config.hubToken, account, fullPath)
                    .onSuccess { rec ->
                        if (rec != null &&
                            rec.deviceId != localDeviceId &&
                            rec.versionFingerprint == fingerprint &&
                            rec.position.toInt() != localPage
                        ) {
                            val devLabel = rec.deviceName.ifBlank { "另一台设备" }
                            pdfCloudRelay = "$devLabel 看到第 ${rec.position + 1} 页" to rec.position.toInt()
                        }
                    }
            }
        }
        PdfPreviewDialog(
            fileName = name,
            fileUrl = url,
            fullPath = fullPath,
            remoteSize = curSize,
            remoteModified = curMod,

            onSaveToNas = { file, overwrite -> saveEditedFileToNas(fullPath, name, file, overwrite, openedItem) },
            onDocumentLoaded = { record(fullPath, name, PreviewKind.PDF, openedItem?.size ?: 0L) },
            companionLabel = match?.actionLabel,
            onSwitchCompanion = match?.let { { switchDoc(it) } },
            onOpenSplitView = { enterDualSplitFrom(name, url, fullPath, io.github.auconputer.app.data.SplitDocKind.PDF) },
            initialPageOverride = pdfInitialPageOverride,
            cloudRelayLabel = pdfCloudRelay?.first,
            cloudRelayPage = pdfCloudRelay?.second,
            onDismissCloudRelay = { pdfCloudRelay = null },
            onPageProgressChanged = { pageIdx, totalPages ->
                if (!protectedPath(fullPath) && activeHost.isNotBlank() && fingerprint.isNotBlank()) {
                    scope.launch {
                        hubClient.pushReadingProgress(
                            activeHost,
                            config.hubPort,
                            config.hubToken,
                            CloudReadingProgress(
                                scopeKey = account,
                                path = fullPath,
                                kind = "PDF",
                                position = pageIdx.toLong(),
                                total = totalPages.toLong(),
                                ratio = if (totalPages > 0) pageIdx.toDouble() / totalPages.toDouble() else 0.0,
                                versionFingerprint = fingerprint,
                                deviceId = localDeviceId,
                                deviceName = localDeviceName,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                }
            },
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onOpenExternal = {
                openStreamInExternalApp(context, url, PreviewKind.PDF, name)
            },
            onDismiss = {
                pdfInitialPageOverride = null
                pdfCloudRelay = null
                requestClose()
            }
        )
    }

    versionTarget?.let { (vPath, vName) ->
        FileVersionsDialog(
            fileName = vName,
            loading = versionLoading,
            result = versionResult,
            errorMsg = versionError,
            busyVersionId = versionBusyId,
            onRefresh = {
                versionLoading = true
                versionError = null
                scope.launch {
                    hubClient.listFileVersions(activeHost, config.hubPort, config.hubToken, vPath)
                        .onSuccess { versionResult = it }
                        .onFailure { versionError = it.message ?: "刷新失败" }
                    versionLoading = false
                }
            },
            onDownloadVersion = { entry ->
                versionBusyId = entry.versionId
                scope.launch {
                    val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                        .format(java.util.Date(entry.createdAtMs.coerceAtLeast(0L)))
                    val outName = io.github.auconputer.app.data.EditDraftEngine.buildVersionDownloadFileName(vName, ts)
                    hubClient.downloadFileVersionToDownloads(
                        context = context,
                        host = activeHost,
                        port = config.hubPort,
                        token = config.hubToken,
                        relPath = vPath,
                        versionId = entry.versionId,
                        fileName = outName
                    )
                        .onSuccess { savedRel ->
                            Toast.makeText(context, "已下载旧版：$savedRel", Toast.LENGTH_LONG).show()
                        }
                        .onFailure {
                            Toast.makeText(context, "下载失败: ${it.message}", Toast.LENGTH_LONG).show()
                        }
                    versionBusyId = null
                }
            },
            onRestoreCopy = { entry ->
                versionBusyId = entry.versionId
                scope.launch {
                    hubClient.restoreFileVersionCopy(activeHost, config.hubPort, config.hubToken, vPath, entry.versionId)
                        .onSuccess { restoredName ->
                            Toast.makeText(context, "已恢复为副本：$restoredName", Toast.LENGTH_LONG).show()
                            loadDir(currentPath, true)
                        }
                        .onFailure { Toast.makeText(context, "恢复失败: ${it.message}", Toast.LENGTH_LONG).show() }
                    versionBusyId = null
                }
            },
            onDeleteVersion = { entry ->
                versionBusyId = entry.versionId
                scope.launch {
                    hubClient.deleteFileVersion(activeHost, config.hubPort, config.hubToken, vPath, entry.versionId)
                        .onSuccess {
                            hubClient.listFileVersions(activeHost, config.hubPort, config.hubToken, vPath)
                                .onSuccess { versionResult = it }
                        }
                        .onFailure { Toast.makeText(context, "删除失败: ${it.message}", Toast.LENGTH_LONG).show() }
                    versionBusyId = null
                }
            },
            onDismiss = { versionTarget = null }
        )
    }

    if (showFtsManager) {
        FtsIndexManagerDialog(
            currentDir = currentPath,
            status = ftsStatus,
            loading = ftsStatusLoading,
            rebuilding = ftsRebuilding,
            errorMsg = ftsError,
            onAddCurrentDir = {
                val curDirs = ftsStatus?.dirs.orEmpty()
                val next = (curDirs + currentPath).distinct()
                ftsStatusLoading = true
                ftsError = null
                scope.launch {
                    hubClient.saveFtsConfig(activeHost, config.hubPort, config.hubToken, next)
                        .onSuccess { updated ->
                            ftsStatus = (ftsStatus ?: FtsStatusResult()).copy(dirs = updated)
                            Toast.makeText(context, "已加入索引目录：$currentPath", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { ftsError = it.message ?: "保存目录失败" }
                    ftsStatusLoading = false
                }
            },
            onRemoveDir = { dir ->
                val next = ftsStatus?.dirs.orEmpty().filterNot { it == dir }
                ftsStatusLoading = true
                ftsError = null
                scope.launch {
                    hubClient.saveFtsConfig(activeHost, config.hubPort, config.hubToken, next)
                        .onSuccess { updated ->
                            ftsStatus = (ftsStatus ?: FtsStatusResult()).copy(dirs = updated)
                        }
                        .onFailure { ftsError = it.message ?: "移除目录失败" }
                    ftsStatusLoading = false
                }
            },
            onRebuild = { forceFull ->
                ftsRebuilding = true
                ftsError = null
                scope.launch {
                    hubClient.rebuildFtsIndex(activeHost, config.hubPort, config.hubToken, forceFull)
                        .onSuccess { res ->
                            ftsStatus = res.copy(dirs = ftsStatus?.dirs.orEmpty())
                            Toast.makeText(context, "全文索引已刷新：共 ${res.indexedDocs} 篇", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { ftsError = it.message ?: "刷新索引失败" }
                    ftsRebuilding = false
                }
            },
            onDismiss = { showFtsManager = false }
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewOffice,
        onDismissRequest = { previewOffice = null }
    ) { (name, url, fullPath), requestClose ->
        OfficePreviewDialog(
            fileName = name,
            fileUrl = url,
            remoteSize = openedItem?.size ?: -1L,
            remoteModified = openedItem?.modified.orEmpty(),

            onDocumentLoaded = { record(fullPath, name, PreviewKind.OFFICE, openedItem?.size ?: 0L) },
            fullPath = fullPath,
            onOpenSplitView = { enterDualSplitFrom(name, url, fullPath, io.github.auconputer.app.data.SplitDocKind.OFFICE) },
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onOpenExternal = {
                openStreamInExternalApp(context, url, PreviewKind.OFFICE, name)
            },
            onSaveToNas = { file, overwrite -> saveEditedFileToNas(fullPath, name, file, overwrite, openedItem) },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = dualSplitSession,
        onDismissRequest = { dualSplitSession = null }
    ) { splitSession, requestClose ->
        DualDocumentSplitDialog(
            session = splitSession,
            initialBrowseDir = splitSession.left.fullPath.substringBeforeLast('/', "").ifBlank { currentPath },
            initialDirFiles = files,
            isProtectedPath = ::protectedPath,
            onListDirectory = { dirPath ->
                client.listDir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, dirPath, refresh = false)
            },
            onResolveSplitDoc = { dirPath, item ->
                runCatching {
                    val kind = io.github.auconputer.app.data.DualSplitLogic.detectSplitKind(item.name)
                        ?: error("暂不支持对照该文件格式")
                    val fp = io.github.auconputer.app.data.DualSplitLogic.joinPath(dirPath, item.name)
                    val localCached = withContext(Dispatchers.IO) {
                        studyStore.inspectCachedFile(
                            fp,
                            item.size,
                            item.modified.takeIf { it.isNotBlank() }
                        ).takeIf { it.freshness == CacheFreshness.FRESH }?.file
                    }
                    val url = localCached?.let { Uri.fromFile(it).toString() }
                        ?: resolveDirectOrFetchUrl(item, fp).getOrThrow()
                    io.github.auconputer.app.data.SplitDocSpec(
                        name = item.name,
                        url = url,
                        fullPath = fp,
                        kind = kind,
                        remoteSize = item.size,
                        remoteModified = item.modified,
                        isProtected = protectedPath(fp)
                    )
                }
            },
            onSaveToNas = { spec, editedFile, overwrite ->
                val metaItem = NasFileItem(
                    name = spec.name,
                    size = spec.remoteSize.coerceAtLeast(0L),
                    isDir = false,
                    modified = spec.remoteModified
                )
                saveEditedFileToNas(spec.fullPath, spec.name, editedFile, overwrite, metaItem)
            },
            onDocumentLoaded = { spec ->
                val pk = when (spec.kind) {
                    io.github.auconputer.app.data.SplitDocKind.PDF -> PreviewKind.PDF
                    io.github.auconputer.app.data.SplitDocKind.TEXT -> PreviewKind.TEXT
                    io.github.auconputer.app.data.SplitDocKind.OFFICE -> PreviewKind.OFFICE
                    io.github.auconputer.app.data.SplitDocKind.IMAGE -> PreviewKind.IMAGE
                }
                record(spec.fullPath, spec.name, pk, spec.remoteSize.coerceAtLeast(0L))
            },
            onDownload = { spec ->
                TransferService.startDownload(context, spec.fullPath, spec.name)
                Toast.makeText(context, "已转入后台下载: ${spec.name}", Toast.LENGTH_SHORT).show()
            },
            onOpenExternal = { spec ->
                val pk = when (spec.kind) {
                    io.github.auconputer.app.data.SplitDocKind.PDF -> PreviewKind.PDF
                    io.github.auconputer.app.data.SplitDocKind.TEXT -> PreviewKind.TEXT
                    io.github.auconputer.app.data.SplitDocKind.OFFICE -> PreviewKind.OFFICE
                    io.github.auconputer.app.data.SplitDocKind.IMAGE -> PreviewKind.IMAGE
                }
                openStreamInExternalApp(context, spec.url, pk, spec.name)
            },
            onUpdateSession = { updated -> dualSplitSession = updated },
            onMaximizeSingle = { spec ->
                dualSplitSession = null
                openedItem = NasFileItem(
                    name = spec.name,
                    size = spec.remoteSize.coerceAtLeast(0L),
                    isDir = false,
                    modified = spec.remoteModified
                )
                val triple = Triple(spec.name, spec.url, spec.fullPath)
                when (spec.kind) {
                    io.github.auconputer.app.data.SplitDocKind.PDF -> previewPdf = triple
                    io.github.auconputer.app.data.SplitDocKind.TEXT -> previewText = triple
                    io.github.auconputer.app.data.SplitDocKind.OFFICE -> previewOffice = triple
                    io.github.auconputer.app.data.SplitDocKind.IMAGE -> previewGallery = listOf(
                        GalleryPhotoItem(spec.name, spec.fullPath, spec.url, spec.url)
                    ) to 0
                }
            },
            onDismiss = requestClose
        )
    }

    if (showRecentsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRecentsSheet = false },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            contentColor = LiquidPalette.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("最近打开 (${recentItems.size})", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    if (recentItems.isNotEmpty()) {
                        TextButton(shape = CircleShape, onClick = { studyStore.clearRecent() }) {
                            Text("清空", color = LiquidPalette.SystemRed, fontSize = 14.sp)
                        }
                    }
                }
                if (recentItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                        Text("暂无最近打开记录", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(recentItems, key = { it.fullPath }) { r ->
                            LiquidGlassCard(
                                cornerRadius = 22.dp,
                                contentPadding = 12.dp,
                                modifier = Modifier.clickable {
                                    showRecentsSheet = false
                                    openFileFromWorkspace(r.fullPath, r.name, r.size)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Rounded.History, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(r.name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${r.fullPath} · ${formatSize(r.size)}", color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { studyStore.removeRecent(r.fullPath) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Rounded.Close, contentDescription = "移除", tint = LiquidPalette.TextMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFavoritesSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFavoritesSheet = false },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            contentColor = LiquidPalette.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("收藏夹 (${favoriteItems.size})", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (favoriteItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                        Text("暂无收藏项目，可在文件或文件夹菜单中收藏", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(favoriteItems, key = { it.fullPath }) { fav ->
                            val isInvalid = fav.fullPath in invalidFavoritePaths
                            LiquidGlassCard(
                                cornerRadius = 22.dp,
                                contentPadding = 12.dp,
                                modifier = Modifier.clickable {
                                    if (isInvalid) {
                                        relocateFavTarget = fav
                                        relocateInputPath = fav.fullPath
                                        return@clickable
                                    }
                                    scope.launch {
                                        if (activeHost.isBlank()) {
                                            Toast.makeText(context, "暂时无法连接", Toast.LENGTH_SHORT).show()
                                            return@launch
                                        }
                                        val probeRes = if (fav.isDir) {
                                            client.listDir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, fav.fullPath, refresh = false)
                                                .map { Unit }
                                        } else {
                                            client.getFileItemMeta(activeHost, config.nasPort, config.nasUsername, config.nasPassword, fav.fullPath)
                                                .map { Unit }
                                        }
                                        probeRes.onSuccess {
                                            invalidFavoritePaths = invalidFavoritePaths - fav.fullPath
                                            showFavoritesSheet = false
                                            if (fav.isDir) {
                                                loadDir(fav.fullPath, false)
                                            } else {
                                                openFileFromWorkspace(fav.fullPath, fav.name, fav.size)
                                            }
                                        }.onFailure { err ->
                                            val kind = io.github.auconputer.app.data.FavoriteOrderingAndProbeEngine.classifyOpenFailure(err.message)
                                            if (kind == io.github.auconputer.app.data.FavoriteProbeFailureKind.NOT_FOUND) {
                                                invalidFavoritePaths = invalidFavoritePaths + fav.fullPath
                                            }
                                            Toast.makeText(
                                                context,
                                                io.github.auconputer.app.data.FavoriteOrderingAndProbeEngine.userMessageForFailure(kind),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (fav.isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = when {
                                                isInvalid -> LiquidPalette.DangerCoral
                                                fav.isDir -> LiquidPalette.FireflyGold
                                                else -> LiquidPalette.FireflyTeal
                                            },
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (fav.pinned) {
                                                    Text("置顶", color = LiquidPalette.FireflyGold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                                Text(fav.name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Text(
                                                if (isInvalid) "源文件不存在 · ${fav.fullPath}"
                                                else if (fav.isDir) fav.fullPath
                                                else "${fav.fullPath} · ${formatSize(fav.size)}",
                                                color = if (isInvalid) LiquidPalette.DangerCoral else LiquidPalette.TextMuted,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { studyStore.toggleFavoritePinned(fav.fullPath) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.PushPin,
                                                contentDescription = if (fav.pinned) "取消置顶" else "置顶",
                                                tint = if (fav.pinned) LiquidPalette.FireflyGold else LiquidPalette.TextMuted,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                invalidFavoritePaths = invalidFavoritePaths - fav.fullPath
                                                studyStore.removeFavorite(fav.fullPath)
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Rounded.Star, contentDescription = "移除收藏", tint = LiquidPalette.FireflyGold, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    if (isInvalid) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(onClick = {
                                                relocateFavTarget = fav
                                                relocateInputPath = fav.fullPath
                                            }) {
                                                Text("重新定位", color = LiquidPalette.FireflyTeal, fontSize = 13.sp)
                                            }
                                            TextButton(onClick = {
                                                invalidFavoritePaths = invalidFavoritePaths - fav.fullPath
                                                studyStore.removeFavorite(fav.fullPath)
                                            }) {
                                                Text("移除记录", color = LiquidPalette.DangerCoral, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    relocateFavTarget?.let { targetFav ->
        AlertDialog(
            onDismissRequest = { relocateFavTarget = null },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text("重新定位收藏项", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("输入新路径（如 /学习资料/数学.pdf），不会删除任何 NAS 文件。", color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                    OutlinedTextField(
                        value = relocateInputPath,
                        onValueChange = { relocateInputPath = it },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        placeholder = { Text("/目录/文件名", color = LiquidPalette.TextMuted) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val normNew = StudyWorkspaceStore.normalizeNasPath(relocateInputPath)
                    if (normNew.isBlank() || activeHost.isBlank()) {
                        Toast.makeText(context, "请输入有效路径", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    if (protectedPath(normNew)) {
                        Toast.makeText(context, "受保护或隐私路径不支持收藏重定位", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    scope.launch {
                        val checkRes = if (targetFav.isDir) {
                            client.listDir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, normNew, refresh = true)
                                .map { NasFileItem(normNew.substringAfterLast('/').ifBlank { "/" }, 0L, true, "") }
                        } else {
                            client.getFileItemMeta(activeHost, config.nasPort, config.nasUsername, config.nasPassword, normNew)
                        }
                        checkRes.onSuccess { meta ->
                            val newName = meta.name.ifBlank { normNew.substringAfterLast('/') }
                            studyStore.relocateFavorite(targetFav.fullPath, normNew, newName, meta.isDir, meta.size)
                            invalidFavoritePaths = invalidFavoritePaths - targetFav.fullPath
                            relocateFavTarget = null
                            showFavoritesSheet = false
                            if (meta.isDir) {
                                loadDir(normNew, false)
                            } else {
                                openFileFromWorkspace(normNew, newName, meta.size, meta)
                            }
                        }.onFailure { err ->
                            val kind = io.github.auconputer.app.data.FavoriteOrderingAndProbeEngine.classifyOpenFailure(err.message)
                            Toast.makeText(
                                context,
                                io.github.auconputer.app.data.FavoriteOrderingAndProbeEngine.userMessageForFailure(kind),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }) { Text("确认定位并打开", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { relocateFavTarget = null }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    if (showPinnedSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPinnedSheet = false },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            contentColor = LiquidPalette.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("离线常驻 (${pinnedItems.size})", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (pinnedItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                        Text("暂无离线常驻文件，可在文件菜单中标为离线常驻", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(pinnedItems, key = { it.fullPath }) { pin ->
                            LiquidGlassCard(
                                cornerRadius = 22.dp,
                                contentPadding = 12.dp,
                                modifier = Modifier.clickable {
                                    showPinnedSheet = false
                                    openFileFromWorkspace(pin.fullPath, pin.name, pin.size)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Rounded.OfflinePin, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(22.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pin.name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${pin.fullPath} · ${formatSize(pin.size)}", color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(
                                        onClick = { studyStore.unpinOffline(pin.fullPath) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "取消常驻", tint = LiquidPalette.TextMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridMediaTile(
    item: NasFileItem,
    thumbUrl: String,
    isVideo: Boolean,
    isChecked: Boolean,
    multiSelectMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    LiquidGlassCard(
        cornerRadius = 22.dp,
        contentPadding = 0.dp,
        tintColor = if (isChecked) LiquidPalette.FireflyTeal.copy(alpha = 0.20f) else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (thumbUrl.isNotBlank()) {
                val tileContext = LocalContext.current
                val (fallbackIcon, fallbackTint) = pickFileIcon(item)
                val gridThumbReq = remember(thumbUrl) {
                    ImageRequest.Builder(tileContext)
                        .data(thumbUrl)
                        .size(Size(320, 320))
                        .precision(Precision.INEXACT)
                        .bitmapConfig(Bitmap.Config.RGB_565)
                        .allowRgb565(true)
                        .build()
                }
                SubcomposeAsyncImage(
                    model = gridThumbReq,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    loading = {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(fallbackIcon, contentDescription = null, tint = fallbackTint, modifier = Modifier.size(30.dp))
                        }
                    },
                    error = {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(fallbackIcon, contentDescription = null, tint = fallbackTint, modifier = Modifier.size(30.dp))
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val (icon, tint) = pickFileIcon(item)
                Column(
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = item.name,
                        color = LiquidPalette.TextPrimary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (thumbUrl.isNotBlank()) {
                // 底部轻量文件名条
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0x99050914))
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = item.name,
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isVideo) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(Color(0xBB000000))
                        .padding(3.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "视频", tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }

            if (multiSelectMode) {
                Icon(
                    imageVector = if (isChecked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (isChecked) LiquidPalette.FireflyTeal else Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun ActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .liquidGlassSurface(
                shape = CircleShape,
                tintColor = if (highlighted) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = if (highlighted) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, modifier = Modifier.size(15.dp))
            Text(label, color = if (highlighted) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private fun pickFileIcon(item: NasFileItem) = when {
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

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

private fun shareFilesToOtherApp(context: Context, files: List<File>) {
    runCatching {
        val uris = ArrayList<Uri>(files.map { f ->
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        })
        if (uris.size == 1) {
            val f = files.first()
            val ext = f.extension.lowercase(Locale.US)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
                putExtra(Intent.EXTRA_SUBJECT, f.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "转发「${f.name}」给其他 App"))
        } else {
            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "批量转发 ${uris.size} 个文件给其他 App"))
        }
    }.onFailure {
        Toast.makeText(context, "调起系统分享失败: ${it.message}", Toast.LENGTH_LONG).show()
    }
}
