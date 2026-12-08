package io.github.auconputer.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidPillBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.auconputer.app.data.SharedHttpPool
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

private suspend fun fetchToDocCache(context: Context, fileUrl: String, fileName: String): File =
    withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "doc_cache").apply { mkdirs() }
        // 清理 2 小时前的文档缓存
        val expire = System.currentTimeMillis() - 2 * 3600 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < expire) it.delete() }
        val safe = "${fileUrl.hashCode()}_${fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")}"
        val dst = File(dir, safe)
        if (dst.exists() && dst.length() > 0L) return@withContext dst

        val http = SharedHttpPool.newClient(connectSec = 12, readSec = 60, writeSec = 30)
        val req = Request.Builder().url(fileUrl).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("下载文档失败 HTTP ${resp.code}")
            val body = resp.body ?: error("空文档流")
            dst.outputStream().use { out ->
                body.byteStream().use { input -> input.copyTo(out, 64 * 1024) }
            }
        }
        dst
    }

/**
 * 原生内嵌 PDF 高清分页阅读器（基于 Android PdfRenderer，零额外体积依赖）
 */
@Composable
fun PdfPreviewDialog(
    fileName: String,
    fileUrl: String,
    onDownload: () -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var pdfFile by remember { mutableStateOf<File?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var rendererHolder by remember { mutableStateOf<Pair<ParcelFileDescriptor, PdfRenderer>?>(null) }
    var zoomScale by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(fileUrl) {
        runCatching {
            val f = fetchToDocCache(context, fileUrl, fileName)
            pdfFile = f
            withContext(Dispatchers.IO) {
                val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                pfd to renderer
            }
        }.onSuccess { pair ->
            rendererHolder = pair
            pageCount = pair.second.pageCount
        }.onFailure {
            err = it.message ?: "无法打开 PDF"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            rendererHolder?.let { (pfd, r) ->
                runCatching { r.close() }
                runCatching { pfd.close() }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF2060A14))
                .padding(12.dp)
        ) {
            LiquidGlassCard(modifier = Modifier.fillMaxSize(), contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("📑 PDF 原生阅读${if (pageCount > 0) " · 共 $pageCount 页" else ""}", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                        Text(fileName, color = LiquidPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row {
                        IconButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "外部打开", tint = LiquidPalette.TextSecondary)
                        }
                        IconButton(onClick = onDownload) {
                            Icon(Icons.Rounded.Download, contentDescription = "下载", tint = LiquidPalette.FireflyTeal)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextPrimary)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                when {
                    err != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("⚠️ PDF 加载失败: $err", color = LiquidPalette.DangerCoral, fontSize = 13.sp)
                    }
                    rendererHolder == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                            Text("正在加载 PDF 文档...", color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        val renderer = rendererHolder!!.second
                        val renderLock = remember { Any() }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTransformGestures { _, _, zoom, _ ->
                                        zoomScale = (zoomScale * zoom).coerceIn(1f, 3.0f)
                                    }
                                }
                                .graphicsLayer(scaleX = zoomScale, scaleY = zoomScale),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val isZoomedHd = zoomScale > 1.35f
                            items(pageCount) { index ->
                                PdfPageBitmapItem(
                                    renderer = renderer,
                                    pageIndex = index,
                                    totalPages = pageCount,
                                    lock = renderLock,
                                    highRes = isZoomedHd
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageBitmapItem(
    renderer: PdfRenderer,
    pageIndex: Int,
    totalPages: Int,
    lock: Any,
    highRes: Boolean = false
) {
    var bmp by remember(pageIndex) { mutableStateOf<Bitmap?>(null) }

    DisposableEffect(pageIndex) {
        onDispose {
            val old = bmp
            bmp = null
            if (old != null && !old.isRecycled) old.recycle()
        }
    }

    LaunchedEffect(pageIndex, highRes) {
        val targetW = if (highRes) 2200 else 1200
        if (bmp != null && (bmp?.width ?: 0) >= targetW) return@LaunchedEffect
        val rendered = withContext(Dispatchers.IO) {
            synchronized(lock) {
                runCatching {
                    renderer.openPage(pageIndex).use { page ->
                        val targetH = ((targetW.toFloat() / page.width.coerceAtLeast(1)) * page.height).toInt().coerceAtLeast(100)
                        val b = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        Canvas(b).drawColor(AndroidColor.WHITE)
                        page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }.getOrNull()
            }
        }
        if (rendered != null) {
            val prev = bmp
            bmp = rendered
            if (prev != null && prev !== rendered && !prev.isRecycled) prev.recycle()
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        val img = bmp
        if (img != null) {
            Image(
                bitmap = img.asImageBitmap(),
                contentDescription = "第 ${pageIndex + 1} 页",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x22FFFFFF)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
            }
        }
        Text(
            text = "第 ${pageIndex + 1} / $totalPages 页",
            color = LiquidPalette.TextMuted,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)
        )
    }
}

private sealed interface ParsedOfficeDoc {
    data class Word(val paragraphs: List<String>) : ParsedOfficeDoc
    data class Excel(val sheets: List<Pair<String, List<List<String>>>>) : ParsedOfficeDoc
    data class Ppt(val slides: List<Pair<Int, List<String>>>) : ParsedOfficeDoc
}

/**
 * 原生内嵌 Office 阅读器（纯 Kotlin 离线解析 .docx / .xlsx / .pptx，免装 WPS 也能秒看）
 */
@Composable
fun OfficePreviewDialog(
    fileName: String,
    fileUrl: String,
    onDownload: () -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var parsed by remember { mutableStateOf<ParsedOfficeDoc?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var fontSizeSp by remember { mutableFloatStateOf(14f) }
    var activeSheetIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(fileUrl) {
        runCatching {
            val f = fetchToDocCache(context, fileUrl, fileName)
            withContext(Dispatchers.IO) { parseOfficeFile(f, fileName) }
        }.onSuccess { parsed = it }
            .onFailure { err = it.message ?: "文档解析失败" }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF2060A14))
                .padding(12.dp)
        ) {
            LiquidGlassCard(modifier = Modifier.fillMaxSize(), contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val extTag = fileName.substringAfterLast('.', "").uppercase(Locale.US)
                        Text("📄 $extTag 原生内嵌阅读", color = LiquidPalette.FireflyTeal, fontSize = 11.sp)
                        Text(fileName, color = LiquidPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row {
                        if (parsed is ParsedOfficeDoc.Word || parsed is ParsedOfficeDoc.Ppt) {
                            IconButton(onClick = { fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(11f) }) {
                                Icon(Icons.Rounded.TextDecrease, contentDescription = "缩小字体", tint = LiquidPalette.TextSecondary)
                            }
                            IconButton(onClick = { fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(22f) }) {
                                Icon(Icons.Rounded.TextIncrease, contentDescription = "放大字体", tint = LiquidPalette.TextSecondary)
                            }
                        }
                        IconButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "外部打开", tint = LiquidPalette.TextSecondary)
                        }
                        IconButton(onClick = onDownload) {
                            Icon(Icons.Rounded.Download, contentDescription = "下载", tint = LiquidPalette.FireflyTeal)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = LiquidPalette.TextPrimary)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                when {
                    err != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("⚠️ 解析失败: $err（可点右上角用外部 App 打开）", color = LiquidPalette.DangerCoral, fontSize = 13.sp)
                    }
                    parsed == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                            Text("正在解析 Office 文档...", color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                        }
                    }
                    else -> when (val doc = parsed!!) {
                        is ParsedOfficeDoc.Word -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (doc.paragraphs.isEmpty()) {
                                    Text("（文档无纯文本内容）", color = LiquidPalette.TextMuted, fontSize = 13.sp)
                                } else {
                                    doc.paragraphs.forEach { p ->
                                        Text(
                                            text = p,
                                            color = LiquidPalette.TextPrimary,
                                            fontSize = fontSizeSp.sp,
                                            lineHeight = (fontSizeSp * 1.55f).sp
                                        )
                                    }
                                }
                            }
                        }
                        is ParsedOfficeDoc.Excel -> {
                            if (doc.sheets.isEmpty()) {
                                Text("（表格无内容）", color = LiquidPalette.TextMuted, fontSize = 13.sp)
                            } else {
                                val safeIdx = activeSheetIndex.coerceIn(0, doc.sheets.lastIndex)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(doc.sheets) { idx, (sheetName, _) ->
                                        val sel = idx == safeIdx
                                        LiquidPillBadge(
                                            tint = if (sel) Color(0x442DD4BF) else Color(0x18FFFFFF),
                                            borderTint = if (sel) LiquidPalette.FireflyTeal else Color(0x30FFFFFF),
                                            modifier = Modifier.clickable { activeSheetIndex = idx }
                                        ) {
                                            Text(sheetName, color = if (sel) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, fontSize = 12.sp)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                val rows = doc.sheets[safeIdx].second
                                val hScroll = rememberScrollState()
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    itemsIndexed(rows) { rIdx, row ->
                                        Row(modifier = Modifier.horizontalScroll(hScroll)) {
                                            row.forEach { cell ->
                                                Box(
                                                    modifier = Modifier
                                                        .width(120.dp)
                                                        .border(0.5.dp, Color(0x33FFFFFF))
                                                        .background(if (rIdx == 0) Color(0x2838BDF8) else Color(0x12FFFFFF))
                                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                                ) {
                                                    Text(
                                                        text = cell,
                                                        color = LiquidPalette.TextPrimary,
                                                        fontSize = 12.sp,
                                                        fontWeight = if (rIdx == 0) FontWeight.Bold else FontWeight.Normal,
                                                        maxLines = 3,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is ParsedOfficeDoc.Ppt -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                itemsIndexed(doc.slides) { _, (slideNum, lines) ->
                                    LiquidGlassCard(cornerRadius = 14.dp, contentPadding = 12.dp, tintColor = Color(0x2038BDF8)) {
                                        Text("第 $slideNum 页", color = LiquidPalette.FireflyTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(6.dp))
                                        if (lines.isEmpty()) {
                                            Text("（此页无文字内容）", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                                        } else {
                                            lines.forEach { l ->
                                                Text(l, color = LiquidPalette.TextPrimary, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.45f).sp)
                                                Spacer(Modifier.height(4.dp))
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
}

private fun parseOfficeFile(file: File, fileName: String): ParsedOfficeDoc {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    ZipFile(file).use { zip ->
        return when (ext) {
            "docx" -> {
                val entry = zip.getEntry("word/document.xml") ?: error("不是有效的 .docx 文件")
                val xml = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                ParsedOfficeDoc.Word(extractWordParagraphs(xml))
            }
            "xlsx" -> {
                val shared = zip.getEntry("xl/sharedStrings.xml")?.let { e ->
                    extractSharedStrings(zip.getInputStream(e).bufferedReader(Charsets.UTF_8).readText())
                } ?: emptyList()
                val sheetEntries = zip.entries().toList()
                    .filter { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                    .sortedBy { it.name.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 999 }
                val sheets = sheetEntries.mapIndexed { idx, e ->
                    val xml = zip.getInputStream(e).bufferedReader(Charsets.UTF_8).readText()
                    "Sheet${idx + 1}" to extractExcelRows(xml, shared)
                }
                ParsedOfficeDoc.Excel(sheets)
            }
            "pptx" -> {
                val slideEntries = zip.entries().toList()
                    .filter { it.name.startsWith("ppt/slides/slide") && it.name.endsWith(".xml") }
                    .sortedBy { it.name.removePrefix("ppt/slides/slide").removeSuffix(".xml").toIntOrNull() ?: 999 }
                val slides = slideEntries.mapIndexed { idx, e ->
                    val xml = zip.getInputStream(e).bufferedReader(Charsets.UTF_8).readText()
                    (idx + 1) to extractPptLines(xml)
                }
                ParsedOfficeDoc.Ppt(slides)
            }
            else -> error("不支持的 Office 格式")
        }
    }
}

private fun extractWordParagraphs(xml: String): List<String> {
    val out = mutableListOf<String>()
    val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
    parser.setInput(StringReader(xml))
    var cur = StringBuilder()
    var inText = false
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> when (parser.name) {
                "w:p" -> cur = StringBuilder()
                "w:t" -> inText = true
                "w:tab" -> cur.append("    ")
                "w:br" -> cur.append("\n")
            }
            XmlPullParser.TEXT -> if (inText) cur.append(parser.text)
            XmlPullParser.END_TAG -> when (parser.name) {
                "w:t" -> inText = false
                "w:p" -> {
                    val line = cur.toString().trim()
                    if (line.isNotEmpty()) out += line
                }
            }
        }
        event = parser.next()
    }
    return out
}

private fun extractSharedStrings(xml: String): List<String> {
    val out = mutableListOf<String>()
    val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
    parser.setInput(StringReader(xml))
    var cur = StringBuilder()
    var inT = false
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> when (parser.name) {
                "si" -> cur = StringBuilder()
                "t" -> inT = true
            }
            XmlPullParser.TEXT -> if (inT) cur.append(parser.text)
            XmlPullParser.END_TAG -> when (parser.name) {
                "t" -> inT = false
                "si" -> out += cur.toString()
            }
        }
        event = parser.next()
    }
    return out
}

private fun extractExcelRows(xml: String, shared: List<String>): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
    parser.setInput(StringReader(xml))
    var currentRow = mutableListOf<String>()
    var cellType = ""
    var cellVal = StringBuilder()
    var inVal = false
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> when (parser.name) {
                "row" -> currentRow = mutableListOf()
                "c" -> {
                    cellType = parser.getAttributeValue(null, "t") ?: ""
                    cellVal = StringBuilder()
                }
                "v", "t" -> inVal = true
            }
            XmlPullParser.TEXT -> if (inVal) cellVal.append(parser.text)
            XmlPullParser.END_TAG -> when (parser.name) {
                "v", "t" -> inVal = false
                "c" -> {
                    val raw = cellVal.toString()
                    val resolved = if (cellType == "s") {
                        raw.toIntOrNull()?.let { shared.getOrNull(it) } ?: raw
                    } else raw
                    currentRow += resolved
                }
                "row" -> {
                    if (currentRow.any { it.isNotBlank() }) rows += currentRow
                    if (rows.size >= 300) return rows
                }
            }
        }
        event = parser.next()
    }
    return rows
}

private fun extractPptLines(xml: String): List<String> {
    val out = mutableListOf<String>()
    val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
    parser.setInput(StringReader(xml))
    var cur = StringBuilder()
    var inT = false
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> when (parser.name) {
                "a:p" -> cur = StringBuilder()
                "a:t" -> inT = true
            }
            XmlPullParser.TEXT -> if (inT) cur.append(parser.text)
            XmlPullParser.END_TAG -> when (parser.name) {
                "a:t" -> inT = false
                "a:p" -> {
                    val line = cur.toString().trim()
                    if (line.isNotEmpty()) out += line
                }
            }
        }
        event = parser.next()
    }
    return out
}
