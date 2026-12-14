package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.auconputer.app.data.*
import io.github.auconputer.app.service.*
import io.github.auconputer.app.ui.glass.AppleDockRadius
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal class OpenListTrashPort(
    private val client: OpenListClient,
    private val host: String,
    cfg: ServerConfig
) : TrashFsPort {
    private val port = cfg.nasPort
    private val user = cfg.nasUsername
    private val pass = cfg.nasPassword
    override suspend fun mkdir(fullPath: String) = client.mkdir(host, port, user, pass, fullPath)
    override suspend fun listDir(path: String, refresh: Boolean) =
        client.listDir(host, port, user, pass, path, refresh).map { rows -> rows.map { TrashFsEntry(it.name, it.isDir) } }
    override suspend fun move(srcDir: String, dstDir: String, names: List<String>) =
        client.move(host, port, user, pass, srcDir, dstDir, names)
    override suspend fun rename(fullPath: String, newName: String) = client.rename(host, port, user, pass, fullPath, newName)
    override suspend fun removeBatch(dir: String, names: List<String>) = client.removeBatch(host, port, user, pass, dir, names)
}

@Composable
internal fun RenamePlanDialog(
    selected: List<NasFileItem>,
    directory: List<NasFileItem>,
    path: String,
    protected: (String) -> Boolean,
    onRefreshDirectory: (suspend () -> Result<List<NasFileItem>>)? = null,
    onRenameOne: (suspend (oldName: String, newName: String) -> Result<Unit>)? = null,
    onCompletedMoves: ((List<PathMoveRecord>) -> Unit)? = null,
    close: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<BatchRenamePreviewResult?>(null) }
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var number by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf("1") }
    var width by remember { mutableIntStateOf(2) }
    var executing by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var completedPairs by remember { mutableStateOf<List<Triple<String, String, Boolean>>>(emptyList()) }
    var failedPairs by remember { mutableStateOf<List<Triple<String, String, Boolean>>>(emptyList()) }
    val result = plan

    fun buildPath(name: String): String =
        if (path == "/" || path.isBlank()) "/$name" else "${path.trimEnd('/')}/$name"

    fun executeBatch(itemsToRun: List<Triple<String, String, Boolean>>) {
        val renamer = onRenameOne ?: return
        executing = true
        statusMsg = "正在核对目录并执行改名..."
        scope.launch {
            try {
                val freshDir = onRefreshDirectory?.invoke()?.getOrNull() ?: directory
                val existingLower = freshDir.map { it.name.lowercase() }.toMutableSet()
                val dirMap = freshDir.associateBy { it.name }
                val sourceLowerSet = itemsToRun.map { it.first.lowercase() }.toSet()
                val newlyDone = ArrayList<Triple<String, String, Boolean>>()
                val newlyFailed = ArrayList<Triple<String, String, Boolean>>()
                var skippedCycle = 0

                for ((oldN, newN, isDir) in itemsToRun) {
                    if (oldN !in dirMap) {
                        newlyFailed += Triple(oldN, newN, isDir)
                        continue
                    }
                    // 第一版跳过循环互换与大小写冲突项，禁止覆盖
                    if (newN.lowercase() in sourceLowerSet && !newN.equals(oldN, ignoreCase = true)) {
                        skippedCycle++
                        continue
                    }
                    if (newN.lowercase() in existingLower && !newN.equals(oldN, ignoreCase = true)) {
                        newlyFailed += Triple(oldN, newN, isDir)
                        continue
                    }
                    val r = renamer(oldN, newN)
                    if (r.isSuccess) {
                        existingLower.remove(oldN.lowercase())
                        existingLower.add(newN.lowercase())
                        newlyDone += Triple(oldN, newN, isDir)
                    } else {
                        newlyFailed += Triple(oldN, newN, isDir)
                    }
                }

                if (newlyDone.isNotEmpty()) {
                    completedPairs = completedPairs + newlyDone
                    onCompletedMoves?.invoke(newlyDone.map { (o, n, d) -> PathMoveRecord(buildPath(o), buildPath(n), d) })
                }
                failedPairs = newlyFailed
                statusMsg = buildString {
                    append("成功 ${newlyDone.size} 项")
                    if (newlyFailed.isNotEmpty()) append("，失败 ${newlyFailed.size} 项（可重试）")
                    if (skippedCycle > 0) append("，跳过循环或链式冲突 $skippedCycle 项")
                }
                onRefreshDirectory?.invoke()
            } finally {
                executing = false
            }
        }
    }

    fun undoCompleted() {
        val renamer = onRenameOne ?: return
        if (completedPairs.isEmpty()) return
        executing = true
        statusMsg = "正在检查重名并撤销..."
        scope.launch {
            try {
                val freshDir = onRefreshDirectory?.invoke()?.getOrNull() ?: directory
                val existingLower = freshDir.map { it.name.lowercase() }.toMutableSet()
                val existingNames = freshDir.map { it.name }.toSet()
                val undoneMoves = ArrayList<PathMoveRecord>()
                val remaining = ArrayList<Triple<String, String, Boolean>>()
                for ((oldN, newN, isDir) in completedPairs.reversed()) {
                    // 撤销前确认改名后的文件仍在，且原名未被占用，禁止覆盖
                    if (newN !in existingNames || (oldN.lowercase() in existingLower && !oldN.equals(newN, ignoreCase = true))) {
                        remaining += Triple(oldN, newN, isDir)
                        continue
                    }
                    val r = renamer(newN, oldN)
                    if (r.isSuccess) {
                        existingLower.remove(newN.lowercase())
                        existingLower.add(oldN.lowercase())
                        undoneMoves += PathMoveRecord(buildPath(newN), buildPath(oldN), isDir)
                    } else {
                        remaining += Triple(oldN, newN, isDir)
                    }
                }
                if (undoneMoves.isNotEmpty()) {
                    onCompletedMoves?.invoke(undoneMoves)
                }
                completedPairs = remaining.reversed()
                statusMsg = "已安全撤销 ${undoneMoves.size} 项" + if (remaining.isNotEmpty()) "，${remaining.size} 项因重名、缺失或失败未撤销" else ""
                onRefreshDirectory?.invoke()
            } finally {
                executing = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!executing) { if (result != null) plan = null else close() } },
        shape = RoundedCornerShape(AppleDockRadius), containerColor = LiquidPalette.DialogSurface,
        title = { Text(if (result == null) "批量改名" else "批量改名预览与执行", color = LiquidPalette.TextPrimary) },
        text = {
            if (result == null) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("已选 ${selected.size} 项，先生成预览再确认执行")
                    OutlinedTextField(base, { base = it }, label = { Text("新主名，留空保留原名") }, singleLine = true)
                    OutlinedTextField(prefix, { prefix = it }, label = { Text("前缀") }, singleLine = true)
                    OutlinedTextField(suffix, { suffix = it }, label = { Text("后缀") }, singleLine = true)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(number, { number = it })
                        Text("按列表顺序编号")
                    }
                    if (number) {
                        OutlinedTextField(start, { start = it }, label = { Text("起始编号") }, singleLine = true)
                        Row { for (n in 1..4) TextButton(onClick = { width = n }) { Text(if (n == width) "✓$n" else "$n") } }
                    }
                }
            } else {
                LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text("可执行 ${result.readyCount} · 不变 ${result.unchangedCount} · 冲突 ${result.conflictCount} · 无效 ${result.invalidCount} · 跳过 ${result.skippedCount} · 待核对 ${result.caseCheckCount}")
                    }
                    statusMsg?.let { msg ->
                        item { Text(msg, color = LiquidPalette.FireflyTeal) }
                    }
                    items(result.rows) { row ->
                        Column {
                            Text(row.originalName)
                            Text("→ " + (row.targetName ?: "跳过"), color = LiquidPalette.FireflyTeal)
                            if (row.reason.isNotBlank()) Text(row.reason)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (result == null) {
                    TextButton(enabled = !executing, onClick = {
                        statusMsg = null
                        completedPairs = emptyList()
                        failedPairs = emptyList()
                        plan = buildBatchRenamePreview(
                            selected, directory, protected, path,
                            BatchRenameConfig(base.isNotEmpty(), base, prefix, suffix, number, start, width)
                        )
                    }) { Text("生成预览", color = LiquidPalette.FireflyTeal) }
                } else {
                    if (failedPairs.isNotEmpty() && onRenameOne != null) {
                        TextButton(enabled = !executing, onClick = { executeBatch(failedPairs) }) {
                            Text("重试失败(${failedPairs.size})", color = LiquidPalette.FireflyTeal)
                        }
                    } else if (completedPairs.isEmpty() && result.readyCount > 0 && onRenameOne != null) {
                        val selectedMap = selected.associateBy { it.name }
                        val readyList = result.rows
                            .filter { it.status == BatchRenameRowStatus.READY && !it.targetName.isNullOrBlank() }
                            .map { Triple(it.originalName, it.targetName!!, selectedMap[it.originalName]?.isDir == true) }
                        TextButton(enabled = !executing, onClick = { executeBatch(readyList) }) {
                            Text("执行改名(${readyList.size})", color = LiquidPalette.FireflyTeal)
                        }
                    }
                    if (completedPairs.isNotEmpty() && onRenameOne != null) {
                        TextButton(enabled = !executing, onClick = { undoCompleted() }) {
                            Text("撤销(${completedPairs.size})", color = LiquidPalette.DangerCoral)
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (result != null && completedPairs.isEmpty()) {
                    TextButton(enabled = !executing, onClick = { plan = null }) { Text("返回修改") }
                }
                TextButton(enabled = !executing, onClick = close) { Text("关闭") }
            }
        }
    )
}

@Composable
internal fun TransferTasksDialog(account: String, protected: (String) -> Boolean, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val all by TransferService.queueTasks.collectAsState()
    val tasks = all.filter { it.accountScope == account }
    val finished = setOf(TransferTaskStatus.COMPLETED, TransferTaskStatus.CANCELED)
    fun runAction(action: () -> Unit) { scope.launch(Dispatchers.IO) { action() } }
    AlertDialog(
        onDismissRequest = close, shape = RoundedCornerShape(AppleDockRadius),
        containerColor = LiquidPalette.DialogSurface,
        title = { Text("传输队列", color = LiquidPalette.TextPrimary) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (tasks.isEmpty()) item { Text("暂无传输任务") }
                items(tasks, key = { it.taskId }) { task ->
                    val id = task.taskId
                    val upload = task.direction.name.startsWith("UPLOAD")
                    val path = if (upload) task.targetPath else task.sourceRef
                    val label = when (task.status) {
                        TransferTaskStatus.QUEUED -> "等待"
                        TransferTaskStatus.PREPARING -> "准备中"
                        TransferTaskStatus.RUNNING -> if (upload) "上传中" else "下载中"
                        TransferTaskStatus.VERIFYING -> "核对中"
                        TransferTaskStatus.PAUSED -> "已暂停"
                        TransferTaskStatus.PENDING_RESUME -> "待续传"
                        TransferTaskStatus.COMPLETED -> "已完成"
                        TransferTaskStatus.FAILED -> "失败"
                        TransferTaskStatus.CANCELED -> "已取消"
                    }
                    Column {
                        Text(if (protected(path) || (upload && protected(path.trimEnd('/') + "/" + task.fileName))) "受保护文件" else task.fileName, maxLines = 2)
                        val percent = if (task.totalBytes > 0) " · ${(100.0 * task.transferredBytes / task.totalBytes).toInt().coerceIn(0,100)}%" else ""
                        Text(label + percent, color = LiquidPalette.FireflyTeal)
                        Row {
                            when (task.status) {
                                TransferTaskStatus.RUNNING, TransferTaskStatus.PREPARING ->
                                    TextButton(onClick = { runAction { TransferService.pauseCurrent(context) } }) { Text("暂停") }
                                TransferTaskStatus.PAUSED, TransferTaskStatus.PENDING_RESUME ->
                                    TextButton(onClick = { runAction { TransferService.resumeTask(context, id) } }) { Text(if (upload) "重新上传" else "继续") }
                                TransferTaskStatus.FAILED ->
                                    TextButton(onClick = { runAction { TransferService.retryTask(context, id) } }) { Text("重试") }
                                else -> Unit
                            }
                            if (task.status !in finished) {
                                TextButton(onClick = { runAction { TransferService.cancelTask(context, id) } }) { Text("取消") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
        dismissButton = {
            TextButton(enabled = tasks.any { it.status in finished }, onClick = {
                runAction { tasks.filter { it.status in finished }.forEach { TransferService.removeTask(context, it.taskId) } }
            }) { Text("清理已结束") }
        }
    )
}

// 回收站文件名不含路径分隔符，带前缀的本地键不会与旧文件名冲突。
// 原有记录仅供首次完成配置的账号使用，后续账号使用独立前缀。
internal class AccountTrashState(
    context: android.content.Context,
    account: String,
    configured: Boolean,
    private val delegate: TrashStatePort
) : TrashStatePort {
    private val prefix = "$account/"
    private val legacyOwner = if (!configured) false else {
        val prefs = context.getSharedPreferences("nas_trash_account", android.content.Context.MODE_PRIVATE)
        if (!prefs.contains("legacy")) prefs.edit().putString("legacy", account).apply()
        prefs.getString("legacy", null) == account
    }
    private fun originKey(name: String) = if (legacyOwner) name else prefix + name
    override fun recordOrigin(trashName: String, originalDir: String, originalName: String, deletedAt: Long) =
        delegate.recordOrigin(originKey(trashName), originalDir, originalName, deletedAt)
    override fun getOrigin(trashName: String) = delegate.getOrigin(originKey(trashName))
    override fun removeOrigin(trashName: String) = delegate.removeOrigin(originKey(trashName))
    override fun recordPending(op: PendingTrashOp) =
        delegate.recordPending(if (legacyOwner) op else op.copy(opId = prefix + op.opId))
    override fun getPendings() = delegate.getPendings().mapNotNull { op ->
        when {
            legacyOwner && '/' !in op.opId -> op
            !legacyOwner && op.opId.startsWith(prefix) -> op.copy(opId = op.opId.removePrefix(prefix))
            else -> null
        }
    }
    override fun removePending(opId: String) = delegate.removePending(if (legacyOwner) opId else prefix + opId)
}

// 表格、图片先消费横向手势，余量不传给主页的横向分页器。
internal object ReaderScrollBoundary : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    override fun onPostScroll(
        consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset,
        source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
    ) = androidx.compose.ui.geometry.Offset(available.x, 0f)
    override suspend fun onPostFling(
        consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity
    ) = androidx.compose.ui.unit.Velocity(available.x, 0f)
}

@Composable
internal fun rememberSaveChoice(name: String, allowOverwrite: Boolean, office: Boolean = false): suspend () -> Boolean? {
    var request by remember(name) { mutableStateOf<kotlinx.coroutines.CompletableDeferred<Boolean?>?>(null) }
    var confirming by remember(name) { mutableStateOf(false) }
    request?.let { pending ->
        fun finish(value: Boolean?) {
            pending.complete(value)
            request = null
            confirming = false
        }
        AlertDialog(
            onDismissRequest = { finish(null) },
            shape = RoundedCornerShape(AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            title = { Text(if (confirming) "确认覆盖原件？" else "保存文档") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if (office) Text("基础编辑可能丢失图片、公式或排版，建议另存副本。")
                    if (confirming) Text("原件将被替换，此操作无法撤销。", color = LiquidPalette.DangerCoral)
                    else {
                        Text("副本保存在同一目录，文件名附加时间。")
                        if (allowOverwrite) TextButton(onClick = { confirming = true }) {
                            Text("覆盖原件", color = LiquidPalette.DangerCoral)
                        } else Text("当前版本未经核对，仅可另存副本。")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { finish(confirming) }) {
                    Text(if (confirming) "确认覆盖" else "另存副本",
                        color = if (confirming) LiquidPalette.DangerCoral else LiquidPalette.FireflyTeal)
                }
            },
            dismissButton = { TextButton(onClick = { finish(null) }) { Text("取消") } }
        )
    }
    return {
        val pending = kotlinx.coroutines.CompletableDeferred<Boolean?>()
        if (request != null) null else {
            request = pending
            try { pending.await() } finally { if (request === pending) request = null }
        }
    }
}

@Composable
internal fun rememberEditorClose(dirty: Boolean, busy: Boolean, close: () -> Unit): () -> Unit {
    var confirm by remember { mutableStateOf(false) }
    val attempt = { if (!busy) { if (dirty) confirm = true else close() } }
    androidx.activity.compose.BackHandler(enabled = dirty || busy) { attempt() }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("放弃未保存的修改？") },
        confirmButton = { TextButton(onClick = { confirm = false; close() }) { Text("放弃修改", color = LiquidPalette.DangerCoral) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("继续编辑") } }
    )
    return attempt
}
