@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package io.github.auconputer.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.auconputer.app.data.*
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.glass.AppleButtonRadius
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import io.github.auconputer.app.ui.glass.liquidGlassSurface
import io.github.auconputer.app.ui.glass.predictiveBackGraphicsLayer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 文件页的液态玻璃布局。组合只订阅自己需要的会话状态；导航、分享和预览不另建网络客户端。
 * 列表与网格共用路径、选中集和图标映射，避免切换视图后选错文件。
 */
/** 保留原有间距、圆角和预测返回缩放。上传选择器固定注册，切换多选或搜索不会销毁它。 */
@Composable
internal fun FilesSession.FilesContent() {
    val configuration = LocalConfiguration.current
    val wide = configuration.screenWidthDp >= 840
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        TransferService.startUpload(context, currentPath, uris)
        toast("已转入后台上传 (${uris.size} 个文件)")
    }
    Column(
        modifier = Modifier.fillMaxSize().predictiveBackGraphicsLayer(
                progress = dirBackProgress.value, swipeEdge = dirBackEdge, maxCornerDp = 28f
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
        DirectoryToolbar { uploadPicker.launch(arrayOf("*/*")) }
        DirectoryShortcuts()
        DirectorySearch()
        BatchActions()
        PasteBar()
        TransferAndErrorStatus()

        // 全盘结果与目录的文件来源不同，不能让全盘结果参与当前目录的多选或配对。
        val results = globalSearchResults
        when {
            results != null -> GlobalResults(results)
            viewMode == FileViewMode.GRID || viewMode == FileViewMode.TIMELINE -> DirectoryGrid()
            else -> DirectoryList()
        }
    }
}

/** 顶栏按普通、回收站和多选三种上下文切换，上传仍交给系统文件选择器。 */
@Composable
private fun FilesSession.DirectoryToolbar(onUpload: () -> Unit) {
    // 入口放入现有新建菜单，避免小屏顶栏再挤占路径空间。弹窗不能跟着下拉菜单一起销毁。
    val showDropBox = remember(config, activeHost) { mutableStateOf(false) }
    if (showDropBox.value) DropBoxDialog { showDropBox.value = false }

    // 顶部路径与操作栏（iOS 26 液态玻璃浮层顶栏）
    Row(
        modifier = Modifier.fillMaxWidth().liquidGlassSurface(shape = RoundedCornerShape(AppleButtonRadius))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        DirectoryBreadcrumb(Modifier.weight(1f))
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
                        expanded = showCreateMenu, onDismissRequest = { showCreateMenu = false },
                        shape = RoundedCornerShape(AppleButtonRadius), containerColor = LiquidPalette.DialogSurface,
                        border = BorderStroke(1.dp, LiquidPalette.CardBorder)
                    ) {
                        @Composable
                        fun CreateOption(kind: NewItemKind, title: String, icon: ImageVector) {
                            val tint = if (kind == NewItemKind.FOLDER) LiquidPalette.FireflyGold else LiquidPalette.FireflyTeal
                            DropdownMenuItem(
                                text = { Text(title, color = LiquidPalette.TextPrimary, fontSize = 14.sp) },
                                leadingIcon = { Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showCreateMenu = false
                                    createItemKind = kind
                                    createInitialBytes = ByteArray(0)
                                    mkdirName = ""
                                    mkdirError = null
                                    showMkdirDialog = true
                                }
                            )
                        }
                        CreateOption(NewItemKind.FOLDER, "新建文件夹", Icons.Rounded.CreateNewFolder)
                        CreateOption(NewItemKind.TXT, "新建文本文档 (.txt)", Icons.Rounded.Description)
                        CreateOption(NewItemKind.MARKDOWN, "新建 Markdown (.md)", Icons.Rounded.EditNote)
                        DropdownMenuItem(
                            text = { Text("临时收件箱", color = LiquidPalette.TextPrimary, fontSize = 14.sp) },
                            leadingIcon = { Icon(Icons.Rounded.UploadFile, null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                showCreateMenu = false
                                showDropBox.value = true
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
                                    toast("剪贴板中没有文本内容")
                                } else {
                                    createItemKind = NewItemKind.TXT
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
                IconButton(onClick = { onUpload() }) {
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
}

/** 显示当前目录和路径；切入多选后原位显示选中数，避免额外占用一行。 */
@Composable
private fun FilesSession.DirectoryBreadcrumb(modifier: Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        if (multiSelectMode) {
            IconButton(onClick = { exitMultiSelect() }) {
                Icon(Icons.Rounded.Close, contentDescription = "退出多选", tint = LiquidPalette.FireflyTeal)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "已选择 ${effectiveSelected.size} 项", color = LiquidPalette.TextPrimary, fontSize = 17.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "点击勾选或操作", color = LiquidPalette.TextSecondary, fontSize = 12.sp, maxLines = 1,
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
                    fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (currentPath != "/" && !isTrashMode) {
                    Text(
                        text = currentPath, color = LiquidPalette.TextSecondary, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** 视图、排序与标签共享同一个目录上下文；只有符合条件的目录才能持久化显示偏好。 */
@Composable
private fun FilesSession.DirectoryShortcuts() {
    // 快捷功能胶囊栏：最近 / 收藏 / 离线 / 视图切换 / 搜索 / 排序 / 相册备份 / 离线下载 / 回收站
    if (!multiSelectMode && !isTrashMode) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (globalSearchResults == null) {
            Box {
                ActionChip(
                    label = "排序", icon = Icons.AutoMirrored.Rounded.Sort,
                    highlighted = sortMode != FileSortMode.NAME_ASC || showSortMenu,
                    modifier = Modifier.semantics { contentDescription = sortMode.a11yDesc },
                    onClick = { showSortMenu = true }
                )
                DropdownMenu(
                    expanded = showSortMenu, onDismissRequest = { showSortMenu = false },
                    shape = RoundedCornerShape(AppleButtonRadius), containerColor = LiquidPalette.DialogSurface,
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
                                        imageVector = Icons.Rounded.Check, contentDescription = null,
                                        tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(18.dp)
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
                                if (canSaveDirPreference()) {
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
                ActionChip(countLabel("最近", recentItems.size), Icons.Rounded.History, showRecentsSheet) { showRecentsSheet = true }
            }
            item {
                ActionChip(label = "传输队列", icon = Icons.Rounded.Download, highlighted = showTransfers,
                    onClick = { showTransfers = true })
            }
            item {
                ActionChip(countLabel("收藏", favoriteItems.size), Icons.Rounded.StarOutline, showFavoritesSheet) { showFavoritesSheet = true }
            }
            item {
                ActionChip(countLabel("离线", pinnedItems.size), Icons.Rounded.OfflinePin, showPinnedSheet) { showPinnedSheet = true }
            }
            item {
                val vIcon = when (viewMode) {
                    FileViewMode.LIST -> Icons.Rounded.ViewList
                    FileViewMode.GRID -> Icons.Rounded.GridView
                    FileViewMode.TIMELINE -> Icons.Rounded.PhotoLibrary
                }
                ActionChip(
                    label = viewMode.label, icon = vIcon, highlighted = viewMode != FileViewMode.LIST,
                    onClick = {
                        val vals = FileViewMode.entries
                        val nextView = vals[(vals.indexOf(viewMode) + 1) % vals.size]
                        viewMode = nextView
                        if (canSaveDirPreference()) {
                            studyStore.saveDirPreference(currentPath, viewModeName = nextView.name)
                        }
                    }
                )
            }
            if (!isTrashMode && !protectedPath(currentPath)) {
                item {
                    ActionChip(if (studyPairMode) "配对中" else "学习配对", Icons.Rounded.AutoStories, studyPairMode) { studyPairMode = !studyPairMode }
                }
                item {
                    Box {
                        ActionChip(activeTagFilter?.let { "#$it" } ?: "标签", Icons.Rounded.Label, activeTagFilter != null) { showTagFilterMenu = true }
                        DropdownMenu(expanded = showTagFilterMenu, onDismissRequest = { showTagFilterMenu = false }) {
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
                    label = if (showSearchBar) "收起搜索" else "搜索", icon = Icons.Rounded.Search,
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
                ActionChip("相册备份", Icons.Rounded.Backup, extrasStore.photoAutoBackupEnabled) { showPhotoBackupDialog = true }
            }
            item { ActionChip("离线下载", Icons.Rounded.CloudDownload, false) { showOfflineDialog = true } }
            item { ActionChip("回收站", Icons.Rounded.DeleteOutline, false) { scope.launch { loadDir(TRASH_DIR, true) } } }
            }
        }
    }
}

/** 文件名与内容检索分开处理；命中正文时携带行号和关键词进入阅读器。 */
@Composable
private fun FilesSession.DirectorySearch() {
    // 搜索栏 + 模式切换（文件名 / 六科内容）+ 类型筛选胶囊
    if (showSearchBar && !isTrashMode) {
        Row(
            modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier.liquidGlassSurface(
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
                modifier = Modifier.liquidGlassSurface(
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
            modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f).liquidGlassSurface(shape = RoundedCornerShape(AppleButtonRadius))) {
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
                            color = LiquidPalette.TextMuted, fontSize = 12.sp
                        )
                    },
                    shape = RoundedCornerShape(AppleButtonRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = LiquidPalette.TextPrimary, unfocusedTextColor = LiquidPalette.TextPrimary,
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            LiquidGlassButton(
                text = if (searchingGlobal || ftsSearching) "..." else if (ftsContentMode) "搜正文" else "全盘搜",
                icon = Icons.Rounded.Search, enabled = !searchingGlobal && !ftsSearching && searchQuery.isNotBlank(),
                onClick = {
                    if (ftsContentMode) {
                        ftsSearching = true
                        scope.launch {
                            hubClient.searchFtsContent(activeHost, config.hubPort, config.hubToken, searchQuery.trim())
                                .onSuccess { res ->
                                    ftsHits = res.hits
                                    if (res.indexedDocs == 0) longToast("尚未建立全文索引，请先点「索引目录」勾选学习文件夹")
                                }
                                .onFailure { toast("全文搜索失败: ${it.message}") }
                            ftsSearching = false
                        }
                    } else {
                        searchingGlobal = true
                        scope.launch {
                            hubClient.searchGlobal(activeHost, config.hubPort, config.hubToken, searchQuery.trim(), "/")
                                .onSuccess { globalSearchResults = it }
                                .onFailure { toast("全盘搜索失败: ${it.message}") }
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
                        color = LiquidPalette.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium
                    )
                    if (hitsList.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(hitsList, key = { "${it.relPath}_${it.pageNum}_${it.lineNum}" }) { hit ->
                                Column(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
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
                                            text = hit.name, color = LiquidPalette.TextPrimary, fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = if (hit.kind == "pdf") "第 ${hit.pageNum} 页" else "第 ${hit.lineNum} 行",
                                            color = LiquidPalette.FireflyTeal, fontSize = 12.sp
                                        )
                                    }
                                    Text(
                                        text = hit.snippet, color = LiquidPalette.TextSecondary, fontSize = 12.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = hit.relPath.substringBeforeLast('/', "").ifBlank { "/" },
                                        color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1,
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
                    modifier = Modifier.liquidGlassSurface(
                            shape = CircleShape,
                            tintColor = if (sel) LiquidPalette.FireflyTeal.copy(alpha = 0.18f) else Color.Transparent
                        ).clickable { typeFilter = f }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(f.label, color = if (sel) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, fontSize = 12.sp)
                }
            }
        }
    }
}

/** 从可见文件中按当前显示顺序取多选项；复制路径和批量重命名仍执行隐私判断。 */
@Composable
private fun FilesSession.BatchActions() {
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
                                .map { childPath(it.name) }
                                .filterNot { protectedPath(it) }
                            if (paths.isEmpty()) {
                                toast("受保护路径不参与批量复制")
                            } else {
                                copyToClipboardSafe("nas_paths", paths.joinToString("\n"), "已复制 ${paths.size} 条路径", "复制失败")
                                exitMultiSelect()
                            }
                        }
                    )
                }
                val favPaths = chosenItems
                    .map { childPath(it.name) }
                    .filter { studyStore.isFavorite(it) }
                if (favPaths.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    LiquidGlassButton(
                        text = "批量取消收藏 (${favPaths.size})", icon = Icons.Rounded.StarOutline,
                        accentStart = Color(0xFF64748B), accentEnd = Color(0xFF475569),
                        modifier = Modifier.fillMaxWidth(), onClick = {
                            favPaths.forEach { studyStore.removeFavorite(it) }
                            toast("已取消 ${favPaths.size} 项收藏")
                            exitMultiSelect()
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            LiquidGlassButton("批量下载到手机 (${chosenItems.size} 项)", Icons.Rounded.Download,
                Color(0xFF0EA5E9), LiquidPalette.FireflyTeal, modifier = Modifier.fillMaxWidth()) {
                val batch = chosenItems.map { item ->
                    val full = childPath(item.name)
                    Triple(full, item.name, item.isDir)
                }
                exitMultiSelect()
                TransferService.startDownloadBatch(context, batch)
                toast("已加入后台批量下载 (${batch.size} 项)")
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidGlassButton("复制", Icons.Rounded.ContentCopy,
                    Color(0xFF0369A1), Color(0xFF0284C7), modifier = Modifier.weight(1f)) {
                    clipboard = NasClipboard(currentPath, chosenNames, isCut = false)
                    exitMultiSelect()
                    toast("已复制 ${chosenNames.size} 项")
                }
                LiquidGlassButton("剪切", Icons.Rounded.ContentCut,
                    Color(0xFF4338CA), Color(0xFF6366F1), modifier = Modifier.weight(1f)) {
                    clipboard = NasClipboard(
                        currentPath, chosenNames,
                        isCut = true, dirNames = chosenItems.filter { it.isDir }.map { it.name }.toSet()
                    )
                    exitMultiSelect()
                    toast("已剪切 ${chosenNames.size} 项")
                }
                LiquidGlassButton("移动", Icons.AutoMirrored.Rounded.DriveFileMove,
                    Color(0xFF1D4ED8), Color(0xFF0284C7), modifier = Modifier.weight(1f)) { moveTargets = chosenNames
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidGlassButton("压缩", Icons.Rounded.FolderZip,
                    Color(0xFF6D28D9), Color(0xFF4F46E5), modifier = Modifier.weight(0.95f)) {
                    exitMultiSelect()
                    compressPasswordInput = ""
                    compressPromptTargets = chosenNames
                }
                LiquidGlassButton("转发 (${chosenItems.count { !it.isDir }})", Icons.Rounded.Share,
                    Color(0xFF0284C7), Color(0xFF0D9488), modifier = Modifier.weight(1.1f)) {
                    exitMultiSelect()
                    startShareBatch(chosenItems)
                }
                LiquidGlassButton("删除", Icons.Rounded.Delete,
                    Color(0xFFBE123C), Color(0xFF9F1239), modifier = Modifier.weight(0.95f)) { showBatchDeleteConfirm = true
                }
            }
        }
    }
}

/** 复制保留源文件；剪切成功后同步迁移记录。不要把网盘剪贴板写入系统剪贴板。 */
@Composable
private fun FilesSession.PasteBar() {
    // 网盘剪贴板粘贴快捷条
    clipboard?.let { clip ->
        if (!isTrashMode) {
            LiquidGlassCard(contentPadding = 12.dp, tintColor = LiquidPalette.FireflyTeal.copy(alpha = 0.10f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val modeLabel = if (clip.isCut) "已剪切 ${clip.names.size} 项" else "已复制 ${clip.names.size} 项"
                        Text(modeLabel, color = LiquidPalette.FireflyTeal, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("来源：${clip.srcDir}", color = LiquidPalette.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        LiquidGlassButton(
                            text = "粘贴到此", icon = Icons.Rounded.ContentPaste, accentStart = Color(0xFF0EA5E9),
                            accentEnd = LiquidPalette.FireflyTeal,
                            onClick = {
                                if (clip.isCut && clip.srcDir == currentPath) {
                                    toast("请先进入其他目标文件夹再粘贴")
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
                                                val newP = childPath(n)
                                                PathMoveRecord(oldP, newP, isDir = n in clip.dirNames)
                                            }
                                            studyStore.migrateRecordsOnPathChange(moves)
                                        }
                                        clipboard = null
                                        toast("已$verb ${clip.names.size} 项到 $currentPath")
                                        loadDir(currentPath, true)
                                    }.onFailure { longToast("粘贴失败: ${it.message}") }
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
}

/** 只在传输活动时展示进度与速度，目录错误独立显示。 */
@Composable
private fun FilesSession.TransferAndErrorStatus() {
    if (transferState.active) {
        LiquidGlassCard(contentPadding = 14.dp, tintColor = Color(0x222DD4BF)) {
            Row(
                modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val verb = if (transferState.isUpload) "后台上传" else "后台下载"
                Text(
                    text = "$verb ${transferState.indexLabel}${transferState.fileName}",
                    color = LiquidPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { TransferService.cancelCurrent(context) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Cancel, contentDescription = "取消", tint = LiquidPalette.DangerCoral, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            val pctInt = (transferState.progress * 100).toInt()
            Text(
                text = "${pctInt}% · ${TransferService.formatSpeed(transferState.speedBytesPerSec)} · ${TransferService.formatEta(transferState.etaSeconds)} (${TransferService.formatBytes(transferState.transferredBytes)} / ${TransferService.formatBytes(transferState.totalBytes)})",
                color = LiquidPalette.FireflyTeal, fontSize = 12.sp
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
}

/** 同名文件可能属于不同路径，列表键与跳转目标必须包含目录。 */
@Composable
private fun FilesSession.GlobalResults(gResults: List<GlobalSearchItem>) {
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
                cornerRadius = 24.dp, contentPadding = 12.dp,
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
                        if (canCopyHitPath) copyToClipboardSafe("path", candidateHitPath, "已复制网盘路径")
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
                        WorkspaceItemName(hit.name)
                        val dirLabel = if (hasExplicitDir) hit.dir else "未知目录"
                        Text("$dirLabel · ${if (hit.isDir) "文件夹" else formatSize(hit.size)}", color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (canCopyHitPath) {
                        IconButton(
                            onClick = { copyToClipboardSafe("path", candidateHitPath, "已复制网盘路径") },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy, contentDescription = "复制网盘路径",
                                tint = LiquidPalette.TextSecondary, modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 文件夹固定在前；时间轴按拍摄日分组，普通网格沿用目录排序。 */
@Composable
private fun FilesSession.DirectoryGrid() {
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
                ).groupBy({ it.second.dayKey }, { it.first })
        } else emptyMap()
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (displayedFiles.isEmpty() && !loading && errorMsg == null) {
            item(span = { GridItemSpan(3) }) {
                DirectoryEmpty("当前目录无匹配文件")
            }
        }

        if (dirItems.isNotEmpty()) {
            if (viewMode == FileViewMode.TIMELINE) {
                item(span = { GridItemSpan(3) }) {
                    Text("文件夹 (${dirItems.size})", color = LiquidPalette.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            items(dirItems, key = { "dir_${it.name}" }) { MediaTile(it) }
        }

        if (viewMode == FileViewMode.TIMELINE) {
            timelineGroups.forEach { (dayKey, groupItems) ->
                val friendlyTitle = formatAlbumDayHeader(dayKey)
                val dayNames = groupItems.map { it.name }
                val allDayChecked = dayNames.isNotEmpty() && dayNames.all { it in selectedNames }
                item(span = { GridItemSpan(3) }, key = "hdr_$dayKey") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = friendlyTitle, color = LiquidPalette.TextPrimary, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(text = "${groupItems.size} 项", color = LiquidPalette.TextMuted, fontSize = 12.sp)
                        }
                        if (!isTrashMode) {
                            Text(
                                text = if (allDayChecked) "取消全选" else "全选当天", color = LiquidPalette.FireflyTeal,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier
                                    .clip(CircleShape).background(LiquidPalette.FireflyTeal.copy(alpha = 0.14f))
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
                items(groupItems, key = { "tl_${it.name}" }) { MediaTile(it) }
            }
        } else {
            items(fileItems, key = { "grid_${it.name}" }) { MediaTile(it) }
        }
    }
}

/** 配对卡片已展示的文件从普通列表移除；多选时还原成逐文件操作。 */
@Composable
private fun FilesSession.DirectoryList() {
    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (displayedFiles.isEmpty() && !loading && errorMsg == null) {
            item {
                DirectoryEmpty(if (isTrashMode) "回收站为空" else "当前无匹配文件，点击右上角上传文件")
            }
        }
        val pairEntries = if (
            studyPairMode &&
            !multiSelectMode &&
            StudyPairCardEngine.isEligibleForPairing(
                currentPath,
                protectedPath(currentPath),
                isTrashMode
            )
        ) {
            StudyPairCardEngine.buildStudyViewEntries(
                items = displayedFiles.map { f ->
                    StudyFileRef(
                        name = f.name, fullPath = childPath(f.name), isDir = f.isDir, size = f.size,
                        modified = f.modified
                    )
                },
                dirPath = currentPath, isProtected = protectedPath(currentPath), isTrash = isTrashMode
            )
        } else null
        val pairedCards = pairEntries?.filterIsInstance<StudyViewEntry.PairedCard>().orEmpty()
        val pairedNames = pairedCards.flatMap { listOf(it.primary.name, it.secondary.name) }.toSet()
        items(pairedCards, key = { "pair_${it.stem}" }) { pair ->
            val openStudyFile: (StudyFileRef) -> Unit = { ref ->
                val raw = displayedFiles.firstOrNull { it.name == ref.name }
                openFileFromWorkspace(ref.fullPath, ref.name, ref.size, raw)
            }
            StudyPairedItemCard(pair = pair, onOpenMd = openStudyFile, onOpenPdf = openStudyFile)
        }
        val listRenderFiles = if (pairedNames.isEmpty()) displayedFiles else displayedFiles.filter { it.name !in pairedNames }
        items(listRenderFiles, key = { it.name }) { item ->
            DirectoryFileRow(item)
        }
    }
}

@Composable
private fun DirectoryEmpty(message: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
        Text(message, color = LiquidPalette.TextMuted, fontSize = 14.sp)
    }
}

/** 行内缩略图和标记按需读取，网格与列表共用点击分流和多选规则。 */
@Composable
private fun FilesSession.DirectoryFileRow(item: NasFileItem) {
    val isChecked = item.name in selectedNames
    val kind = detectPreviewKind(item.name)
    val thumbUrl = thumbnail(item, kind)
    LiquidGlassCard(
        cornerRadius = 24.dp, contentPadding = 13.dp,
        tintColor = if (isChecked) LiquidPalette.FireflyTeal.copy(alpha = 0.16f) else Color.Transparent,
        modifier = Modifier.combinedClickable(
            onClick = { clickItem(item, kind, isChecked, grid = false) },
            onLongClick = { longPressItem(item, isChecked, grid = false) }
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (multiSelectMode) SelectionBadge(isChecked, Modifier.size(24.dp), grid = false)
            if (thumbUrl.isNotBlank()) {
                Box(
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(Color(0x28000000)),
                    contentAlignment = Alignment.Center
                ) {
                    FileThumbnail(item, thumbUrl, grid = false)
                    if (kind == PreviewKind.VIDEO) VideoBadge(Modifier.align(Alignment.BottomEnd), grid = false)
                }
            } else {
                val normItemPath = childPath(item.name)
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
                    text = item.name, color = LiquidPalette.TextPrimary, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                val normItemPath = childPath(item.name)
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
                    ""
                } else {
                    val tags = remember(tagVersion, activeTagScope, normItemPath, privatePaths) {
                        tagStore.getFileTags(activeTagScope, normItemPath, privatePaths)
                    }
                    if (tags.isNotEmpty()) "${formatSize(item.size)} · ${tags.joinToString(" ") { "#$it" }}" else formatSize(item.size)
                }
                if (sub.isNotBlank()) {
                    Text(sub, color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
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

/** 长按负责进入多选，普通点击按目录、回收站、图片、平板文档依次分流。 */
private fun FilesSession.toggleItem(name: String, checked: Boolean) {
    selectedNames = if (checked) selectedNames - name else selectedNames + name
}

private fun FilesSession.longPressItem(item: NasFileItem, checked: Boolean, grid: Boolean) {
    if (isTrashMode) return
    val startListSelection = !grid && !multiSelectMode
    multiSelectMode = true
    if (startListSelection) selectedNames = setOf(item.name) else toggleItem(item.name, checked)
}

private fun FilesSession.clickItem(item: NasFileItem, kind: PreviewKind, checked: Boolean, grid: Boolean) {
    when {
        multiSelectMode -> toggleItem(item.name, checked)
        item.isDir && (grid || !isTrashMode) -> {
            val next = childPath(item.name)
            scope.launch { loadDir(next, false) }
        }
        isTrashMode -> selectedItem = item
        kind == PreviewKind.IMAGE -> openGalleryAt(item.name)
        openDocumentsDirectly && kind in listOf(PreviewKind.TEXT, PreviewKind.PDF, PreviewKind.OFFICE) ->
            openFileFromWorkspace(TrashRecoveryEngine.joinPath(currentPath, item.name), item.name, item.size, item)
        else -> selectedItem = item
    }
}

@Composable
private fun FilesSession.MediaTile(item: NasFileItem) {
    val checked = item.name in selectedNames
    val kind = if (item.isDir) PreviewKind.OTHER else detectPreviewKind(item.name)
    GridMediaTile(
        item, thumbnail(item, kind), kind == PreviewKind.VIDEO, checked, multiSelectMode,
        onClick = { clickItem(item, kind, checked, grid = true) }, onLongClick = { longPressItem(item, checked, grid = true) }
    )
}

@Composable
internal fun WorkspaceItemName(name: String) {
    Text(name, color = LiquidPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun SelectionBadge(checked: Boolean, modifier: Modifier, grid: Boolean) {
    Icon(
        if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
        contentDescription = if (grid) null else if (checked) "已勾选" else "未勾选",
        tint = if (checked) LiquidPalette.FireflyTeal else if (grid) Color.White else LiquidPalette.TextMuted, modifier = modifier
    )
}

@Composable
private fun VideoBadge(modifier: Modifier, grid: Boolean) {
    Box(modifier.padding(if (grid) 5.dp else 2.dp).clip(CircleShape)
        .background(if (grid) Color(0xBB000000) else Color(0xAA000000)).padding(if (grid) 3.dp else 2.dp)) {
        Icon(Icons.Rounded.PlayArrow, if (grid) "视频" else null, tint = Color.White,
            modifier = Modifier.size(if (grid) 14.dp else 11.dp))
    }
}

@Composable
private fun FileThumbnail(item: NasFileItem, thumbUrl: String, grid: Boolean) {
    val context = LocalContext.current
    val request = remember(thumbUrl, grid) {
        val size = if (grid) 320 else 128
        ImageRequest.Builder(context).data(thumbUrl).size(size, size).precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565).allowRgb565(true).build()
    }
    val (icon, tint) = pickFileIcon(item)
    val fallback: @Composable () -> Unit = {
        if (grid) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(30.dp))
            }
        } else Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
    SubcomposeAsyncImage(
        model = request, contentDescription = item.name, contentScale = ContentScale.Crop,
        loading = { fallback() }, error = { fallback() }, modifier = Modifier.fillMaxSize()
    )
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
        cornerRadius = 22.dp, contentPadding = 0.dp,
        tintColor = if (isChecked) LiquidPalette.FireflyTeal.copy(alpha = 0.20f) else Color.Transparent, modifier = Modifier
            .fillMaxWidth().aspectRatio(1f).combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (thumbUrl.isNotBlank()) {
                FileThumbnail(item, thumbUrl, grid = true)
            } else {
                val (icon, tint) = pickFileIcon(item)
                Column(
                    modifier = Modifier.fillMaxSize().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = item.name, color = LiquidPalette.TextPrimary, fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (thumbUrl.isNotBlank()) {
                // 底部轻量文件名条
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99050914))
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Text(text = item.name, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (isVideo) VideoBadge(Modifier.align(Alignment.TopEnd), grid = true)
            if (multiSelectMode) SelectionBadge(isChecked, Modifier.align(Alignment.TopStart).padding(5.dp).size(20.dp), grid = true)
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
            ).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = if (highlighted) LiquidPalette.FireflyTeal else LiquidPalette.TextSecondary, modifier = Modifier.size(15.dp))
            Text(label, color = if (highlighted) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
