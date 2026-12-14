package io.github.auconputer.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.*
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.color.*
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.*
import java.io.File
import java.io.ByteArrayInputStream
import kotlinx.coroutines.*

private data class PdfRun(val text: String, val font: PDFont, val token: COSString)
private data class PageTokens(val tokens: List<Any>, val runs: List<PdfRun>)

private fun decodeString(font: PDFont, bytes: ByteArray): String =
    ByteArrayInputStream(bytes).use { stream ->
        buildString {
            while (stream.available() > 0) {
                val left = stream.available()
                append(font.toUnicode(font.readCode(stream)) ?: error("此字形没有字符映射"))
                check(stream.available() < left)
            }
        }
    }

// 仅处理页面直接绘制的文字，跳过共享表单、不可逆编码和图像。
private fun pageTokens(page: PDPage): PageTokens {
    val parser = PDFStreamParser(page)
    parser.parse()
    val tokens = parser.tokens
    var font: PDFont? = null
    val stack = mutableListOf<PDFont?>()
    val runs = mutableListOf<PdfRun>()
    fun add(value: Any?) {
        val current = font ?: return
        val token = value as? COSString ?: return
        val text = runCatching { decodeString(current, token.bytes) }.getOrNull() ?: return
        if (text.isNotBlank()) runs.add(PdfRun(text, current, token))
    }
    for ((i, token) in tokens.withIndex()) {
        if (token !is Operator) continue
        when (token.name) {
            "q" -> stack.add(font)
            "Q" -> font = stack.removeLastOrNull()
            "Tf" -> font = (tokens.getOrNull(i - 2) as? COSName)?.let { name ->
                runCatching { page.resources.getFont(name) }.getOrNull()
            }
            "Tj", "'", "\"" -> add(tokens.getOrNull(i - 1))
            "TJ" -> (tokens.getOrNull(i - 1) as? COSArray)?.forEach { add(it) }
        }
    }
    return PageTokens(tokens, runs)
}

private fun openEditablePdf(ctx: Context, file: File): PDDocument {
    PDFBoxResourceLoader.init(ctx.applicationContext)
    return PDDocument.load(file, MemoryUsageSetting.setupMixed(24L * 1024 * 1024).setTempDir(ctx.cacheDir))
}

private fun modifyPdf(ctx: Context, input: File, out: File, index: Int, action: Int,
    region: Rect?, body: String, selected: Int, original: String) {
    openEditablePdf(ctx, input).use { doc ->
        check(!doc.isEncrypted && doc.signatureDictionaries.isEmpty()) { "加密或已签名文档不支持改写" }
        val page = doc.getPage(index)
        if (action == 2) {
            val parsed = pageTokens(page)
            val run = parsed.runs.getOrNull(selected) ?: error("请重新选择文字")
            check(run.text == original) { "文字已变化，请重新打开" }
            val bytes = runCatching { run.font.encode(body) }.getOrNull()
                ?: error("原字体不包含所需字形，请改用批注")
            check(decodeString(run.font, bytes) == body) { "此字体无法可靠替换，未保存" }
            run.token.setValue(bytes)
            val stream = PDStream(doc)
            stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(parsed.tokens) }
            page.setContents(stream)
        } else {
            val area = region ?: error("请先在页面标记位置")
            check(page.rotation % 360 == 0) { "旋转页面暂不支持定位批注" }
            val crop = page.cropBox
            val x = crop.lowerLeftX + area.left * crop.width
            val y = crop.upperRightY - area.bottom * crop.height
            val w = area.width * crop.width
            val h = area.height * crop.height
            val mark: PDAnnotationMarkup = if (action == 0) {
                PDAnnotationTextMarkup("Highlight").apply {
                    rectangle = PDRectangle(x, y, w, h)
                    quadPoints = floatArrayOf(x, y+h, x+w, y+h, x, y, x+w, y)
                    constantOpacity = 0.42f
                }
            } else PDAnnotationText().apply {
                rectangle = PDRectangle(x, y, 20f, 20f)
                contents = body
            }
            mark.color = PDColor(floatArrayOf(1f, 0.82f, 0.07f), PDDeviceRGB.INSTANCE)
            mark.isPrinted = true
            page.annotations.add(mark)
            mark.constructAppearances(doc)
        }
        doc.save(out)
    }
    openEditablePdf(ctx, out).use { doc ->
        val page = doc.getPage(index)
        if (action == 2) check(pageTokens(page).runs.getOrNull(selected)?.text == body) { "修改核对失败" }
        else check(page.annotations.isNotEmpty()) { "批注核对失败" }
    }
}

private fun renderEditPage(file: File, index: Int): Bitmap =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer ->
            renderer.openPage(index).use { page ->
                val scale = 1600f / maxOf(page.width, page.height)
                Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                    (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).apply {
                    eraseColor(android.graphics.Color.WHITE)
                    page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

@Composable
internal fun PdfEditor(source: File, name: String, start: Int, count: Int, canOverwrite: Boolean,
    save: suspend (File, Boolean) -> Result<String>, cancel: () -> Unit, done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableIntStateOf(start) }
    var mode by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    var area by remember(page, mode) { mutableStateOf<Rect?>(null) }
    var body by remember(page, mode) { mutableStateOf("") }
    var runs by remember(page) { mutableStateOf<List<String>?>(null) }
    var selected by remember(page, mode) { mutableIntStateOf(-1) }
    var image by remember(page) { mutableStateOf<Bitmap?>(null) }
    var notes by remember(page) { mutableStateOf<List<String>>(emptyList()) }
    val dirty = if (mode == 2) selected >= 0 && body != runs?.getOrNull(selected) else area != null || body.isNotEmpty()
    val valid = when (mode) {
        0 -> area != null
        1 -> area != null && body.isNotBlank()
        else -> dirty && body.isNotBlank()
    }
    LaunchedEffect(page, mode) {
        failure = ""
        try {
            if (mode != 2 && image == null) image = withContext(Dispatchers.IO) { renderEditPage(source, page) }
            if (mode == 2) runs = withContext(Dispatchers.IO) {
                openEditablePdf(ctx, source).use { doc -> pageTokens(doc.getPage(page)).runs.map { it.text } }
            }
            if (mode == 1) notes = withContext(Dispatchers.IO) {
                openEditablePdf(ctx, source).use { doc ->
                    doc.getPage(page).annotations.filterIsInstance<PDAnnotationText>().mapNotNull { it.contents }
                }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failure = "当前页面无法编辑" }
    }
    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false)) {
        val choose = rememberSaveChoice(name, canOverwrite)
        val leave = rememberEditorClose(dirty, busy, cancel)
        androidx.activity.compose.BackHandler(enabled = !dirty && !busy) { cancel() }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).imePadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = leave) { Text("关闭") }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = page > 0 && !busy && !dirty, onClick = { page-- }) { Text("上页") }
                Text("${page + 1}/$count")
                TextButton(enabled = page + 1 < count && !busy && !dirty, onClick = { page++ }) { Text("下页") }
                Spacer(Modifier.weight(1f))
                Button(enabled = valid && !busy, onClick = {
                    scope.launch {
                        val overwrite = choose() ?: return@launch
                        busy = true
                        var temp: File? = null
                        try {
                            val file = File.createTempFile("edited_", ".pdf", ctx.cacheDir)
                            temp = file
                            val orig = runs?.getOrNull(selected).orEmpty()
                            withContext(Dispatchers.IO) { modifyPdf(ctx, source, file, page, mode, area, body, selected, orig) }
                            val saved = save(file, overwrite).getOrThrow()
                            Toast.makeText(ctx, "已保存 $saved", Toast.LENGTH_LONG).show()
                            done()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failure = e.message ?: "未能保存，请重试" }
                        finally { temp?.delete(); busy = false }
                    }
                }) { Text(if (busy) "处理中" else "保存") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("高亮", "文字批注", "修改原文").forEachIndexed { i, label ->
                    FilterChip(selected = mode == i, onClick = { mode = i }, enabled = !busy && !dirty, label = { Text(label) })
                }
                if (dirty) TextButton(enabled = !busy, onClick = { area = null; body = ""; selected = -1; failure = "" }) { Text("重置") }
            }
            if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error, maxLines = 3)
            if (mode == 2) {
                Text("选择原文片段后修改。原字体可能缺字，长文本可能重叠，建议另存。")
                if (runs?.isEmpty() == true) Text("没有可替换的文字，请使用批注。")
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(runs.orEmpty()) { i, run ->
                        Text(run, Modifier.fillMaxWidth().background(if (i == selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable(enabled = !dirty && !busy) { selected = i; body = run }.padding(12.dp))
                    }
                }
            } else {
                Text(if (mode == 0) "在正文上拖动框选高亮区域" else "点按页面放置批注，保存后在此查看批注")
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    image?.let { bmp ->
                        Box(Modifier.aspectRatio(bmp.width.toFloat() / bmp.height).pointerInput(mode, busy) {
                            if (busy) return@pointerInput
                            fun norm(pos: Offset) = Offset((pos.x / size.width).coerceIn(0f,1f),(pos.y / size.height).coerceIn(0f,1f))
                            if (mode == 1) detectTapGestures { pos ->
                                val p = norm(pos)
                                area = Rect(p.x, p.y, p.x, p.y)
                            } else {
                                var anchor = Offset.Zero
                                detectDragGestures(onDragStart = { anchor = norm(it) }) { change, _ ->
                                    change.consume()
                                    val end = norm(change.position)
                                    area = Rect(minOf(anchor.x,end.x),minOf(anchor.y,end.y),maxOf(anchor.x,end.x),maxOf(anchor.y,end.y))
                                        .takeIf { it.width > 0.003f && it.height > 0.002f }
                                }
                            }
                        }) {
                            Image(bmp.asImageBitmap(), "当前页", Modifier.fillMaxSize())
                            Canvas(Modifier.fillMaxSize()) {
                                area?.let { box ->
                                    val origin = Offset(box.left * size.width, box.top * size.height)
                                    if (mode == 1) drawCircle(Color(0xFFFF9800), 7.dp.toPx(), origin)
                                    else drawRect(Color.Yellow.copy(alpha = 0.45f), origin,
                                        androidx.compose.ui.geometry.Size(box.width * size.width, box.height * size.height))
                                }
                            }
                        }
                    }
                }
                if (mode == 1 && notes.isNotEmpty()) Text(notes.joinToString("\n"), Modifier.heightIn(max = 88.dp).verticalScroll(rememberScrollState()))
            }
            if (mode == 1 || (mode == 2 && selected >= 0)) {
                OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text(if (mode == 1) "批注内容" else "替换文字") }, maxLines = 3, singleLine = mode == 2)
            }
        }
    }
}

