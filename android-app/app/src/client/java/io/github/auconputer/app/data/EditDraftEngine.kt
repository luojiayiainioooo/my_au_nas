package io.github.auconputer.app.data

data class EditDraftRecord(
    val scopeKey: String,
    val fullPath: String,
    val fileName: String,
    val content: String,
    val baseRemoteSize: Long,
    val baseRemoteModified: String,
    val savedAtMs: Long
)

enum class DraftRecoveryStatus { NONE, READY_TO_RESUME, REMOTE_CHANGED_CONFLICT }

object EditDraftEngine {

    fun shouldPersistDraft(
        fullPath: String,
        isProtected: Boolean,
        originalContent: String,
        editedContent: String
    ): Boolean = !isProtected && fullPath.isNotBlank() && originalContent != editedContent

    fun evaluateRecovery(
        draft: EditDraftRecord?,
        currentRemoteSize: Long,
        currentRemoteModified: String
    ): DraftRecoveryStatus {
        if (draft == null) return DraftRecoveryStatus.NONE
        if (draft.baseRemoteModified.isNotBlank() &&
            currentRemoteModified.isNotBlank() &&
            draft.baseRemoteModified != currentRemoteModified
        ) {
            return DraftRecoveryStatus.REMOTE_CHANGED_CONFLICT
        }
        if (draft.baseRemoteSize >= 0L &&
            currentRemoteSize >= 0L &&
            draft.baseRemoteSize != currentRemoteSize
        ) {
            return DraftRecoveryStatus.REMOTE_CHANGED_CONFLICT
        }
        return DraftRecoveryStatus.READY_TO_RESUME
    }

    fun draftStorageKey(scopeKey: String, normPath: String): String =
        "${scopeKey.trim().ifBlank { "legacy" }}::$normPath"

    fun buildVersionDownloadFileName(originalName: String, versionTimestamp: String): String {
        val safeTs = versionTimestamp
            .filter { it.isDigit() || it.isLetter() || it == '_' || it == '-' }
            .take(20)
            .ifBlank { "old" }
        val dot = originalName.lastIndexOf('.')
        return if (dot > 0) {
            "${originalName.substring(0, dot)}_v$safeTs.${originalName.substring(dot + 1)}"
        } else {
            "${originalName}_v$safeTs"
        }
    }
}
