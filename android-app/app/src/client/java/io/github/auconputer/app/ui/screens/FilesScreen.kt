package io.github.auconputer.app.ui.screens

import android.content.ClipData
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
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.auconputer.app.data.ArchiveProgressResult
import io.github.auconputer.app.data.GlobalSearchItem
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.NasFileItem
import io.github.auconputer.app.data.OpenListClient
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.RouteType
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.MediaQueueItem
import io.github.auconputer.app.service.TransferService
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
import java.util.Locale

private const val TRASH_DIR = "/.Trash"

private data class NasClipboard(
    val srcDir: String,
    val names: List<String>,
    val isCut: Boolean
)

private enum class FileSortMode(val label: String) {
    NAME_ASC("名称↑"),
    TIME_DESC("时间↓"),
    SIZE_DESC("大小↓")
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
            cal.set(y, mo - 1, d, hh ?: 12, mi ?: 0, 0)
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
            cal.set(y, mo - 1, d, hh, mi, 0)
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { OpenListClient() }
    val hubClient = remember { HomeHubClient() }
    val extrasStore = remember { NasExtrasStore(context) }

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
    var typeFilter by remember { mutableStateOf(FileTypeFilter.ALL) }
    var viewMode by remember { mutableStateOf(FileViewMode.LIST) }

    // 离线下载 & 相册备份面板
    var showOfflineDialog by remember { mutableStateOf(false) }
    var showPhotoBackupDialog by remember { mutableStateOf(false) }

    val transferState by TransferService.state.collectAsState()
    val mediaState by MediaPlaybackService.uiState.collectAsState()
    var showMediaPlayer by remember { mutableStateOf(false) }

    // 多选与剪贴板状态
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboard by remember { mutableStateOf<NasClipboard?>(null) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

    var selectedItem by remember { mutableStateOf<NasFileItem?>(null) }
    var propertiesTarget by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    var showMkdirDialog by remember { mutableStateOf(false) }
    var mkdirName by remember { mutableStateOf("") }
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

    fun applyDirListing(host: String, routeType: RouteType, path: String, list: List<NasFileItem>) {
        files = if (path == "/") list.filter { it.name != ".Trash" } else list
        currentPath = path
        errorMsg = null
        selectedNames = emptySet()
        globalSearchResults = null
        val fileOnly = list.filter { !it.isDir }
        val imgCount = fileOnly.count { detectPreviewKind(it.name) == PreviewKind.IMAGE }
        if (imgCount > 0) {
            if (viewMode == FileViewMode.LIST && fileOnly.size >= 3 && imgCount * 10 >= fileOnly.size * 7) {
                viewMode = FileViewMode.TIMELINE
            }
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
        // SWR 目录秒开：命中内存缓存立即渲染 0ms 出列表，后台静默拉取最新列表
        val cachedList = if (!forceRefresh) OpenListClient.getCachedDir(ep.host, config.nasPort, path) else null
        if (cachedList != null) {
            applyDirListing(ep.host, ep.routeType, path, cachedList)
            loading = false
        } else {
            loading = true
        }
        // 隐私目录列表改为缓存 + 后台并发同步，不再阻塞主路径
        HomeHubClient.getCachedPrivateFolders(ep.host, config.hubPort)?.let { privatePaths = it }
        scope.launch {
            hubClient.fetchPrivateFolders(ep.host, config.hubPort, config.hubToken, forceRefresh = forceRefresh)
                .onSuccess { latest ->
                    privatePaths = latest
                    val newlyLocked = findLockedPrivateRoot(currentPath)
                    if (newlyLocked != null) {
                        files = emptyList()
                        privateEnterPwd = ""
                        privateEnterTarget = newlyLocked to currentPath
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
    val hasInternalBack = multiSelectMode || showSearchBar || globalSearchResults != null || isTrashMode || currentPath != "/"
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
                else -> onBackToHome()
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

    /** 回收站软删除（若已在回收站中则永久彻底删除） */
    suspend fun deleteItemsWithTrash(names: List<String>) {
        if (names.isEmpty()) return
        if (isTrashMode) {
            client.removeBatch(activeHost, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR, names)
                .onSuccess {
                    names.forEach { extrasStore.removeTrashOrigin(it) }
                    Toast.makeText(context, "🗑️ 已永久删除 ${names.size} 项", Toast.LENGTH_SHORT).show()
                    loadDir(TRASH_DIR, true)
                }
                .onFailure { Toast.makeText(context, "删除失败: ${it.message}", Toast.LENGTH_LONG).show() }
        } else {
            client.mkdir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR)
            // 先移除回收站同名旧文件防冲突
            client.removeBatch(activeHost, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR, names)
            client.move(activeHost, config.nasPort, config.nasUsername, config.nasPassword, currentPath, TRASH_DIR, names)
                .onSuccess {
                    names.forEach { extrasStore.recordTrashOrigin(it, currentPath, it) }
                    Toast.makeText(context, "♻️ 已移入回收站 (${names.size} 项)，可随时还原", Toast.LENGTH_SHORT).show()
                    loadDir(currentPath, true)
                }
                .onFailure { Toast.makeText(context, "移入回收站失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    /** 一键从回收站还原到原目录 */
    suspend fun restoreFromTrash(itemName: String) {
        val origin = extrasStore.getTrashOrigin(itemName)
        val dstDir = origin?.originalDir?.ifBlank { "/Inbox" } ?: "/Inbox"
        client.mkdir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, dstDir)
        client.move(activeHost, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR, dstDir, listOf(itemName))
            .onSuccess {
                extrasStore.removeTrashOrigin(itemName)
                Toast.makeText(context, "✅ 已还原到 $dstDir", Toast.LENGTH_SHORT).show()
                loadDir(TRASH_DIR, true)
            }
            .onFailure { Toast.makeText(context, "还原失败: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    /** 启动同目录播放列表连播 + 自动断点续播（优先 0 RTT 本地 sign 直链，零串行等待） */
    fun playMediaWithDirQueue(clickedItem: NasFileItem, isVideo: Boolean, orderedList: List<NasFileItem>) {
        val sameKind = orderedList.filter { !it.isDir && detectPreviewKind(it.name) == if (isVideo) PreviewKind.VIDEO else PreviewKind.AUDIO }
        val targetList = if (sameKind.any { it.name == clickedItem.name }) sameKind else listOf(clickedItem)
        val startIdx = targetList.indexOfFirst { it.name == clickedItem.name }.coerceAtLeast(0)
        // 若全部已有 sign，0ms 本地同步拼完直接起播，无需转圈
        val instantQueue = targetList.mapNotNull { f ->
            val fp = if (currentPath == "/") "/${f.name}" else "${currentPath.trimEnd('/')}/${f.name}"
            OpenListClient.buildDirectUrl(activeHost, config.nasPort, fp, f.sign)?.let { url ->
                MediaQueueItem(remotePath = fp, title = f.name, url = url, isVideo = isVideo)
            }
        }
        if (instantQueue.size == targetList.size && instantQueue.isNotEmpty()) {
            MediaPlaybackService.playQueue(context, instantQueue, startIdx.coerceIn(0, instantQueue.lastIndex))
            showMediaPlayer = true
            return
        }
        busyLabel = "正在加载播放列表..."
        scope.launch {
            val queue = mutableListOf<MediaQueueItem>()
            for (f in targetList) {
                val fp = if (currentPath == "/") "/${f.name}" else "${currentPath.trimEnd('/')}/${f.name}"
                resolveDirectOrFetchUrl(f, fp).onSuccess { url ->
                    queue += MediaQueueItem(remotePath = fp, title = f.name, url = url, isVideo = isVideo)
                }
            }
            busyLabel = null
            if (queue.isNotEmpty()) {
                MediaPlaybackService.playQueue(context, queue, startIdx.coerceIn(0, queue.lastIndex))
                showMediaPlayer = true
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
                val tag = if (password.isNotEmpty()) "🔒 AES-256 加密压缩完成" else "✅ 压缩完成"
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
                Toast.makeText(context, "✅ 解压完成 ($cnt 个文件) -> $dst", Toast.LENGTH_LONG).show()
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
                    Toast.makeText(context, "🔒 已加密保险箱 ($cnt 个文件)：$vaultPath", Toast.LENGTH_LONG).show()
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
                    Toast.makeText(context, "🔓 已解锁还原 ($cnt 个文件) -> $dst", Toast.LENGTH_LONG).show()
                    loadDir(currentPath, true)
                }
                .onFailure {
                    busyLabel = null
                    Toast.makeText(context, "解锁失败: ${it.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    // 计算当前过滤与排序后的展示列表
    val displayedFiles = remember(files, searchQuery, sortMode, typeFilter) {
        val q = searchQuery.trim().lowercase(Locale.US)
        val filtered = files.filter { item ->
            val matchQuery = q.isBlank() || item.name.lowercase(Locale.US).contains(q)
            val matchType = when (typeFilter) {
                FileTypeFilter.ALL -> true
                FileTypeFilter.IMAGE -> item.isDir || detectPreviewKind(item.name) == PreviewKind.IMAGE
                FileTypeFilter.VIDEO -> item.isDir || detectPreviewKind(item.name) == PreviewKind.VIDEO
                FileTypeFilter.AUDIO -> item.isDir || detectPreviewKind(item.name) == PreviewKind.AUDIO
                FileTypeFilter.DOC -> item.isDir || detectPreviewKind(item.name) in setOf(PreviewKind.TEXT, PreviewKind.PDF, PreviewKind.OFFICE, PreviewKind.DOC_EXTERNAL)
            }
            matchQuery && matchType
        }
        when (sortMode) {
            FileSortMode.NAME_ASC -> filtered.sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenBy { it.name.lowercase(Locale.US) })
            FileSortMode.TIME_DESC -> filtered.sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenByDescending { it.modified })
            FileSortMode.SIZE_DESC -> filtered.sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenByDescending { it.size })
        }
    }

    LaunchedEffect(config) { loadDir("/", false) }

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
        Toast.makeText(context, "📤 已转入后台上传 (${uris.size} 个文件)，可在通知栏查看速率", Toast.LENGTH_SHORT).show()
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
        FolderPropertiesDialog(
            targetPath = tPath,
            targetName = tName,
            isDir = tIsDir,
            activeHost = activeHost,
            config = config,
            hubClient = hubClient,
            openListClient = client,
            onDismiss = { propertiesTarget = null }
        )
    }

    if (showMkdirDialog) {
        AlertDialog(
            onDismissRequest = { showMkdirDialog = false },
            shape = RoundedCornerShape(AppleCardRadius),
            containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary,
            title = { Text("新建文件夹", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = mkdirName,
                    onValueChange = { mkdirName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(AppleInputRadius),
                    placeholder = { Text("输入文件夹名称", color = LiquidPalette.TextMuted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary,
                        unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedBorderColor = LiquidPalette.FireflyTeal
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = mkdirName.trim()
                    showMkdirDialog = false
                    mkdirName = ""
                    if (name.isNotBlank() && activeHost.isNotBlank()) {
                        val full = if (currentPath == "/") "/$name" else "${currentPath.trimEnd('/')}/$name"
                        scope.launch {
                            client.mkdir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, full)
                                .onSuccess { loadDir(currentPath, true) }
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                        }
                    }
                }) { Text("创建", color = LiquidPalette.FireflyTeal) }
            },
            dismissButton = {
                TextButton(onClick = { showMkdirDialog = false }) { Text("取消", color = LiquidPalette.TextMuted) }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        val count = selectedNames.size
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
                    val targets = selectedNames.toList()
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
            text = { Text("回收站内的 ${files.size} 个项目将被彻底删除并释放空间，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val allNames = files.map { it.name }
                    showEmptyTrashConfirm = false
                    scope.launch {
                        if (allNames.isNotEmpty()) {
                            client.removeBatch(activeHost, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR, allNames)
                                .onSuccess {
                                    extrasStore.clearTrashOrigins()
                                    Toast.makeText(context, "✅ 回收站已清空", Toast.LENGTH_SHORT).show()
                                    loadDir(TRASH_DIR, true)
                                }
                        }
                    }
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
                                .onSuccess { loadDir(currentPath, true) }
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
                    scope.launch {
                        client.move(activeHost, config.nasPort, config.nasUsername, config.nasPassword, currentPath, dstDir, names)
                            .onSuccess {
                                Toast.makeText(context, "✅ 已移动 ${names.size} 项到 $dstDir", Toast.LENGTH_SHORT).show()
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
                                fontSize = 11.sp,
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
            title = { Text("🔒 隐私文件夹验证", color = LiquidPalette.TextPrimary) },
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
            title = { Text("🔒 设为隐私文件夹「$dirName」", color = LiquidPalette.TextPrimary) },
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
                                unlockedPrivatePaths = unlockedPrivatePaths - normPath
                                Toast.makeText(context, "🔒 已将「$dirName」设为隐私文件夹", Toast.LENGTH_SHORT).show()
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
            title = { Text("🔓 取消隐私保护「$dirName」", color = LiquidPalette.TextPrimary) },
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
                                unlockedPrivatePaths = unlockedPrivatePaths - norm
                                privateRemoveTarget = null
                                privateRemovePwd = ""
                                Toast.makeText(context, "🔓 已取消「$dirName」隐私保护", Toast.LENGTH_SHORT).show()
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
        val imgs = if (viewMode == FileViewMode.TIMELINE) {
            rawImgs.sortedByDescending { extractPhotoDateInfo(it.name, it.modified).sortMillis }
        } else {
            rawImgs
        }
        if (imgs.isEmpty()) return
        val items = imgs.map { img ->
            val fp = if (currentPath == "/") "/${img.name}" else "${currentPath.trimEnd('/')}/${img.name}"
            val dateInfo = extractPhotoDateInfo(img.name, img.modified)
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

    AnimatedPreviewDialogHost(
        targetState = previewGallery,
        onDismissRequest = { previewGallery = null }
    ) { (galleryItems, startIdx), requestClose ->
        ImagePreviewDialog(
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
                Toast.makeText(context, "⬇️ 已转入后台下载: ${photo.name}", Toast.LENGTH_SHORT).show()
            },
            onDismiss = requestClose
        )
    }

    suspend fun saveEditedFileToNas(fullPath: String, fileName: String, editedFile: java.io.File): Result<Unit> {
        val parentDir = fullPath.substringBeforeLast('/', "").ifBlank { "/" }
        return client.uploadFile(
            context = context,
            host = activeHost,
            port = config.nasPort,
            user = config.nasUsername,
            pass = config.nasPassword,
            remoteDir = parentDir,
            fileName = fileName,
            uri = Uri.fromFile(editedFile),
            totalBytes = editedFile.length(),
            onProgress = {}
        ).onSuccess { loadDir(currentPath, forceRefresh = true) }
    }

    AnimatedPreviewDialogHost(
        targetState = previewText,
        onDismissRequest = { previewText = null }
    ) { (name, url, fullPath), requestClose ->
        TextPreviewDialog(
            fileName = name,
            fileUrl = url,
            onSaveToNas = { editedFile -> saveEditedFileToNas(fullPath, name, editedFile) },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewPdf,
        onDismissRequest = { previewPdf = null }
    ) { (name, url, fullPath), requestClose ->
        PdfPreviewDialog(
            fileName = name,
            fileUrl = url,
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "⬇️ 已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onOpenExternal = {
                openStreamInExternalApp(context, url, PreviewKind.PDF, name)
            },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewOffice,
        onDismissRequest = { previewOffice = null }
    ) { (name, url, fullPath), requestClose ->
        OfficePreviewDialog(
            fileName = name,
            fileUrl = url,
            onDownload = {
                requestClose()
                TransferService.startDownload(context, fullPath, name)
                Toast.makeText(context, "⬇️ 已转入后台下载: $name", Toast.LENGTH_SHORT).show()
            },
            onOpenExternal = {
                openStreamInExternalApp(context, url, PreviewKind.OFFICE, name)
            },
            onSaveToNas = { editedFile -> saveEditedFileToNas(fullPath, name, editedFile) },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = if (showMediaPlayer && mediaState.active) mediaState else null,
        onDismissRequest = { showMediaPlayer = false }
    ) { activeMedia, requestClose ->
        MediaPlayerDialog(
            title = activeMedia.title,
            isVideo = activeMedia.isVideo,
            queueIndex = activeMedia.queueIndex,
            queueSize = activeMedia.queueSize,
            resumedFromMs = activeMedia.resumedFromMs,
            onPrev = { MediaPlaybackService.skipPrevious(context) },
            onNext = { MediaPlaybackService.skipNext(context) },
            onMinimizeToBackground = requestClose,
            onStopAndClose = {
                requestClose()
                MediaPlaybackService.stopPlayback(context)
            }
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
            title = { Text("🔒 加密文件夹「$dirName」", color = LiquidPalette.TextPrimary) },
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
            title = { Text("🔓 解锁加密保险箱", color = LiquidPalette.TextPrimary) },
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(item.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)

                if (isTrashMode) {
                    val origin = extrasStore.getTrashOrigin(item.name)
                    Text("原目录：${origin?.originalDir ?: "/Inbox"}", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    LiquidGlassButton(
                        text = "♻️ 一键还原到原目录",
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
                                PreviewKind.IMAGE -> "🖼️ 在线预览原图（支持缩放）"
                                PreviewKind.TEXT -> "📄 在线阅读文档 / 代码"
                                PreviewKind.VIDEO -> "🎬 在线流式播放（续播+连播）"
                                PreviewKind.AUDIO -> "🎵 在线播放音频（续播+连播）"
                                PreviewKind.PDF -> "📑 原生内嵌阅读 PDF（支持缩放）"
                                PreviewKind.OFFICE -> "📘 原生内嵌阅读 Office 文档"
                                PreviewKind.DOC_EXTERNAL -> "📑 用外部 App 预览旧版文档"
                                PreviewKind.OTHER -> "在线预览"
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
                                        scope.launch {
                                            resolveDirectOrFetchUrl(item, fullPath)
                                                .onSuccess { url ->
                                                    when (kind) {
                                                        PreviewKind.TEXT -> previewText = Triple(item.name, url, fullPath)
                                                        PreviewKind.PDF -> previewPdf = Triple(item.name, url, fullPath)
                                                        PreviewKind.OFFICE -> previewOffice = Triple(item.name, url, fullPath)
                                                        else -> openStreamInExternalApp(context, url, kind, item.name)
                                                    }
                                                }
                                                .onFailure { Toast.makeText(context, "获取预览地址失败: ${it.message}", Toast.LENGTH_SHORT).show() }
                                        }
                                    }
                                }
                            )
                        }
                        if (isVaultFile(item.name)) {
                            LiquidGlassButton(
                                text = "🔓 解锁 AES-256 加密保险箱（输入密码还原）",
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
                        } else if (isArchiveFile(item.name)) {
                            LiquidGlassButton(
                                text = "📦 服务端在线解压（自动支持加密包）",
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
                                text = "用外部播放器打开（VLC / MX）",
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
                            text = "转发给其他 App（微信 / QQ / WPS 等）",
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
                            text = "后台下载到 Download（显示速率与 ETA）",
                            icon = Icons.Rounded.Download,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                selectedItem = null
                                TransferService.startDownload(context, fullPath, item.name)
                                Toast.makeText(context, "⬇️ 已转入后台下载，可在通知栏查看速率", Toast.LENGTH_SHORT).show()
                            }
                        )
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
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("url", url))
                                            Toast.makeText(context, "✅ 直链已复制", Toast.LENGTH_SHORT).show()
                                        }
                                }
                            }
                        )
                    }

                    // 文件夹专属：0 秒瞬时隐私密码锁（不压缩，点文件夹输密码直接进）
                    if (item.isDir) {
                        val normDir = if (fullPath == "/") "/" else fullPath.trimEnd('/')
                        val isPrivate = normDir in privatePaths
                        if (!isPrivate) {
                            LiquidGlassButton(
                                text = "🔒 设为隐私文件夹（0秒上锁 · 输密直进）",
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
                                    text = "🔒 立即重新锁定该隐私文件夹",
                                    icon = Icons.Rounded.Lock,
                                    accentStart = Color(0xFFD97706),
                                    accentEnd = Color(0xFFB45309),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        selectedItem = null
                                        unlockedPrivatePaths = unlockedPrivatePaths - normDir
                                        Toast.makeText(context, "🔒 已重新锁定「${item.name}」", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                            LiquidGlassButton(
                                text = "🔓 取消隐私文件夹保护（需原密码）",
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

                    // 属性统计（查看大小与图片/视频等分类数量）
                    LiquidGlassButton(
                        text = if (item.isDir) "查看文件夹属性（大小 · 图片/视频数）" else "查看文件属性",
                        icon = Icons.Rounded.Info,
                        accentStart = Color(0x3338BDF8),
                        accentEnd = Color(0x332DD4BF),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            selectedItem = null
                            propertiesTarget = Triple(fullPath, item.name, item.isDir)
                        }
                    )

                    // 复制 / 剪切 / 移动
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = "复制",
                            icon = Icons.Rounded.ContentCopy,
                            accentStart = Color(0xFF0369A1),
                            accentEnd = Color(0xFF0284C7),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selectedItem = null
                                clipboard = NasClipboard(currentPath, listOf(item.name), isCut = false)
                                Toast.makeText(context, "📋 已复制，进入目标目录点「粘贴」", Toast.LENGTH_SHORT).show()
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
                                clipboard = NasClipboard(currentPath, listOf(item.name), isCut = true)
                                Toast.makeText(context, "✂️ 已剪切，进入目标目录点「粘贴」", Toast.LENGTH_SHORT).show()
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
            .padding(horizontal = 18.dp)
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
                    Column {
                        Text("已选择 ${selectedNames.size} 项", color = LiquidPalette.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("点击勾选，或右上角全选", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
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
                    Column {
                        Text(
                            text = if (isTrashMode) "回收站（防误删）" else "${config.terminalName} · 网盘",
                            color = if (isTrashMode) LiquidPalette.FireflyGold else LiquidPalette.TextPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(currentPath, color = LiquidPalette.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row {
                if (multiSelectMode) {
                    IconButton(onClick = {
                        selectedNames = if (selectedNames.size == displayedFiles.size) emptySet() else displayedFiles.map { it.name }.toSet()
                    }) {
                        Icon(Icons.Rounded.SelectAll, contentDescription = "全选", tint = LiquidPalette.FireflyTeal)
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
                    IconButton(onClick = { multiSelectMode = true }) {
                        Icon(Icons.Rounded.Checklist, contentDescription = "多选", tint = LiquidPalette.TextPrimary)
                    }
                    IconButton(onClick = { showMkdirDialog = true }) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "新建文件夹", tint = LiquidPalette.TextPrimary)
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

        // 快捷功能胶囊栏：视图切换 / 搜索 / 排序 / 相册备份 / 离线下载 / 回收站
        if (!multiSelectMode && !isTrashMode) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            viewMode = vals[(vals.indexOf(viewMode) + 1) % vals.size]
                        }
                    )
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
                        label = sortMode.label,
                        icon = Icons.AutoMirrored.Rounded.Sort,
                        highlighted = sortMode != FileSortMode.NAME_ASC,
                        onClick = {
                            val vals = FileSortMode.entries
                            sortMode = vals[(vals.indexOf(sortMode) + 1) % vals.size]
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

        // 搜索栏 + 类型筛选胶囊
        if (showSearchBar && !isTrashMode) {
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
                            if (it.isBlank()) globalSearchResults = null
                        },
                        singleLine = true,
                        placeholder = { Text("输入文件名（当前目录实时滤，点右侧全盘搜）", color = LiquidPalette.TextMuted, fontSize = 12.sp) },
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
                    text = if (searchingGlobal) "..." else "全盘搜",
                    icon = Icons.Rounded.Search,
                    enabled = !searchingGlobal && searchQuery.isNotBlank(),
                    onClick = {
                        searchingGlobal = true
                        scope.launch {
                            hubClient.searchGlobal(activeHost, config.hubPort, config.hubToken, searchQuery.trim(), "/")
                                .onSuccess { globalSearchResults = it }
                                .onFailure { Toast.makeText(context, "全盘搜索失败: ${it.message}", Toast.LENGTH_SHORT).show() }
                            searchingGlobal = false
                        }
                    }
                )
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
        if (multiSelectMode && selectedNames.isNotEmpty()) {
            val chosenItems = displayedFiles.filter { it.name in selectedNames }
            val chosenNames = chosenItems.map { it.name }
            LiquidGlassCard(contentPadding = 12.dp, tintColor = LiquidPalette.FireflyTeal.copy(alpha = 0.10f)) {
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
                        Toast.makeText(context, "⬇️ 已加入后台批量下载 (${batch.size} 项)", Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(context, "📋 已复制 ${chosenNames.size} 项", Toast.LENGTH_SHORT).show()
                        }
                    )
                    LiquidGlassButton(
                        text = "剪切",
                        icon = Icons.Rounded.ContentCut,
                        accentStart = Color(0xFF4338CA),
                        accentEnd = Color(0xFF6366F1),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            clipboard = NasClipboard(currentPath, chosenNames, isCut = true)
                            exitMultiSelect()
                            Toast.makeText(context, "✂️ 已剪切 ${chosenNames.size} 项", Toast.LENGTH_SHORT).show()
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
                            val modeLabel = if (clip.isCut) "✂️ 已剪切 ${clip.names.size} 项" else "📋 已复制 ${clip.names.size} 项"
                            Text(modeLabel, color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("来源：${clip.srcDir}", color = LiquidPalette.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                            clipboard = null
                                            Toast.makeText(context, "✅ 已$verb ${clip.names.size} 项到 $currentPath", Toast.LENGTH_SHORT).show()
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

        if (mediaState.active && !showMediaPlayer) {
            LiquidGlassCard(
                contentPadding = 12.dp,
                tintColor = Color(0x2838BDF8),
                modifier = Modifier.clickable { showMediaPlayer = true }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null, tint = LiquidPalette.FireflyTeal)
                        Column {
                            val timeTag = if (mediaState.durationMs > 0L) {
                                "${MediaPlaybackService.formatTime(mediaState.positionMs)} / ${MediaPlaybackService.formatTime(mediaState.durationMs)}"
                            } else "点击展开"
                            val qTag = if (mediaState.queueSize > 1) " (${mediaState.queueIndex + 1}/${mediaState.queueSize})" else ""
                            Text("后台播放中$qTag · $timeTag", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                            Text(mediaState.title, color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row {
                        IconButton(onClick = {
                            val p = MediaPlaybackService.sharedPlayer
                            if (p != null) {
                                if (p.isPlaying) p.pause() else p.play()
                            }
                        }) {
                            Icon(
                                imageVector = if (mediaState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "播放或暂停",
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = { MediaPlaybackService.stopPlayback(context) }) {
                            Icon(Icons.Rounded.Stop, contentDescription = "停止", tint = LiquidPalette.DangerCoral)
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
                    val verb = if (transferState.isUpload) "📤 后台上传" else "⬇️ 后台下载"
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
                Text("⚠️ $errorMsg", color = Color(0xFFFDA4AF), fontSize = 13.sp)
            }
        }

        // 全盘秒搜结果视图 或 当前目录文件列表
        val gResults = globalSearchResults
        if (gResults != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("🔍 全盘搜索结果 (${gResults.size})", color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
                items(gResults, key = { it.path }) { hit ->
                    LiquidGlassCard(
                        cornerRadius = 24.dp,
                        contentPadding = 12.dp,
                        modifier = Modifier.clickable {
                            globalSearchResults = null
                            showSearchBar = false
                            searchQuery = ""
                            scope.launch { loadDir(if (hit.isDir) hit.path else hit.dir, false) }
                        }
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
                                Text("${hit.dir} · ${if (hit.isDir) "文件夹" else formatSize(hit.size)}", color = LiquidPalette.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        .sortedWith(compareByDescending<Pair<NasFileItem, PhotoDateInfo>> { it.second.dayKey }.thenByDescending { it.second.sortMillis })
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
                            Text("📁 文件夹 (${dirItems.size})", color = LiquidPalette.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                                        fontSize = 11.sp
                                    )
                                }
                                if (!isTrashMode) {
                                    Text(
                                        text = if (allDayChecked) "取消全选" else "全选当天",
                                        color = LiquidPalette.FireflyTeal,
                                        fontSize = 11.sp,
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
                                text = if (isTrashMode) "回收站为空" else "当前无匹配文件，点击右上角 📤 上传文件",
                                color = LiquidPalette.TextMuted,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
                items(displayedFiles, key = { it.name }) { item ->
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
                                    "原位置：${extrasStore.getTrashOrigin(item.name)?.originalDir ?: "/Inbox"}"
                                } else if (item.isDir && normItemPath in privatePaths) {
                                    if (normItemPath in unlockedPrivatePaths) "🔓 隐私文件夹（本次已解锁）" else "🔒 隐私文件夹 · 点击输密码进入"
                                } else if (item.isDir) {
                                    "文件夹"
                                } else {
                                    formatSize(item.size)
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
                        fontSize = 11.sp,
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
                        fontSize = 10.sp,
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
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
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
    isArchiveFile(item.name) -> Icons.Rounded.FolderZip to Color(0xFFA78BFA)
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
