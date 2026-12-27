@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package io.github.auconputer.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.auconputer.app.data.*
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.glass.AnimatedPreviewDialogHost
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AppleDockRadius
import io.github.auconputer.app.ui.glass.AppleInputRadius
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LiquidProgressBar
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文件页弹窗、操作菜单、阅读器和工作区面板。每组只处理自己的输入、确认与关闭事件。
 * 需要改动目录的请求仍回到 FilesSession.loadDir，预览和传输复用账号对应的资源。
 */
/** 在删除结果与待核对清单中复用同一个账号状态；传输队列也必须遵守路径隐藏规则。 */
@Composable
internal fun FilesSession.TrashDialogs() {
    if (trashReport.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { trashReport = emptyList() }, title = { Text("回收站操作结果") },
            text = { LazyColumn(Modifier.heightIn(max = 420.dp)) { items(trashReport) { Text(it, Modifier.padding(vertical = 6.dp)) } } },
            confirmButton = { TextButton(onClick = { trashReport = emptyList() }) { Text("关闭") } }
        )
    }
    if (showPending) {
        AlertDialog(
            onDismissRequest = { showPending = false }, title = { Text("待核对项目") },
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
    if (showTransfers) TransferTasksDialog(account, { path -> protectedPath(path) }) { showTransfers = false }
}

/** 标签、颜色及批量重命名以当前目录为边界，成功移动后才迁移学习记录。 */
@Composable
internal fun FilesSession.MetadataDialogs() {
    tagEditTarget?.let { (relPath, itemName) ->
        FileTagEditorDialog(
            itemName = itemName, currentTags = tagStore.getFileTags(activeTagScope, relPath, privatePaths),
            existingScopeTags = tagStore.getAllTagsInScope(activeTagScope, privatePaths), onDismiss = { tagEditTarget = null },
            onSaveTags = { newTags ->
                tagStore.setFileTags(activeTagScope, relPath, newTags, privatePaths)
                tagEditTarget = null
                toast("标签已更新")
            }
        )
    }
    colorPickTarget?.let { (dirPath, dirName) ->
        FolderColorPickerDialog(
            folderName = dirName, currentColor = tagStore.getDirColor(activeTagScope, dirPath, privatePaths),
            onDismiss = { colorPickTarget = null },
            onSelectColor = { picked ->
                tagStore.setDirColor(activeTagScope, dirPath, picked?.key, privatePaths)
                colorPickTarget = null
                toast(if (picked != null) "目录已标色" else "已清除目录标色")
            }
        )
    }
    if (showRenamePlan) RenamePlanDialog(
        selected = displayedFiles.filter { it.name in effectiveSelected }, directory = files, path = currentPath,
        protected = { path -> protectedPath(path) },
        onRefreshDirectory = {
            if (activeHost.isBlank()) Result.failure(IllegalStateException("未连接到服务器"))
            else client.listDir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, currentPath, refresh = true)
                .onSuccess { fresh -> loadDir(currentPath, false) }
        },
        onRenameOne = { oldN, newN ->
            if (activeHost.isBlank()) Result.failure(IllegalStateException("未连接到服务器"))
            else {
                val full = childPath(oldN)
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
}

/** 文件操作按职责分组，保留原有弹窗的组合顺序和关闭路径。 */
@Composable
internal fun FilesSession.FileOperationDialogs() {
    if (showOfflineDialog) {
        OfflineDownloadDialog(
            config = config, defaultTargetDir = if (isTrashMode || currentPath == "/") "/Inbox/Downloads" else currentPath,
            onDismiss = {
                showOfflineDialog = false
                scope.launch { loadDir(currentPath, true) }
            }
        )
    }

    if (showPhotoBackupDialog) PhotoBackupDialog(onDismiss = { showPhotoBackupDialog = false })

    propertiesTarget?.let { (tPath, tName, tIsDir) ->
        val allowCopyProps = !isTrashMode &&
            privatePathsLoaded &&
            !StudyWorkspaceStore.isPathProtected(tPath, privatePaths)
        FolderPropertiesDialog(
            targetPath = tPath, targetName = tName, isDir = tIsDir, activeHost = activeHost, config = config,
            hubClient = hubClient, openListClient = client, allowCopy = allowCopyProps, onDismiss = { propertiesTarget = null }
        )
    }
    CreateItemDialog()
    DeleteRenameMoveDialogs()
    OperationProgressDialog()
    PrivateFolderDialogs()
}

/** 创建前验证名称和同名冲突；先刷新目录，再通过一次性事件打开新文本。 */
@Composable
private fun FilesSession.CreateItemDialog() {
    if (showMkdirDialog) {
        val kindTitle = when (createItemKind) {
            NewItemKind.FOLDER -> "新建文件夹"
            NewItemKind.TXT -> "新建文本文档 (.txt)"
            NewItemKind.MARKDOWN -> "新建 Markdown (.md)"
        }
        val previewName = TextDocCreationEngine.previewFinalName(mkdirName, createItemKind)
        FileActionDialog(
            kindTitle, if (isCreatingItem) "创建中..." else "创建", enabled = !isCreatingItem,
            onDismiss = {
                if (!isCreatingItem) {
                    showMkdirDialog = false
                    mkdirError = null
                    createInitialBytes = ByteArray(0)
                }
            },
            onCancel = {
                showMkdirDialog = false
                mkdirName = ""
                mkdirError = null
                createInitialBytes = ByteArray(0)
            },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mkdirName,
                        onValueChange = {
                            mkdirName = it
                            if (mkdirError != null) mkdirError = null
                        },
                        singleLine = true, enabled = !isCreatingItem, isError = mkdirError != null,
                        shape = RoundedCornerShape(AppleInputRadius),
                        placeholder = {
                            Text(
                                when (createItemKind) {
                                    NewItemKind.FOLDER -> "输入文件夹名称"
                                    NewItemKind.TXT -> "例如：复习笔记"
                                    NewItemKind.MARKDOWN -> "例如：错题整理"
                                },
                                color = LiquidPalette.TextMuted
                            )
                        },
                        supportingText = {
                            val errText = mkdirError
                            if (errText != null) {
                                Text(errText, color = LiquidPalette.DangerCoral, fontSize = 12.sp)
                            } else if (previewName.isNotBlank() && createItemKind != NewItemKind.FOLDER) {
                                Text("最终文件名：$previewName", color = LiquidPalette.FireflyTeal, fontSize = 12.sp)
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LiquidPalette.TextPrimary, unfocusedTextColor = LiquidPalette.TextPrimary,
                            focusedBorderColor = LiquidPalette.FireflyTeal, errorBorderColor = LiquidPalette.DangerCoral
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        ) {
            val check = TextDocCreationEngine.validateNewName(
                rawInput = mkdirName, kind = createItemKind, existingNames = files.map { it.name }
            )
            when (check) {
                is NewNameCheckResult.Invalid -> {
                    mkdirError = check.reason
                    return@FileActionDialog
                }
                is NewNameCheckResult.Conflict -> {
                    mkdirError = check.reason
                    return@FileActionDialog
                }
                is NewNameCheckResult.Valid -> {
                    if (activeHost.isBlank()) {
                        mkdirError = "当前未连接到服务器"
                        return@FileActionDialog
                    }
                    val finalName = check.finalName
                    val full = childPath(finalName)
                    isCreatingItem = true
                    scope.launch {
                        val res = if (createItemKind == NewItemKind.FOLDER) {
                            client.mkdir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, full).map { full }
                        } else {
                            client.createNewFileIfAbsent(
                                host = activeHost, port = config.nasPort, user = config.nasUsername, pass = config.nasPassword,
                                remoteDir = currentPath, fileName = finalName, initialBytes = createInitialBytes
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
                            if (createdKind != NewItemKind.FOLDER) {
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
    }
}

/** 批量删除只处理当前仍可见的名称。移动或改名完成后再同步路径记录。 */
@Composable
private fun FilesSession.DeleteRenameMoveDialogs() {
    if (showBatchDeleteConfirm) {
        val targets = displayedFiles.filter { it.name in effectiveSelected }.map { it.name }
        val count = targets.size
        FileActionDialog(
            if (isTrashMode) "确认永久删除？" else "移入回收站？", if (isTrashMode) "永久删除" else "移入回收站",
            onDismiss = { showBatchDeleteConfirm = false }, destructive = true,
            content = {
                Text(
                    if (isTrashMode) "即将彻底删除所选的 $count 个项目，无法恢复。"
                    else "将把所选的 $count 个项目移入回收站，随时可以一键还原。"
                )
            }
        ) {
            showBatchDeleteConfirm = false
            exitMultiSelect()
            scope.launch { deleteItemsWithTrash(targets) }
        }
    }

    if (showEmptyTrashConfirm) {
        FileActionDialog(
            "确认清空回收站？", "清空", onDismiss = { showEmptyTrashConfirm = false }, destructive = true,
            content = { Text("将永久删除可清理的项目，待核对项会保留。此操作不可恢复。") }
        ) {
            val allNames = files.map { it.name }
            showEmptyTrashConfirm = false
            scope.launch { deleteItemsWithTrash(allNames) }
        }
    }

    renameTarget?.let { target ->
        FileActionDialog(
            "重命名", "确定", onDismiss = { renameTarget = null }, content = { FileInput(renameText) { renameText = it } }
        ) {
            val newN = renameText.trim()
            renameTarget = null
            if (newN.isNotBlank() && newN != target.name) {
                val full = childPath(target.name)
                scope.launch {
                    client.rename(activeHost, config.nasPort, config.nasUsername, config.nasPassword, full, newN)
                        .onSuccess {
                            val newFull = childPath(newN)
                            studyStore.migrateRecordsOnPathChange(listOf(PathMoveRecord(full, newFull, target.isDir)))
                            loadDir(currentPath, true)
                        }
                        .onFailure { toast(it.message) }
                }
            }
        }
    }

    moveTargets?.let { names ->
        val desc = if (names.size == 1) "将「${names.first()}」移动到选定文件夹" else "将已选的 ${names.size} 个项目移动到选定文件夹"
        NasDirectoryPickerDialog(
            title = "移动到其他目录", subtitle = desc, confirmText = "移动到这里", initialPath = if (isTrashMode) "/" else currentPath,
            config = config,
            onConfirm = { dstDir ->
                moveTargets = null
                if (dstDir == currentPath) {
                    toast("目标目录与当前目录相同")
                } else {
                    exitMultiSelect()
                    val movingSnapshot = files.associateBy { it.name }
                    scope.launch {
                        client.move(activeHost, config.nasPort, config.nasUsername, config.nasPassword, currentPath, dstDir, names)
                            .onSuccess {
                                val moves = names.map { n ->
                                    val oldP = childPath(n)
                                    val newP = if (dstDir == "/") "/$n" else "${dstDir.trimEnd('/')}/$n"
                                    PathMoveRecord(oldP, newP, movingSnapshot[n]?.isDir == true)
                                }
                                studyStore.migrateRecordsOnPathChange(moves)
                                toast("已移动 ${names.size} 项到 $dstDir")
                                loadDir(currentPath, true)
                            }
                            .onFailure { longToast("移动失败: ${it.message}") }
                    }
                }
            },
            onDismiss = { moveTargets = null }
        )
    }
}

/** 长任务沿用同一个忙碌提示，服务端提供字节进度时优先展示实际进度。 */
@Composable
private fun FilesSession.OperationProgressDialog() {
    busyLabel?.let { label ->
        val prog = archiveProgress
        AlertDialog(
            onDismissRequest = {}, shape = RoundedCornerShape(AppleCardRadius), containerColor = LiquidPalette.DialogSurface,
            titleContentColor = LiquidPalette.TextPrimary, title = { Text("正在处理", fontWeight = FontWeight.Bold) },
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
                            text = "${prog.percent.toInt()}% · $speedStr · $sizeStr", color = LiquidPalette.FireflyTeal,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                        if (prog.currentFile.isNotBlank()) {
                            Text(
                                text = "当前：${prog.currentFile}", color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }
}

/** 隐私目录是进入前验证，不是压缩加密。验证通过后回到原本想进入的目标路径。 */
@Composable
private fun FilesSession.PrivateFolderDialogs() {
    // 0ms 隐私文件夹进入验证弹窗（不压缩，输对密码直接进目录看原图/原视频）
    privateEnterTarget?.let { (lockedRoot, targetPath) ->
        FileActionDialog(
            "隐私文件夹验证", "验证进入", onDismiss = { privateEnterTarget = null }, password = true,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("「$lockedRoot」已开启隐私保护，请输入密码直接进入：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    FileInput(privateEnterPwd, "隐私密码") { privateEnterPwd = it }
                }
            }
        ) {
            val pwd = privateEnterPwd
            if (pwd.isEmpty()) return@FileActionDialog
            scope.launch {
                hubClient.verifyPrivateFolder(activeHost, config.hubPort, config.hubToken, lockedRoot, pwd)
                    .onSuccess {
                        unlockedPrivatePaths = unlockedPrivatePaths + lockedRoot
                        privateEnterTarget = null
                        privateEnterPwd = ""
                        loadDir(targetPath, false)
                    }
                    .onFailure { toast(it.message ?: "密码错误") }
            }
        }
    }

    // 设置隐私文件夹密码弹窗（0 秒生效，不压缩文件）
    privateSetupTarget?.let { (fullPath, dirName) ->
        FileActionDialog(
            "设为隐私文件夹「$dirName」", "立即上锁",
            onDismiss = { privateSetupTarget = null }, password = true, accent = LiquidPalette.FireflyGold,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("无需压缩、0 秒生效！设置后点击该文件夹需输入密码才能直接进入浏览。", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    FileInput(privateSetupPwd1, "设置隐私密码（至少 4 位）") { privateSetupPwd1 = it }
                    FileInput(privateSetupPwd2, "再次确认密码") { privateSetupPwd2 = it }
                }
            }
        ) {
            if (!passwordsMatch(privateSetupPwd1, privateSetupPwd2)) return@FileActionDialog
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
                        toast("已将「$dirName」设为隐私文件夹")
                    }
                    .onFailure { longToast("设置失败: ${it.message}") }
            }
        }
    }

    // 取消隐私文件夹保护弹窗（需验证原密码）
    privateRemoveTarget?.let { (fullPath, dirName) ->
        FileActionDialog(
            "取消隐私保护「$dirName」", "解除保护", onDismiss = { privateRemoveTarget = null }, password = true,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("请输入原隐私密码以解除该文件夹的密码锁：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    FileInput(privateRemovePwd, "原隐私密码") { privateRemovePwd = it }
                }
            }
        ) {
            val pwd = privateRemovePwd
            if (pwd.isEmpty()) return@FileActionDialog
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
                        toast("已取消「$dirName」隐私保护")
                    }
                    .onFailure { toast(it.message ?: "密码错误") }
            }
        }
    }
}

private fun FilesSession.passwordsMatch(first: String, second: String): Boolean {
    val error = when {
        first.length < 4 -> "密码至少需要 4 位字符"
        first != second -> "两次输入的密码不一致"
        else -> return true
    }
    toast(error)
    return false
}

/** 仅下载可分享的普通文件，通过 FileProvider 临时授予读取权，不向外暴露本地文件路径。 */
internal fun FilesSession.startShareBatch(targetItems: List<NasFileItem>) {
    val onlyFiles = targetItems.filter { !it.isDir }
    if (onlyFiles.isEmpty()) {
        toast("文件夹无法直接转发，请选择具体文件")
        return
    }
    if (onlyFiles.size < targetItems.size) toast("已自动跳过文件夹，准备转发 ${onlyFiles.size} 个文件")
    busyLabel = "正在从终端拉取 (1/${onlyFiles.size})：${onlyFiles.first().name}"
    scope.launch {
        val cachedFiles = mutableListOf<File>()
        var failMsg: String? = null
        for ((idx, f) in onlyFiles.withIndex()) {
            val full = childPath(f.name)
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
        if (cachedFiles.isNotEmpty()) shareFilesToOtherApp(context, cachedFiles) else longToast("转发失败: ${failMsg ?: "未知错误"}")
    }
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
    }.onFailure { Toast.makeText(context, "调起系统分享失败: ${it.message}", Toast.LENGTH_LONG).show() }
}

/** 轮询任务是当前压缩协程的子任务，不能挂到页面作用域，否则结束操作后仍可能继续请求。 */
private suspend fun <T> FilesSession.runArchive(owner: CoroutineScope, action: suspend () -> Result<T>): Result<T> {
    val pollJob = owner.launch {
        while (isActive) {
            delay(350L)
            hubClient.fetchArchiveProgress(activeHost, config.hubPort, config.hubToken)
                .onSuccess { p -> archiveProgress = p }
        }
    }
    return try {
        action()
    } finally {
        // 操作抛错或被取消时也要撤销轮询，不能让旧进度一直遮住文件页。
        pollJob.cancel()
        archiveProgress = null
        busyLabel = null
    }
}

private fun FilesSession.startCompress(names: List<String>, password: String = "") {
    if (names.isEmpty()) return
    busyLabel = if (password.isNotEmpty()) {
        "正在服务端 AES-256 加密压缩 (${names.size} 项)..."
    } else {
        "正在服务端在线压缩 (${names.size} 项)..."
    }
    archiveProgress = ArchiveProgressResult(active = true, op = "compress")
    scope.launch {
        val res = runArchive(this) {
            hubClient.compressItems(activeHost, config.hubPort, config.hubToken, currentPath, names, password = password)
        }
        res.onSuccess { outPath ->
            val tag = if (password.isNotEmpty()) "加密压缩完成" else "压缩完成"
            longToast("$tag：$outPath")
            loadDir(currentPath, true)
        }.onFailure { longToast("压缩失败: ${it.message}") }
    }
}

private fun FilesSession.startExtract(fullPath: String, fileName: String, password: String = "") {
    busyLabel = "正在服务端在线解压「$fileName」..."
    archiveProgress = ArchiveProgressResult(active = true, op = "extract")
    scope.launch {
        val res = runArchive(this) {
            hubClient.extractArchive(activeHost, config.hubPort, config.hubToken, fullPath, password = password)
        }
        res.onSuccess { (cnt, dst) ->
            longToast("解压完成 ($cnt 个文件) -> $dst")
            loadDir(currentPath, true)
        }.onFailure { err ->
            val msg = err.message ?: "解压失败"
            if (msg.startsWith("NEED_PASSWORD:")) {
                extractPasswordTarget = fullPath to fileName
                extractPasswordInput = ""
                toast(msg.removePrefix("NEED_PASSWORD:"))
            } else {
                longToast("解压失败: $msg")
            }
        }
    }
}

private fun FilesSession.startVaultLock(fullPath: String, dirName: String, password: String, removeSource: Boolean) {
    busyLabel = "正在 AES-256 加密文件夹「$dirName」..."
    scope.launch {
        hubClient.lockFolderVault(activeHost, config.hubPort, config.hubToken, fullPath, password, removeSource)
            .onSuccess { (vaultPath, cnt) ->
                busyLabel = null
                longToast("已加密保险箱 ($cnt 个文件)：$vaultPath")
                loadDir(currentPath, true)
            }
            .onFailure {
                busyLabel = null
                longToast("加密失败: ${it.message}")
            }
    }
}

private fun FilesSession.startVaultUnlock(fullPath: String, fileName: String, password: String, removeVault: Boolean) {
    busyLabel = "正在解锁保险箱「$fileName」..."
    scope.launch {
        hubClient.unlockFolderVault(activeHost, config.hubPort, config.hubToken, fullPath, password, removeVault)
            .onSuccess { (cnt, dst) ->
                busyLabel = null
                longToast("已解锁还原 ($cnt 个文件) -> $dst")
                loadDir(currentPath, true)
            }
            .onFailure {
                busyLabel = null
                longToast("解锁失败: ${it.message}")
            }
    }
}

/** 压缩密码可选，解锁与保险箱密码不可为空；删除源文件等选项只随本次确认提交。 */
@Composable
internal fun FilesSession.ArchiveDialogs() {
    // 打包压缩弹窗（可选 AES-256 加密密码）
    compressPromptTargets?.let { targets ->
        FileActionDialog(
            "打包压缩（${targets.size} 项）", if (compressPasswordInput.isNotEmpty()) "加密压缩" else "开始压缩",
            onDismiss = { compressPromptTargets = null }, password = true,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "输入密码将生成 AES-256 加密 ZIP（兼容 7-Zip / WinRAR）；留空则普通压缩。", color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                    FileInput(compressPasswordInput, "可选压缩密码（留空不加密）") { compressPasswordInput = it }
                }
            }
        ) {
            val pwd = compressPasswordInput
            compressPromptTargets = null
            compressPasswordInput = ""
            startCompress(targets, pwd)
        }
    }

    // 加密压缩包解压密码弹窗
    extractPasswordTarget?.let { (fullPath, fileName) ->
        FileActionDialog(
            "输入解压密码", "解密解压", onDismiss = { extractPasswordTarget = null }, password = true,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("「$fileName」受密码保护，请输入密码在线解密解压：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    FileInput(extractPasswordInput, "解压密码") { extractPasswordInput = it }
                }
            }
        ) {
            val pwd = extractPasswordInput
            if (pwd.isEmpty()) return@FileActionDialog
            extractPasswordTarget = null
            extractPasswordInput = ""
            startExtract(fullPath, fileName, pwd)
        }
    }

    // 文件夹 AES-256 保险箱加密弹窗
    vaultLockTarget?.let { (fullPath, dirName) ->
        FileActionDialog(
            "加密文件夹「$dirName」", "立即加密",
            onDismiss = { vaultLockTarget = null }, password = true, accent = LiquidPalette.FireflyGold,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "使用 AES-256 将整个目录打包为「$dirName.vault.zip」保险箱，密码请务必牢记（服务器不存明文密码）。", color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                    FileInput(vaultLockPwd1, "设置加密密码") { vaultLockPwd1 = it }
                    FileInput(vaultLockPwd2, "再次确认密码") { vaultLockPwd2 = it }
                    RemovalOption("加密落盘校验后删除原明文文件夹", vaultLockRemoveSrc) { vaultLockRemoveSrc = it }
                }
            }
        ) {
            if (!passwordsMatch(vaultLockPwd1, vaultLockPwd2)) return@FileActionDialog
            val pwd = vaultLockPwd1
            val rm = vaultLockRemoveSrc
            vaultLockTarget = null
            vaultLockPwd1 = ""
            vaultLockPwd2 = ""
            startVaultLock(fullPath, dirName, pwd, rm)
        }
    }

    // 保险箱解密解锁弹窗
    vaultUnlockTarget?.let { (fullPath, fileName) ->
        FileActionDialog(
            "解锁加密保险箱", "解锁还原", onDismiss = { vaultUnlockTarget = null }, password = true,
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("输入密码将「$fileName」解密还原为正常文件夹：", color = LiquidPalette.TextSecondary, fontSize = 12.sp)
                    FileInput(vaultUnlockPwd, "保险箱密码") { vaultUnlockPwd = it }
                    RemovalOption("解锁还原成功后删除原 .vault.zip 保险箱", vaultUnlockRemoveVault) { vaultUnlockRemoveVault = it }
                }
            }
        ) {
            val pwd = vaultUnlockPwd
            if (pwd.isEmpty()) return@FileActionDialog
            val rm = vaultUnlockRemoveVault
            vaultUnlockTarget = null
            vaultUnlockPwd = ""
            startVaultUnlock(fullPath, fileName, pwd, rm)
        }
    }
}

@Composable
private fun FilesSession.ItemAction(
    text: String, icon: ImageVector, start: Color = LiquidPalette.InkGlassFill,
    end: Color = LiquidPalette.InkGlassFill, modifier: Modifier = Modifier.fillMaxWidth(),
    action: () -> Unit
) {
    LiquidGlassButton(text, icon, start, end, modifier = modifier) {
        selectedItem = null
        action()
    }
}

/** 单项菜单依据文件类型、回收站状态及隐私边界展示操作；执行操作前先收起菜单。 */
@Composable
internal fun FilesSession.ItemActionsSheet() {
    // ItemAction 会先清空 selectedItem。单独保留点击时的完整路径，不能依赖已关闭的菜单重算。
    val sharePath = remember(config, activeHost, currentPath) { mutableStateOf<String?>(null) }
    sharePath.value?.let { path ->
        if (!isTrashMode && privatePathsLoaded && !protectedPath(path)) {
            ShareLinkDialog(path) { sharePath.value = null }
        } else {
            LaunchedEffect(path) { sharePath.value = null }
        }
    }
    selectedItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { selectedItem = null },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface, contentColor = LiquidPalette.TextPrimary
        ) {
            val fullPath = childPath(item.name)
            val normFullPath = StudyWorkspaceStore.normalizeNasPath(fullPath)
            val isVaultItem = isVaultFile(item.name) || item.name.lowercase(Locale.ROOT).endsWith(".auvault")
            val isProtectedForPathCopy = isTrashMode ||
                isVaultItem ||
                !privatePathsLoaded ||
                StudyWorkspaceStore.isPathProtected(normFullPath, privatePaths)
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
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
                    ItemAction("还原到原目录", Icons.Rounded.RestoreFromTrash, Color(0xFF0EA5E9), LiquidPalette.FireflyTeal) {
                        scope.launch { restoreFromTrash(item.name) }
                    }
                    ItemAction("永久彻底删除", Icons.Rounded.DeleteForever, Color(0xFFBE123C), Color(0xFF9F1239)) {
                        scope.launch { deleteItemsWithTrash(listOf(item.name)) }
                    }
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
                            ItemAction(previewLabel, Icons.Rounded.PlayCircle, Color(0xFF0EA5E9), LiquidPalette.FireflyTeal) {
                                if (kind == PreviewKind.IMAGE) {
                                    openGalleryAt(item.name)
                                } else if (kind == PreviewKind.VIDEO || kind == PreviewKind.AUDIO) {
                                    playMediaWithDirQueue(item, kind == PreviewKind.VIDEO, displayedFiles)
                                } else {
                                openFileFromWorkspace(fullPath, item.name, item.size, item)
                                }
                            }
                        }
                        if (isVaultFile(item.name)) {
                            ItemAction("解锁保险箱", Icons.Rounded.LockOpen, Color(0xFFD97706), Color(0xFFF59E0B)) {
                                vaultUnlockPwd = ""
                                vaultUnlockRemoveVault = false
                                vaultUnlockTarget = fullPath to item.name
                            }
                        }
                        if (isArchiveFile(item.name)) {
                            ItemAction("在线解压", Icons.Rounded.Unarchive, Color(0xFF7C3AED), Color(0xFF2563EB)) {
                                startExtract(fullPath, item.name)
                            }
                        }
                        if (kind == PreviewKind.VIDEO || kind == PreviewKind.AUDIO) {
                            ItemAction("用外部播放器打开", Icons.AutoMirrored.Rounded.OpenInNew,
                                Color(0x33475569), Color(0x33334155)) {
                                scope.launch {
                                    resolveDirectOrFetchUrl(item, fullPath)
                                        .onSuccess { url -> openStreamInExternalApp(context, url, kind, item.name) }
                                }
                            }
                        }
                        ItemAction("转发给其他应用", Icons.Rounded.Share, Color(0xFF0284C7), Color(0xFF0D9488)) {
                            startShareBatch(listOf(item))
                        }
                        ItemAction("后台下载", Icons.Rounded.Download) {
                            TransferService.startDownload(context, fullPath, item.name)
                            toast("已转入后台下载")
                        }
                        if (!isProtectedForPathCopy) {
                            if (!protectedPath(normFullPath)) {
                                ItemAction("临时外链分享", Icons.Rounded.Link, LiquidPalette.FireflyTeal) {
                                    sharePath.value = normFullPath
                                }
                            }
                            ItemAction("复制直链地址", Icons.Rounded.Link, Color(0x3338BDF8), Color(0x332DD4BF)) {
                                scope.launch {
                                    resolveDirectOrFetchUrl(item, fullPath)
                                        .onSuccess { url ->
                                            copyToClipboardSafe("url", url, "直链已复制")
                                        }
                                }
                            }
                        }
                    }

                    // 通用：仅非隐私/非回收站/非保险箱时展示复制文件名与复制网盘路径
                    if (!isProtectedForPathCopy) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton("复制文件名", Icons.Rounded.ContentCopy,
                                Color(0x2E38BDF8), Color(0x2E2DD4BF), modifier = Modifier.weight(1f)) {
                                if (copyToClipboardSafe("filename", item.name, "已复制文件名")) selectedItem = null
                            }
                            LiquidGlassButton("复制网盘路径", Icons.Rounded.ContentCopy,
                                Color(0x2E64748B), Color(0x2E475569), modifier = Modifier.weight(1f)) {
                                if (copyToClipboardSafe("path", normFullPath, "已复制网盘路径")) selectedItem = null
                            }
                        }
                    }

                    // 文件夹专属：0 秒瞬时隐私密码锁
                    if (item.isDir) {
                        val normDir = if (fullPath == "/") "/" else fullPath.trimEnd('/')
                        val isPrivate = normDir in privatePaths
                        if (!isPrivate) {
                            ItemAction("设为隐私文件夹", Icons.Rounded.Lock, Color(0xFFD97706), Color(0xFFB45309)) {
                                privateSetupPwd1 = ""
                                privateSetupPwd2 = ""
                                privateSetupTarget = normDir to item.name
                            }
                        } else {
                            if (normDir in unlockedPrivatePaths) {
                                ItemAction("重新锁定文件夹", Icons.Rounded.Lock, Color(0xFFD97706), Color(0xFFB45309)) {
                                    unlockedPrivatePaths = unlockedPrivatePaths - normDir
                                    toast("已重新锁定「${item.name}」")
                                }
                            }
                            ItemAction("取消隐私保护", Icons.Rounded.LockOpen, Color(0xFF0284C7), Color(0xFF0D9488)) {
                                privateRemovePwd = ""
                                privateRemoveTarget = normDir to item.name
                            }
                        }
                    }

                    // 收藏与离线常驻快捷操作（隐私/回收站/保险箱不可写入）
                    if (!isProtectedForPathCopy) {
                        val isFav = favoriteItems.any { it.fullPath == normFullPath }
                        val isPinned = pinnedItems.any { it.fullPath == normFullPath }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(if (isFav) "取消收藏" else "收藏", if (isFav) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                if (isFav) LiquidPalette.FireflyGold else LiquidPalette.SecondarySurface, modifier = Modifier.weight(1f)) {
                                val added = studyStore.toggleFavorite(normFullPath, item.name, item.isDir, item.size)
                                selectedItem = null
                                Toast.makeText(
                                    context,
                                    if (added) "已加入收藏夹" else "已移出收藏夹",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            if (!item.isDir) {
                                ItemAction(if (isPinned) "取消离线常驻" else "标为离线常驻", Icons.Rounded.OfflinePin,
                                    if (isPinned) LiquidPalette.FireflyTeal else LiquidPalette.SecondarySurface, modifier = Modifier.weight(1f)) {
                                    pinFileOffline(item, normFullPath)
                                }
                            }
                        }
                    }

                    // 属性统计与历史版本
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ItemAction("查看属性", Icons.Rounded.Info,
                            Color(0x3338BDF8), Color(0x332DD4BF), modifier = Modifier.weight(1f)) {
                            propertiesTarget = Triple(fullPath, item.name, item.isDir)
                        }
                        if (!item.isDir && !protectedPath(fullPath)) {
                            ItemAction("历史版本", Icons.Rounded.History,
                                Color(0x33A855F7), Color(0x3338BDF8), modifier = Modifier.weight(1f)) {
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
                        }
                    }

                    if (!protectedPath(fullPath) && !isTrashMode) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.isDir) {
                                ItemAction("目录标色", Icons.Rounded.Palette,
                                    LiquidPalette.SecondarySurface, modifier = Modifier.weight(1f)) {
                                    colorPickTarget = fullPath to item.name
                                }
                            } else {
                                ItemAction("文件标签", Icons.Rounded.Label,
                                    LiquidPalette.SecondarySurface, modifier = Modifier.weight(1f)) {
                                    tagEditTarget = fullPath to item.name
                                }
                            }
                        }
                    }

                    // 网盘内文件操作：复制到目录 / 剪切 / 移动
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ItemAction("复制到目录", Icons.Rounded.ContentCopy,
                            Color(0xFF0369A1), Color(0xFF0284C7), modifier = Modifier.weight(1f)) {
                            clipboard = NasClipboard(currentPath, listOf(item.name), isCut = false)
                            toast("已复制，进入目标目录点「粘贴」")
                        }
                        ItemAction("剪切", Icons.Rounded.ContentCut,
                            Color(0xFF4338CA), Color(0xFF6366F1), modifier = Modifier.weight(1f)) {
                            clipboard = NasClipboard(
                                currentPath,
                                listOf(item.name),
                                isCut = true, dirNames = if (item.isDir) setOf(item.name) else emptySet()
                            )
                            toast("已剪切，进入目标目录点「粘贴」")
                        }
                        ItemAction("移动", Icons.AutoMirrored.Rounded.DriveFileMove,
                            Color(0xFF1D4ED8), Color(0xFF0284C7), modifier = Modifier.weight(1f)) {
                            moveTargets = listOf(item.name)
                        }
                    }

                    // 压缩 / 重命名 / 移入回收站
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ItemAction("压缩", Icons.Rounded.FolderZip,
                            Color(0xFF6D28D9), Color(0xFF4F46E5), modifier = Modifier.weight(1f)) {
                            compressPasswordInput = ""
                            compressPromptTargets = listOf(item.name)
                        }
                        ItemAction("重命名", Icons.Rounded.DriveFileRenameOutline,
                            Color(0xFF475569), Color(0xFF334155), modifier = Modifier.weight(1f)) {
                            renameTarget = item
                            renameText = item.name
                        }
                        ItemAction("删除", Icons.Rounded.Delete,
                            Color(0xFFBE123C), Color(0xFF9F1239), modifier = Modifier.weight(0.95f)) {
                            scope.launch { deleteItemsWithTrash(listOf(item.name)) }
                        }
                    }
                }
            }
        }
    }
}

/** HTML、电子书和压缩包统一由动画宿主管理关闭，避免退出动画期间提前丢失参数。 */
@Composable
internal fun FilesSession.WebAndArchivePreviews() {
    AnimatedPreviewDialogHost(
        targetState = previewHtml, onDismissRequest = { previewHtml = null }
    ) { (name, url, fullPath), requestClose ->
        HtmlReaderDialog(
            fileName = name, fileUrl = url, fullPath = fullPath,
            onDocumentLoaded = { record(fullPath, name, PreviewKind.HTML, openedItem?.size ?: 0L) },
            onDownload = { downloadPreview(fullPath, name, requestClose) }, onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewEpub, onDismissRequest = { previewEpub = null }
    ) { (name, url, fullPath), requestClose ->
        EpubReaderDialog(
            fileName = name, fileUrl = url, fullPath = fullPath,
            onDocumentLoaded = { record(fullPath, name, PreviewKind.EPUB, openedItem?.size ?: 0L) },
            onDownload = { downloadPreview(fullPath, name, requestClose) }, onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = previewArchive, onDismissRequest = { previewArchive = null }
    ) { (name, url, fullPath), requestClose ->
        ZipBrowserDialog(
            fileName = name, fileUrl = url, fullPath = fullPath,
            onArchiveLoaded = { record(fullPath, name, PreviewKind.ARCHIVE, openedItem?.size ?: 0L) },
            onDownload = { downloadPreview(fullPath, name, requestClose) }, onDismiss = requestClose
        )
    }
}

private fun SplitDocKind.previewKind() = when (this) {
    SplitDocKind.PDF -> PreviewKind.PDF
    SplitDocKind.TEXT -> PreviewKind.TEXT
    SplitDocKind.OFFICE -> PreviewKind.OFFICE
    SplitDocKind.IMAGE -> PreviewKind.IMAGE
}

/** 分屏先打开左页，异步解析同伴文档；返回时校验左页身份，不覆盖用户已选的右页。 */
private fun FilesSession.enterDualSplitFrom(
    name: String,
    url: String,
    fullPath: String,
    kind: SplitDocKind
) {
    val leftItem = openedItem ?: files.firstOrNull { it.name == name }
    val leftSpec = SplitDocSpec(
        name = name, url = url, fullPath = fullPath, kind = kind,
        remoteSize = leftItem?.size ?: -1L, remoteModified = leftItem?.modified.orEmpty(),
        isProtected = protectedPath(fullPath)
    )
    val autoCompanion = matchingDoc(fullPath)
    closeReaders()
    dualSplitSession = DualSplitSession(left = leftSpec, right = null, ratio = DualSplitLogic.DEFAULT_RATIO)
    if (autoCompanion != null) {
        val rightKind = DualSplitLogic.detectSplitKind(autoCompanion.targetItem.name)
        if (rightKind != null) {
            scope.launch {
                val rightPath = autoCompanion.targetFullPath
                val localCached = withContext(Dispatchers.IO) {
                    studyStore.inspectCachedFile(
                        rightPath, autoCompanion.targetItem.size,
                        autoCompanion.targetItem.modified.takeIf { it.isNotBlank() }
                    ).takeIf { it.freshness == CacheFreshness.FRESH }?.file
                }
                val resolvedUrl = localCached?.let { Uri.fromFile(it).toString() }
                    ?: resolveDirectOrFetchUrl(autoCompanion.targetItem, rightPath).getOrNull()
                if (!resolvedUrl.isNullOrBlank()) {
                    val cur = dualSplitSession
                    if (cur != null && cur.left.fullPath == leftSpec.fullPath && cur.right == null) {
                        dualSplitSession = cur.copy(
                            right = SplitDocSpec(
                                name = autoCompanion.targetItem.name, url = resolvedUrl, fullPath = rightPath,
                                kind = rightKind, remoteSize = autoCompanion.targetItem.size,
                                remoteModified = autoCompanion.targetItem.modified, isProtected = protectedPath(rightPath)
                            )
                        )
                    }
                }
            }
        }
    }
}

/** 画廊、文本与 PDF 共用打开记录与下载回调。保留 PDF 的远端大小提示，供大文件按页加载。 */
@Composable
internal fun FilesSession.DocumentPreviews() {
    AnimatedPreviewDialogHost(
        targetState = previewGallery, onDismissRequest = { previewGallery = null }
    ) { (galleryItems, startIdx), requestClose ->
        ImagePreviewDialog(

            onImageDisplayed = { photo ->
                record(photo.fullPath, photo.name, PreviewKind.IMAGE, files.firstOrNull { it.name == photo.name }?.size ?: 0L)
            },
            photos = galleryItems, initialIndex = startIdx,
            onResolveOriginalUrl = { fullPath ->
                val matched = files.firstOrNull { f ->
                    val fp = childPath(f.name)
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
                toast("已转入后台下载: ${photo.name}")
            },
            onDismiss = requestClose
        )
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
            fileName = name, fileUrl = url, fullPath = fullPath,
            remoteSize = openedItem?.size ?: -1L, remoteModified = openedItem?.modified.orEmpty(),

            onDocumentLoaded = { record(fullPath, name, PreviewKind.TEXT, openedItem?.size ?: 0L) },
            companionLabel = match?.actionLabel, onSwitchCompanion = match?.let { { switchDoc(it) } },
            onOpenSplitView = { enterDualSplitFrom(name, url, fullPath, SplitDocKind.TEXT) },
            startInEditMode = textStartInEditMode, initialHighlightLine = textInitialHighlightLine,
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
            fileName = name, fileUrl = url, fullPath = fullPath, remoteSize = curSize, remoteModified = curMod,

            onSaveToNas = { file, overwrite -> saveEditedFileToNas(fullPath, name, file, overwrite, openedItem) },
            onDocumentLoaded = { record(fullPath, name, PreviewKind.PDF, openedItem?.size ?: 0L) },
            companionLabel = match?.actionLabel, onSwitchCompanion = match?.let { { switchDoc(it) } },
            onOpenSplitView = { enterDualSplitFrom(name, url, fullPath, SplitDocKind.PDF) },
            initialPageOverride = pdfInitialPageOverride, cloudRelayLabel = pdfCloudRelay?.first,
            cloudRelayPage = pdfCloudRelay?.second, onDismissCloudRelay = { pdfCloudRelay = null },
            onPageProgressChanged = { pageIdx, totalPages ->
                if (!protectedPath(fullPath) && activeHost.isNotBlank() && fingerprint.isNotBlank()) {
                    scope.launch {
                        hubClient.pushReadingProgress(
                            activeHost, config.hubPort,
                            config.hubToken,
                            CloudReadingProgress(
                                scopeKey = account, path = fullPath, kind = "PDF", position = pageIdx.toLong(),
                                total = totalPages.toLong(),
                                ratio = if (totalPages > 0) pageIdx.toDouble() / totalPages.toDouble() else 0.0,
                                versionFingerprint = fingerprint, deviceId = localDeviceId, deviceName = localDeviceName,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                }
            },
            onDownload = { downloadPreview(fullPath, name, requestClose) },
            onOpenExternal = { openStreamInExternalApp(context, url, PreviewKind.PDF, name) },
            onDismiss = {
                pdfInitialPageOverride = null
                pdfCloudRelay = null
                requestClose()
            }
        )
    }
}

/** 历史版本和全文索引各自维护加载状态，重建或恢复结束后再刷新相关结果。 */
@Composable
internal fun FilesSession.HistoryAndIndexDialogs() {
    versionTarget?.let { (vPath, vName) ->
        FileVersionsDialog(
            fileName = vName, loading = versionLoading, result = versionResult, errorMsg = versionError,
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
                    val outName = EditDraftEngine.buildVersionDownloadFileName(vName, ts)
                    hubClient.downloadFileVersionToDownloads(
                        context = context, host = activeHost, port = config.hubPort, token = config.hubToken, relPath = vPath,
                        versionId = entry.versionId, fileName = outName
                    )
                        .onSuccess { savedRel ->
                            longToast("已下载旧版：$savedRel")
                        }
                        .onFailure { longToast("下载失败: ${it.message}") }
                    versionBusyId = null
                }
            },
            onRestoreCopy = { entry ->
                versionBusyId = entry.versionId
                scope.launch {
                    hubClient.restoreFileVersionCopy(activeHost, config.hubPort, config.hubToken, vPath, entry.versionId)
                        .onSuccess { restoredName ->
                            longToast("已恢复为副本：$restoredName")
                            loadDir(currentPath, true)
                        }
                        .onFailure { longToast("恢复失败: ${it.message}") }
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
                        .onFailure { longToast("删除失败: ${it.message}") }
                    versionBusyId = null
                }
            },
            onDismiss = { versionTarget = null }
        )
    }

    if (showFtsManager) {
        FtsIndexManagerDialog(
            currentDir = currentPath, status = ftsStatus, loading = ftsStatusLoading, rebuilding = ftsRebuilding,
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
                            toast("已加入索引目录：$currentPath")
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
                            toast("全文索引已刷新：共 ${res.indexedDocs} 篇")
                        }
                        .onFailure { ftsError = it.message ?: "刷新索引失败" }
                    ftsRebuilding = false
                }
            },
            onDismiss = { showFtsManager = false }
        )
    }
}

/** Office 与双栏阅读复用当前账号的缓存及隐私判定。 */
@Composable
internal fun FilesSession.OfficeAndSplitPreviews() {
    AnimatedPreviewDialogHost(
        targetState = previewOffice, onDismissRequest = { previewOffice = null }
    ) { (name, url, fullPath), requestClose ->
        OfficePreviewDialog(
            fileName = name, fileUrl = url,
            remoteSize = openedItem?.size ?: -1L, remoteModified = openedItem?.modified.orEmpty(),

            onDocumentLoaded = { record(fullPath, name, PreviewKind.OFFICE, openedItem?.size ?: 0L) }, fullPath = fullPath,
            onOpenSplitView = { enterDualSplitFrom(name, url, fullPath, SplitDocKind.OFFICE) },
            onDownload = { downloadPreview(fullPath, name, requestClose) },
            onOpenExternal = { openStreamInExternalApp(context, url, PreviewKind.OFFICE, name) },
            onSaveToNas = { file, overwrite -> saveEditedFileToNas(fullPath, name, file, overwrite, openedItem) },
            onDismiss = requestClose
        )
    }

    AnimatedPreviewDialogHost(
        targetState = dualSplitSession, onDismissRequest = { dualSplitSession = null }
    ) { splitSession, requestClose ->
        DualDocumentSplitDialog(
            session = splitSession,
            initialBrowseDir = splitSession.left.fullPath.substringBeforeLast('/', "").ifBlank { currentPath },
            initialDirFiles = files, isProtectedPath = { path -> protectedPath(path) },
            onListDirectory = { dirPath ->
                client.listDir(activeHost, config.nasPort, config.nasUsername, config.nasPassword, dirPath, refresh = false)
            },
            onResolveSplitDoc = { dirPath, item ->
                runCatching {
                    val kind = DualSplitLogic.detectSplitKind(item.name)
                        ?: error("暂不支持对照该文件格式")
                    val fp = DualSplitLogic.joinPath(dirPath, item.name)
                    val localCached = withContext(Dispatchers.IO) {
                        studyStore.inspectCachedFile(
                            fp, item.size,
                            item.modified.takeIf { it.isNotBlank() }
                        ).takeIf { it.freshness == CacheFreshness.FRESH }?.file
                    }
                    val url = localCached?.let { Uri.fromFile(it).toString() }
                        ?: resolveDirectOrFetchUrl(item, fp).getOrThrow()
                    SplitDocSpec(
                        name = item.name, url = url, fullPath = fp, kind = kind, remoteSize = item.size,
                        remoteModified = item.modified, isProtected = protectedPath(fp)
                    )
                }
            },
            onSaveToNas = { spec, editedFile, overwrite ->
                val metaItem = NasFileItem(
                    name = spec.name, size = spec.remoteSize.coerceAtLeast(0L), isDir = false, modified = spec.remoteModified
                )
                saveEditedFileToNas(spec.fullPath, spec.name, editedFile, overwrite, metaItem)
            },
            onDocumentLoaded = { spec ->
                val pk = spec.kind.previewKind()
                record(spec.fullPath, spec.name, pk, spec.remoteSize.coerceAtLeast(0L))
            },
            onDownload = { spec ->
                TransferService.startDownload(context, spec.fullPath, spec.name)
                toast("已转入后台下载: ${spec.name}")
            },
            onOpenExternal = { spec ->
                val pk = spec.kind.previewKind()
                openStreamInExternalApp(context, spec.url, pk, spec.name)
            },
            onUpdateSession = { updated -> dualSplitSession = updated },
            onMaximizeSingle = { spec ->
                dualSplitSession = null
                openedItem = NasFileItem(
                    name = spec.name, size = spec.remoteSize.coerceAtLeast(0L), isDir = false, modified = spec.remoteModified
                )
                val triple = Triple(spec.name, spec.url, spec.fullPath)
                when (spec.kind) {
                    SplitDocKind.PDF -> previewPdf = triple
                    SplitDocKind.TEXT -> previewText = triple
                    SplitDocKind.OFFICE -> previewOffice = triple
                    SplitDocKind.IMAGE -> previewGallery = listOf(
                        GalleryPhotoItem(spec.name, spec.fullPath, spec.url, spec.url)
                    ) to 0
                }
            },
            onDismiss = requestClose
        )
    }
}

/** 工作区入口与文件菜单分离，避免多处各自处理失效收藏和离线副本。 */
@Composable
internal fun FilesSession.WorkspaceSheets() {
    RecentsSheet()
    FavoritesSheet()
    RelocateFavoriteDialog()
    PinnedFilesSheet()
}

/** 最近打开按完整路径区分同名文件。 */
@Composable
private fun FilesSession.RecentsSheet() {
    if (showRecentsSheet) {
        WorkspaceSheet(onDismiss = { showRecentsSheet = false }) {
            Row(
                modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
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
                            cornerRadius = 22.dp, contentPadding = 12.dp,
                            modifier = Modifier.clickable {
                                showRecentsSheet = false
                                openFileFromWorkspace(r.fullPath, r.name, r.size)
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.History, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    WorkspaceItemName(r.name)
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

/** 打开前先核对收藏目标是否存在；失效的路径允许用户重新定位。 */
@Composable
private fun FilesSession.FavoritesSheet() {
    if (showFavoritesSheet) {
        WorkspaceSheet(onDismiss = { showFavoritesSheet = false }) {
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
                            cornerRadius = 22.dp, contentPadding = 12.dp,
                            modifier = Modifier.clickable {
                                if (isInvalid) {
                                    relocateFavTarget = fav
                                    relocateInputPath = fav.fullPath
                                    return@clickable
                                }
                                scope.launch {
                                    if (activeHost.isBlank()) {
                                        toast("暂时无法连接")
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
                                        val kind = FavoriteOrderingAndProbeEngine.classifyOpenFailure(err.message)
                                        if (kind == FavoriteProbeFailureKind.NOT_FOUND) {
                                            invalidFavoritePaths = invalidFavoritePaths + fav.fullPath
                                        }
                                        Toast.makeText(
                                            context,
                                            FavoriteOrderingAndProbeEngine.userMessageForFailure(kind),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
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
                                            WorkspaceItemName(fav.name)
                                        }
                                        Text(
                                            if (isInvalid) "源文件不存在 · ${fav.fullPath}"
                                            else if (fav.isDir) fav.fullPath
                                            else "${fav.fullPath} · ${formatSize(fav.size)}",
                                            color = if (isInvalid) LiquidPalette.DangerCoral else LiquidPalette.TextMuted,
                                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { studyStore.toggleFavoritePinned(fav.fullPath) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.PushPin, contentDescription = if (fav.pinned) "取消置顶" else "置顶",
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

/** 新路径通过校验后才更新收藏，并按实际类型跳转。 */
@Composable
private fun FilesSession.RelocateFavoriteDialog() {
    relocateFavTarget?.let { targetFav ->
        FileActionDialog(
            "重新定位收藏项", "确认定位并打开", onDismiss = { relocateFavTarget = null },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("输入新路径（如 /学习资料/数学.pdf），不会删除任何 NAS 文件。", color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                    OutlinedTextField(
                        value = relocateInputPath, onValueChange = { relocateInputPath = it }, singleLine = true,
                        shape = RoundedCornerShape(AppleInputRadius),
                        placeholder = { Text("/目录/文件名", color = LiquidPalette.TextMuted) }, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        ) {
            val normNew = StudyWorkspaceStore.normalizeNasPath(relocateInputPath)
            if (normNew.isBlank() || activeHost.isBlank()) {
                toast("请输入有效路径")
                return@FileActionDialog
            }
            if (protectedPath(normNew)) {
                toast("受保护或隐私路径不支持收藏重定位")
                return@FileActionDialog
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
                    if (meta.isDir) loadDir(normNew, false) else openFileFromWorkspace(normNew, newName, meta.size, meta)
                }.onFailure { err ->
                    val kind = FavoriteOrderingAndProbeEngine.classifyOpenFailure(err.message)
                    Toast.makeText(
                        context,
                        FavoriteOrderingAndProbeEngine.userMessageForFailure(kind),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
}

/** 离线常驻列表复用通用打开流程，不绕过隐私锁。 */
@Composable
private fun FilesSession.PinnedFilesSheet() {
    if (showPinnedSheet) {
        WorkspaceSheet(onDismiss = { showPinnedSheet = false }) {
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
                            cornerRadius = 22.dp, contentPadding = 12.dp,
                            modifier = Modifier.clickable {
                                showPinnedSheet = false
                                openFileFromWorkspace(pin.fullPath, pin.name, pin.size)
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.OfflinePin, contentDescription = null, tint = LiquidPalette.FireflyTeal, modifier = Modifier.size(22.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    WorkspaceItemName(pin.name)
                                    Text("${pin.fullPath} · ${formatSize(pin.size)}", color = LiquidPalette.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(
                                    onClick = { studyStore.unpinOffline(pin.fullPath) }, modifier = Modifier.size(30.dp)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
        containerColor = LiquidPalette.DialogSurface, contentColor = LiquidPalette.TextPrimary
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content
        )
    }
}

@Composable
private fun FileActionDialog(
    title: String, confirm: String, onDismiss: () -> Unit,
    enabled: Boolean = true, onCancel: () -> Unit = onDismiss,
    password: Boolean = false, destructive: Boolean = false,
    accent: Color = if (destructive) LiquidPalette.DangerCoral else LiquidPalette.FireflyTeal,
    content: @Composable () -> Unit, onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(AppleCardRadius),
        containerColor = LiquidPalette.DialogSurface, titleContentColor = LiquidPalette.TextPrimary,
        textContentColor = if (destructive) LiquidPalette.TextSecondary else AlertDialogDefaults.textContentColor,
        title = { Text(title, fontWeight = if (password) null else FontWeight.Bold) }, text = content,
        confirmButton = {
            TextButton(enabled = enabled, onClick = onConfirm) {
                Text(confirm, color = accent, fontWeight = if (destructive) FontWeight.Bold else null)
            }
        },
        dismissButton = { TextButton(enabled = enabled, onClick = onCancel) { Text("取消", color = LiquidPalette.TextMuted) } }
    )
}

@Composable
private fun FileInput(value: String, passwordLabel: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, shape = RoundedCornerShape(AppleInputRadius),
        visualTransformation = if (passwordLabel == null) VisualTransformation.None else PasswordVisualTransformation(),
        label = if (passwordLabel == null) null else ({ Text(passwordLabel) }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LiquidPalette.TextPrimary, unfocusedTextColor = LiquidPalette.TextPrimary,
            focusedBorderColor = LiquidPalette.FireflyTeal
        )
    )
}

@Composable
private fun RemovalOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange, colors = CheckboxDefaults.colors(checkedColor = LiquidPalette.FireflyTeal))
        Text(label, color = LiquidPalette.TextPrimary, fontSize = 12.sp)
    }
}
