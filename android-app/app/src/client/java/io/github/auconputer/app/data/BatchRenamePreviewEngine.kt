package io.github.auconputer.app.data

import java.util.Locale

/**
 * 批量重命名预览参数配置（C5a）。
 */
data class BatchRenameConfig(
    val replaceBaseName: Boolean,
    val customBaseName: String,
    val prefix: String,
    val suffix: String,
    val useNumbering: Boolean,
    val startNumber: String,
    val padWidth: Int
)

/**
 * 批量重命名单行预览状态（C5a）。
 */
enum class BatchRenameRowStatus {
    READY,
    UNCHANGED,
    CONFLICT,
    INVALID,
    SKIPPED,
    NEEDS_CASE_CHECK
}

/**
 * 批量重命名单行预览结果（C5a）。
 */
data class BatchRenamePreviewRow(
    val originalName: String,
    val targetName: String?,
    val status: BatchRenameRowStatus,
    val reason: String
)

/**
 * 批量重命名预览整体汇总（C5a）。
 */
data class BatchRenamePreviewResult(
    val rows: List<BatchRenamePreviewRow>,
    val readyCount: Int,
    val unchangedCount: Int,
    val conflictCount: Int,
    val invalidCount: Int,
    val skippedCount: Int,
    val caseCheckCount: Int
)

private val COMPOUND_ARCHIVE_EXTENSIONS = listOf(".tar.gz", ".tar.bz2", ".tar.xz")
private val ILLEGAL_FILENAME_CHARS = setOf('<', '>', ':', '"', '|', '?', '*')

/**
 * 生成批量重命名预览（纯计算，零副作用）。
 * 严格冻结 `orderedSelectedItems` 顺序，并与 `fullDirectoryFiles` 及批内全部目标进行冲突与大小写校验。
 */
fun buildBatchRenamePreview(
    orderedSelectedItems: List<NasFileItem>,
    fullDirectoryFiles: List<NasFileItem>,
    isProtectedPath: (String) -> Boolean,
    currentDir: String,
    config: BatchRenameConfig
): BatchRenamePreviewResult {
    if (orderedSelectedItems.isEmpty()) {
        return BatchRenamePreviewResult(
            rows = emptyList(),
            readyCount = 0,
            unchangedCount = 0,
            conflictCount = 0,
            invalidCount = 0,
            skippedCount = 0,
            caseCheckCount = 0
        )
    }

    val dirUncertain = currentDir.isBlank()
    val normDir = if (dirUncertain) "" else normalizeRenameDirPath(currentDir)
    val dirProtected = dirUncertain || isRenameTrashPath(normDir) || isProtectedPath(normDir)

    val parsedStartNumber: Long? = if (config.useNumbering) {
        parseNonNegativeLong(config.startNumber)
    } else {
        0L
    }
    val effectivePadWidth = config.padWidth.coerceAtLeast(0)

    val drafts = arrayOfNulls<RenameDraft>(orderedSelectedItems.size)
    val resolvedRows = arrayOfNulls<BatchRenamePreviewRow>(orderedSelectedItems.size)
    var sequenceOffset = 0L

    for (index in orderedSelectedItems.indices) {
        val item = orderedSelectedItems[index]
        val skipReason = detectSkipReason(item, normDir, dirUncertain, dirProtected, isProtectedPath)
        if (skipReason != null) {
            resolvedRows[index] = BatchRenamePreviewRow(
                originalName = item.name,
                targetName = null,
                status = BatchRenameRowStatus.SKIPPED,
                reason = skipReason
            )
            continue
        }

        if (item.name.isBlank()) {
            resolvedRows[index] = BatchRenamePreviewRow(
                originalName = item.name,
                targetName = null,
                status = BatchRenameRowStatus.INVALID,
                reason = "原文件名为空"
            )
            continue
        }

        val currentOffset = sequenceOffset
        sequenceOffset += 1L

        val numberStr = if (config.useNumbering) {
            if (parsedStartNumber == null) {
                resolvedRows[index] = BatchRenamePreviewRow(
                    originalName = item.name,
                    targetName = null,
                    status = BatchRenameRowStatus.INVALID,
                    reason = "起始编号无效或超出整数范围"
                )
                continue
            }
            if (Long.MAX_VALUE - parsedStartNumber < currentOffset) {
                resolvedRows[index] = BatchRenamePreviewRow(
                    originalName = item.name,
                    targetName = null,
                    status = BatchRenameRowStatus.INVALID,
                    reason = "编号超出最大整数范围（溢出）"
                )
                continue
            }
            val num = parsedStartNumber + currentOffset
            val rawNum = num.toString()
            if (effectivePadWidth > 0 && rawNum.length < effectivePadWidth) {
                rawNum.padStart(effectivePadWidth, '0')
            } else {
                rawNum
            }
        } else {
            ""
        }

        val (origBase, origExt) = splitFileNameForBatchRename(item.name)
        val basePart = if (config.replaceBaseName) config.customBaseName else origBase
        val candidateName = config.prefix + basePart + numberStr + config.suffix + origExt

        val invalidReason = validateTargetFileName(candidateName)
        if (invalidReason != null) {
            resolvedRows[index] = BatchRenamePreviewRow(
                originalName = item.name,
                targetName = candidateName.ifEmpty { null },
                status = BatchRenameRowStatus.INVALID,
                reason = invalidReason
            )
            continue
        }

        if (candidateName == item.name) {
            resolvedRows[index] = BatchRenamePreviewRow(
                originalName = item.name,
                targetName = candidateName,
                status = BatchRenameRowStatus.UNCHANGED,
                reason = "目标名称与原名相同，无需修改"
            )
            continue
        }

        drafts[index] = RenameDraft(
            index = index,
            originalName = item.name,
            targetName = candidateName,
            targetLower = candidateName.lowercase(Locale.ROOT)
        )
    }

    // 收集当前目录中所有已存在的原始名称（含目录完整清单与本次选中项，防止合成测试漏传选中项）。
    val allExistingNames = LinkedHashSet<String>()
    for (entry in fullDirectoryFiles) {
        if (entry.name.isNotEmpty()) {
            allExistingNames.add(entry.name)
        }
    }
    for (item in orderedSelectedItems) {
        if (item.name.isNotEmpty()) {
            allExistingNames.add(item.name)
        }
    }

    // 活跃改名映射：originalName -> targetName（仅包含合法且确实发生变化的项）。
    val activeByOriginal = HashMap<String, RenameDraft>()
    val targetExactCounts = HashMap<String, Int>()
    val targetLowerCounts = HashMap<String, Int>()
    for (draft in drafts) {
        if (draft == null) continue
        activeByOriginal[draft.originalName] = draft
        targetExactCounts[draft.targetName] = (targetExactCounts[draft.targetName] ?: 0) + 1
        targetLowerCounts[draft.targetLower] = (targetLowerCounts[draft.targetLower] ?: 0) + 1
    }

    // 构建大小写不敏感索引：小写名称 -> 该小写名称下的所有原始文件名集合。
    val existingByLower = HashMap<String, MutableSet<String>>()
    for (existing in allExistingNames) {
        val lower = existing.lowercase(Locale.ROOT)
        existingByLower.getOrPut(lower) { LinkedHashSet() }.add(existing)
    }

    for (draft in drafts) {
        if (draft == null) continue

        val conflictReason = detectExactConflictReason(
            draft = draft,
            allExistingNames = allExistingNames,
            activeByOriginal = activeByOriginal,
            targetExactCounts = targetExactCounts
        )
        if (conflictReason != null) {
            resolvedRows[draft.index] = BatchRenamePreviewRow(
                originalName = draft.originalName,
                targetName = draft.targetName,
                status = BatchRenameRowStatus.CONFLICT,
                reason = conflictReason
            )
            continue
        }

        val caseCheckReason = detectCaseCheckReason(
            draft = draft,
            existingByLower = existingByLower,
            targetLowerCounts = targetLowerCounts
        )
        if (caseCheckReason != null) {
            resolvedRows[draft.index] = BatchRenamePreviewRow(
                originalName = draft.originalName,
                targetName = draft.targetName,
                status = BatchRenameRowStatus.NEEDS_CASE_CHECK,
                reason = caseCheckReason
            )
            continue
        }

        resolvedRows[draft.index] = BatchRenamePreviewRow(
            originalName = draft.originalName,
            targetName = draft.targetName,
            status = BatchRenameRowStatus.READY,
            reason = "可安全重命名"
        )
    }

    val finalRows = resolvedRows.map { it!! }
    var readyCount = 0
    var unchangedCount = 0
    var conflictCount = 0
    var invalidCount = 0
    var skippedCount = 0
    var caseCheckCount = 0

    for (row in finalRows) {
        when (row.status) {
            BatchRenameRowStatus.READY -> readyCount++
            BatchRenameRowStatus.UNCHANGED -> unchangedCount++
            BatchRenameRowStatus.CONFLICT -> conflictCount++
            BatchRenameRowStatus.INVALID -> invalidCount++
            BatchRenameRowStatus.SKIPPED -> skippedCount++
            BatchRenameRowStatus.NEEDS_CASE_CHECK -> caseCheckCount++
        }
    }

    return BatchRenamePreviewResult(
        rows = finalRows,
        readyCount = readyCount,
        unchangedCount = unchangedCount,
        conflictCount = conflictCount,
        invalidCount = invalidCount,
        skippedCount = skippedCount,
        caseCheckCount = caseCheckCount
    )
}

private data class RenameDraft(
    val index: Int,
    val originalName: String,
    val targetName: String,
    val targetLower: String
)

private fun detectSkipReason(
    item: NasFileItem,
    normDir: String,
    dirUncertain: Boolean,
    dirProtected: Boolean,
    isProtectedPath: (String) -> Boolean
): String? {
    if (item.isDir) {
        return "跳过文件夹（首版仅支持普通文件）"
    }
    if (item.name.startsWith(".")) {
        return "跳过隐藏点文件"
    }
    if (isRenameVaultFileName(item.name)) {
        return "跳过保险箱文件"
    }
    if (dirUncertain) {
        return "当前目录归属不明确，已跳过"
    }
    if (dirProtected) {
        return "跳过回收站或受保护目录项目"
    }
    val itemFullPath = if (normDir == "/") "/${item.name}" else "$normDir/${item.name}"
    if (isRenameTrashPath(itemFullPath) || isProtectedPath(itemFullPath)) {
        return "跳过受保护或不可操作项目"
    }
    return null
}

private fun detectExactConflictReason(
    draft: RenameDraft,
    allExistingNames: Set<String>,
    activeByOriginal: Map<String, RenameDraft>,
    targetExactCounts: Map<String, Int>
): String? {
    val batchDupCount = targetExactCounts[draft.targetName] ?: 0
    if (batchDupCount >= 2) {
        return "批内多个文件映射到同一目标名称：${draft.targetName}"
    }

    if (draft.targetName in allExistingNames) {
        val occupantDraft = activeByOriginal[draft.targetName]
        return when {
            occupantDraft == null ->
                "目标名称已被目录中现有文件占用：${draft.targetName}"
            occupantDraft.targetName == draft.originalName ->
                "存在互换名称冲突：与 ${occupantDraft.originalName} 互换目标名称"
            else ->
                "存在链式占用冲突：目标 ${occupantDraft.originalName} 当前被本批待改名文件占用"
        }
    }

    return null
}

private fun detectCaseCheckReason(
    draft: RenameDraft,
    existingByLower: Map<String, Set<String>>,
    targetLowerCounts: Map<String, Int>
): String? {
    val lowerBatchCount = targetLowerCounts[draft.targetLower] ?: 0
    if (lowerBatchCount >= 2) {
        return "批内存在仅大小写不同的目标名称，需核对服务端大小写规则"
    }

    val existingMatches = existingByLower[draft.targetLower].orEmpty()
    val caseDifferentExisting = existingMatches.firstOrNull { it != draft.targetName }
    if (caseDifferentExisting != null) {
        return if (caseDifferentExisting == draft.originalName) {
            "仅修改大小写（${draft.originalName} → ${draft.targetName}），需核对服务端大小写规则"
        } else {
            "与目录中现有文件仅大小写不同（$caseDifferentExisting），需核对服务端大小写规则"
        }
    }

    return null
}

private fun splitFileNameForBatchRename(name: String): Pair<String, String> {
    val lower = name.lowercase(Locale.ROOT)
    for (compound in COMPOUND_ARCHIVE_EXTENSIONS) {
        if (lower.endsWith(compound) && name.length > compound.length) {
            val splitIndex = name.length - compound.length
            return name.substring(0, splitIndex) to name.substring(splitIndex)
        }
    }

    val lastDot = name.lastIndexOf('.')
    if (lastDot > 0 && lastDot < name.length - 1) {
        return name.substring(0, lastDot) to name.substring(lastDot)
    }
    return name to ""
}

private fun validateTargetFileName(name: String): String? {
    if (name.isEmpty()) {
        return "目标文件名为空"
    }
    if (name.isBlank()) {
        return "目标文件名不能为空白字符"
    }
    if (name == "." || name == "..") {
        return "目标文件名不能为非法路径段（. 或 ..）"
    }
    for (ch in name) {
        if (ch == '/' || ch == '\\') {
            return "目标文件名不能包含路径分隔符 / 或 \\"
        }
        if (ch.code < 0x20 || ch.code == 0x7F) {
            return "目标文件名包含非法控制字符"
        }
        if (ch in ILLEGAL_FILENAME_CHARS) {
            return "目标文件名包含非法字符（$ch）"
        }
    }
    return null
}

private fun parseNonNegativeLong(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    for (ch in trimmed) {
        if (ch !in '0'..'9') return null
    }
    return trimmed.toLongOrNull()
}

private fun normalizeRenameDirPath(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty() || trimmed == "/") return "/"
    val withLeading = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    val collapsed = withLeading.replace(Regex("/+"), "/")
    return if (collapsed == "/") "/" else collapsed.trimEnd('/')
}

private fun isRenameTrashPath(normPath: String): Boolean {
    return normPath == "/.Trash" ||
        normPath.startsWith("/.Trash/") ||
        normPath == "/.nas_trash" ||
        normPath.startsWith("/.nas_trash/")
}

private fun isRenameVaultFileName(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return lower.endsWith(".vault.zip") || lower.endsWith(".auvault")
}
