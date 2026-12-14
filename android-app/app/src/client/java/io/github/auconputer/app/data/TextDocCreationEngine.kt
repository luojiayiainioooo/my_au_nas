package io.github.auconputer.app.data

enum class NewItemKind { FOLDER, TXT, MARKDOWN }

sealed class NewNameCheckResult {
    data class Valid(val finalName: String) : NewNameCheckResult()
    data class Invalid(val reason: String) : NewNameCheckResult()
    data class Conflict(val finalName: String, val reason: String) : NewNameCheckResult()
}

object TextDocCreationEngine {
    private val ILLEGAL_CHARS = charArrayOf(
        '/', '\\', '\u0000', '\r', '\n', ':', '*', '?', '"', '<', '>', '|'
    )

    fun previewFinalName(rawInput: String, kind: NewItemKind): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        return when (kind) {
            NewItemKind.FOLDER -> trimmed
            NewItemKind.TXT -> {
                if (trimmed.lowercase().endsWith(".txt")) trimmed else "$trimmed.txt"
            }
            NewItemKind.MARKDOWN -> {
                val lower = trimmed.lowercase()
                if (lower.endsWith(".md") || lower.endsWith(".markdown")) trimmed else "$trimmed.md"
            }
        }
    }

    fun validateNewName(
        rawInput: String,
        kind: NewItemKind,
        existingNames: Collection<String>
    ): NewNameCheckResult {
        val trimmed = rawInput.trim()

        if (trimmed.isEmpty()) {
            return NewNameCheckResult.Invalid("名称不能为空")
        }

        if (trimmed == "." || trimmed == "..") {
            return NewNameCheckResult.Invalid("名称不能为 . 或 ..")
        }

        if (rawInput.any { it in ILLEGAL_CHARS }) {
            return NewNameCheckResult.Invalid("名称不能包含路径分隔符或非法字符")
        }

        val finalName = previewFinalName(trimmed, kind)

        val lastDotIndex = finalName.lastIndexOf('.')
        if (lastDotIndex >= 0 && finalName.substring(0, lastDotIndex).isBlank()) {
            return NewNameCheckResult.Invalid("请输入有效的文件名")
        }

        if (existingNames.any { it.trim().equals(finalName, ignoreCase = true) }) {
            return NewNameCheckResult.Conflict(
                finalName,
                "当前目录已存在同名项目：$finalName"
            )
        }

        return NewNameCheckResult.Valid(finalName)
    }

    fun canCreateInDirectory(dirPath: String, isTrash: Boolean): Boolean {
        val trimmed = dirPath.trim()
        return !isTrash &&
            trimmed != "/.Trash" &&
            !trimmed.startsWith("/.Trash/")
    }
}
