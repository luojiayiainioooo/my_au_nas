package io.github.auconputer.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ArchiveSecurity
import io.github.auconputer.app.data.CacheFreshness
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.PdfJumpParseResult
import io.github.auconputer.app.data.PdfBookmarkEngine
import io.github.auconputer.app.data.PdfBookmarkEntry
import io.github.auconputer.app.data.PdfBookmarkStatus
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.data.validatePdfPageJumpInput
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleDockRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleTween
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import java.io.File
import kotlin.math.roundToInt

/**
 * PDF 阅读器有两条路径：远端按页取图，或对本地可定位文件使用 PdfRenderer。
 * 两者复用页码、缩放和位图缓存，但网络预取不能挤占本地原生渲染队列。
 * 单并发限制的是同一时刻执行的任务数，不要求固定线程；打开、绘制、关闭都要避免交叉执行。
 */
private val PdfDispatcher = Dispatchers.IO.limitedParallelism(1)
private val CloudPdfHttpClient by lazy {
    SharedHttpPool.newClient(connectSec = 8, readSec = 20, writeSec = 20, forceHttp1 = true)
}
private val PaperBg = Color(0xFFF3F4F6)
private val WarmPaperBg = Color(0xFFECE2CE)
private val NightBg = Color(0xFF121418)
private val PaperInk = Color(0xFF111827)
private val DarkInk = Color(0xFFE5E7EB)
private val PagePlaceholder = Color(0xFFDDE1E7)

enum class PdfEyeFilter(val label: String) {
    ORIGINAL("原色"),
    WARM_PAPER("暖黄纸底"),
    NIGHT_INVERT("夜间反色");

    fun next(): PdfEyeFilter {
        val list = entries
        return list[(list.indexOf(this) + 1) % list.size]
    }
}

private val WarmPaperColorFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.96f, 0f, 0f, 0f, 0f,
            0f, 0.92f, 0f, 0f, 0f,
            0f, 0f, 0.82f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

private val NightInvertColorFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.86f, 0f, 0f, 0f, 230f,
            0f, -0.86f, 0f, 0f, 230f,
            0f, 0f, -0.86f, 0f, 230f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

private data class CloudPdfSource(
    val hubBaseUrl: String,
    val nasRelPath: String,
    val pageCount: Int,
    val aspectRatio: Float,
    val diskCacheDir: File?,
    val docCacheKey: String
)

private fun cloudPdfDiskCacheDir(context: android.content.Context): File {
    val dir = File(context.cacheDir, "pdf_cloud_pages").apply { mkdirs() }
    val files = dir.listFiles() ?: return dir
    var total = files.sumOf { it.length() }
    if (total > 80L * 1024L * 1024L) {
        files.sortedBy { it.lastModified() }.forEach { f ->
            if (total > 60L * 1024L * 1024L) {
                val len = f.length()
                if (f.delete()) total -= len
            }
        }
    }
    return dir
}

private fun deriveHubBaseUrl(fileUrl: String): String? {
    val idx = fileUrl.indexOf("/nas/")
    if (idx > 0) return fileUrl.substring(0, idx)
    return runCatching {
        val u = URI(fileUrl)
        val scheme = u.scheme ?: return null
        val host = u.host ?: return null
        val port = if (u.port == 5244 || u.port <= 0) 5245 else u.port
        val hostPart = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
        "$scheme://$hostPart:$port"
    }.getOrNull()
}

/** 先获取页数和宽高比，未出图时据此预留版面。这里是同步请求，由上层 IO 协程调用。 */
private fun fetchCloudPdfMeta(
    hubBaseUrl: String,
    nasRelPath: String,
    diskCacheDir: File?
): CloudPdfSource? {
    val cleanRel = nasRelPath.trimStart('/')
    if (cleanRel.isBlank()) return null
    val enc = URLEncoder.encode(cleanRel, "UTF-8").replace("+", "%20")
    val url = "${hubBaseUrl.trimEnd('/')}/api/nas/pdf/meta?path=$enc"
    return runCatching {
        CloudPdfHttpClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val j = JSONObject(body)
            if (!j.optBoolean("ok", false)) return null
            val pages = j.optInt("pages", 0)
            if (pages <= 0) return null
            val size = j.optLong("size", 0L)
            val w = j.optDouble("width", 595.0).toFloat()
            val h = j.optDouble("height", 842.0).toFloat()
            val ratio = if (w > 10f && h > 10f) (w / h).coerceIn(0.25f, 4f) else 0.707f
            val docKey = "${cleanRel}|$size|$pages".hashCode().toUInt().toString(16)
            CloudPdfSource(hubBaseUrl.trimEnd('/'), cleanRel, pages, ratio, diskCacheDir, docKey)
        }
    }.getOrNull()
}

/**
 * 一次只请求一页。普通页宽 900，高清页宽 1600；磁盘键带宽度，避免放大时误用低清图。
 * 先查磁盘，缺页才发请求。网络响应在回调内关闭，位图解码放到计算线程，失败交给页面重试。
 */
private suspend fun fetchCloudPdfPage(cloud: CloudPdfSource, index: Int, highRes: Boolean): Bitmap? {
    if (index !in 0 until cloud.pageCount) return null
    val w = if (highRes) 1600 else 900
    val diskFile = cloud.diskCacheDir?.let { File(it, "${cloud.docCacheKey}_${index}_$w.jpg") }
    if (diskFile != null && diskFile.isFile && diskFile.length() > 0L) {
        val localBmp = withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                BitmapFactory.decodeFile(diskFile.absolutePath, opts)
            }.getOrNull()
        }
        if (localBmp != null) return localBmp
    }
    val enc = URLEncoder.encode(cloud.nasRelPath, "UTF-8").replace("+", "%20")
    val url = "${cloud.hubBaseUrl}/api/nas/pdf/page?path=$enc&page=$index&w=$w"
    val call = CloudPdfHttpClient.newCall(Request.Builder().url(url).get().build())
    val bytes = suspendCancellableCoroutine<ByteArray?> { cont ->
        // 快速翻页或切换文档时，把协程取消传给 OkHttp，避免旧页面继续占用移动网络带宽。
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resume(null)
            }
            override fun onResponse(call: Call, response: Response) {
                val data = runCatching {
                    response.use { r ->
                        if (!r.isSuccessful) null else r.body?.bytes()?.takeIf { it.isNotEmpty() }
                    }
                }.getOrNull()
                if (cont.isActive) cont.resume(data)
            }
        })
    } ?: return null
    if (diskFile != null) {
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(diskFile.parentFile, "${diskFile.name}.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(diskFile)) {
                    tmp.copyTo(diskFile, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }
    return withContext(Dispatchers.Default) {
        runCatching {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }
}

/**
 * 一次阅读会话的资源持有者。缓存按实际分配的字节计费，而非按页数计费，防止大图挤爆内存。
 * 关闭时先断开 UI 对旧源的引用，再把旧句柄的局部快照交给串行队列，避免延迟清理误关新文档。
 */
private class PdfHolder {
    // 仅读写于主线程。渲染器关闭或重载时同步失效，避免旧页覆盖新文档。
    val pages = object : LruCache<String, Bitmap>(80 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    var pfd by mutableStateOf<ParcelFileDescriptor?>(null)
    var renderer by mutableStateOf<PdfRenderer?>(null)
    var cloudStream by mutableStateOf<CloudPdfSource?>(null)
    @Volatile var closed = false
    fun close() {
        closed = true
        pages.evictAll()
        cloudStream = null
        val r = renderer
        val p = pfd
        renderer = null
        pfd = null
        if (r != null || p != null) {
            // 页面作用域可能已取消，释放动作不能跟着丢失。先关渲染器，再尝试关闭描述符；
            // PdfRenderer 正常关闭时已接管描述符，这里也要覆盖只打开了描述符的情况。
            CoroutineScope(PdfDispatcher).launch {
                runCatching { r?.close() }
                runCatching { p?.close() }
            }
        }
    }
}

private class ZoomState {
    var scale by mutableFloatStateOf(1f)
    var dx by mutableFloatStateOf(0f)
    var dy by mutableFloatStateOf(0f)
    fun reset() { scale = 1f; dx = 0f; dy = 0f }
    fun apply(zoomChange: Float, pan: Offset, size: IntSize) {
        scale = (scale * zoomChange).coerceIn(1f, 4f)
        if (scale <= 1.02f) { dx = 0f; dy = 0f; return }
        val mx = size.width * (scale - 1f) / 2f
        val my = size.height * (scale - 1f) / 2f
        dx = (dx + pan.x).coerceIn(-mx, mx)
        dy = (dy + pan.y).coerceIn(-my, my)
    }
}

private data class LoadedPdfSource(
    val file: File? = null,
    val offlineUnverified: Boolean = false,
    val fallbackNote: String? = null,
    val cloudSource: CloudPdfSource? = null
)

internal data class PdfVisiblePageSpan(
    val index: Int,
    val offset: Int,
    val size: Int
)

/**
 * 计算当前应高亮/同步到进度条的 PDF 页码（0-based）：
 * - 当列表已滚动到底部（!canScrollForward）且最后一页可见时，固定返回最后一页，彻底解决一屏多页导致进度条划不到头；
 * - 其余情况按当前视口内可见高度占比最大的页为准，避免上一页只露一条细边时页码卡死。
 */
internal fun resolveCurrentPdfPage(
    pageCount: Int,
    firstVisibleIndex: Int,
    canScrollForward: Boolean,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    visibleItems: List<PdfVisiblePageSpan>
): Int {
    if (pageCount <= 1) return 0
    val lastIndex = pageCount - 1
    if (!canScrollForward && visibleItems.any { it.index == lastIndex }) {
        return lastIndex
    }
    if (visibleItems.isEmpty()) {
        return firstVisibleIndex.coerceIn(0, lastIndex)
    }
    var bestIndex = firstVisibleIndex.coerceIn(0, lastIndex)
    var bestVisiblePx = -1
    for (item in visibleItems) {
        val top = maxOf(item.offset, viewportStartOffset)
        val bottom = minOf(item.offset + item.size, viewportEndOffset)
        val visiblePx = (bottom - top).coerceAtLeast(0)
        if (visiblePx > bestVisiblePx) {
            bestVisiblePx = visiblePx
            bestIndex = item.index.coerceIn(0, lastIndex)
        }
    }
    return bestIndex
}

private fun pageToItemIndex(pageIndex: Int, dualPageMode: Boolean, pageCount: Int): Int {
    if (pageCount <= 0) return 0
    val clamped = pageIndex.coerceIn(0, pageCount - 1)
    return if (dualPageMode) clamped / 2 else clamped
}

private fun listRowCount(pageCount: Int, dualPageMode: Boolean): Int {
    if (pageCount <= 0) return 0
    return if (dualPageMode) (pageCount + 1) / 2 else pageCount
}

private fun resolveCurrentPdfPageForLayout(
    pageCount: Int,
    dualPageMode: Boolean,
    firstVisibleItemIndex: Int,
    canScrollForward: Boolean,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    visibleItems: List<PdfVisiblePageSpan>
): Int {
    if (pageCount <= 1) return 0
    if (!dualPageMode) {
        return resolveCurrentPdfPage(
            pageCount = pageCount,
            firstVisibleIndex = firstVisibleItemIndex,
            canScrollForward = canScrollForward,
            viewportStartOffset = viewportStartOffset,
            viewportEndOffset = viewportEndOffset,
            visibleItems = visibleItems
        )
    }
    val rowCount = listRowCount(pageCount, dualPageMode = true)
    val lastRowIndex = (rowCount - 1).coerceAtLeast(0)
    if (!canScrollForward && visibleItems.any { it.index == lastRowIndex }) {
        return pageCount - 1
    }
    val bestRow = resolveCurrentPdfPage(
        pageCount = rowCount,
        firstVisibleIndex = firstVisibleItemIndex,
        canScrollForward = canScrollForward,
        viewportStartOffset = viewportStartOffset,
        viewportEndOffset = viewportEndOffset,
        visibleItems = visibleItems
    )
    return (bestRow * 2).coerceIn(0, pageCount - 1)
}

@OptIn(FlowPreview::class, ExperimentalMaterial3Api::class)
@Composable
fun PdfPreviewDialog(
    fileName: String,
    fileUrl: String,
    fullPath: String = fileUrl,
    onDownload: () -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
    remoteSize: Long = -1L,
    remoteModified: String = "",
    onDocumentLoaded: (() -> Unit)? = null,
    companionLabel: String? = null,
    onSwitchCompanion: (() -> Unit)? = null,
    embedded: Boolean = false,
    onRequestFullScreen: (() -> Unit)? = null,
    onOpenSplitView: (() -> Unit)? = null,
    initialPageOverride: Int? = null,
    cloudRelayLabel: String? = null,
    cloudRelayPage: Int? = null,
    onDismissCloudRelay: (() -> Unit)? = null,
    onPageProgressChanged: ((pageIndex: Int, totalPages: Int) -> Unit)? = null,
    onSaveToNas: (suspend (File, Boolean) -> Result<String>)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val store = remember { StudyWorkspaceStore.get(context) }
    val isProtectedPath = remember(fullPath) { store.isPathProtected(fullPath) }
    val allBookmarkEntriesMap by store.pdfBookmarkEntries.collectAsState()
    val bookmarkEntries = remember(allBookmarkEntriesMap, fullPath, isProtectedPath) {
        if (isProtectedPath) emptyList() else store.getPdfBookmarkEntries(fullPath)
    }
    val bookmarks = remember(bookmarkEntries) { bookmarkEntries.map { it.pageIndex } }
    var editingBookmarkPage by remember(fullPath) { mutableIntStateOf(-1) }
    var editingBookmarkNote by remember(fullPath) { mutableStateOf("") }
    val latestOnDocumentLoaded by rememberUpdatedState(onDocumentLoaded)

    val holder = remember { PdfHolder() }
    val zoom = remember { ZoomState() }
    val listState = remember(fullPath, fileUrl) { LazyListState() }

    var eyeFilter by remember { mutableStateOf(PdfEyeFilter.ORIGINAL) }
    var controlsVisible by remember { mutableStateOf(true) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var dualPreference by remember(fullPath) { mutableStateOf<Boolean?>(null) }
    var editFile by remember(fullPath, fileUrl) { mutableStateOf<File?>(null) }
    var editingPage by remember(fullPath) { mutableIntStateOf(-1) }
    val effectiveDualPageState = remember { mutableStateOf(false) }

    var progress by remember { mutableFloatStateOf(-1f) }
    var loadingHint by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pageCount by remember(fullPath, fileUrl) { mutableIntStateOf(0) }
    var restoredInitialPage by remember(fullPath, fileUrl) { mutableStateOf(false) }

    // C8b: 版本核验、主动刷新、离线副本与降级提示状态
    var reloadNonce by remember(fullPath, fileUrl) { mutableIntStateOf(0) }
    var isOfflineUnverified by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var staleFallbackNote by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }

    // C3a: 同一打开动作最多回调一次 onDocumentLoaded
    var recordedLoadForKey by remember(fullPath, fileUrl) { mutableStateOf(false) }

    // C1: 精确跳页弹窗状态（随文档切换自动清空/关闭）
    var showJumpDialog by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var jumpInput by remember(fullPath, fileUrl) { mutableStateOf(TextFieldValue("")) }
    var jumpError by remember(fullPath, fileUrl) { mutableStateOf<String?>(null) }

    // 滑块拖动临时页码，用 InteractionSource 监听真实拖拽状态防止手势打断后卡死
    val sliderInteraction = remember { MutableInteractionSource() }
    val sliderDragged by sliderInteraction.collectIsDraggedAsState()
    var sliderDragging by remember(fullPath, fileUrl) { mutableStateOf(false) }
    var sliderDraftPage by remember(fullPath, fileUrl) { mutableIntStateOf(0) }

    // 记录布局切换前的锚点页码，保证单双页切换或转屏不丢失位置
    val anchorPageRef = remember(fullPath, fileUrl) { intArrayOf(0) }
    val lastDualModeRef = remember(fullPath, fileUrl) { booleanArrayOf(false) }

    val currentPage by remember(fullPath, fileUrl, listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val spans = layoutInfo.visibleItemsInfo.map {
                PdfVisiblePageSpan(it.index, it.offset, it.size)
            }
            resolveCurrentPdfPageForLayout(
                pageCount = pageCount,
                dualPageMode = effectiveDualPageState.value,
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                canScrollForward = listState.canScrollForward,
                viewportStartOffset = layoutInfo.viewportStartOffset,
                viewportEndOffset = layoutInfo.viewportEndOffset,
                visibleItems = spans
            )
        }
    }

    val jumpToPage: (Int) -> Unit = { rawTarget ->
        if (pageCount > 0) {
            val target = rawTarget.coerceIn(0, pageCount - 1)
            val dual = effectiveDualPageState.value
            val itemIdx = pageToItemIndex(target, dual, pageCount)
            val lastItemIdx = (listRowCount(pageCount, dual) - 1).coerceAtLeast(0)
            sliderDragging = false
            sliderDraftPage = target
            anchorPageRef[0] = target
            scope.launch {
                listState.scrollToItem(itemIdx)
                if (itemIdx == lastItemIdx && listState.canScrollForward) {
                    listState.scrollToItem(itemIdx, scrollOffset = Int.MAX_VALUE / 4)
                }
            }
        }
    }

    // 若拖拽被系统侧滑/意外手势取消，松手时自动兜底提交并退出拖拽态
    LaunchedEffect(sliderDragged) {
        if (!sliderDragged && sliderDragging) {
            jumpToPage(sliderDraftPage)
        }
    }

    val canvasBg = when (eyeFilter) {
        PdfEyeFilter.ORIGINAL -> PaperBg
        PdfEyeFilter.WARM_PAPER -> WarmPaperBg
        PdfEyeFilter.NIGHT_INVERT -> NightBg
    }
    val ink = if (eyeFilter == PdfEyeFilter.NIGHT_INVERT) DarkInk else PaperInk
    val pageColorFilter = when (eyeFilter) {
        PdfEyeFilter.ORIGINAL -> null
        PdfEyeFilter.WARM_PAPER -> WarmPaperColorFilter
        PdfEyeFilter.NIGHT_INVERT -> NightInvertColorFilter
    }

    // 退出或切换文档时关闭渲染器，并补存当前页码防止 300ms 防抖漏存最后一次滚动位置
    var ephemeralPdfFile by remember(fullPath, fileUrl) { mutableStateOf<File?>(null) }
    DisposableEffect(Unit) {
        onDispose { holder.close() }
    }
    DisposableEffect(fullPath, fileUrl, isProtectedPath) {
        onDispose {
            if (restoredInitialPage && !isProtectedPath && pageCount > 0) {
                store.savePdfPage(fullPath, currentPage, pageCount)
            }
            val tmp = ephemeralPdfFile
            if (tmp != null && tmp.name.startsWith("ephemeral_preview_")) {
                holder.close()
                runCatching { tmp.delete() }
            }
        }
    }

    val isRemoteHttp = remember(fileUrl) {
        fileUrl.startsWith("http://", ignoreCase = true) ||
            fileUrl.startsWith("https://", ignoreCase = true)
    }

    // 地址、路径或主动刷新代次变化时，Compose 取消旧加载并重置状态。先查可用本地副本，
    // 再尝试云端按页加载，最后才整本下载；进度完成不等于每一页都已缓存。
    LaunchedEffect(fileUrl, fullPath, reloadNonce) {
        holder.close()
        editFile = null
        holder.closed = false
        error = null
        pageCount = 0
        progress = 0f
        restoredInitialPage = false
        isOfflineUnverified = false
        staleFallbackNote = null
        showJumpDialog = false
        jumpInput = TextFieldValue("")
        jumpError = null

        var openedPfd: ParcelFileDescriptor? = null
        try {
            val loaded = withContext(Dispatchers.IO) {
                val isLocalFileUri = fileUrl.startsWith("file://", ignoreCase = true)
                val sizeHint = remoteSize.takeIf { it >= 0L }
                val modHint = remoteModified.takeIf { it.isNotBlank() }

                val inspect = if (!isProtectedPath) {
                    store.inspectCachedFile(fullPath, sizeHint, modHint)
                } else {
                    null
                }

                // 1) reloadNonce == 0 且缓存命中：FRESH 直接打开；UNVERIFIED + file:// 走离线模式
                if (reloadNonce == 0 && inspect != null && inspect.file != null) {
                    when (inspect.freshness) {
                        CacheFreshness.FRESH -> {
                            progress = 1f
                            return@withContext LoadedPdfSource(inspect.file)
                        }
                        CacheFreshness.UNVERIFIED -> {
                            if (isLocalFileUri || !isRemoteHttp) {
                                progress = 1f
                                return@withContext LoadedPdfSource(
                                    file = inspect.file,
                                    offlineUnverified = isLocalFileUri
                                )
                            }
                        }
                        CacheFreshness.STALE -> {
                            if (!isRemoteHttp && isLocalFileUri) {
                                progress = 1f
                                return@withContext LoadedPdfSource(
                                    file = inspect.file,
                                    offlineUnverified = true
                                )
                            }
                        }
                        CacheFreshness.MISSING -> Unit
                    }
                }

                // 2) file:// 直传（如压缩包内临时文件、隐私目录本地直传或无缓存元数据本地文件）
                if (isLocalFileUri) {
                    val localFile = ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)
                        ?: throw SecurityException("已拦截非安全沙盒本地路径")
                    if (localFile.length() <= 0L) {
                        throw IllegalStateException("PDF 文件为空")
                    }
                    progress = 1f
                    return@withContext LoadedPdfSource(localFile)
                }

                // 2.5) 远端文件 ≥ 4 MiB 或大小未知时优先按页取图。5G 下打开 200 MB PDF 的关键
                // 是让首屏只依赖元数据与少量页面，而非先拉完整本书。元数据不可用才进入下方整文件兜底。
                // 隐私文件传入空磁盘目录，仍允许当前阅读会话复用内存中的页面。
                if (isRemoteHttp && fullPath.isNotBlank() && (remoteSize >= 4L * 1024L * 1024L || remoteSize < 0L)) {
                    val hubBase = deriveHubBaseUrl(fileUrl)
                    if (!hubBase.isNullOrBlank()) {
                        val diskDir = if (isProtectedPath) null else cloudPdfDiskCacheDir(context)
                        val cloudMeta = fetchCloudPdfMeta(hubBase, fullPath, diskDir)
                        if (cloudMeta != null) {
                            val startPage = (initialPageOverride ?: store.getPdfPage(fullPath))
                                .coerceIn(0, (cloudMeta.pageCount - 1).coerceAtLeast(0))
                            val preloadPages = (startPage until minOf(startPage + 6, cloudMeta.pageCount)).toList()
                            val totalPre = preloadPages.size.coerceAtLeast(1)
                            val donePre = AtomicInteger(0)
                            loadingHint = "正在预加载阅读缓冲 0/$totalPre 页…"
                            // 从指定页或上次阅读位置起预热至多 6 页，最多 4 路并行。
                            // 4.5 秒只约束本轮预热，不包括元数据请求；超时后可见页仍能按需补取。
                            // 计数表示已完成的尝试，不把失败页当成缓存命中。
                            withTimeoutOrNull(4500L) {
                                coroutineScope {
                                    val sem = Semaphore(4)
                                    preloadPages.map { p ->
                                        async {
                                            sem.withPermit {
                                                val bmp = fetchCloudPdfPage(cloudMeta, p, false)
                                                if (bmp != null && !holder.closed && bmp.allocationByteCount <= holder.pages.maxSize()) {
                                                    withContext(Dispatchers.Main) {
                                                        holder.pages.put("$p:false", bmp)
                                                    }
                                                }
                                                val cur = donePre.incrementAndGet()
                                                progress = (cur.toFloat() / totalPre.toFloat()).coerceIn(0f, 1f)
                                                loadingHint = "正在预加载阅读缓冲 $cur/$totalPre 页…"
                                            }
                                        }
                                    }.awaitAll()
                                }
                            }
                            loadingHint = null
                            progress = 1f
                            return@withContext LoadedPdfSource(cloudSource = cloudMeta)
                        }
                    }
                }

                // 3) 在线 http/https：需要核验、版本过期或主动刷新时拉取远端最新版并原子替换缓存
                val existingFallback = inspect?.file?.takeIf { it.exists() && it.length() > 0L }
                // 清理 doc_cache 中可能滞留的同 URL 旧副本，确保本次确实从远端拉取新版
                val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val keyHash = fileUrl.substringBefore('?').hashCode().toUInt().toString(16)
                val docCacheFile = File(File(context.cacheDir, "doc_cache"), "${keyHash}_$safeName")
                if (docCacheFile.exists()) {
                    runCatching { docCacheFile.delete() }
                }

                val fetched = try {
                    OfficeDocumentCodec.fetchFileMultiThread(
                        context = context,
                        fileUrl = fileUrl,
                        fileName = fileName,
                        bypassCache = true,
                        ephemeral = isProtectedPath
                    ) { progress = it }.also { file ->
                        if (isProtectedPath && file.name.startsWith("ephemeral_preview_")) {
                            ephemeralPdfFile = file
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (existingFallback != null) {
                        progress = 1f
                        return@withContext LoadedPdfSource(
                            file = existingFallback,
                            fallbackNote = "获取新版失败，已显示本地旧版"
                        )
                    }
                    throw t
                }

                if (!fetched.exists() || fetched.length() <= 0L) {
                    if (existingFallback != null) {
                        progress = 1f
                        return@withContext LoadedPdfSource(
                            file = existingFallback,
                            fallbackNote = "获取新版失败，已显示本地旧版"
                        )
                    }
                    error("PDF 文件为空或下载失败")
                }

                val cachedTarget = if (!isProtectedPath) {
                    store.putCacheFile(
                        fullPath = fullPath,
                        sourceFile = fetched,
                        pin = store.isPinned(fullPath),
                        name = fileName,
                        remoteSize = remoteSize,
                        remoteModified = remoteModified
                    )
                } else {
                    fetched
                }
                LoadedPdfSource(cachedTarget)
            }

            isOfflineUnverified = loaded.offlineUnverified
            staleFallbackNote = loaded.fallbackNote
            if (loaded.cloudSource != null) {
                if (!holder.closed) {
                    holder.cloudStream = loaded.cloudSource
                    pageCount = loaded.cloudSource.pageCount
                }
                return@LaunchedEffect
            }
            val file = loaded.file
            if (file == null || !file.exists() || file.length() <= 0L) {
                error("PDF 文件为空或下载失败")
            }
            // 本地路径必须提供可随机访问的只读 ParcelFileDescriptor；云端取图在上方已经返回。
            // 在确认页数有效、会话仍打开之前，临时句柄由加载逻辑负责，成功后才转交 holder。
            var openedRenderer: PdfRenderer? = null
            try {
                openedPfd = withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                }
                val renderer = withContext(PdfDispatcher) { PdfRenderer(openedPfd) }
                openedRenderer = renderer
                if (renderer.pageCount <= 0) {
                    openedRenderer = null
                    CoroutineScope(PdfDispatcher).launch {
                        runCatching { renderer.close() }
                        runCatching { openedPfd.close() }
                    }
                    error("PDF 文件无有效页面或已损坏")
                }
                if (holder.closed) {
                    openedRenderer = null
                    CoroutineScope(PdfDispatcher).launch {
                        runCatching { renderer.close() }
                        runCatching { openedPfd.close() }
                    }
                } else {
                    openedRenderer = null
                    holder.pfd = openedPfd
                    holder.renderer = renderer
                    editFile = file
                    pageCount = renderer.pageCount
                }
            } catch (ce: CancellationException) {
                val r = openedRenderer
                val p = openedPfd
                if (r != null) {
                    CoroutineScope(PdfDispatcher).launch {
                        runCatching { r.close() }
                        runCatching { p?.close() }
                    }
                } else {
                    runCatching { p?.close() }
                }
                throw ce
            }
        } catch (ce: CancellationException) {
            runCatching { openedPfd?.close() }
            throw ce
        } catch (t: Throwable) {
            runCatching { openedPfd?.close() }
            error = t.message ?: "PDF 加载失败"
        } finally {
            progress = 1f
        }
    }

    // 恢复上次阅读页码 & C3a 首次打开回调
    LaunchedEffect(holder.renderer, holder.cloudStream, pageCount, fullPath, fileUrl) {
        if ((holder.renderer != null || holder.cloudStream != null) && pageCount > 0) {
            if (!recordedLoadForKey) {
                recordedLoadForKey = true
                latestOnDocumentLoaded?.invoke()
            }
            if (!restoredInitialPage) {
                val saved = (initialPageOverride ?: store.getPdfPage(fullPath)).coerceIn(0, pageCount - 1)
                val itemIdx = pageToItemIndex(saved, effectiveDualPageState.value, pageCount)
                if (itemIdx > 0) {
                    listState.scrollToItem(itemIdx)
                }
                sliderDraftPage = saved
                anchorPageRef[0] = saved
                restoredInitialPage = true
            }
        }
    }

    // 滚动防抖 300ms 持久化当前页码
    LaunchedEffect(listState, pageCount, fullPath, fileUrl) {
        if (pageCount <= 0) return@LaunchedEffect
        snapshotFlow { currentPage }
            .distinctUntilChanged()
            .debounce(300L)
            .collect { pageIdx ->
                if (restoredInitialPage && !isProtectedPath) {
                    store.savePdfPage(fullPath, pageIdx, pageCount)
                    onPageProgressChanged?.invoke(pageIdx, pageCount)
                }
            }
    }

    if (editingPage >= 0 && onSaveToNas != null) {
        editFile?.let { file ->
            PdfEditor(file, fileName, editingPage, pageCount,
                !isOfflineUnverified && staleFallbackNote == null && isRemoteHttp && remoteModified.isNotBlank(),
                onSaveToNas, { editingPage = -1 }, {
                    editingPage = -1
                    onDismiss()
                })
        }
    }
    val isCurrentBookmarked = pageCount > 0 && currentPage in bookmarks
    val currentVersionFingerprint = remember(remoteSize, remoteModified, pageCount) {
        PdfBookmarkEngine.buildVersionFingerprint(remoteSize, remoteModified, pageCount)
    }
    val bookmarkStatuses = remember(bookmarkEntries, currentVersionFingerprint, pageCount) {
        bookmarkEntries.map { PdfBookmarkEngine.evaluate(it, currentVersionFingerprint, pageCount) }
    }
    val hasBookmarkVersionMismatch = remember(bookmarkStatuses) {
        bookmarkStatuses.any { it.isVersionChanged || it.isOutOfBounds }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(canvasBg)) {
        val isWideCenter = maxWidth >= 600.dp
        val isTabletWide = maxWidth >= 720.dp
        val dualPageMode = dualPreference ?: (maxWidth >= 840.dp && maxWidth > maxHeight && pageCount > 1)
        val effectiveDualPage = isTabletWide && dualPageMode
        SideEffect { effectiveDualPageState.value = effectiveDualPage }

        LaunchedEffect(currentPage, effectiveDualPage) {
            if (lastDualModeRef[0] == effectiveDualPage) {
                anchorPageRef[0] = currentPage
            }
        }
        LaunchedEffect(effectiveDualPage) {
            if (lastDualModeRef[0] != effectiveDualPage) {
                lastDualModeRef[0] = effectiveDualPage
                if (restoredInitialPage && pageCount > 0) {
                    val target = anchorPageRef[0].coerceIn(0, pageCount - 1)
                    val itemIdx = pageToItemIndex(target, effectiveDualPage, pageCount)
                    listState.scrollToItem(itemIdx)
                }
            }
        }

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val renderer = holder.renderer
                val cloudStream = holder.cloudStream
                Box(Modifier.fillMaxSize()) {
                    when {
                        error != null -> Box(
                            Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(error.orEmpty(), color = ink, fontSize = 14.sp)
                        }
                        renderer == null && cloudStream == null -> Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                color = LiquidPalette.FireflyTeal,
                                trackColor = ink.copy(alpha = 0.15f),
                                modifier = Modifier.fillMaxWidth(0.7f).height(4.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                loadingHint ?: if (progress in 0f..1f) "正在准备 ${(progress * 100).toInt()}%" else "准备中…",
                                color = ink.copy(alpha = 0.8f),
                                fontSize = 14.sp,
                            )
                        }
                        else -> PdfCanvas(
                            holder = holder,
                            renderer = renderer,
                            cloudStream = cloudStream,
                            pageCount = pageCount,
                            listState = listState,
                            zoom = zoom,
                            dark = eyeFilter == PdfEyeFilter.NIGHT_INVERT,
                            pageColorFilter = pageColorFilter,
                            centerSinglePage = isWideCenter,
                            dualPageMode = effectiveDualPage,
                            onSingleTap = { controlsVisible = !controlsVisible },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // 顶部液态玻璃阅读栏 + 轻量离线/降级提示胶囊
                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible,
                    enter = slideInVertically(appleTween(220)) { -it } + fadeIn(appleTween(200)),
                    exit = slideOutVertically(appleTween(180)) { -it } + fadeOut(appleTween(160)),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    val topTint = if (eyeFilter == PdfEyeFilter.NIGHT_INVERT) Color.White else PaperInk
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (embedded) Modifier else Modifier.statusBarsPadding())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = RoundedCornerShape(AppleCardRadius),
                                    tintColor = if (eyeFilter == PdfEyeFilter.NIGHT_INVERT) Color(0xCC161A22) else Color(0xDDF7F9FC)
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = fileName,
                                color = topTint,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 6.dp)
                            )
                        if (onSaveToNas != null && pageCount > 0 && editFile != null) {
                            TextButton(onClick = { editingPage = currentPage }) { Text("编辑") }
                        }
                            if (!embedded && onOpenSplitView != null && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 840) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                        .clickable(onClick = onOpenSplitView)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "对照",
                                        color = LiquidPalette.FireflyTeal,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (!companionLabel.isNullOrBlank() && onSwitchCompanion != null) {
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 120.dp)
                                        .clip(CircleShape)
                                        .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                        .clickable(onClick = onSwitchCompanion)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SwapHoriz,
                                            contentDescription = companionLabel,
                                            tint = LiquidPalette.FireflyTeal,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = companionLabel,
                                            color = LiquidPalette.FireflyTeal,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            if (isTabletWide) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(
                                            if (dualPageMode) LiquidPalette.FireflyTeal.copy(alpha = 0.22f)
                                            else LiquidPalette.FireflyTeal.copy(alpha = 0.14f)
                                        )
                                        .clickable { dualPreference = !dualPageMode }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (dualPageMode) Icons.Rounded.AutoStories else Icons.Rounded.Description,
                                            contentDescription = if (dualPageMode) "双页" else "单页",
                                            tint = LiquidPalette.FireflyTeal,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (dualPageMode) "改单页" else "改双页",
                                            color = LiquidPalette.FireflyTeal,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            // 三档护眼滤镜切换胶囊
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                    .clickable { eyeFilter = eyeFilter.next() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Visibility,
                                        contentDescription = "护眼滤镜",
                                        tint = LiquidPalette.FireflyTeal,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = eyeFilter.label,
                                        color = LiquidPalette.FireflyTeal,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (isRemoteHttp) {
                                BarIcon(
                                    icon = Icons.Rounded.Refresh,
                                    label = "刷新",
                                    tint = topTint
                                ) {
                                    if (restoredInitialPage && !isProtectedPath && pageCount > 0) {
                                        store.savePdfPage(fullPath, currentPage, pageCount)
                                    }
                                    reloadNonce++
                                }
                            }
                            if (pageCount > 0 && !isProtectedPath) {
                                BarIcon(
                                    icon = if (isCurrentBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                    label = if (isCurrentBookmarked) "取消当前页书签" else "收藏当前页",
                                    tint = if (isCurrentBookmarked) LiquidPalette.FireflyGold else topTint
                                ) {
                                    val added = store.togglePdfBookmark(fullPath, currentPage, currentVersionFingerprint)
                                    Toast.makeText(
                                        context,
                                        if (added) "已收藏第 ${currentPage + 1} 页书签" else "已移除第 ${currentPage + 1} 页书签",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                Box {
                                    BarIcon(
                                        icon = Icons.Rounded.Bookmarks,
                                        label = "书签列表",
                                        tint = if (bookmarks.isNotEmpty() || (isTabletWide && showBookmarksSheet)) {
                                            LiquidPalette.FireflyTeal
                                        } else {
                                            topTint
                                        }
                                    ) {
                                        showBookmarksSheet = !showBookmarksSheet
                                    }
                                    if (bookmarks.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .clip(CircleShape)
                                                .background(LiquidPalette.FireflyTeal)
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = bookmarks.size.toString(),
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                            if (embedded && onRequestFullScreen != null) {
                                BarIcon(
                                    icon = Icons.Rounded.Fullscreen,
                                    label = "全屏",
                                    tint = topTint,
                                    onClick = onRequestFullScreen
                                )
                            }
                        }
                        if (isOfflineUnverified || staleFallbackNote != null || (!cloudRelayLabel.isNullOrBlank() && cloudRelayPage != null && pageCount > 0)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isOfflineUnverified) {
                                    PdfStatusBadge(
                                        text = "离线副本",
                                        accent = LiquidPalette.SkyCyan,
                                        dark = eyeFilter == PdfEyeFilter.NIGHT_INVERT
                                    )
                                }
                                staleFallbackNote?.let { note ->
                                    PdfStatusBadge(
                                        text = note,
                                        accent = LiquidPalette.FireflyGold,
                                        dark = eyeFilter == PdfEyeFilter.NIGHT_INVERT
                                    )
                                }
                                if (!cloudRelayLabel.isNullOrBlank() && cloudRelayPage != null && pageCount > 0) {
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(LiquidPalette.FireflyTeal.copy(alpha = 0.22f))
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = cloudRelayLabel,
                                            color = topTint,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Text(
                                            text = "跳转",
                                            color = LiquidPalette.FireflyTeal,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable {
                                                val target = cloudRelayPage.coerceIn(0, pageCount - 1)
                                                scope.launch {
                                                    listState.scrollToItem(pageToItemIndex(target, effectiveDualPageState.value, pageCount))
                                                }
                                                sliderDraftPage = target
                                                onDismissCloudRelay?.invoke()
                                            }
                                        )
                                        Text(
                                            text = "忽略",
                                            color = topTint.copy(alpha = 0.65f),
                                            fontSize = 12.sp,
                                            modifier = Modifier.clickable { onDismissCloudRelay?.invoke() }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 底部液态玻璃跳页与工具控制条
                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible,
                    enter = slideInVertically(appleTween(220)) { it } + fadeIn(appleTween(200)),
                    exit = slideOutVertically(appleTween(180)) { it } + fadeOut(appleTween(160)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    val barFg = if (eyeFilter == PdfEyeFilter.NIGHT_INVERT) Color.White else PaperInk
                    val barSub = if (eyeFilter == PdfEyeFilter.NIGHT_INVERT) Color.White.copy(alpha = 0.72f) else PaperInk.copy(alpha = 0.68f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (embedded) Modifier else Modifier.navigationBarsPadding())
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .liquidGlassSurface(
                                shape = RoundedCornerShape(AppleCardRadius),
                                tintColor = if (eyeFilter == PdfEyeFilter.NIGHT_INVERT) Color(0xD9161A22) else Color(0xE8F7F9FC)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (pageCount > 1) {
                            val displayPage = if (sliderDragging) sliderDraftPage else currentPage
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "1",
                                    color = barSub,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { jumpToPage(0) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                                Slider(
                                    value = displayPage.toFloat().coerceIn(0f, (pageCount - 1).toFloat()),
                                    onValueChange = { v ->
                                        sliderDragging = true
                                        sliderDraftPage = v.roundToInt().coerceIn(0, pageCount - 1)
                                    },
                                    onValueChangeFinished = {
                                        jumpToPage(sliderDraftPage)
                                    },
                                    valueRange = 0f..(pageCount - 1).toFloat(),
                                    interactionSource = sliderInteraction,
                                    colors = SliderDefaults.colors(
                                        thumbColor = LiquidPalette.FireflyTeal,
                                        activeTrackColor = LiquidPalette.FireflyTeal,
                                        inactiveTrackColor = barSub.copy(alpha = 0.25f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(36.dp)
                                )
                                Text(
                                    text = "$pageCount",
                                    color = barSub,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { jumpToPage(pageCount - 1) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val footerPage = if (sliderDragging) sliderDraftPage else currentPage
                            val canJumpByPagePill = pageCount > 1 && error == null && holder.renderer != null
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (canJumpByPagePill) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                            .clickable {
                                                val confirmedText = (currentPage + 1).coerceIn(1, pageCount).toString()
                                                jumpInput = TextFieldValue(
                                                    text = confirmedText,
                                                    selection = TextRange(0, confirmedText.length)
                                                )
                                                jumpError = null
                                                showJumpDialog = true
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "第 ${footerPage + 1} / $pageCount 页",
                                            color = LiquidPalette.FireflyTeal,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TextStyle(fontFeatureSettings = "tnum")
                                        )
                                    }
                                } else {
                                    Text(
                                        text = if (pageCount > 0) "第 ${footerPage + 1} / $pageCount 页" else "PDF 预览",
                                        color = barFg,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = TextStyle(fontFeatureSettings = "tnum")
                                    )
                                }
                            }
                            BarIcon(Icons.Rounded.FitScreen, "适应屏幕", barFg) { zoom.reset() }
                            BarIcon(Icons.AutoMirrored.Rounded.OpenInNew, "外部打开", barFg, onOpenExternal)
                            BarIcon(Icons.Rounded.Download, "下载", barFg, onDownload)
                            BarIcon(Icons.Rounded.Close, "关闭", barFg, onDismiss)
                        }
                    }
                }
            }

            // 平板宽屏右侧常驻书签侧边栏（280.dp，不遮挡左侧正文，可随时收起）
            AnimatedVisibility(
                visible = isTabletWide && showBookmarksSheet && pageCount > 0 && !isProtectedPath,
                enter = expandHorizontally(appleTween(220), expandFrom = Alignment.End) + fadeIn(appleTween(180)),
                exit = shrinkHorizontally(appleTween(180), shrinkTowards = Alignment.End) + fadeOut(appleTween(140))
            ) {
                Row(modifier = Modifier.width(280.dp).fillMaxHeight()) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(LiquidPalette.Separator)
                    )
                    Surface(
                        color = LiquidPalette.DialogSurface,
                        contentColor = LiquidPalette.TextPrimary,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (embedded) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()
                                )
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PdfBookmarksPanelContent(
                                statuses = bookmarkStatuses,
                                hasVersionMismatch = hasBookmarkVersionMismatch,
                                currentPage = currentPage,
                                pageCount = pageCount,
                                isCurrentBookmarked = isCurrentBookmarked,
                                showCloseButton = true,
                                onClose = { showBookmarksSheet = false },
                                onToggleCurrentBookmark = { store.togglePdfBookmark(fullPath, currentPage, currentVersionFingerprint) },
                                onSelectBookmark = { status ->
                                    if (status.isOutOfBounds) {
                                        Toast.makeText(context, "该书签页码超出当前文档总页数，无法跳转", Toast.LENGTH_SHORT).show()
                                    } else {
                                        zoom.reset()
                                        jumpToPage(status.entry.pageIndex)
                                    }
                                },
                                onEditBookmarkNote = { entry ->
                                    editingBookmarkPage = entry.pageIndex
                                    editingBookmarkNote = entry.note
                                },
                                onRemoveBookmark = { pageIdx -> store.togglePdfBookmark(fullPath, pageIdx, currentVersionFingerprint) },
                                listModifier = Modifier.fillMaxWidth().weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // 窄屏保持原有 ModalBottomSheet
        if (!isTabletWide && showBookmarksSheet && pageCount > 0 && !isProtectedPath) {
            ModalBottomSheet(
                onDismissRequest = { showBookmarksSheet = false },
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
                    PdfBookmarksPanelContent(
                        statuses = bookmarkStatuses,
                        hasVersionMismatch = hasBookmarkVersionMismatch,
                        currentPage = currentPage,
                        pageCount = pageCount,
                        isCurrentBookmarked = isCurrentBookmarked,
                        showCloseButton = false,
                        onClose = { showBookmarksSheet = false },
                        onToggleCurrentBookmark = { store.togglePdfBookmark(fullPath, currentPage, currentVersionFingerprint) },
                        onSelectBookmark = { status ->
                            if (status.isOutOfBounds) {
                                Toast.makeText(context, "该书签页码超出当前文档总页数，无法跳转", Toast.LENGTH_SHORT).show()
                            } else {
                                showBookmarksSheet = false
                                zoom.reset()
                                jumpToPage(status.entry.pageIndex)
                            }
                        },
                        onEditBookmarkNote = { entry ->
                            editingBookmarkPage = entry.pageIndex
                            editingBookmarkNote = entry.note
                        },
                        onRemoveBookmark = { pageIdx -> store.togglePdfBookmark(fullPath, pageIdx, currentVersionFingerprint) },
                        listModifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                    )
                }
            }
        }

        // A02: 编辑书签备注弹窗
        if (editingBookmarkPage >= 0 && !isProtectedPath) {
            AlertDialog(
                onDismissRequest = { editingBookmarkPage = -1 },
                shape = RoundedCornerShape(AppleCardRadius),
                containerColor = LiquidPalette.DialogSurface,
                titleContentColor = LiquidPalette.TextPrimary,
                title = {
                    Text(
                        text = "第 ${editingBookmarkPage + 1} 页书签备注",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    OutlinedTextField(
                        value = editingBookmarkNote,
                        onValueChange = { editingBookmarkNote = it.take(80) },
                        singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        placeholder = { Text("输入备注（留空可清空备注）", color = LiquidPalette.TextMuted, fontSize = 14.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        store.setPdfBookmarkNote(fullPath, editingBookmarkPage, editingBookmarkNote, currentVersionFingerprint)
                        editingBookmarkPage = -1
                    }) {
                        Text("保存", color = LiquidPalette.FireflyTeal, fontSize = 14.sp)
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (editingBookmarkNote.isNotBlank()) {
                            TextButton(onClick = {
                                store.setPdfBookmarkNote(fullPath, editingBookmarkPage, "", currentVersionFingerprint)
                                editingBookmarkPage = -1
                            }) {
                                Text("清空", color = LiquidPalette.DangerCoral, fontSize = 14.sp)
                            }
                        }
                        TextButton(onClick = { editingBookmarkPage = -1 }) {
                            Text("取消", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                        }
                    }
                }
            )
        }

        // C1: 精确页码跳转弹窗
        if (showJumpDialog && pageCount > 1) {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(showJumpDialog) {
                runCatching { focusRequester.requestFocus() }
            }
            val submitJump: () -> Unit = {
                when (val res = validatePdfPageJumpInput(jumpInput.text, pageCount)) {
                    is PdfJumpParseResult.Invalid -> {
                        jumpError = res.message
                    }
                    is PdfJumpParseResult.Valid -> {
                        keyboardController?.hide()
                        focusManager.clearFocus(force = true)
                        showJumpDialog = false
                        jumpError = null
                        zoom.reset()
                        jumpToPage(res.zeroBasedPage)
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showJumpDialog = false },
                shape = RoundedCornerShape(AppleCardRadius),
                containerColor = LiquidPalette.DialogSurface,
                titleContentColor = LiquidPalette.TextPrimary,
                title = {
                    Text(
                        text = "跳转到指定页",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    OutlinedTextField(
                        value = jumpInput,
                        onValueChange = { updated ->
                            jumpInput = updated
                            if (jumpError != null) jumpError = null
                        },
                        singleLine = true,
                        isError = jumpError != null,
                        shape = RoundedCornerShape(AppleInputRadius),
                        placeholder = {
                            Text(
                                text = "输入 1–$pageCount",
                                color = LiquidPalette.TextMuted,
                                fontSize = 14.sp
                            )
                        },
                        supportingText = {
                            val err = jumpError
                            Text(
                                text = err ?: "允许范围 1–$pageCount",
                                color = if (err != null) LiquidPalette.DangerCoral else LiquidPalette.TextMuted,
                                fontSize = 12.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitJump() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary,
                            unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal,
                            errorBorderColor = LiquidPalette.DangerCoral
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                },
                confirmButton = {
                    TextButton(onClick = submitJump) {
                        Text("跳转", color = LiquidPalette.FireflyTeal, fontSize = 14.sp)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showJumpDialog = false }) {
                        Text("取消", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                    }
                }
            )
        }
    }
}

@Composable
private fun PdfStatusBadge(text: String, accent: Color, dark: Boolean) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .liquidGlassSurface(
                shape = CircleShape,
                tintColor = if (dark) Color(0xCC161A22) else Color(0xE0F7F9FC)
            )
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PdfBookmarksPanelContent(
    statuses: List<PdfBookmarkStatus>,
    hasVersionMismatch: Boolean,
    currentPage: Int,
    pageCount: Int,
    isCurrentBookmarked: Boolean,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    onToggleCurrentBookmark: () -> Unit,
    onSelectBookmark: (PdfBookmarkStatus) -> Unit,
    onEditBookmarkNote: (PdfBookmarkEntry) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    listModifier: Modifier
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "PDF 书签 ${statuses.size}",
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (pageCount > 0) {
                TextButton(
                    shape = CircleShape,
                    onClick = onToggleCurrentBookmark
                ) {
                    Text(
                        text = if (isCurrentBookmarked) "移除当前页" else "收藏第 ${currentPage + 1} 页",
                        color = LiquidPalette.FireflyTeal,
                        fontSize = 14.sp,
                        maxLines = 1
                    )
                }
            }
            if (showCloseButton) {
                BarIcon(
                    icon = Icons.Rounded.Close,
                    label = "收起书签",
                    tint = LiquidPalette.TextMuted,
                    onClick = onClose
                )
            }
        }
    }
    if (hasVersionMismatch) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    shape = RoundedCornerShape(16.dp),
                    tintColor = LiquidPalette.FireflyGold.copy(alpha = 0.14f)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = "文档版本已变化，请核对旧书签页码；超出总页数的书签已禁止跳转。",
                color = LiquidPalette.TextPrimary,
                fontSize = 12.sp
            )
        }
    }
    if (statuses.isEmpty()) {
        Box(
            modifier = listModifier.padding(vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "暂无书签，阅读时可点击右上角书签图标标记重点页",
                color = LiquidPalette.TextMuted,
                fontSize = 14.sp
            )
        }
    } else {
        LazyColumn(
            modifier = listModifier,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(statuses, key = { it.entry.pageIndex }) { status ->
                val pageIdx = status.entry.pageIndex
                val isOob = status.isOutOfBounds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = RoundedCornerShape(22.dp),
                            tintColor = when {
                                isOob -> LiquidPalette.DangerCoral.copy(alpha = 0.08f)
                                pageIdx == currentPage -> LiquidPalette.FireflyTeal.copy(alpha = 0.14f)
                                else -> Color.Transparent
                            }
                        )
                        .clickable { onSelectBookmark(status) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bookmark,
                            contentDescription = null,
                            tint = if (isOob) LiquidPalette.TextMuted else LiquidPalette.FireflyGold,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = status.displayLabel,
                                color = if (isOob) LiquidPalette.TextMuted else LiquidPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            if (isOob) {
                                Text(
                                    text = "已超出当前 $pageCount 页，无法跳转",
                                    color = LiquidPalette.DangerCoral,
                                    fontSize = 11.sp
                                )
                            } else if (status.isVersionChanged) {
                                Text(
                                    text = "来自旧版本，请核对页码",
                                    color = LiquidPalette.FireflyGold,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onEditBookmarkNote(status.entry) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "编辑备注",
                                tint = LiquidPalette.TextMuted,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(
                            onClick = { onRemoveBookmark(pageIdx) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "移除书签",
                                tint = LiquidPalette.TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp, 34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun PdfCanvas(
    holder: PdfHolder,
    renderer: PdfRenderer?,
    cloudStream: CloudPdfSource?,
    pageCount: Int,
    listState: LazyListState,
    zoom: ZoomState,
    dark: Boolean,
    pageColorFilter: ColorFilter?,
    centerSinglePage: Boolean,
    dualPageMode: Boolean,
    onSingleTap: () -> Unit,
    modifier: Modifier,
) {
    val rowCount = listRowCount(pageCount, dualPageMode)
    // 视口预取：以首个可见行的第一页为锚点，向后取 8 页、向前取 1 页；双页模式按行换算。
    if (cloudStream != null && renderer == null) {
        val anchorPage by remember(listState, dualPageMode) {
            derivedStateOf {
                val base = listState.firstVisibleItemIndex * if (dualPageMode) 2 else 1
                base.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            }
        }
        // 锚点变化即取消上一批，停稳 60 ms 后才排队。先过滤越界和命中项，拿到三个许可之一
        // 后再次查缓存，减少等待期间可见页已加载造成的重复请求。此限额只针对这批预取。
        LaunchedEffect(cloudStream, anchorPage) {
            delay(60L)
            val targets = listOf(
                anchorPage + 1, anchorPage + 2, anchorPage + 3, anchorPage + 4,
                anchorPage + 5, anchorPage + 6, anchorPage + 7, anchorPage + 8,
                anchorPage - 1
            ).filter { it in 0 until cloudStream.pageCount && holder.pages.get("$it:false") == null }
            if (targets.isEmpty()) return@LaunchedEffect
            val sem = Semaphore(3)
            coroutineScope {
                targets.map { p ->
                    async {
                        sem.withPermit {
                            if (holder.pages.get("$p:false") != null) return@withPermit
                            val bmp = fetchCloudPdfPage(cloudStream, p, false)
                            if (bmp != null && !holder.closed && holder.cloudStream === cloudStream && bmp.allocationByteCount <= holder.pages.maxSize()) {
                                withContext(Dispatchers.Main) {
                                    holder.pages.put("$p:false", bmp)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }
    Box(
        modifier
            .pointerInput(zoom) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            zoom.apply(event.calculateZoom(), event.calculatePan(), size)
                            event.changes.forEach { it.consume() }
                        } else if (pressed.size == 1 && zoom.scale > 1.02f) {
                            zoom.apply(1f, event.calculatePan(), size)
                            pressed.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(zoom) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { zoom.reset() }
                )
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.dx
                translationY = zoom.dy
            },
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 72.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(rowCount) { rowIndex ->
                if (dualPageMode) {
                    val leftPage = rowIndex * 2
                    val rightPage = leftPage + 1
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        PdfPageImage(
                            holder = holder,
                            renderer = renderer,
                            cloudStream = cloudStream,
                            index = leftPage,
                            highRes = zoom.scale > 1.35f,
                            dark = dark,
                            colorFilter = pageColorFilter,
                            modifier = Modifier.weight(1f)
                        )
                        if (rightPage < pageCount) {
                            PdfPageImage(
                                holder = holder,
                                renderer = renderer,
                                cloudStream = cloudStream,
                                index = rightPage,
                                highRes = zoom.scale > 1.35f,
                                dark = dark,
                                colorFilter = pageColorFilter,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        PdfPageImage(
                            holder = holder,
                            renderer = renderer,
                            cloudStream = cloudStream,
                            index = rowIndex,
                            highRes = zoom.scale > 1.35f,
                            dark = dark,
                            colorFilter = pageColorFilter,
                            modifier = if (centerSinglePage) {
                                Modifier.widthIn(max = 860.dp).fillMaxWidth()
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageImage(
    holder: PdfHolder,
    renderer: PdfRenderer?,
    cloudStream: CloudPdfSource?,
    index: Int,
    highRes: Boolean,
    dark: Boolean,
    colorFilter: ColorFilter?,
    modifier: Modifier,
) {
    val key = "$index:$highRes"
    var bitmap by remember(holder, renderer, cloudStream, key) {
        mutableStateOf(
            if ((renderer != null && holder.renderer === renderer) || (cloudStream != null && holder.cloudStream === cloudStream)) {
                holder.pages.get(key)
            } else {
                null
            }
        )
    }
    var failed by remember(holder, renderer, cloudStream, key) { mutableStateOf(false) }
    var retryNonce by remember(holder, renderer, cloudStream, key) { mutableIntStateOf(0) }
    // 页面离屏、切换清晰度或点击重试都会改变任务生命周期。网络请求支持主动取消；
    // 本地原生绘制不能保证中途打断，因此返回后还要比较源对象身份，禁止旧图写回新文档。
    LaunchedEffect(holder, renderer, cloudStream, key, retryNonce) {
        if (bitmap != null) return@LaunchedEffect
        failed = false
        val rendered = when {
            renderer != null -> withContext(PdfDispatcher) { renderPage(holder, renderer, index, highRes) }
            cloudStream != null -> fetchCloudPdfPage(cloudStream, index, highRes)
            else -> null
        }
        val stillActive = !holder.closed && (
            (renderer != null && holder.renderer === renderer) ||
            (cloudStream != null && holder.cloudStream === cloudStream)
        )
        if (!stillActive) return@LaunchedEffect
        if (rendered == null) {
            failed = true
        } else {
            if (rendered.allocationByteCount <= holder.pages.maxSize()) {
                holder.pages.put(key, rendered)
            }
            bitmap = rendered
        }
    }
    // 缓存和可见页可能同时引用位图，离屏或淘汰时不能主动回收。
    val bmp = bitmap
    val defaultRatio = cloudStream?.aspectRatio ?: 0.707f
    val ratio = if (bmp != null && bmp.height > 0) (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.1f, 10f) else defaultRatio
    Box(
        modifier.aspectRatio(ratio).background(
            if (bmp == null) (if (dark) Color(0xFF262B33) else PagePlaceholder) else Color.White
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "第 ${index + 1} 页",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                colorFilter = colorFilter
            )
        } else if (failed) {
            Text(
                "第 ${index + 1} 页加载失败，点此重试",
                color = if (dark) DarkInk else PaperInk,
                fontSize = 12.sp,
                modifier = Modifier.clickable { retryNonce++ }.padding(12.dp)
            )
        } else {
            CircularProgressIndicator(
                color = LiquidPalette.FireflyTeal,
                strokeWidth = 2.dp,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/**
 * 单页原生绘制只在串行队列执行。openPage 成功后，即便尺寸无效、渲染抛错或提前返回，
 * finally 也要释放 Page，之后才允许打开下一页或关闭 PdfRenderer。取消异常继续向上传递。
 * 仅回收尚未交给 UI 的中间位图；已经进入缓存的图片可能仍被屏幕引用。
 */
private fun renderPage(holder: PdfHolder, renderer: PdfRenderer, index: Int, highRes: Boolean): Bitmap? {
    if (holder.closed || holder.renderer !== renderer) return null
    return try {
        if (index !in 0 until renderer.pageCount) return null
        val page = renderer.openPage(index)
        try {
            val pw = page.width
            val ph = page.height
            if (pw <= 0 || ph <= 0) return null
            val maxW = if (highRes) 2200f else 1200f
            val maxH = if (highRes) 4096f else 2400f
            val scale = minOf(maxW / pw.toFloat(), maxH / ph.toFloat())
            val targetW = (pw * scale).toInt().coerceAtLeast(1)
            val targetH = (ph * scale).toInt().coerceAtLeast(1)
            val rendered = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            try {
                rendered.eraseColor(android.graphics.Color.WHITE)
                page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                // PdfRenderer 要求 ARGB_8888 目标。白底页面渲染完再压缩，内存不足时沿用原图。
                val compact = try {
                    rendered.copy(Bitmap.Config.RGB_565, false)
                } catch (_: OutOfMemoryError) {
                    null
                }
                if (compact != null) rendered.recycle()
                compact ?: rendered
            } catch (t: Throwable) {
                rendered.recycle()
                throw t
            }
        } finally {
            runCatching { page.close() }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }
}
