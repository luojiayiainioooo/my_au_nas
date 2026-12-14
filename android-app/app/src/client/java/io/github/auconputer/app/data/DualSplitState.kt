package io.github.auconputer.app.data

import java.util.Locale

enum class SplitDocKind {
    PDF,
    TEXT,
    OFFICE,
    IMAGE
}

data class SplitDocSpec(
    val name: String,
    val url: String,
    val fullPath: String,
    val kind: SplitDocKind,
    val remoteSize: Long = -1L,
    val remoteModified: String = "",
    val isProtected: Boolean = false
)

data class DualSplitSession(
    val left: SplitDocSpec,
    val right: SplitDocSpec?,
    val ratio: Float = DualSplitLogic.DEFAULT_RATIO
)

data class RankedSplitCandidate(
    val item: NasFileItem,
    val badge: String?
)

object DualSplitLogic {
    const val MIN_RATIO = 0.30f
    const val MAX_RATIO = 0.70f
    const val DEFAULT_RATIO = 0.50f

    private val TEXT_EXTS = setOf(
        "md", "markdown", "txt", "log", "json", "xml", "yaml", "yml",
        "kt", "java", "py", "c", "cpp", "h", "hpp", "js", "ts", "tsx", "jsx",
        "css", "sh", "ini", "conf", "toml", "sql", "gradle", "properties"
    )
    private val OFFICE_EXTS = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    private val ANSWER_KEYWORDS = listOf(
        "解析", "答案", "解答", "详解", "笔记", "讲义", "错题", "总结", "要点",
        "solution", "answer", "note", "key"
    )

    fun clampRatio(raw: Float): Float {
        if (raw.isNaN() || raw.isInfinite()) return DEFAULT_RATIO
        return raw.coerceIn(MIN_RATIO, MAX_RATIO)
    }

    fun swapSides(session: DualSplitSession): DualSplitSession {
        val rightDoc = session.right ?: return session
        return DualSplitSession(
            left = rightDoc,
            right = session.left,
            ratio = clampRatio(1f - session.ratio)
        )
    }

    fun detectSplitKind(fileName: String): SplitDocKind? {
        val lower = fileName.lowercase(Locale.ROOT)
        if (lower.endsWith(".vault.zip") || lower.endsWith(".auvault")) return null
        val ext = lower.substringAfterLast('.', "")
        if (ext.isEmpty() || ext == lower) return null
        return when {
            ext == "pdf" -> SplitDocKind.PDF
            ext in TEXT_EXTS -> SplitDocKind.TEXT
            ext in OFFICE_EXTS -> SplitDocKind.OFFICE
            ext in IMAGE_EXTS -> SplitDocKind.IMAGE
            else -> null
        }
    }

    fun normalizePath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "/"
        val withLeading = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        val collapsed = withLeading.replace(Regex("/+"), "/")
        return if (collapsed == "/") "/" else collapsed.trimEnd('/')
    }

    fun joinPath(dir: String, name: String): String {
        val normDir = normalizePath(dir)
        val cleanName = name.trim().trim('/')
        return if (normDir == "/") "/$cleanName" else "$normDir/$cleanName"
    }

    private fun stemOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    fun rankSplitCandidates(
        leftFullPath: String,
        browseDir: String,
        dirFiles: List<NasFileItem>,
        isProtectedPath: (String) -> Boolean
    ): List<RankedSplitCandidate> {
        val normLeft = normalizePath(leftFullPath)
        val normDir = normalizePath(browseDir)
        if (normDir == "/.Trash" || normDir.startsWith("/.Trash/") ||
            normDir == "/.nas_trash" || normDir.startsWith("/.nas_trash/")
        ) {
            return emptyList()
        }
        val leftParent = normLeft.substringBeforeLast('/', "").ifBlank { "/" }
        val leftName = normLeft.substringAfterLast('/')
        val leftStem = stemOf(leftName)
        val leftProtected = isProtectedPath(normLeft)

        val scored = mutableListOf<Triple<Int, NasFileItem, String?>>()
        for (item in dirFiles) {
            if (item.isDir) continue
            if (item.name.startsWith(".")) continue
            if (detectSplitKind(item.name) == null) continue
            val candidatePath = joinPath(normDir, item.name)
            if (candidatePath == normLeft) continue
            if (!leftProtected && isProtectedPath(candidatePath)) continue

            val candidateStem = stemOf(item.name)
            val lowerName = item.name.lowercase(Locale.ROOT)
            val isSameDirSameStem = normDir == leftParent && candidateStem == leftStem
            val hasAnswerKeyword = ANSWER_KEYWORDS.any { kw -> lowerName.contains(kw) }
            val sharesPrefix = leftStem.length >= 2 && candidateStem.startsWith(leftStem.take(4))

            val (score, badge) = when {
                isSameDirSameStem -> 0 to "同名"
                hasAnswerKeyword && sharesPrefix -> 1 to "推荐"
                hasAnswerKeyword -> 2 to "推荐"
                else -> 3 to null
            }
            scored += Triple(score, item, badge)
        }

        return scored
            .sortedWith(compareBy<Triple<Int, NasFileItem, String?>> { it.first }.thenBy { it.second.name.lowercase(Locale.ROOT) })
            .map { RankedSplitCandidate(item = it.second, badge = it.third) }
    }
}
