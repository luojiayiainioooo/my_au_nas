package io.github.auconputer.app.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TrashOriginRecord(
    val originalDir: String,
    val originalName: String,
    val deletedAt: Long = 0L
)

data class PendingTrashOp(
    val opId: String,
    val opType: String,
    val srcDir: String,
    val originalName: String,
    val dstDir: String,
    val targetName: String,
    val stagingName: String,
    val stagePhase: String,
    val createdAtMs: Long,
    val detail: String
)

data class TrashFsEntry(
    val name: String,
    val isDir: Boolean = false
)

interface TrashFsPort {
    suspend fun mkdir(fullPath: String): Result<Unit>
    suspend fun listDir(path: String, refresh: Boolean = true): Result<List<TrashFsEntry>>
    suspend fun move(srcDir: String, dstDir: String, names: List<String>): Result<Unit>
    suspend fun rename(fullPath: String, newName: String): Result<Unit>
    suspend fun removeBatch(dir: String, names: List<String>): Result<Unit>
}

interface TrashStatePort {
    fun recordOrigin(trashName: String, originalDir: String, originalName: String, deletedAt: Long)
    fun getOrigin(trashName: String): TrashOriginRecord?
    fun removeOrigin(trashName: String)
    fun recordPending(op: PendingTrashOp)
    fun getPendings(): List<PendingTrashOp>
    fun removePending(opId: String)
}

enum class TrashItemStatus {
    SUCCESS,
    NOT_EXECUTED,
    FAILED,
    PENDING_VERIFY
}

data class TrashOpItemResult(
    val originalName: String,
    val finalName: String?,
    val status: TrashItemStatus,
    val message: String,
    val pendingOp: PendingTrashOp? = null
)

fun splitNameStemAndExt(name: String, isDir: Boolean): Pair<String, String> {
    if (isDir) return name to ""
    val dot = name.lastIndexOf('.')
    return if (dot > 0 && dot < name.length - 1) {
        name.substring(0, dot) to name.substring(dot)
    } else {
        name to ""
    }
}

fun buildSafeTrashName(
    origName: String,
    isDir: Boolean,
    occupiedNames: MutableSet<String>,
    ts: String
): String {
    val (stem, ext) = splitNameStemAndExt(origName, isDir)
    var n = 1
    while (true) {
        val candidate = "${stem}__del_${ts}_$n$ext"
        if (candidate !in occupiedNames) {
            occupiedNames.add(candidate)
            return candidate
        }
        n++
    }
}

fun buildSafeRestoreName(
    origName: String,
    isDir: Boolean,
    occupiedNames: Set<String>,
    hms: String
): String {
    val (stem, ext) = splitNameStemAndExt(origName, isDir)
    val baseCandidate = "${stem}_恢复_${hms}$ext"
    if (baseCandidate !in occupiedNames) return baseCandidate
    var n = 2
    while (true) {
        val candidate = "${stem}_恢复_${hms}_$n$ext"
        if (candidate !in occupiedNames) return candidate
        n++
    }
}

/**
 * 回收站异常恢复引擎（纯 Kotlin 逻辑，无 Android UI / Context 依赖）：
 * - 逐项处理移入回收站与还原，明确区分 SUCCESS / NOT_EXECUTED / FAILED / PENDING_VERIFY
 * - 任何 move / rename / 回滚失败或响应丢失时，严禁盲删暂存目录，先三方 listDir 核对真实状态
 * - 任何 removeBatch(stagingName) 前必须通过 listDir(stagingDir) 明确确认空列表，否则保留并写入 PendingTrashOp
 */
object TrashRecoveryEngine {
    const val DEFAULT_TRASH_DIR = "/.Trash"
    const val OP_MOVE_TO_TRASH = "MOVE_TO_TRASH"
    const val OP_RESTORE_FROM_TRASH = "RESTORE_FROM_TRASH"

    fun buildSafeTrashName(
        origName: String,
        isDir: Boolean,
        occupiedNames: MutableSet<String>,
        ts: String
    ): String = io.github.auconputer.app.data.buildSafeTrashName(origName, isDir, occupiedNames, ts)

    fun buildSafeRestoreName(
        origName: String,
        isDir: Boolean,
        occupiedNames: Set<String>,
        hms: String
    ): String = io.github.auconputer.app.data.buildSafeRestoreName(origName, isDir, occupiedNames, hms)

    fun normalizeDir(dir: String): String {
        val trimmed = dir.trim()
        if (trimmed.isBlank() || trimmed == "/") return "/"
        val noTrailing = trimmed.trimEnd('/')
        return if (noTrailing.startsWith("/")) noTrailing else "/$noTrailing"
    }

    fun joinPath(dir: String, name: String): String {
        val d = normalizeDir(dir)
        val n = name.trim('/')
        return if (d == "/") "/$n" else "$d/$n"
    }

    private fun formatTs(ms: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(ms))

    private fun formatHms(ms: Long): String =
        SimpleDateFormat("HHmmss", Locale.US).format(Date(ms))

    private fun allocateStagingName(
        prefix: String,
        nowMs: Long,
        idx: Int?,
        occupied: MutableSet<String>
    ): String {
        val base = if (idx != null) "${prefix}_${nowMs}_$idx" else "${prefix}_$nowMs"
        if (base !in occupied) {
            occupied.add(base)
            return base
        }
        var n = 1
        while (true) {
            val candidate = "${base}_$n"
            if (candidate !in occupied) {
                occupied.add(candidate)
                return candidate
            }
            n++
        }
    }

    /**
     * 铁律 2：删除 stagingName 前必须先 listDir(stagingDir) 明确确认返回空列表，
     * 查询失败或非空一律禁止 removeBatch 并返回 false。
     */
    private suspend fun safeDeleteEmptyStaging(
        trashDir: String,
        stagingName: String,
        fs: TrashFsPort
    ): Boolean {
        if (stagingName.isBlank()) return true
        val stagingDir = joinPath(trashDir, stagingName)
        val check = fs.listDir(stagingDir, refresh = true)
        val entries = check.getOrNull() ?: return false
        if (entries.isNotEmpty()) return false
        return fs.removeBatch(trashDir, listOf(stagingName)).isSuccess
    }

    private fun pendingFor(
        opId: String,
        opType: String,
        srcDir: String,
        originalName: String,
        dstDir: String,
        targetName: String,
        stagingName: String,
        stagePhase: String,
        nowMs: Long,
        detail: String
    ) = PendingTrashOp(
        opId = opId,
        opType = opType,
        srcDir = srcDir,
        originalName = originalName,
        dstDir = dstDir,
        targetName = targetName,
        stagingName = stagingName,
        stagePhase = stagePhase,
        createdAtMs = nowMs,
        detail = detail
    )

    suspend fun safeMoveToTrash(
        srcDir: String,
        items: List<Pair<String, Boolean>>,
        trashDir: String = DEFAULT_TRASH_DIR,
        nowMs: Long,
        fs: TrashFsPort,
        state: TrashStatePort
    ): List<TrashOpItemResult> {
        if (items.isEmpty()) return emptyList()
        val normSrcDir = normalizeDir(srcDir)
        val normTrashDir = normalizeDir(trashDir)

        fs.mkdir(normTrashDir)
        val trashListRes = fs.listDir(normTrashDir, refresh = true)
        if (trashListRes.isFailure) {
            val errMsg = trashListRes.exceptionOrNull()?.message ?: "无法读取回收站"
            return items.map { (name, _) ->
                TrashOpItemResult(
                    originalName = name,
                    finalName = null,
                    status = TrashItemStatus.NOT_EXECUTED,
                    message = "读取回收站失败，已中止删除: $errMsg"
                )
            }
        }

        val occupied = trashListRes.getOrThrow().mapTo(HashSet()) { it.name }
        for (p in state.getPendings()) {
            if (normalizeDir(p.dstDir) == normTrashDir && p.targetName.isNotBlank()) {
                occupied.add(p.targetName)
            }
            if (p.stagingName.isNotBlank()) {
                occupied.add(p.stagingName)
            }
        }

        val ts = formatTs(nowMs)
        val results = ArrayList<TrashOpItemResult>(items.size)

        for ((idx, pair) in items.withIndex()) {
            val (origName, isDir) = pair
            if (origName.isBlank() || origName == "." || origName == "..") {
                results += TrashOpItemResult(origName, null, TrashItemStatus.NOT_EXECUTED, "非法文件名，未执行")
                continue
            }

            if (origName !in occupied) {
                occupied.add(origName)
                val mvRes = fs.move(normSrcDir, normTrashDir, listOf(origName))
                if (mvRes.isSuccess) {
                    state.recordOrigin(origName, normSrcDir, origName, nowMs)
                    results += TrashOpItemResult(origName, origName, TrashItemStatus.SUCCESS, "已移入回收站")
                    continue
                }

                // move 失败或响应丢失：核对源目录与回收站真实状态
                val errMsg = mvRes.exceptionOrNull()?.message ?: "移入回收站异常"
                val srcAfter = fs.listDir(normSrcDir, refresh = true).getOrNull()
                val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()
                val inSrc = srcAfter?.any { it.name == origName }
                val inTrash = trashAfter?.any { it.name == origName }

                when {
                    inTrash == true && inSrc == false -> {
                        state.recordOrigin(origName, normSrcDir, origName, nowMs)
                        results += TrashOpItemResult(origName, origName, TrashItemStatus.SUCCESS, "已确认移入回收站")
                    }
                    inSrc == true && inTrash == false -> {
                        results += TrashOpItemResult(origName, null, TrashItemStatus.FAILED, "移入回收站失败: $errMsg")
                    }
                    else -> {
                        val op = pendingFor(
                            opId = "trash_${nowMs}_$idx",
                            opType = OP_MOVE_TO_TRASH,
                            srcDir = normSrcDir,
                            originalName = origName,
                            dstDir = normTrashDir,
                            targetName = origName,
                            stagingName = "",
                            stagePhase = "DIRECT_MOVE",
                            nowMs = nowMs,
                            detail = "直移回收站状态未知，待核对: $errMsg"
                        )
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                }
            } else {
                val uniqueName = buildSafeTrashName(origName, isDir, occupied, ts)
                val stagingName = allocateStagingName(".staging", nowMs, idx, occupied)
                val stagingDir = joinPath(normTrashDir, stagingName)
                val opId = "trash_${nowMs}_$idx"

                val mkRes = fs.mkdir(stagingDir)
                if (mkRes.isFailure) {
                    val errMsg = mkRes.exceptionOrNull()?.message ?: "创建暂存目录失败"
                    val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()
                    if (trashAfter == null) {
                        val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "MKDIR_STAGING", nowMs, "创建暂存目录状态未知，待核对: $errMsg")
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    } else if (trashAfter.none { it.name == stagingName }) {
                        results += TrashOpItemResult(origName, null, TrashItemStatus.FAILED, "创建暂存目录失败: $errMsg")
                    } else if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                        results += TrashOpItemResult(origName, null, TrashItemStatus.FAILED, "创建暂存目录失败: $errMsg")
                    } else {
                        val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "暂存目录状态异常，已保留待核对 ($stagingName)")
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                    continue
                }

                val mvToStage = fs.move(normSrcDir, stagingDir, listOf(origName))
                if (mvToStage.isFailure) {
                    val errMsg = mvToStage.exceptionOrNull()?.message ?: "移入暂存目录失败"
                    val srcAfter = fs.listDir(normSrcDir, refresh = true).getOrNull()
                    val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                    val inSrc = srcAfter?.any { it.name == origName } == true
                    val stageConfirmedEmpty = stageAfter != null && stageAfter.isEmpty()

                    if (inSrc && stageConfirmedEmpty) {
                        if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                            results += TrashOpItemResult(origName, null, TrashItemStatus.FAILED, "移入回收站失败: $errMsg")
                        } else {
                            val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "空暂存目录清理待核对 ($stagingName)")
                            state.recordPending(op)
                            results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                        }
                    } else {
                        val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "MOVE_TO_STAGING", nowMs, "移入暂存目录异常，已保留数据待核对 ($stagingName): $errMsg")
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                    continue
                }

                val renRes = fs.rename(joinPath(stagingDir, origName), uniqueName)
                if (renRes.isFailure) {
                    val errMsg = renRes.exceptionOrNull()?.message ?: "重命名防冲突失败"
                    val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                    if (stageAfter == null) {
                        val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "RENAME_IN_STAGING", nowMs, "暂存目录改名后无法核对，已保留待核对 ($stagingName)")
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                        continue
                    }

                    if (stageAfter.any { it.name == origName }) {
                        val rollbackMv = fs.move(stagingDir, normSrcDir, listOf(origName))
                        val stageAfterRb = fs.listDir(stagingDir, refresh = true).getOrNull()
                        val srcAfterRb = fs.listDir(normSrcDir, refresh = true).getOrNull()
                        val rolledBack = stageAfterRb != null && stageAfterRb.isEmpty() && srcAfterRb?.any { it.name == origName } == true
                        if (rollbackMv.isSuccess && rolledBack || rolledBack) {
                            if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                                results += TrashOpItemResult(origName, null, TrashItemStatus.FAILED, "重命名防冲突失败，已安全回滚: $errMsg")
                            } else {
                                val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已回滚原目录，暂存目录待核对 ($stagingName)")
                                state.recordPending(op)
                                results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                            }
                        } else {
                            val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "ROLLBACK_FAILED", nowMs, "重命名及回滚均未确认完成，已保留暂存目录 ($stagingName)")
                            state.recordPending(op)
                            results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                        }
                    } else {
                        val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "RENAME_IN_STAGING", nowMs, "暂存目录改名响应异常，已保留待核对 ($stagingName)")
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                    continue
                }

                val mvToTrash = fs.move(stagingDir, normTrashDir, listOf(uniqueName))
                if (mvToTrash.isFailure) {
                    val errMsg = mvToTrash.exceptionOrNull()?.message ?: "移入回收站失败"
                    val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                    val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()

                    if (stageAfter != null && stageAfter.isEmpty() && trashAfter?.any { it.name == uniqueName } == true) {
                        state.recordOrigin(uniqueName, normSrcDir, origName, nowMs)
                        if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                            results += TrashOpItemResult(origName, uniqueName, TrashItemStatus.SUCCESS, "已确认移入回收站 ($uniqueName)")
                        } else {
                            val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已移入回收站，暂存目录待核对 ($stagingName)")
                            state.recordPending(op)
                            results += TrashOpItemResult(origName, uniqueName, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                        }
                        continue
                    }

                    if (stageAfter != null && stageAfter.any { it.name == uniqueName }) {
                        fs.rename(joinPath(stagingDir, uniqueName), origName)
                        val stageAfterRen = fs.listDir(stagingDir, refresh = true).getOrNull()
                        val actualName = when {
                            stageAfterRen == null -> null
                            stageAfterRen.any { it.name == origName } -> origName
                            stageAfterRen.any { it.name == uniqueName } -> uniqueName
                            else -> null
                        }
                        if (actualName != null) {
                            fs.move(stagingDir, normSrcDir, listOf(actualName))
                            val stageAfterRb = fs.listDir(stagingDir, refresh = true).getOrNull()
                            val srcAfterRb = fs.listDir(normSrcDir, refresh = true).getOrNull()
                            val rolledBack = stageAfterRb != null && stageAfterRb.isEmpty() && srcAfterRb?.any { it.name == actualName } == true
                            if (rolledBack) {
                                if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                                    results += TrashOpItemResult(origName, null, TrashItemStatus.FAILED, "移入回收站失败，已安全回滚: $errMsg")
                                } else {
                                    val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已回滚，暂存目录待核对 ($stagingName)")
                                    state.recordPending(op)
                                    results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                                }
                            } else {
                                val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "ROLLBACK_FAILED", nowMs, "移入回收站及回滚未完成，已保留暂存目录 ($stagingName)")
                                state.recordPending(op)
                                results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                            }
                        } else {
                            val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "ROLLBACK_FAILED", nowMs, "回滚时无法核对暂存目录，已保留 ($stagingName)")
                            state.recordPending(op)
                            results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                        }
                    } else {
                        val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "MOVE_TO_DST", nowMs, "二段移入回收站状态未知，已保留待核对 ($stagingName)")
                        state.recordPending(op)
                        results += TrashOpItemResult(origName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                    continue
                }

                state.recordOrigin(uniqueName, normSrcDir, origName, nowMs)
                if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                    results += TrashOpItemResult(origName, uniqueName, TrashItemStatus.SUCCESS, "已移入回收站 ($uniqueName)")
                } else {
                    val op = pendingFor(opId, OP_MOVE_TO_TRASH, normSrcDir, origName, normTrashDir, uniqueName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已移入回收站，暂存目录待核对清理 ($stagingName)")
                    state.recordPending(op)
                    results += TrashOpItemResult(origName, uniqueName, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                }
            }
        }
        return results
    }

    suspend fun safeRestoreFromTrash(
        trashName: String,
        isDir: Boolean,
        trashDir: String = DEFAULT_TRASH_DIR,
        nowMs: Long,
        fs: TrashFsPort,
        state: TrashStatePort
    ): TrashOpItemResult {
        if (trashName.isBlank()) {
            return TrashOpItemResult(trashName, null, TrashItemStatus.NOT_EXECUTED, "非法回收站文件名")
        }
        val normTrashDir = normalizeDir(trashDir)
        val origin = state.getOrigin(trashName)
        val dstDir = normalizeDir(origin?.originalDir?.ifBlank { "/Inbox" } ?: "/Inbox")
        val origName = origin?.originalName?.ifBlank { trashName } ?: trashName

        fs.mkdir(dstDir)
        val dstListRes = fs.listDir(dstDir, refresh = true)
        if (dstListRes.isFailure) {
            val errMsg = dstListRes.exceptionOrNull()?.message ?: "无法读取目标目录"
            return TrashOpItemResult(trashName, null, TrashItemStatus.NOT_EXECUTED, "读取目标目录失败，已中止还原: $errMsg")
        }

        val dstExisting = dstListRes.getOrThrow().mapTo(HashSet()) { it.name }
        val pendingNamesInDst = state.getPendings()
            .filter { normalizeDir(it.dstDir) == dstDir && it.targetName.isNotBlank() }
            .map { it.targetName }
        val conflictPool = HashSet(dstExisting).apply { addAll(pendingNamesInDst) }

        val hasConflict = origName in conflictPool
        val finalName = if (hasConflict) buildSafeRestoreName(origName, isDir, conflictPool, formatHms(nowMs)) else origName
        val opId = "restore_$nowMs"

        if (trashName == finalName) {
            val mv = fs.move(normTrashDir, dstDir, listOf(trashName))
            if (mv.isSuccess) {
                state.removeOrigin(trashName)
                return TrashOpItemResult(trashName, finalName, TrashItemStatus.SUCCESS, "已还原到 $dstDir")
            }
            val errMsg = mv.exceptionOrNull()?.message ?: "还原移动失败"
            val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()
            val dstAfter = fs.listDir(dstDir, refresh = true).getOrNull()
            val inTrash = trashAfter?.any { it.name == trashName }
            val inDst = dstAfter?.any { it.name == finalName }
            return when {
                inDst == true && inTrash == false -> {
                    state.removeOrigin(trashName)
                    TrashOpItemResult(trashName, finalName, TrashItemStatus.SUCCESS, "已确认还原到 $dstDir")
                }
                inTrash == true && inDst == false -> {
                    TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "还原失败: $errMsg")
                }
                else -> {
                    val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, "", "DIRECT_MOVE", nowMs, "还原移动状态未知，待核对: $errMsg")
                    state.recordPending(op)
                    TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                }
            }
        }

        if (trashName !in dstExisting) {
            val mv = fs.move(normTrashDir, dstDir, listOf(trashName))
            var movedToDst = mv.isSuccess
            if (!movedToDst) {
                val errMsg = mv.exceptionOrNull()?.message ?: "还原移动失败"
                val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()
                val dstAfter = fs.listDir(dstDir, refresh = true).getOrNull()
                val inTrash = trashAfter?.any { it.name == trashName }
                val inDst = dstAfter?.any { it.name == trashName }
                when {
                    inDst == true && inTrash == false -> movedToDst = true
                    inTrash == true && inDst == false -> {
                        return TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "还原移动失败: $errMsg")
                    }
                    else -> {
                        val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, "", "DIRECT_MOVE", nowMs, "还原移动状态未知，待核对: $errMsg")
                        state.recordPending(op)
                        return TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                }
            }

            val rn = fs.rename(joinPath(dstDir, trashName), finalName)
            if (rn.isSuccess) {
                state.removeOrigin(trashName)
                return TrashOpItemResult(trashName, finalName, TrashItemStatus.SUCCESS, "已还原为 $finalName")
            }

            val errMsg = rn.exceptionOrNull()?.message ?: "还原重命名失败"
            val dstAfter = fs.listDir(dstDir, refresh = true).getOrNull()
            val hasFinal = dstAfter?.any { it.name == finalName } == true
            val hasTemp = dstAfter?.any { it.name == trashName } == true
            if (hasFinal && !hasTemp) {
                state.removeOrigin(trashName)
                return TrashOpItemResult(trashName, finalName, TrashItemStatus.SUCCESS, "已确认还原为 $finalName")
            }
            if (hasTemp) {
                fs.move(dstDir, normTrashDir, listOf(trashName))
                val dstRb = fs.listDir(dstDir, refresh = true).getOrNull()
                val trashRb = fs.listDir(normTrashDir, refresh = true).getOrNull()
                if (trashRb?.any { it.name == trashName } == true && dstRb?.any { it.name == trashName } == false) {
                    return TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "还原重命名失败，已回滚回回收站: $errMsg")
                }
            }
            val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, "", "RENAME_IN_DST", nowMs, "还原目标目录重命名状态未知，待核对: $errMsg")
            state.recordPending(op)
            return TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
        }

        // 需要通过暂存目录进行改名后还原
        val trashListOccupied = fs.listDir(normTrashDir, refresh = true).getOrNull()?.mapTo(HashSet()) { it.name } ?: HashSet()
        for (p in state.getPendings()) {
            if (p.stagingName.isNotBlank()) trashListOccupied.add(p.stagingName)
        }
        val stagingName = allocateStagingName(".staging_restore", nowMs, null, trashListOccupied)
        val stagingDir = joinPath(normTrashDir, stagingName)

        val mk = fs.mkdir(stagingDir)
        if (mk.isFailure) {
            val errMsg = mk.exceptionOrNull()?.message ?: "创建还原暂存目录失败"
            val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()
            return if (trashAfter == null) {
                val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "MKDIR_STAGING", nowMs, "创建还原暂存目录状态未知，待核对: $errMsg")
                state.recordPending(op)
                TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
            } else if (trashAfter.none { it.name == stagingName }) {
                TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "创建还原暂存目录失败: $errMsg")
            } else if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "创建还原暂存目录失败: $errMsg")
            } else {
                val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "还原暂存目录待核对 ($stagingName)")
                state.recordPending(op)
                TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
            }
        }

        val mv1 = fs.move(normTrashDir, stagingDir, listOf(trashName))
        if (mv1.isFailure) {
            val errMsg = mv1.exceptionOrNull()?.message ?: "移入还原暂存目录失败"
            val trashAfter = fs.listDir(normTrashDir, refresh = true).getOrNull()
            val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
            val inTrash = trashAfter?.any { it.name == trashName } == true
            val stageConfirmedEmpty = stageAfter != null && stageAfter.isEmpty()

            return if (inTrash && stageConfirmedEmpty) {
                if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                    TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "移入还原暂存目录失败: $errMsg")
                } else {
                    val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "空暂存目录清理待核对 ($stagingName)")
                    state.recordPending(op)
                    TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                }
            } else {
                val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "MOVE_TO_STAGING", nowMs, "移入还原暂存目录异常，已保留数据待核对 ($stagingName): $errMsg")
                state.recordPending(op)
                TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
            }
        }

        val rn = fs.rename(joinPath(stagingDir, trashName), finalName)
        if (rn.isFailure) {
            val errMsg = rn.exceptionOrNull()?.message ?: "还原重命名失败"
            val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
            if (stageAfter == null) {
                val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "RENAME_IN_STAGING", nowMs, "还原暂存改名后无法核对，已保留 ($stagingName)")
                state.recordPending(op)
                return TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
            }
            if (stageAfter.any { it.name == trashName }) {
                fs.move(stagingDir, normTrashDir, listOf(trashName))
                val stageAfterRb = fs.listDir(stagingDir, refresh = true).getOrNull()
                val trashAfterRb = fs.listDir(normTrashDir, refresh = true).getOrNull()
                val rolledBack = stageAfterRb != null && stageAfterRb.isEmpty() && trashAfterRb?.any { it.name == trashName } == true
                return if (rolledBack) {
                    if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                        TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "还原重命名失败，已安全回滚回回收站: $errMsg")
                    } else {
                        val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已回滚，暂存目录待核对 ($stagingName)")
                        state.recordPending(op)
                        TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                    }
                } else {
                    val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "ROLLBACK_FAILED", nowMs, "还原改名及回滚未完成，已保留暂存目录 ($stagingName)")
                    state.recordPending(op)
                    TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                }
            }
            val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "RENAME_IN_STAGING", nowMs, "还原暂存改名状态未知，已保留待核对 ($stagingName)")
            state.recordPending(op)
            return TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
        }

        val mv2 = fs.move(stagingDir, dstDir, listOf(finalName))
        if (mv2.isFailure) {
            val errMsg = mv2.exceptionOrNull()?.message ?: "二段还原移动失败"
            val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
            val dstAfter = fs.listDir(dstDir, refresh = true).getOrNull()

            if (stageAfter != null && stageAfter.isEmpty() && dstAfter?.any { it.name == finalName } == true) {
                state.removeOrigin(trashName)
                return if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                    TrashOpItemResult(trashName, finalName, TrashItemStatus.SUCCESS, "已确认还原为 $finalName")
                } else {
                    val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已还原到目标目录，暂存目录待核对 ($stagingName)")
                    state.recordPending(op)
                    TrashOpItemResult(trashName, finalName, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                }
            }

            if (stageAfter != null && stageAfter.any { it.name == finalName }) {
                fs.rename(joinPath(stagingDir, finalName), trashName)
                val stageAfterRen = fs.listDir(stagingDir, refresh = true).getOrNull()
                val actualName = when {
                    stageAfterRen == null -> null
                    stageAfterRen.any { it.name == trashName } -> trashName
                    stageAfterRen.any { it.name == finalName } -> finalName
                    else -> null
                }
                if (actualName != null) {
                    fs.move(stagingDir, normTrashDir, listOf(actualName))
                    val stageAfterRb = fs.listDir(stagingDir, refresh = true).getOrNull()
                    val trashAfterRb = fs.listDir(normTrashDir, refresh = true).getOrNull()
                    val rolledBack = stageAfterRb != null && stageAfterRb.isEmpty() && trashAfterRb?.any { it.name == actualName } == true
                    if (rolledBack) {
                        if (actualName != trashName && origin != null) {
                            state.removeOrigin(trashName)
                            state.recordOrigin(actualName, origin.originalDir, origin.originalName, origin.deletedAt)
                        }
                        return if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
                            TrashOpItemResult(trashName, null, TrashItemStatus.FAILED, "二段还原移动失败，已安全回滚回回收站: $errMsg")
                        } else {
                            val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已回滚，暂存目录待核对 ($stagingName)")
                            state.recordPending(op)
                            TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
                        }
                    }
                }
                val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "ROLLBACK_FAILED", nowMs, "二段还原及回滚未完成，已保留暂存目录 ($stagingName)")
                state.recordPending(op)
                return TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
            }

            val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "MOVE_TO_DST", nowMs, "二段还原状态未知，已保留待核对 ($stagingName)")
            state.recordPending(op)
            return TrashOpItemResult(trashName, null, TrashItemStatus.PENDING_VERIFY, op.detail, op)
        }

        state.removeOrigin(trashName)
        return if (safeDeleteEmptyStaging(normTrashDir, stagingName, fs)) {
            TrashOpItemResult(trashName, finalName, TrashItemStatus.SUCCESS, "已还原为 $finalName")
        } else {
            val op = pendingFor(opId, OP_RESTORE_FROM_TRASH, normTrashDir, trashName, dstDir, finalName, stagingName, "STAGING_CLEANUP_PENDING", nowMs, "已还原到目标目录，暂存目录待核对清理 ($stagingName)")
            state.recordPending(op)
            TrashOpItemResult(trashName, finalName, TrashItemStatus.PENDING_VERIFY, op.detail, op)
        }
    }

    suspend fun reconcilePendingOp(
        op: PendingTrashOp,
        trashDir: String = DEFAULT_TRASH_DIR,
        fs: TrashFsPort,
        state: TrashStatePort
    ): TrashOpItemResult {
        val normTrashDir = normalizeDir(trashDir)
        val normSrcDir = normalizeDir(op.srcDir)
        val normDstDir = normalizeDir(op.dstDir)
        val hasStaging = op.stagingName.isNotBlank()
        val stagingDir = if (hasStaging) joinPath(normTrashDir, op.stagingName) else ""

        val srcEntries = fs.listDir(normSrcDir, refresh = true).getOrNull()
            ?: return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对时无法读取源目录，保留待核对状态", op)
        val dstEntries = fs.listDir(normDstDir, refresh = true).getOrNull()
            ?: return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对时无法读取目标目录，保留待核对状态", op)

        var stagingExists = false
        var stageEntries: List<TrashFsEntry> = emptyList()
        if (hasStaging) {
            val trashEntries = fs.listDir(normTrashDir, refresh = true).getOrNull()
                ?: return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对时无法读取回收站，保留待核对状态", op)
            stagingExists = trashEntries.any { it.name == op.stagingName }
            if (stagingExists) {
                stageEntries = fs.listDir(stagingDir, refresh = true).getOrNull()
                    ?: return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对时无法读取暂存目录，保留待核对状态", op)
            }
        }

        if (op.opType == OP_MOVE_TO_TRASH) {
            val inStageTarget = stageEntries.firstOrNull { op.targetName.isNotBlank() && it.name == op.targetName }
            val inStageOrig = stageEntries.firstOrNull { it.name == op.originalName }
            val stagedEntry = inStageTarget ?: inStageOrig

            if (stagedEntry != null) {
                val shouldRollback = op.stagePhase == "ROLLBACK_FAILED" && srcEntries.none { it.name == op.originalName }
                if (shouldRollback) {
                    if (stagedEntry.name != op.originalName) {
                        val renBack = fs.rename(joinPath(stagingDir, stagedEntry.name), op.originalName)
                        val verifyRen = fs.listDir(stagingDir, refresh = true).getOrNull()
                        if (renBack.isFailure && verifyRen?.any { it.name == op.originalName } != true) {
                            return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "恢复回滚改名失败，保留暂存目录", op)
                        }
                    }
                    fs.move(stagingDir, normSrcDir, listOf(op.originalName))
                    val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                    val srcAfter = fs.listDir(normSrcDir, refresh = true).getOrNull()
                    if (stageAfter != null && stageAfter.isEmpty() && srcAfter?.any { it.name == op.originalName } == true) {
                        if (safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                            state.removePending(op.opId)
                            return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.SUCCESS, "已核对并安全移回原目录 $normSrcDir")
                        }
                        val updated = op.copy(stagePhase = "STAGING_CLEANUP_PENDING")
                        state.recordPending(updated)
                        return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.PENDING_VERIFY, "已移回原目录，暂存目录待清理", updated)
                    }
                    return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "回滚至原目录未确认完成，保留暂存目录", op)
                }

                // 前向完成归位至回收站
                val dstNames = dstEntries.mapTo(HashSet()) { it.name }
                val desiredName = if (op.targetName.isNotBlank() && op.targetName !in dstNames) {
                    op.targetName
                } else {
                    buildSafeTrashName(op.originalName, stagedEntry.isDir, dstNames, formatTs(op.createdAtMs))
                }
                if (stagedEntry.name != desiredName) {
                    val renRes = fs.rename(joinPath(stagingDir, stagedEntry.name), desiredName)
                    val verifyRen = fs.listDir(stagingDir, refresh = true).getOrNull()
                    if (renRes.isFailure && verifyRen?.any { it.name == desiredName } != true) {
                        return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对归位重命名失败，保留暂存目录", op)
                    }
                }
                fs.move(stagingDir, normDstDir, listOf(desiredName))
                val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                val dstAfter = fs.listDir(normDstDir, refresh = true).getOrNull()
                if (stageAfter != null && stageAfter.isEmpty() && dstAfter?.any { it.name == desiredName } == true) {
                    state.recordOrigin(desiredName, normSrcDir, op.originalName, op.createdAtMs)
                    if (safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                        state.removePending(op.opId)
                        return TrashOpItemResult(op.originalName, desiredName, TrashItemStatus.SUCCESS, "已核对并完成移入回收站 ($desiredName)")
                    }
                    val updated = op.copy(targetName = desiredName, stagePhase = "STAGING_CLEANUP_PENDING")
                    state.recordPending(updated)
                    return TrashOpItemResult(op.originalName, desiredName, TrashItemStatus.PENDING_VERIFY, "已归位回收站，暂存目录待清理", updated)
                }
                val updated = op.copy(targetName = desiredName, stagePhase = "MOVE_TO_DST")
                state.recordPending(updated)
                return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对移入回收站未完成，保留暂存目录", updated)
            }

            // 暂存目录内无该条目（或无暂存目录）
            if (stagingExists && stageEntries.isNotEmpty()) {
                return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "暂存目录仍存在未知内容，严禁删除", op)
            }
            if (op.targetName.isNotBlank() && dstEntries.any { it.name == op.targetName }) {
                state.recordOrigin(op.targetName, normSrcDir, op.originalName, op.createdAtMs)
                if (stagingExists && !safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                    return TrashOpItemResult(op.originalName, op.targetName, TrashItemStatus.PENDING_VERIFY, "文件已在回收站，空暂存目录待清理", op)
                }
                state.removePending(op.opId)
                return TrashOpItemResult(op.originalName, op.targetName, TrashItemStatus.SUCCESS, "核对确认：已安全移入回收站 (${op.targetName})")
            }
            if (srcEntries.any { it.name == op.originalName }) {
                if (stagingExists && !safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                    return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.PENDING_VERIFY, "文件仍在原目录，空暂存目录待清理", op)
                }
                state.removePending(op.opId)
                return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.SUCCESS, "核对确认：文件安全保留在原目录 $normSrcDir")
            }
            return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "源/目标/暂存三处均未定位到文件，保留待核对记录", op)
        } else {
            // OP_RESTORE_FROM_TRASH
            val inStageTarget = stageEntries.firstOrNull { op.targetName.isNotBlank() && it.name == op.targetName }
            val inStageOrig = stageEntries.firstOrNull { it.name == op.originalName }
            val stagedEntry = inStageTarget ?: inStageOrig
            val origin = state.getOrigin(op.originalName)
            val restoreBaseName = origin?.originalName?.ifBlank { op.targetName } ?: op.targetName

            if (stagedEntry != null) {
                val shouldRollback = op.stagePhase == "ROLLBACK_FAILED" && srcEntries.none { it.name == op.originalName }
                if (shouldRollback) {
                    if (stagedEntry.name != op.originalName) {
                        val renBack = fs.rename(joinPath(stagingDir, stagedEntry.name), op.originalName)
                        val verifyRen = fs.listDir(stagingDir, refresh = true).getOrNull()
                        if (renBack.isFailure && verifyRen?.any { it.name == op.originalName } != true) {
                            return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "还原回滚改名失败，保留暂存目录", op)
                        }
                    }
                    fs.move(stagingDir, normSrcDir, listOf(op.originalName))
                    val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                    val srcAfter = fs.listDir(normSrcDir, refresh = true).getOrNull()
                    if (stageAfter != null && stageAfter.isEmpty() && srcAfter?.any { it.name == op.originalName } == true) {
                        if (safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                            state.removePending(op.opId)
                            return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.SUCCESS, "已核对并安全退回回收站")
                        }
                        val updated = op.copy(stagePhase = "STAGING_CLEANUP_PENDING")
                        state.recordPending(updated)
                        return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.PENDING_VERIFY, "已退回回收站，暂存目录待清理", updated)
                    }
                    return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "退回回收站未确认完成，保留暂存目录", op)
                }

                val dstNames = dstEntries.mapTo(HashSet()) { it.name }
                val desiredName = if (op.targetName.isNotBlank() && op.targetName !in dstNames) {
                    op.targetName
                } else {
                    buildSafeRestoreName(restoreBaseName, stagedEntry.isDir, dstNames, formatHms(op.createdAtMs))
                }
                if (stagedEntry.name != desiredName) {
                    val renRes = fs.rename(joinPath(stagingDir, stagedEntry.name), desiredName)
                    val verifyRen = fs.listDir(stagingDir, refresh = true).getOrNull()
                    if (renRes.isFailure && verifyRen?.any { it.name == desiredName } != true) {
                        return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对还原改名失败，保留暂存目录", op)
                    }
                }
                fs.move(stagingDir, normDstDir, listOf(desiredName))
                val stageAfter = fs.listDir(stagingDir, refresh = true).getOrNull()
                val dstAfter = fs.listDir(normDstDir, refresh = true).getOrNull()
                if (stageAfter != null && stageAfter.isEmpty() && dstAfter?.any { it.name == desiredName } == true) {
                    state.removeOrigin(op.originalName)
                    if (safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                        state.removePending(op.opId)
                        return TrashOpItemResult(op.originalName, desiredName, TrashItemStatus.SUCCESS, "已核对并完成还原 ($desiredName)")
                    }
                    val updated = op.copy(targetName = desiredName, stagePhase = "STAGING_CLEANUP_PENDING")
                    state.recordPending(updated)
                    return TrashOpItemResult(op.originalName, desiredName, TrashItemStatus.PENDING_VERIFY, "已还原到目标目录，暂存目录待清理", updated)
                }
                val updated = op.copy(targetName = desiredName, stagePhase = "MOVE_TO_DST")
                state.recordPending(updated)
                return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "核对还原移动未完成，保留暂存目录", updated)
            }

            if (stagingExists && stageEntries.isNotEmpty()) {
                return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "还原暂存目录仍存在未知内容，严禁删除", op)
            }
            if (op.targetName.isNotBlank() && dstEntries.any { it.name == op.targetName }) {
                state.removeOrigin(op.originalName)
                if (stagingExists && !safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                    return TrashOpItemResult(op.originalName, op.targetName, TrashItemStatus.PENDING_VERIFY, "文件已还原，空暂存目录待清理", op)
                }
                state.removePending(op.opId)
                return TrashOpItemResult(op.originalName, op.targetName, TrashItemStatus.SUCCESS, "核对确认：已还原到 $normDstDir/${op.targetName}")
            }
            val inDstAsOrig = dstEntries.firstOrNull { it.name == op.originalName }
            if (inDstAsOrig != null && op.originalName != op.targetName) {
                val dstNames = dstEntries.mapTo(HashSet()) { it.name }
                val desiredName = if (op.targetName.isNotBlank() && op.targetName !in dstNames) {
                    op.targetName
                } else {
                    buildSafeRestoreName(restoreBaseName, inDstAsOrig.isDir, dstNames, formatHms(op.createdAtMs))
                }
                fs.rename(joinPath(normDstDir, op.originalName), desiredName)
                val dstAfter = fs.listDir(normDstDir, refresh = true).getOrNull()
                if (dstAfter?.any { it.name == desiredName } == true && dstAfter.none { it.name == op.originalName }) {
                    state.removeOrigin(op.originalName)
                    state.removePending(op.opId)
                    return TrashOpItemResult(op.originalName, desiredName, TrashItemStatus.SUCCESS, "已核对并完成目标目录还原改名 ($desiredName)")
                }
                return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "目标目录还原改名未完成，待核对", op)
            }
            if (srcEntries.any { it.name == op.originalName }) {
                if (stagingExists && !safeDeleteEmptyStaging(normTrashDir, op.stagingName, fs)) {
                    return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.PENDING_VERIFY, "文件仍在回收站，空暂存目录待清理", op)
                }
                state.removePending(op.opId)
                return TrashOpItemResult(op.originalName, op.originalName, TrashItemStatus.SUCCESS, "核对确认：文件安全保留在回收站中")
            }
            return TrashOpItemResult(op.originalName, null, TrashItemStatus.PENDING_VERIFY, "源/目标/暂存三处均未定位到文件，保留待核对记录", op)
        }
    }

    fun filterProtectedTrashDeletes(
        requestedNames: List<String>,
        pendingOps: List<PendingTrashOp>
    ): Pair<List<String>, List<String>> {
        val protectedNames = HashSet<String>()
        for (op in pendingOps) {
            if (op.stagingName.isNotBlank()) protectedNames.add(op.stagingName)
            when (op.opType) {
                OP_RESTORE_FROM_TRASH -> {
                    if (op.originalName.isNotBlank()) protectedNames.add(op.originalName)
                }
                OP_MOVE_TO_TRASH -> {
                    if (op.targetName.isNotBlank()) protectedNames.add(op.targetName)
                }
                else -> {
                    if (op.originalName.isNotBlank()) protectedNames.add(op.originalName)
                    if (op.targetName.isNotBlank()) protectedNames.add(op.targetName)
                }
            }
        }
        val safeToDelete = ArrayList<String>(requestedNames.size)
        val protectedSkipped = ArrayList<String>()
        for (name in requestedNames) {
            if (name.startsWith(".staging_") || name in protectedNames) {
                protectedSkipped.add(name)
            } else {
                safeToDelete.add(name)
            }
        }
        return safeToDelete to protectedSkipped
    }
}
