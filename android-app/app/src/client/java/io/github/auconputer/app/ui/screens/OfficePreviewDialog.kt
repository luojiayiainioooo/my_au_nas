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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.rounded.LightMode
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.auconputer.app.data.ExcelSheet
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.ParsedOfficeDoc
import io.github.auconputer.app.data.PptSlide
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun OfficePreviewDialog(
    fileName: String,
    fileUrl: String,
    onDownload: () -> Unit,
    onOpenExternal: () -> Unit,
    onSaveToNas: (suspend (File) -> Result<Unit>)? = null,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val fmt = remember(fileName) {
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "doc", "docx" -> "DOCX"
            "xls", "xlsx" -> "XLSX"
            "csv" -> "CSV"
            "ppt", "pptx" -> "PPTX"
            else -> "FILE"
        }
    }

    var dark by remember { mutableStateOf(false) }
    var doc by remember { mutableStateOf<ParsedOfficeDoc?>(null) }
    var sourceFile by remember { mutableStateOf<File?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var canvasScale by remember { mutableStateOf(1f) }
    var panX by remember { mutableStateOf(0f) }
    var panY by remember { mutableStateOf(0f) }
    var fontSp by remember { mutableStateOf(15f) }
    var editing by remember { mutableStateOf(false) }
    var wordText by remember { mutableStateOf("") }
    var sheets by remember { mutableStateOf<List<ExcelSheet>>(emptyList()) }
    var slides by remember { mutableStateOf<List<PptSlide>>(emptyList()) }
    var dirty by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(0) }
    var cellEdit by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var cellText by remember { mutableStateOf("") }

    // Paper-White / Eye-Care palette
    val bg = if (dark) Color(0xFF181A1F) else Color(0xFFFFFFFF)
    val fg = if (dark) Color(0xFFE5E7EB) else Color(0xFF111827)
    val sec = if (dark) Color(0xFF9CA3AF) else Color(0xFF4B5563)
    val grid = if (dark) Color(0xFF333842) else Color(0xFFD1D5DB)
    val headCell = if (dark) Color(0xFF232730) else Color(0xFFF3F4F6)
    val topBar = if (dark) Color(0xFF111318) else Color(0xFFF8FAFC)

    LaunchedEffect(fileUrl) {
        try {
            val (d, f) = OfficeDocumentCodec.parseOfficeFromRemoteUrl(ctx, fileUrl, fileName) { progress = it }
            doc = d
            sourceFile = f
            when (d) {
                is ParsedOfficeDoc.Word -> wordText = d.paragraphs.joinToString("\n\n")
                is ParsedOfficeDoc.Excel -> sheets = d.sheets
                is ParsedOfficeDoc.Ppt -> slides = d.slides
            }
            tab = 0
        } catch (t: Throwable) {
            error = t.message ?: "解析失败"
        }
    }

    fun setCell(r: Int, c: Int, v: String) {
        val sh = sheets.getOrNull(tab) ?: return
        val rows = sh.rows.toMutableList()
        val row = rows[r].toMutableList()
        row[c] = v
        rows[r] = row
        sheets = sheets.toMutableList().also { it[tab] = sh.copy(rows = rows) }
        dirty = true
    }

    fun resetCanvas() {
        canvasScale = 1f; panX = 0f; panY = 0f
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(Modifier.fillMaxSize()) {
                // ---- Viewport: pinch scales canvas only, font size untouched ----
                Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
                    Box(
                        Modifier
                            .fillMaxSize()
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

                            fmt == "DOCX" -> if (editing) {
                                OutlinedTextField(
                                    value = wordText,
                                    onValueChange = { wordText = it; dirty = true },
                                    modifier = Modifier.fillMaxSize().padding(8.dp),
                                    colors = paperFieldColors(fg, grid),
                                    textStyle = TextStyle(color = fg, fontSize = fontSp.sp),
                                )
                            } else {
                                Text(
                                    wordText,
                                    color = fg,
                                    fontSize = fontSp.sp,
                                    lineHeight = (fontSp * 1.5f).sp,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp),
                                )
                            }

                            fmt == "PPTX" -> LazyColumn(
                                Modifier.fillMaxSize().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                itemsIndexed(slides) { i, sl ->
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .border(1.dp, grid, RoundedCornerShape(6.dp))
                                            .background(headCell)
                                            .padding(8.dp),
                                    ) {
                                        Text("SLIDE ${i + 1}", color = sec, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(6.dp))
                                        OutlinedTextField(
                                            value = sl.lines.joinToString("\n"),
                                            onValueChange = { v ->
                                                slides = slides.toMutableList().also { it[i] = it[i].copy(lines = v.split("\n")) }
                                                dirty = true
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = paperFieldColors(fg, grid),
                                            textStyle = TextStyle(color = fg, fontSize = fontSp.sp),
                                        )
                                    }
                                }
                            }

                            else -> {
                                val sh = sheets.getOrNull(tab)
                                val hScroll = rememberScrollState()
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(8.dp),
                                ) {
                                    Row(Modifier.horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        sheets.forEachIndexed { i, s ->
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (i == tab) LiquidPalette.FireflyTeal else headCell)
                                                    .clickable { tab = i }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                            ) {
                                                Text(s.name, color = if (i == tab) Color.White else fg, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    sh?.rows?.forEachIndexed { r, row ->
                                        Row(Modifier.horizontalScroll(hScroll)) {
                                            row.forEachIndexed { c, v ->
                                                Box(
                                                    Modifier
                                                        .width(120.dp)
                                                        .height(32.dp)
                                                        .border(1.dp, grid)
                                                        .background(if (r == 0) headCell else bg)
                                                        .clickable { cellEdit = r to c; cellText = v },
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
                                    if (sh != null) {
                                        Spacer(Modifier.height(8.dp))
                                        TextButton(onClick = {
                                            val cols = sh.rows.firstOrNull()?.size ?: 3
                                            val rows = sh.rows + listOf(List(cols) { "" })
                                            sheets = sheets.toMutableList().also { it[tab] = sh.copy(rows = rows) }
                                            dirty = true
                                        }) {
                                            Icon(Icons.Rounded.Add, null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("新增一行", color = LiquidPalette.FireflyTeal, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ---- 底部纯黑工具栏（避开状态栏，单手易触） ----
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.Black)
                        .navigationBarsPadding()
                        .height(48.dp)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(LiquidPalette.FireflyTeal)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(fmt, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        fileName,
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    BarIcon(if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, Color.White) { dark = !dark }
                    BarIcon(Icons.Rounded.FitScreen, Color.White) { resetCanvas() }
                    BarIcon(Icons.Rounded.TextDecrease, Color.White) { fontSp = (fontSp - 1f).coerceAtLeast(10f) }
                    BarIcon(Icons.Rounded.TextIncrease, Color.White) { fontSp = (fontSp + 1f).coerceAtMost(30f) }
                    if (onSaveToNas != null) {
                        BarIcon(if (editing) Icons.Rounded.Check else Icons.Rounded.Edit, if (editing) LiquidPalette.FireflyTeal else Color.White) { editing = !editing }
                    }
                    if (onSaveToNas != null && dirty) {
                        BarIcon(Icons.Rounded.Save, LiquidPalette.FireflyTeal) {
                            if (saving) return@BarIcon
                            val save = onSaveToNas
                            scope.launch {
                                saving = true
                                try {
                                    val src = sourceFile ?: if (fmt == "CSV") {
                                        File(ctx.cacheDir, fileName)
                                    } else {
                                        OfficeDocumentCodec.fetchFileMultiThread(ctx, fileUrl, fileName).also { sourceFile = it }
                                    }
                                    val out = File(ctx.cacheDir, "preview_${System.currentTimeMillis()}_$fileName")
                                    when (fmt) {
                                        "DOCX" -> OfficeDocumentCodec.saveWordDocx(src, out, wordText.split("\n\n"))
                                        "XLSX", "CSV" -> OfficeDocumentCodec.saveExcelFile(src, out, sheets, fmt == "CSV")
                                        "PPTX" -> OfficeDocumentCodec.savePptxFile(src, out, slides)
                                    }
                                    val r = save(out)
                                    if (r.isSuccess) {
                                        dirty = false
                                        Toast.makeText(ctx, "✅ 已保存回 NAS", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(ctx, "保存失败: ${r.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                                    }
                                } catch (t: Throwable) {
                                    Toast.makeText(ctx, "保存失败: ${t.message}", Toast.LENGTH_SHORT).show()
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    }
                    BarIcon(Icons.AutoMirrored.Rounded.OpenInNew, Color.White) { onOpenExternal() }
                    BarIcon(Icons.Rounded.Download, Color.White) { onDownload() }
                    BarIcon(Icons.Rounded.Close, Color.White) { onDismiss() }
                }
            }
        }

        // ---- Cell edit dialog ----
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
