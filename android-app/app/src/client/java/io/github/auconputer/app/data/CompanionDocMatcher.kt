package io.github.auconputer.app.data

import java.util.Locale

/**
 * 同目录唯一同名学习资料配对结果（C7a / C7b）。
 */
data class CompanionDocMatch(
    val targetItem: NasFileItem,
    val targetFullPath: String,
    val targetFormatLabel: String,
    val actionLabel: String
)

/**
 * 在当前普通目录的完整清单 `allDirFiles` 中查找与 `sourceItem` 同基本名的唯一 `.md` / `.pdf` 配对文件。
 * 若目录归属不明、处于回收站/保险箱/受保护路径、无匹配或存在多个候选，一律返回 `null`。
 */
fun findUniqueCompanionDoc(
    sourceItem: NasFileItem,
    currentDir: String,
    allDirFiles: List<NasFileItem>,
    isProtectedPath: (String) -> Boolean
): CompanionDocMatch? {
    if (currentDir.isBlank() || allDirFiles.isEmpty() || sourceItem.isDir) {
        return null
    }
    if (!isValidSingleSegmentName(sourceItem.name)) {
        return null
    }

    val normDir = normalizeNasDirPath(currentDir)
    if (isTrashPath(normDir) || isProtectedPath(normDir)) {
        return null
    }

    val sourceFullPath = buildChildNasPath(normDir, sourceItem.name)
    if (isTrashPath(sourceFullPath) || isVaultFileName(sourceItem.name) || isProtectedPath(sourceFullPath)) {
        return null
    }

    val (sourceBase, sourceExtLower) = splitLastDotName(sourceItem.name) ?: return null
    val targetSpec = when (sourceExtLower) {
        "md" -> CompanionTargetSpec(extLower = "pdf", formatLabel = "PDF", actionLabel = "打开同名 PDF")
        "pdf" -> CompanionTargetSpec(extLower = "md", formatLabel = "MD", actionLabel = "查看同名 MD")
        else -> return null
    }

    val candidates = ArrayList<Pair<NasFileItem, String>>(2)
    for (item in allDirFiles) {
        if (item.isDir || !isValidSingleSegmentName(item.name)) {
            continue
        }
        val (candBase, candExtLower) = splitLastDotName(item.name) ?: continue
        if (candBase != sourceBase || candExtLower != targetSpec.extLower) {
            continue
        }
        val candFullPath = buildChildNasPath(normDir, item.name)
        if (isTrashPath(candFullPath) || isVaultFileName(item.name) || isProtectedPath(candFullPath)) {
            continue
        }
        candidates.add(item to candFullPath)
        if (candidates.size > 1) {
            return null
        }
    }

    val unique = candidates.singleOrNull() ?: return null
    return CompanionDocMatch(
        targetItem = unique.first,
        targetFullPath = unique.second,
        targetFormatLabel = targetSpec.formatLabel,
        actionLabel = targetSpec.actionLabel
    )
}

private data class CompanionTargetSpec(
    val extLower: String,
    val formatLabel: String,
    val actionLabel: String
)

private fun normalizeNasDirPath(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty() || trimmed == "/") return "/"
    val withLeading = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    val collapsed = withLeading.replace(Regex("/+"), "/")
    return if (collapsed == "/") "/" else collapsed.trimEnd('/')
}

private fun buildChildNasPath(normDir: String, name: String): String {
    return if (normDir == "/") "/$name" else "$normDir/$name"
}

private fun isValidSingleSegmentName(name: String): Boolean {
    return name.isNotBlank() &&
        name != "." &&
        name != ".." &&
        !name.contains('/') &&
        !name.contains('\\')
}

private fun isTrashPath(normPath: String): Boolean {
    return normPath == "/.Trash" ||
        normPath.startsWith("/.Trash/") ||
        normPath == "/.nas_trash" ||
        normPath.startsWith("/.nas_trash/")
}

private fun isVaultFileName(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return lower.endsWith(".vault.zip") || lower.endsWith(".auvault")
}

private fun splitLastDotName(name: String): Pair<String, String>? {
    val lastDot = name.lastIndexOf('.')
    if (lastDot <= 0 || lastDot >= name.length - 1) {
        return null
    }
    val base = name.substring(0, lastDot)
    val extLower = name.substring(lastDot + 1).lowercase(Locale.ROOT)
    return base to extLower
}
