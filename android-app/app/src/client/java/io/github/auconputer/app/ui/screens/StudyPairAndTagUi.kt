package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.data.FolderColorTag
import io.github.auconputer.app.data.StudyFileRef
import io.github.auconputer.app.data.StudyViewEntry
import io.github.auconputer.app.ui.glass.LiquidPalette

@Composable
fun StudyPairedItemCard(
    pair: StudyViewEntry.PairedCard,
    onOpenMd: (StudyFileRef) -> Unit,
    onOpenPdf: (StudyFileRef) -> Unit,
    onOpenSplit: ((StudyFileRef, StudyFileRef) -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = LiquidPalette.SecondarySurface,
        border = BorderStroke(1.dp, Color(0x28FFFFFF))
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = pair.stem,
                color = LiquidPalette.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "同名 Markdown + PDF 配对",
                color = LiquidPalette.TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            val mdRef = if (pair.primary.name.lowercase().endsWith(".md") || pair.primary.name.lowercase().endsWith(".markdown")) pair.primary else pair.secondary
            val pdfRef = if (pair.primary.name.lowercase().endsWith(".pdf")) pair.primary else pair.secondary
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TagPill(
                    label = "打开 MD",
                    tint = LiquidPalette.FireflyTeal
                ) { onOpenMd(mdRef) }
                TagPill(
                    label = "打开 PDF",
                    tint = LiquidPalette.FireflyTeal
                ) { onOpenPdf(pdfRef) }
                if (onOpenSplit != null) {
                    TagPill(
                        label = "双栏对照",
                        tint = LiquidPalette.TextSecondary
                    ) { onOpenSplit(mdRef, pdfRef) }
                }
            }
        }
    }
}

@Composable
fun FileTagEditorDialog(
    itemName: String,
    currentTags: List<String>,
    existingScopeTags: List<String>,
    onDismiss: () -> Unit,
    onSaveTags: (List<String>) -> Unit
) {
    var tags by remember(currentTags) { mutableStateOf(currentTags) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun commit(raw: String) {
        val candidate = raw.trim()
        when {
            candidate.isEmpty() -> Unit
            candidate.length > 16 -> error = "标签长度需为 1 至 16 个字符"
            tags.size >= 6 -> error = "最多添加 6 个标签"
            tags.contains(candidate) -> error = "该标签已存在"
            else -> {
                tags = tags + candidate
                input = ""
                error = null
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("编辑标签", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = itemName,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            error = null
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("新标签") },
                        placeholder = { Text("1 至 16 个字符") }
                    )
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = { commit(input) }) {
                        Text("添加", color = LiquidPalette.FireflyTeal, fontSize = 13.sp)
                    }
                }
                error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, color = Color(0xFFFF453A), fontSize = 12.sp)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "已选标签 ${tags.size}/6",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
                if (tags.isEmpty()) {
                    Text("暂未添加标签", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                } else {
                    tags.forEach { tag ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TagPill(label = tag, tint = LiquidPalette.FireflyTeal, onClick = null)
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { tags = tags - tag }) {
                                Text("×", color = Color(0xFFFF453A), fontSize = 16.sp)
                            }
                        }
                    }
                }
                val suggest = existingScopeTags.filterNot { tags.contains(it) }
                if (suggest.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("本文件夹常用标签", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        suggest.forEach { tag ->
                            TagPill(
                                label = tag,
                                tint = LiquidPalette.TextSecondary
                            ) { commit(tag) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSaveTags(tags) }) {
                Text("保存", color = LiquidPalette.FireflyTeal, fontSize = 14.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = LiquidPalette.TextSecondary, fontSize = 14.sp)
            }
        },
        containerColor = LiquidPalette.SecondarySurface,
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
fun FolderColorPickerDialog(
    folderName: String,
    currentColor: FolderColorTag?,
    onDismiss: () -> Unit,
    onSelectColor: (FolderColorTag?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("文件夹标色", color = LiquidPalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = folderName,
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FolderColorTag.entries.forEach { tag ->
                        val selected = tag == currentColor
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectColor(tag) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .background(tag.swatchColor(), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(Color.White, CircleShape)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(tag.labelText(), color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                            Spacer(Modifier.weight(1f))
                            if (selected) {
                                Text("已选", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "标色用于在列表中快速区分文件夹",
                    color = LiquidPalette.TextMuted,
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelectColor(null) }) {
                Text("清除标色", color = Color(0xFFFF453A), fontSize = 14.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = LiquidPalette.TextSecondary, fontSize = 14.sp)
            }
        },
        containerColor = LiquidPalette.SecondarySurface,
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
private fun TagPill(
    label: String,
    tint: Color,
    onClick: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            color = tint,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun FolderColorTag.swatchColor(): Color = Color(this.argb)

private fun FolderColorTag.labelText(): String = "${this.label}色"
