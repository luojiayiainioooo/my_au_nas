package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.CacheFreshness
import io.github.auconputer.app.data.ExcelSheet
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.ParsedOfficeDoc
import io.github.auconputer.app.data.PptSlide
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import java.io.File

private data class OfficeLoadOutcome(
    val doc: ParsedOfficeDoc,
    val sourceFile: File?,
    val usedStaleFallback: Boolean,
)

@Composable
fun OfficePreviewDialog(
    fileName: String,
    fileUrl: String,
    onDownload: () -> Unit,
    onOpenExternal: () -> Unit,
    onSaveToNas: (suspend (File, Boolean) -> Result<String>)? = null,
    onDismiss: () -> Unit,
    fullPath: String = "",
    remoteSize: Long = -1L,
    remoteModified: String = "",
    onDocumentLoaded: (() -> Unit)? = null,
    embedded: Boolean = false,
    onRequestFullScreen: (() -> Unit)? = null,
    onOpenSplitView: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(ctx) { StudyWorkspaceStore.get(ctx) }
    val readOnly = onSaveToNas == null || fileName.substringAfterLast('.').lowercase() !in setOf("docx", "xlsx", "pptx", "csv")
    val canEdit = !readOnly
    val isLocalFileUrl = remember(fileUrl) { fileUrl.trim().startsWith("file://", ignoreCase = true) }

    val fmt = remember(fileName) {
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "doc", "docx" -> "DOCX"
            "xls", "xlsx" -> "XLSX"
            "csv" -> "CSV"
            "ppt", "pptx" -> "PPTX"
            else -> "FILE"
        }
    }

    var dark by remember { mutableStateOf(!LiquidPalette.IsLightTheme) }
    var reloadNonce by remember(fileUrl, fullPath) { mutableIntStateOf(0) }
    var doc by remember(fileUrl, fullPath) { mutableStateOf<ParsedOfficeDoc?>(null) }
    var sourceFile by remember(fileUrl, fullPath) { mutableStateOf<File?>(null) }
    var progress by remember(fileUrl, fullPath) { mutableFloatStateOf(0f) }
    var error by remember(fileUrl, fullPath) { mutableStateOf<String?>(null) }
    var staleCacheNotice by remember(fileUrl, fullPath) { mutableStateOf<String?>(null) }
    var staleSource by remember(fileUrl, fullPath) { mutableStateOf(false) }
    var loadedCallbackDispatched by remember(fileUrl, fullPath) { mutableStateOf(false) }

    var canvasScale by remember(fileUrl, fullPath) { mutableFloatStateOf(1f) }
    var panX by remember(fileUrl, fullPath) { mutableFloatStateOf(0f) }
    var panY by remember(fileUrl, fullPath) { mutableFloatStateOf(0f) }
    var fontSp by remember { mutableFloatStateOf(15f) }
    var editing by remember(fileUrl, fullPath) { mutableStateOf(false) }
    var wordText by remember(fileUrl, fullPath) { mutableStateOf("") }
    var sheets by remember(fileUrl, fullPath) { mutableStateOf<List<ExcelSheet>>(emptyList()) }
    var slides by remember(fileUrl, fullPath) { mutableStateOf<List<PptSlide>>(emptyList()) }
    var dirty by remember(fileUrl, fullPath) { mutableStateOf(false) }
    var saving by remember(fileUrl, fullPath) { mutableStateOf(false) }
    var tab by remember(fileUrl, fullPath) { mutableIntStateOf(0) }
    var cellEdit by remember(fileUrl, fullPath) { mutableStateOf<Pair<Int, Int>?>(null) }
    var cellText by remember(fileUrl, fullPath) { mutableStateOf("") }

    val isEditing = canEdit && editing
    val currentOnDocumentLoaded by rememberUpdatedState(onDocumentLoaded)

    LaunchedEffect(readOnly) {
        if (readOnly) {
            editing = false
            cellEdit = null
        }
    }

    LaunchedEffect(staleCacheNotice) {
        if (staleCacheNotice != null) {
            delay(6000L)
            staleCacheNotice = null
        }
    }

    DisposableEffect(fileUrl, fullPath) {
        onDispose {
            val s = sourceFile
            if (s != null && (s.name.startsWith("office_src_") || s.name.startsWith("ephemeral_preview_"))) {
                runCatching { s.delete() }
            }
        }
    }

    // Paper-White / Eye-Care palette
    val bg = if (dark) Color(0xFF181A1F) else Color(0xFFFFFFFF)
    val fg = if (dark) Color(0xFFE5E7EB) else Color(0xFF111827)
    val sec = if (dark) Color(0xFF9CA3AF) else Color(0xFF4B5563)
    val grid = if (dark) Color(0xFF333842) else Color(0xFFD1D5DB)
    val headCell = if (dark) Color(0xFF232730) else Color(0xFFF3F4F6)
    val topBar = if (dark) Color(0xFF111318) else Color(0xFFF8FAFC)

    LaunchedEffect(fileUrl, fullPath, reloadNonce) {
        error = null
        doc = null
        progress = 0f
        staleCacheNotice = null
        editing = false
        dirty = false
        cellEdit = null
        try {
            val outcome = withContext(Dispatchers.IO) {
                val canUseStoreCache = fullPath.isNotBlank() && !isLocalFileUrl && !store.isPathProtected(fullPath)
                val inspect = if (canUseStoreCache && reloadNonce == 0) {
                    store.inspectCachedFile(
                        fullPath = fullPath,
                        remoteSize = remoteSize.takeIf { it >= 0L },
                        remoteModified = remoteModified.takeIf { it.isNotBlank() },
                    )
                } else {
                    null
                }

                if (reloadNonce == 0 && inspect?.freshness == CacheFreshness.FRESH && inspect.file != null) {
                    val freshDoc = runCatching {
                        OfficeDocumentCodec.parseOfficeFile(inspect.file, fileName)
                    }.getOrNull()
                    if (freshDoc != null) {
                        progress = 1f
                        return@withContext OfficeLoadOutcome(
                            doc = freshDoc,
                            sourceFile = inspect.file,
                            usedStaleFallback = false,
                        )
                    }
                }

                if (!isLocalFileUrl && (reloadNonce > 0 || inspect?.freshness == CacheFreshness.STALE)) {
                    val safeDocName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val keyHash = fileUrl.substringBefore('?').hashCode().toUInt().toString(16)
                    runCatching {
                        File(File(ctx.cacheDir, "doc_cache"), "${keyHash}_$safeDocName").delete()
                    }
                }

                try {
                    val protectedPath = fullPath.isNotBlank() && store.isPathProtected(fullPath)
                    val (parsedDoc, parsedFile) = OfficeDocumentCodec.parseOfficeFromRemoteUrl(
                        context = ctx,
                        fileUrl = fileUrl,
                        fileName = fileName,
                        bypassCache = reloadNonce > 0 || inspect?.freshness == CacheFreshness.STALE || protectedPath,
                        ephemeral = protectedPath,
                    ) { progress = it }
                    val cachedOrLocalFile = if (
                        canUseStoreCache &&
                        parsedFile != null &&
                        parsedFile.isFile &&
                        parsedFile.length() > 0L
                    ) {
                        runCatching {
                            store.putCacheFile(
                                fullPath = fullPath,
                                sourceFile = parsedFile,
                                pin = store.isPinned(fullPath),
                                name = fileName,
                                remoteSize = remoteSize,
                                remoteModified = remoteModified,
                            )
                        }.getOrElse { parsedFile }
                    } else {
                        parsedFile
                    }
                    OfficeLoadOutcome(
                        doc = parsedDoc,
                        sourceFile = cachedOrLocalFile,
                        usedStaleFallback = false,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (remoteErr: Throwable) {
                    val fallbackFile = inspect?.file?.takeIf { it.isFile && it.length() > 0L }
                        ?: if (canUseStoreCache) store.resolveCachedFile(fullPath) else null
                    if (fallbackFile != null && fallbackFile.isFile && fallbackFile.length() > 0L) {
                        val fallbackDoc = OfficeDocumentCodec.parseOfficeFile(fallbackFile, fileName)
                        progress = 1f
                        OfficeLoadOutcome(
                            doc = fallbackDoc,
                            sourceFile = fallbackFile,
                            usedStaleFallback = true,
                        )
                    } else {
                        throw remoteErr
                    }
                }
            }

            staleSource = outcome.usedStaleFallback
            doc = outcome.doc
            sourceFile = outcome.sourceFile
            when (val loaded = outcome.doc) {
                is ParsedOfficeDoc.Word -> wordText = loaded.paragraphs.joinToString("\n\n")
                is ParsedOfficeDoc.Excel -> sheets = loaded.sheets
                is ParsedOfficeDoc.Ppt -> slides = loaded.slides
            }
            tab = 0
            if (outcome.usedStaleFallback) {
                staleCacheNotice = "获取新版失败，当前显示本地旧版"
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            error = t.message ?: "解析失败"
        }
    }

    LaunchedEffect(fullPath, fileUrl, doc, error) {
        if (!loadedCallbackDispatched && doc != null && error == null) {
            loadedCallbackDispatched = true
            currentOnDocumentLoaded?.invoke()
        }
    }

    fun setCell(r: Int, c: Int, v: String) {
        if (readOnly) return
        val sh = sheets.getOrNull(tab) ?: return
        if (r !in sh.rows.indices) return
        val rows = sh.rows.toMutableList()
        val row = rows[r].toMutableList()
        if (c !in row.indices) return
        row[c] = v
        rows[r] = row
        sheets = sheets.toMutableList().also { it[tab] = sh.copy(rows = rows) }
        dirty = true
    }

    fun resetCanvas() {
        canvasScale = 1f; panX = 0f; panY = 0f
    }

    val chooseSave = rememberSaveChoice(fileName,
        !isLocalFileUrl && !staleSource && remoteModified.isNotBlank(), office = true)
    val closeOffice = rememberEditorClose(dirty, saving, onDismiss)
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val landscape = cfg.screenWidthDp > cfg.screenHeightDp && cfg.screenWidthDp >= 840
    var dualPreference by remember(fullPath) { mutableStateOf<Boolean?>(null) }
    val wordColumns = landscape && (dualPreference ?: true)

    Box(Modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(Modifier.fillMaxSize()) {
                if (embedded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(topBar)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(LiquidPalette.FireflyTeal)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(fmt, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = fileName,
                            color = fg,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (readOnly) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(headCell)
                                    .border(1.dp, grid, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = "只读预览",
                                    color = sec,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (onRequestFullScreen != null) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
                                    .border(1.dp, LiquidPalette.FireflyTeal.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .clickable { onRequestFullScreen() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Fullscreen,
                                    contentDescription = "全屏预览",
                                    tint = LiquidPalette.FireflyTeal,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "全屏预览",
                                    color = LiquidPalette.FireflyTeal,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = grid.copy(alpha = 0.6f))
                }

                // ---- Viewport: pinch scales canvas only, font size untouched ----
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .let { if (embedded) it else it.statusBarsPadding() },
                ) {
                    Column(Modifier.fillMaxSize()) {
                        staleCacheNotice?.let { notice ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (dark) Color(0xFF2B2418) else Color(0xFFFFF7E6))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = Color(0xFFFF9F0A),
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = notice,
                                    color = fg,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭提示",
                                    tint = sec,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { staleCacheNotice = null },
                                )
                            }
                        }

                        BoxWithConstraints(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .graphicsLayer(
                                    scaleX = canvasScale,
                                    scaleY = canvasScale,
                                    translationX = panX,
                                    translationY = panY,
                                )
                                .pointerInput(Unit) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        canvasScale = (canvasScale * zoom).coerceIn(1f, 4f)
                                        if (canvasScale > 1.02f) {
                                            panX += pan.x; panY += pan.y
                                        } else {
                                            panX = 0f; panY = 0f
                                        }
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(onDoubleTap = { resetCanvas() })
                                },
                        ) {
                            val isWide = maxWidth >= 680.dp

                            when {
                                error != null -> Column(
                                    Modifier.fillMaxSize().padding(24.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("打开失败", color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(8.dp))
                                    Text(error ?: "", color = sec, fontSize = 13.sp)
                                }

                                doc == null -> Column(
                                    Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                                    Spacer(Modifier.height(10.dp))
                                    Text("${(progress * 100).toInt()}%", color = sec, fontSize = 13.sp)
                                }

                                fmt == "DOCX" -> if (isEditing) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.TopCenter,
                                    ) {
                                        OutlinedTextField(
                                            value = wordText,
                                            onValueChange = { if (!saving) { wordText = it; dirty = true } },
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth()
                                                .let { if (isWide) it.widthIn(max = 860.dp) else it }
                                                .padding(if (isWide) 16.dp else 8.dp),
                                            colors = paperFieldColors(fg, grid),
                                            textStyle = TextStyle(
                                                color = fg,
                                                fontSize = fontSp.sp,
                                                lineHeight = (fontSp * 1.5f).sp,
                                            ),
                                        )
                                    }
                                } else {
                        WordReadingPane(wordText, fontSp, fg, wordColumns && isWide)
                                }

                                fmt == "PPTX" -> LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        horizontal = if (isWide) 24.dp else 10.dp,
                                        vertical = 12.dp,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    itemsIndexed(slides) { i, sl ->
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .let { if (isWide) it.widthIn(max = 860.dp) else it }
                                                .border(1.dp, grid, RoundedCornerShape(10.dp))
                                                .background(headCell, RoundedCornerShape(10.dp))
                                                .padding(if (isWide) 16.dp else 12.dp),
                                        ) {
                                            Text(
                                                text = "SLIDE ${i + 1}",
                                                color = sec,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            if (isEditing) {
                                                OutlinedTextField(
                                                    value = sl.lines.joinToString("\n"),
                                                    enabled = !saving,
                                                    onValueChange = { v ->
                                                        slides = slides.toMutableList().also {
                                                            it[i] = it[i].copy(lines = v.split("\n"))
                                                        }
                                                        dirty = true
                                                    },
                                                    modifier = Modifier.fillMaxWidth(),
                                                    colors = paperFieldColors(fg, grid),
                                                    textStyle = TextStyle(color = fg, fontSize = fontSp.sp),
                                                )
                                            } else {
                                                SelectionContainer {
                                                    Text(
                                                        text = sl.lines.joinToString("\n").ifBlank { "本页无文本内容" },
                                                        color = if (sl.lines.any { it.isNotBlank() }) fg else sec,
                                                        fontSize = fontSp.sp,
                                                        lineHeight = (fontSp * 1.5f).sp,
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    val sh = sheets.getOrNull(tab)
                                    val hScroll = rememberScrollState()
                                    val cellWidth = if (isWide) 136.dp else 120.dp
                                    Column(
                                        Modifier
                                            .fillMaxSize()
                                            .padding(if (isWide) 12.dp else 8.dp),
                                    ) {
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            sheets.forEachIndexed { i, s ->
                                                Box(
                                                    Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(if (i == tab) LiquidPalette.FireflyTeal else headCell)
                                                        .clickable { tab = i }
                                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                                ) {
                                                    Text(
                                                        text = s.name,
                                                        color = if (i == tab) Color.White else fg,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                                            val rowList = sh?.rows ?: emptyList()
                                            itemsIndexed(rowList) { r, row ->
                                                Row(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .horizontalScroll(hScroll),
                                                ) {
                                                    row.forEachIndexed { c, v ->
                                                        val cellModifier = Modifier
                                                            .width(cellWidth)
                                                            .height(34.dp)
                                                            .border(1.dp, grid)
                                                            .background(if (r == 0) headCell else bg)
                                                            .let { mod ->
                                                                if (isEditing && !saving) {
                                                                    mod.clickable { cellEdit = r to c; cellText = v }
                                                                } else {
                                                                    mod
                                                                }
                                                            }
                                                        Box(
                                                            modifier = cellModifier,
                                                            contentAlignment = Alignment.CenterStart,
                                                        ) {
                                                            Text(
                                                                v,
                                                                color = fg,
                                                                fontSize = 13.sp,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.padding(horizontal = 6.dp),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            if (isEditing && !saving && sh != null) {
                                                item {
                                                    Spacer(Modifier.height(8.dp))
                                                    TextButton(onClick = {
                                                        val cols = sh.rows.firstOrNull()?.size ?: 3
                                                        val rows = sh.rows + listOf(List(cols) { "" })
                                                        sheets = sheets.toMutableList().also {
                                                            it[tab] = sh.copy(rows = rows)
                                                        }
                                                        dirty = true
                                                    }) {
                                                        Icon(
                                                            Icons.Rounded.Add,
                                                            null,
                                                            tint = LiquidPalette.FireflyTeal,
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("新增一行", color = LiquidPalette.FireflyTeal, fontSize = 13.sp)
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

                // ---- 底部 iOS 26 悬浮液态玻璃胶囊工具栏 ----
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (dark) Color(0xFF07080B) else Color(0xFFF3F5F8))
                        .let { if (embedded) it else it.navigationBarsPadding() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    val barFg = if (dark) Color.White else Color(0xFF111114)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(if (dark) Color(0xD914161A) else Color(0xEBFFFFFF))
                            .border(0.75.dp, if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f), CircleShape)
                            .height(46.dp)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                if (fmt == "DOCX" && landscape && !isEditing) {
                    TextButton(onClick = { dualPreference = !wordColumns }) {
                        Text(if (wordColumns) "改为单栏" else "改为双栏", color = barFg)
                    }
                }
                if (!embedded && onOpenSplitView != null && cfg.screenWidthDp >= 840) {
                    TextButton(enabled = !saving, onClick = onOpenSplitView) {
                        Text("对照", color = LiquidPalette.FireflyTeal)
                    }
                }
                if (canEdit && doc != null) {
                    TextButton(enabled = !saving, onClick = { editing = !editing; resetCanvas() }) {
                        Text(if (isEditing) "完成" else "编辑", color = barFg)
                    }
                }
                    if (canEdit && dirty && onSaveToNas != null) {
                        TextButton(enabled = !saving, onClick = {

                            val save = onSaveToNas
                            scope.launch {
                                val overwrite = chooseSave() ?: return@launch
                                saving = true
                                val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                                val out = File(ctx.cacheDir, "preview_${System.currentTimeMillis()}_$safeName")
                                try {
                                    withContext(Dispatchers.IO) {
                                        val src = sourceFile?.takeIf { it.isFile } ?: if (fmt == "CSV") {
                                            File(ctx.cacheDir, fileName)
                                        } else {
                                            val protectedPath = fullPath.isNotBlank() && store.isPathProtected(fullPath)
                                            OfficeDocumentCodec.fetchFileMultiThread(
                                                context = ctx,
                                                fileUrl = fileUrl,
                                                fileName = fileName,
                                                bypassCache = true,
                                                ephemeral = protectedPath
                                            ).also {
                                                sourceFile = it
                                            }
                                        }
                                        when (fmt) {
                                            "DOCX" -> OfficeDocumentCodec.saveWordDocx(src, out, wordText.split("\n\n"))
                                            "XLSX", "CSV" -> OfficeDocumentCodec.saveExcelFile(src, out, sheets, fmt == "CSV")
                                            "PPTX" -> OfficeDocumentCodec.savePptxFile(src, out, slides)
                                        }
                                    }
                                    val r = save(out, overwrite)
                                    if (r.isSuccess) {
                                        if (!overwrite) {
                                            dirty = false
                                            editing = false
                                            Toast.makeText(ctx, "已另存为 " + r.getOrThrow(), Toast.LENGTH_LONG).show()
                                            onDismiss()
                                            return@launch
                                        }
                                        val updatedLocalFile = withContext(Dispatchers.IO) {
                                            val oldSource = sourceFile
                                            val persisted = if (fullPath.isNotBlank() && !store.isPathProtected(fullPath)) {
                                                store.putCacheFile(
                                                    fullPath = fullPath,
                                                    sourceFile = out,
                                                    pin = store.isPinned(fullPath),
                                                    name = fileName,
                                                    remoteSize = out.length(),
                                                    remoteModified = "",
                                                )
                                            } else {
                                                val localCopy = File(
                                                    ctx.cacheDir,
                                                    "office_src_${System.currentTimeMillis()}_$safeName",
                                                )
                                                out.copyTo(localCopy, overwrite = true)
                                                localCopy
                                            }
                                            if (oldSource != null &&
                                                oldSource.absolutePath != persisted.absolutePath &&
                                                oldSource.name.startsWith("office_src_")
                                            ) {
                                                runCatching { oldSource.delete() }
                                            }
                                            if (!isLocalFileUrl) {
                                                val keyHash = fileUrl.substringBefore('?').hashCode().toUInt().toString(16)
                                                runCatching {
                                                    File(File(ctx.cacheDir, "doc_cache"), "${keyHash}_$safeName").delete()
                                                }
                                            }
                                            persisted
                                        }
                                        sourceFile = updatedLocalFile
                                        dirty = false
                                        Toast.makeText(ctx, "已保存回 NAS", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(
                                            ctx,
                                            "保存失败: ${r.exceptionOrNull()?.message ?: "未知错误"}",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    Toast.makeText(ctx, "保存失败: ${t.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                                } finally {
                                    runCatching { out.delete() }
                                    saving = false
                                }
                            }
                        }) { Text("保存", color = LiquidPalette.FireflyTeal) }
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(LiquidPalette.FireflyTeal)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(fmt, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        fileName,
                        color = barFg,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                    if (readOnly && !embedded) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (dark) Color(0xFF262A33) else Color(0x14111114))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("只读预览", color = if (dark) Color(0xFFD1D5DB) else Color(0xFF4B5563), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    BarIcon(if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, barFg) {
                        dark = !dark
                    }
                    BarIcon(Icons.Rounded.FitScreen, barFg) { resetCanvas() }
                    BarIcon(Icons.Rounded.TextDecrease, barFg) { fontSp = (fontSp - 1f).coerceAtLeast(10f) }
                    BarIcon(Icons.Rounded.TextIncrease, barFg) { fontSp = (fontSp + 1f).coerceAtMost(30f) }
                    if (!isLocalFileUrl) {
                        BarIcon(Icons.Rounded.Refresh, barFg) {
                            if (!saving && !dirty) {
                                reloadNonce += 1
                            }
                        }
                    }

                    BarIcon(Icons.AutoMirrored.Rounded.OpenInNew, barFg) { onOpenExternal() }
                    BarIcon(Icons.Rounded.Download, barFg) { onDownload() }
                    BarIcon(Icons.Rounded.Close, barFg) { closeOffice() }
                    }
                }
            }
        }

        // ---- Cell edit dialog ----
        if (canEdit) {
            cellEdit?.let { (r, c) ->
                AlertDialog(
                    onDismissRequest = { cellEdit = null },
                    containerColor = bg,
                    titleContentColor = fg,
                    textContentColor = fg,
                    title = { Text("编辑单元格 (${r + 1},${c + 1})", fontSize = 14.sp) },
                    text = {
                        OutlinedTextField(
                            value = cellText,
                            onValueChange = { cellText = it },
                            singleLine = true,
                            colors = paperFieldColors(fg, grid),
                            textStyle = TextStyle(color = fg, fontSize = 14.sp),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { setCell(r, c, cellText); cellEdit = null }) {
                            Text("确定", color = LiquidPalette.FireflyTeal)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { cellEdit = null }) { Text("取消", color = sec) }
                    },
                )
            }
        }
    }
}

@Composable
private fun BarIcon(icon: ImageVector, tint: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(30.dp, 36.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun paperFieldColors(fg: Color, grid: Color) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = fg,
    unfocusedTextColor = fg,
    cursorColor = LiquidPalette.FireflyTeal,
    focusedBorderColor = LiquidPalette.FireflyTeal,
    unfocusedBorderColor = grid,
)

@Composable
private fun WordReadingPane(raw: String, fontSp: Float, fg: Color, dual: Boolean) {
    val contentKey = raw
    val style = TextStyle(color = fg, fontSize = fontSp.sp, lineHeight = (fontSp * 1.5f).sp)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 2)
    val density = androidx.compose.ui.platform.LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = if (dual) 24.dp else 14.dp)) {
        val gap = 32.dp
        val width = with(density) { ((maxWidth - gap) / 2).roundToPx().coerceAtLeast(1) }
        val height = with(density) { (maxHeight - 32.dp).roundToPx().coerceAtLeast(1) }
        // 用实际字形测量每栏能容纳的内容，按左栏、右栏、下一组的顺序排版。
        val spreads by produceState<List<String>?>(null, contentKey, style, width, height, dual, density) {
            val content = raw.ifBlank { "文档暂无文本内容" }
            value = withContext(Dispatchers.Default) {
            if (!dual) listOf(content) else buildList {
                var start = 0
                while (start < content.length) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    var end = (start + 12000).coerceAtMost(content.length)
                    if (end < content.length && content[end - 1].isHighSurrogate()) end--
                    val part = content.substring(start, end)
                    val layout = measurer.measure(part, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = width))
                    val count = layout.getLineForVerticalPosition(height.toFloat()).coerceAtLeast(1)
                    val lines = if (layout.size.height <= height) layout.lineCount else count
                    val step = layout.getLineEnd(lines - 1, visibleEnd = false).coerceAtLeast(1)
                    add(part.take(step).trimEnd('\n'))
                    start += step
                }
            }
        }
        }
        val pages = spreads
        if (pages == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }
        val columns = if (dual) 2 else 1
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            items((pages.size + columns - 1) / columns) { index ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(columns) { side ->
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(pages.getOrNull(index * columns + side).orEmpty(), style = style)
                        }
                    }
                }
            }
        }
    }
}
