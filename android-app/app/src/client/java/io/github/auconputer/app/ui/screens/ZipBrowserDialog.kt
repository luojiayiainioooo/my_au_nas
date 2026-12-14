package io.github.auconputer.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.ArchiveSecurity
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleTween
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.math.max

private data class ArchiveFileItem(
    val normPath: String,
    val name: String,
    val parentDir: String,
    val size: Long,
    val entry: ZipEntry,
    val isImage: Boolean
)

private class ParsedZipArchive(
    private val zipFile: ZipFile,
    val files: List<ArchiveFileItem>,
    val dirsByParent: Map<String, List<String>>,
    val blockedUnsafeCount: Int
) {
    private val zipLock = Any()
    private val closed = AtomicBoolean(false)

    fun extractEntryToSandbox(
        entry: ZipEntry,
        sandboxDir: File,
        maxFileBytes: Long,
        sessionRemainingBytes: AtomicLong
    ): File = synchronized(zipLock) {
        if (closed.get()) throw IllegalStateException("压缩包已关闭")
        ArchiveSecurity.extractZipEntryToSandbox(
            zipFile = zipFile,
            entry = entry,
            sandboxDir = sandboxDir,
            maxFileBytes = maxFileBytes,
            sessionRemainingBytes = sessionRemainingBytes
        )
    }

    fun streamEntryToTempFile(entry: ZipEntry, targetFile: File, maxBytes: Long): Boolean = synchronized(zipLock) {
        if (closed.get()) return false
        targetFile.parentFile?.mkdirs()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        zipFile.getInputStream(entry).use { inp ->
            FileOutputStream(targetFile).use { out ->
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) {
                        throw SecurityException("图片条目「${entry.name}」超过 ${maxBytes / (1024 * 1024)} MB 安全上限")
                    }
                    out.write(buf, 0, n)
                }
            }
        }
        total > 0L
    }

    fun closeQuietly() {
        synchronized(zipLock) {
            if (closed.compareAndSet(false, true)) {
                runCatching { zipFile.close() }
            }
        }
    }
}

private sealed interface ArchiveInnerPreview {
    data class TextDoc(val name: String, val localUri: String, val virtualPath: String) : ArchiveInnerPreview
    data class PdfDoc(val name: String, val localUri: String, val virtualPath: String) : ArchiveInnerPreview
    data class OfficeDoc(val name: String, val localUri: String, val virtualPath: String) : ArchiveInnerPreview
    data class HtmlDoc(val name: String, val localUri: String, val virtualPath: String) : ArchiveInnerPreview
    data class EpubDoc(val name: String, val localUri: String, val virtualPath: String) : ArchiveInnerPreview
}

private val ARCHIVE_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

private fun isArchiveImageName(name: String): Boolean {
    return name.substringAfterLast('.', "").lowercase() in ARCHIVE_IMAGE_EXTS
}

private fun parseZipArchiveIndex(file: File): ParsedZipArchive {
    val zip = ZipFile(file)
    try {
        val fileList = ArrayList<ArchiveFileItem>()
        val dirSetByParent = HashMap<String, LinkedHashSet<String>>()
        var totalEntries = 0
        var blockedCount = 0

        fun registerDirHierarchy(dirPath: String) {
            if (dirPath.isEmpty()) return
            val parts = dirPath.trimEnd('/').split('/')
            var parent = ""
            for (seg in parts) {
                if (seg.isBlank()) continue
                dirSetByParent.getOrPut(parent) { LinkedHashSet() }.add(seg)
                parent = "$parent$seg/"
            }
        }

        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            totalEntries++
            if (totalEntries > ArchiveSecurity.MAX_ZIP_ENTRIES) {
                throw SecurityException("压缩包条目超过 ${ArchiveSecurity.MAX_ZIP_ENTRIES} 安全上限")
            }
            val norm = ArchiveSecurity.normalizeZipEntryPath(entry.name)
            if (norm == null) {
                blockedCount++
                continue
            }
            if (entry.isDirectory || entry.name.endsWith("/") || entry.name.endsWith("\\")) {
                registerDirHierarchy("$norm/")
                continue
            }
            val slashIdx = norm.lastIndexOf('/')
            val parentDir = if (slashIdx >= 0) norm.substring(0, slashIdx + 1) else ""
            val fileName = if (slashIdx >= 0) norm.substring(slashIdx + 1) else norm
            if (parentDir.isNotEmpty()) {
                registerDirHierarchy(parentDir)
            }
            fileList.add(
                ArchiveFileItem(
                    normPath = norm,
                    name = fileName,
                    parentDir = parentDir,
                    size = entry.size.coerceAtLeast(0L),
                    entry = entry,
                    isImage = isArchiveImageName(fileName)
                )
            )
        }

        val sortedDirs = dirSetByParent.mapValues { (_, set) ->
            set.sortedWith(ArchiveSecurity::compareNatural)
        }
        return ParsedZipArchive(
            zipFile = zip,
            files = fileList,
            dirsByParent = sortedDirs,
            blockedUnsafeCount = blockedCount
        )
    } catch (t: Throwable) {
        runCatching { zip.close() }
        throw t
    }
}

private fun decodeBoundedBitmapFromZip(
    archive: ParsedZipArchive,
    item: ArchiveFileItem,
    sessionTempDir: File,
    maxDimension: Int = 2160
): ImageBitmap? {
    val tempFile = File(sessionTempDir, "comic_page_${System.nanoTime()}.img")
    return try {
        val ok = archive.streamEntryToTempFile(item.entry, tempFile, ArchiveSecurity.MAX_IMAGE_ENTRY_BYTES)
        if (!ok || !tempFile.isFile || tempFile.length() <= 0L) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tempFile.absolutePath, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sample = 1
        while (max(srcW / sample, srcH / sample) > maxDimension) {
            sample *= 2
        }
        val ext = item.name.substringAfterLast('.', "").lowercase()
        val useRgb565 = ext == "jpg" || ext == "jpeg" || ext == "bmp"
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(tempFile.absolutePath, decodeOpts)?.asImageBitmap()
    } finally {
        runCatching { tempFile.delete() }
    }
}

/**
 * 免解压 ZIP / CBZ 在线浏览器与连续漫画阅读器：
 * - 严格防 ZipSlip（路径规范化 + canonicalPath 边界）与防 ZipBomb（20,000 条目上限 + 实时流式字节校验）
 * - 自然排序目录树 + 面包屑导航 + 原生 PredictiveBackHandler
 * - 图片/漫画连续滑动翻页（HorizontalPager + 双指缩放/双击放大 + 按需安全采样防 OOM）
 * - 点击包内文档安全单文件流式解出至本会话临时目录，退出自动清理
 */
@Composable
fun ZipBrowserDialog(
    fileName: String,
    fileUrl: String,
    fullPath: String = fileUrl,
    onDownload: (() -> Unit)? = null,
    onArchiveLoaded: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { StudyWorkspaceStore.get(context) }

    val sessionTempDir = remember {
        File(context.cacheDir, "zip_session_${System.nanoTime()}").apply { mkdirs() }
    }
    val sessionRemainingBytes = remember { AtomicLong(ArchiveSecurity.MAX_SESSION_EXTRACT_BYTES) }

    var archive by remember { mutableStateOf<ParsedZipArchive?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var currentDir by remember { mutableStateOf("") }
    var comicViewerState by remember { mutableStateOf<Pair<List<ArchiveFileItem>, Int>?>(null) }
    var innerPreview by remember { mutableStateOf<ArchiveInnerPreview?>(null) }
    var extractingLabel by remember { mutableStateOf<String?>(null) }
    val latestOnArchiveLoaded by rememberUpdatedState(onArchiveLoaded)
    val notifiedArchiveKeys = remember { mutableSetOf<Pair<String, String>>() }

    DisposableEffect(Unit) {
        onDispose {
            archive?.closeQuietly()
            runCatching { sessionTempDir.deleteRecursively() }
        }
    }

    LaunchedEffect(fileUrl, fullPath) {
        archive?.closeQuietly()
        archive = null
        errorMsg = null
        downloadProgress = 0f
        currentDir = ""
        comicViewerState = null
        innerPreview = null
        try {
            val parsed = withContext(Dispatchers.IO) {
                val localFile = store.resolveCachedFile(fullPath)
                    ?: ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)
                    ?: run {
                        val fetched = OfficeDocumentCodec.fetchFileMultiThread(context, fileUrl, fileName) {
                            downloadProgress = it
                        }
                        if (fetched.isFile && fetched.length() > 0L && fullPath.startsWith("/")) {
                            store.putCacheFile(fullPath, fetched, pin = false, name = fileName)
                        } else {
                            fetched
                        }
                    }
                parseZipArchiveIndex(localFile)
            }
            archive = parsed
            // 若为 .cbz 且根目录直接包含图片，自动高亮漫画连看；或若仅含单层图片目录时停在根目录方便浏览
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            errorMsg = t.message ?: "压缩包打开失败"
        }
    }

    val hasInternalNav = innerPreview != null || comicViewerState != null || currentDir.isNotEmpty()
    PredictiveBackHandler(enabled = hasInternalNav) { progressFlow ->
        try {
            progressFlow.collect { }
            when {
                innerPreview != null -> innerPreview = null
                comicViewerState != null -> comicViewerState = null
                currentDir.isNotEmpty() -> {
                    val trimmed = currentDir.trimEnd('/')
                    val slash = trimmed.lastIndexOf('/')
                    currentDir = if (slash >= 0) trimmed.substring(0, slash + 1) else ""
                }
            }
        } catch (_: CancellationException) {
        }
    }

    val activeArchive = archive

    LaunchedEffect(activeArchive, errorMsg, fullPath, fileUrl) {
        if (errorMsg == null && activeArchive != null) {
            if (notifiedArchiveKeys.add(fullPath to fileUrl)) {
                latestOnArchiveLoaded?.invoke()
            }
        }
    }
    val subDirs = remember(activeArchive, currentDir) {
        activeArchive?.dirsByParent?.get(currentDir).orEmpty()
    }
    val dirFiles = remember(activeArchive, currentDir) {
        activeArchive?.files
            ?.filter { it.parentDir == currentDir }
            ?.sortedWith { a, b -> ArchiveSecurity.compareNatural(a.name, b.name) }
            .orEmpty()
    }
    val dirImages = remember(dirFiles) {
        dirFiles.filter { it.isImage }
    }

    fun openEntryItem(item: ArchiveFileItem) {
        val arch = activeArchive ?: return
        if (item.isImage) {
            val idx = dirImages.indexOfFirst { it.normPath == item.normPath }.coerceAtLeast(0)
            if (dirImages.isNotEmpty()) {
                comicViewerState = dirImages to idx
            }
            return
        }
        val kind = detectPreviewKind(item.name)
        if (kind !in setOf(PreviewKind.TEXT, PreviewKind.PDF, PreviewKind.OFFICE, PreviewKind.HTML, PreviewKind.EPUB)) {
            val ext = item.name.substringAfterLast('.', "").uppercase().ifBlank { "未知" }
            Toast.makeText(context, "暂不支持包内直接预览 $ext 格式，请在网盘菜单在线解压", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            extractingLabel = "正在安全提取：${item.name}"
            runCatching {
                withContext(Dispatchers.IO) {
                    arch.extractEntryToSandbox(
                        entry = item.entry,
                        sandboxDir = sessionTempDir,
                        maxFileBytes = ArchiveSecurity.MAX_EXTRACT_FILE_BYTES,
                        sessionRemainingBytes = sessionRemainingBytes
                    )
                }
            }.onSuccess { extractedFile ->
                extractingLabel = null
                val uriStr = Uri.fromFile(extractedFile).toString()
                val virtualPath = "zip://${fullPath}!/${item.normPath}"
                innerPreview = when (kind) {
                    PreviewKind.TEXT -> ArchiveInnerPreview.TextDoc(item.name, uriStr, virtualPath)
                    PreviewKind.PDF -> ArchiveInnerPreview.PdfDoc(item.name, uriStr, virtualPath)
                    PreviewKind.OFFICE -> ArchiveInnerPreview.OfficeDoc(item.name, uriStr, virtualPath)
                    PreviewKind.HTML -> ArchiveInnerPreview.HtmlDoc(item.name, uriStr, virtualPath)
                    PreviewKind.EPUB -> ArchiveInnerPreview.EpubDoc(item.name, uriStr, virtualPath)
                    else -> null
                }
            }.onFailure { err ->
                extractingLabel = null
                Toast.makeText(context, err.message ?: "包内文件提取失败", Toast.LENGTH_LONG).show()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(modifier = Modifier.fillMaxSize(), color = LiquidPalette.DeepSpace) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LiquidPalette.DeepSpace)
                    .navigationBarsPadding()
            ) {
                // 顶栏
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LiquidPalette.MidnightNavy)
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                if (currentDir.isNotEmpty()) {
                                    val trimmed = currentDir.trimEnd('/')
                                    val slash = trimmed.lastIndexOf('/')
                                    currentDir = if (slash >= 0) trimmed.substring(0, slash + 1) else ""
                                } else {
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = if (currentDir.isNotEmpty()) Icons.AutoMirrored.Rounded.ArrowBack else Icons.Rounded.Close,
                                contentDescription = if (currentDir.isNotEmpty()) "返回上级" else "关闭",
                                tint = LiquidPalette.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = fileName,
                                color = LiquidPalette.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (activeArchive != null) {
                                    "共 ${activeArchive.files.size} 个文件 · 当前 ${subDirs.size} 目录 / ${dirFiles.size} 项"
                                } else {
                                    "免解压安全浏览器"
                                },
                                color = LiquidPalette.TextMuted,
                                fontSize = 12.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (dirImages.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(LiquidPalette.FireflyTeal.copy(alpha = 0.16f))
                                    .clickable { comicViewerState = dirImages to 0 }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Collections,
                                    contentDescription = null,
                                    tint = LiquidPalette.FireflyTeal,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "连看 (${dirImages.size})",
                                    color = LiquidPalette.FireflyTeal,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                            }
                        }

                        if (onDownload != null) {
                            IconButton(onClick = onDownload, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Download, contentDescription = "下载", tint = LiquidPalette.TextPrimary, modifier = Modifier.size(19.dp))
                            }
                        }
                        if (currentDir.isNotEmpty()) {
                            IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextPrimary, modifier = Modifier.size(19.dp))
                            }
                        }
                    }

                    // 面包屑导航栏
                    if (activeArchive != null) {
                        val crumbs = remember(currentDir) {
                            if (currentDir.isEmpty()) emptyList()
                            else currentDir.trimEnd('/').split('/').filter { it.isNotBlank() }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (currentDir.isEmpty()) LiquidPalette.FireflyTeal.copy(alpha = 0.16f)
                                        else LiquidPalette.SecondarySurface
                                    )
                                    .clickable { currentDir = "" }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Home,
                                    contentDescription = null,
                                    tint = if (currentDir.isEmpty()) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "根目录",
                                    color = if (currentDir.isEmpty()) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            crumbs.forEachIndexed { idx, seg ->
                                Icon(
                                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = LiquidPalette.TextMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                                val targetPath = crumbs.take(idx + 1).joinToString("/") + "/"
                                val isLast = idx == crumbs.lastIndex
                                Text(
                                    text = seg,
                                    color = if (isLast) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(
                                            if (isLast) LiquidPalette.FireflyTeal.copy(alpha = 0.14f)
                                            else LiquidPalette.SecondarySurface
                                        )
                                        .clickable { currentDir = targetPath }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    IosHairlineDivider(startIndent = 0.dp)
                }

                // ZipSlip 异常路径忽略提醒
                if (activeArchive != null && activeArchive.blockedUnsafeCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(LiquidPalette.SystemOrange.copy(alpha = 0.16f))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = LiquidPalette.SystemOrange, modifier = Modifier.size(15.dp))
                        Text(
                            text = "已安全拦截并忽略 ${activeArchive.blockedUnsafeCount} 个异常路径条目",
                            color = LiquidPalette.TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }

                // 内容列表
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when {
                        errorMsg != null -> Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("无法打开压缩包", color = LiquidPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(errorMsg.orEmpty(), color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                        }

                        activeArchive == null -> Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = if (downloadProgress in 0.01f..0.99f) "缓存拉取中 ${(downloadProgress * 100).toInt()}%" else "正在索引压缩包...",
                                color = LiquidPalette.TextSecondary,
                                fontSize = 13.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }

                        subDirs.isEmpty() && dirFiles.isEmpty() -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("此目录为空", color = LiquidPalette.TextMuted, fontSize = 14.sp)
                        }

                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(subDirs, key = { "dir_$it" }) { dirName ->
                                LiquidGlassCard(
                                    cornerRadius = 22.dp,
                                    contentPadding = 12.dp,
                                    modifier = Modifier.clickable {
                                        currentDir = "$currentDir$dirName/"
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Folder,
                                            contentDescription = null,
                                            tint = LiquidPalette.FireflyGold,
                                            modifier = Modifier.size(26.dp)
                                        )
                                        Text(
                                            text = dirName,
                                            color = LiquidPalette.TextPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = LiquidPalette.TextMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            items(dirFiles, key = { "file_${it.normPath}" }) { item ->
                                val kind = detectPreviewKind(item.name)
                                val (icon, iconTint) = when {
                                    item.isImage -> Icons.Rounded.Image to LiquidPalette.FireflyTeal
                                    kind == PreviewKind.PDF -> Icons.Rounded.PictureAsPdf to Color(0xFFFF6B6B)
                                    kind == PreviewKind.EPUB -> Icons.Rounded.Book to LiquidPalette.SkyCyan
                                    kind == PreviewKind.HTML -> Icons.Rounded.Public to LiquidPalette.SystemGreen
                                    kind == PreviewKind.ARCHIVE -> Icons.Rounded.FolderZip to LiquidPalette.SoftViolet
                                    else -> Icons.Rounded.Description to LiquidPalette.TextSecondary
                                }
                                LiquidGlassCard(
                                    cornerRadius = 22.dp,
                                    contentPadding = 12.dp,
                                    modifier = Modifier.clickable { openEntryItem(item) }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = iconTint,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.name,
                                                color = LiquidPalette.TextPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = ArchiveSecurity.formatBytes(item.size),
                                                color = LiquidPalette.TextMuted,
                                                fontSize = 12.sp,
                                                style = TextStyle(fontFeatureSettings = "tnum")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (extractingLabel != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            LiquidGlassCard(cornerRadius = 24.dp, contentPadding = 18.dp) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = LiquidPalette.FireflyTeal,
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp
                                    )
                                    Text(extractingLabel.orEmpty(), color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 沉浸式漫画/图片连续翻页阅读器
        val comic = comicViewerState
        if (comic != null && activeArchive != null) {
            ArchiveComicPager(
                archive = activeArchive,
                sessionTempDir = sessionTempDir,
                images = comic.first,
                initialIndex = comic.second,
                onClose = { comicViewerState = null }
            )
        }

        // 包内单文件安全内置阅读器
        when (val pv = innerPreview) {
            is ArchiveInnerPreview.TextDoc -> TextPreviewDialog(
                fileName = pv.name,
                fileUrl = pv.localUri,
                fullPath = pv.virtualPath,
                onSaveToNas = null,
                onDismiss = { innerPreview = null }
            )
            is ArchiveInnerPreview.PdfDoc -> PdfPreviewDialog(
                fileName = pv.name,
                fileUrl = pv.localUri,
                fullPath = pv.virtualPath,
                onDownload = {
                    Toast.makeText(context, "请通过外层压缩包菜单下载", Toast.LENGTH_SHORT).show()
                },
                onOpenExternal = {
                    Toast.makeText(context, "已启用全内置安全阅读", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { innerPreview = null }
            )
            is ArchiveInnerPreview.OfficeDoc -> OfficePreviewDialog(
                fileName = pv.name,
                fileUrl = pv.localUri,
                onDownload = {
                    Toast.makeText(context, "请通过外层压缩包菜单下载", Toast.LENGTH_SHORT).show()
                },
                onOpenExternal = {
                    Toast.makeText(context, "已启用全内置安全阅读", Toast.LENGTH_SHORT).show()
                },
                onSaveToNas = null,
                onDismiss = { innerPreview = null }
            )
            is ArchiveInnerPreview.HtmlDoc -> HtmlReaderDialog(
                fileName = pv.name,
                fileUrl = pv.localUri,
                fullPath = pv.virtualPath,
                onDownload = null,
                onDismiss = { innerPreview = null }
            )
            is ArchiveInnerPreview.EpubDoc -> EpubReaderDialog(
                fileName = pv.name,
                fileUrl = pv.localUri,
                fullPath = pv.virtualPath,
                onDownload = null,
                onDismiss = { innerPreview = null }
            )
            null -> {}
        }
    }
}

@Composable
private fun ArchiveComicPager(
    archive: ParsedZipArchive,
    sessionTempDir: File,
    images: List<ArchiveFileItem>,
    initialIndex: Int,
    onClose: () -> Unit
) {
    if (images.isEmpty()) return
    val safeStart = initialIndex.coerceIn(0, images.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeStart, pageCount = { images.size })
    var hudVisible by remember { mutableStateOf(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF080A10))
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = images[page]
            var bitmap by remember(item.normPath) { mutableStateOf<ImageBitmap?>(null) }
            var loadErr by remember(item.normPath) { mutableStateOf<String?>(null) }
            var scale by remember(page) { mutableFloatStateOf(1f) }
            var offset by remember(page) { mutableStateOf(Offset.Zero) }

            LaunchedEffect(item.normPath) {
                loadErr = null
                try {
                    val decoded = withContext(Dispatchers.IO) {
                        decodeBoundedBitmapFromZip(archive, item, sessionTempDir)
                    }
                    if (decoded != null) bitmap = decoded
                    else loadErr = "无法解码该图片"
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    loadErr = t.message ?: "图片加载失败"
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(page) {
                        detectTapGestures(
                            onTap = { hudVisible = !hudVisible },
                            onDoubleTap = {
                                if (scale > 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.3f
                                }
                            }
                        )
                    }
                    .pointerInput(page) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val pointerCount = event.changes.count { it.pressed }
                                if (pointerCount >= 2 || scale > 1.02f) {
                                    val zoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                    if (nextScale != scale || scale > 1.02f) {
                                        scale = nextScale
                                        offset = if (nextScale > 1.02f) offset + pan else Offset.Zero
                                        event.changes.forEach { ch ->
                                            if (ch.pressed) ch.consume()
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = bitmap
                when {
                    loadErr != null -> Text(loadErr.orEmpty(), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                    bmp == null -> CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                    else -> Image(
                        bitmap = bmp,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn(appleTween(180)),
            exit = fadeOut(appleTween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.56f))
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "退出连看", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = images[pagerState.currentPage.coerceIn(0, images.lastIndex)].name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${pagerState.currentPage + 1} / ${images.size}",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }
    }
}
