package io.github.auconputer.app.data

data class PdfBookmarkEntry(
    val pageIndex: Int,
    val note: String = "",
    val savedVersionFingerprint: String = "",
    val updatedAtMs: Long = 0L
)

data class PdfBookmarkStatus(
    val entry: PdfBookmarkEntry,
    val isOutOfBounds: Boolean,
    val isVersionChanged: Boolean,
    val displayLabel: String
)

object PdfBookmarkEngine {

    fun normalizeNote(raw: String): String {
        return raw.replace('\n', ' ').replace('\r', ' ').trim().take(80)
    }

    fun formatBookmarkLabel(entry: PdfBookmarkEntry): String {
        val pageNum = entry.pageIndex + 1
        val clean = normalizeNote(entry.note)
        return if (clean.isEmpty()) {
            "第 ${pageNum} 页"
        } else {
            "第 ${pageNum} 页 · $clean"
        }
    }

    fun buildVersionFingerprint(remoteSize: Long, remoteModified: String, pageCount: Int): String {
        return "${remoteSize.coerceAtLeast(0L)}|${remoteModified.trim()}|${pageCount.coerceAtLeast(0)}"
    }

    fun evaluate(
        entry: PdfBookmarkEntry,
        currentVersionFingerprint: String,
        currentPageCount: Int
    ): PdfBookmarkStatus {
        val isOutOfBounds = currentPageCount <= 0 || entry.pageIndex < 0 || entry.pageIndex >= currentPageCount
        val isVersionChanged = entry.savedVersionFingerprint.isNotBlank() &&
                currentVersionFingerprint.isNotBlank() &&
                entry.savedVersionFingerprint != currentVersionFingerprint
        return PdfBookmarkStatus(
            entry = entry,
            isOutOfBounds = isOutOfBounds,
            isVersionChanged = isVersionChanged,
            displayLabel = formatBookmarkLabel(entry)
        )
    }

    fun hasAnyVersionMismatch(
        entries: List<PdfBookmarkEntry>,
        currentVersionFingerprint: String,
        currentPageCount: Int
    ): Boolean {
        return entries.any { entry ->
            val status = evaluate(entry, currentVersionFingerprint, currentPageCount)
            status.isVersionChanged || status.isOutOfBounds
        }
    }

    fun upsertBookmark(
        entries: List<PdfBookmarkEntry>,
        pageIndex: Int,
        note: String,
        versionFingerprint: String,
        nowMs: Long
    ): List<PdfBookmarkEntry> {
        if (pageIndex < 0) return entries
        val normalized = normalizeNote(note)
        val newEntry = PdfBookmarkEntry(
            pageIndex = pageIndex,
            note = normalized,
            savedVersionFingerprint = versionFingerprint,
            updatedAtMs = nowMs
        )
        val filtered = entries.filter { it.pageIndex != pageIndex }
        return (filtered + newEntry).sortedBy { it.pageIndex }
    }

    fun toggleBookmark(
        entries: List<PdfBookmarkEntry>,
        pageIndex: Int,
        versionFingerprint: String,
        nowMs: Long
    ): Pair<List<PdfBookmarkEntry>, Boolean> {
        val exists = entries.any { it.pageIndex == pageIndex }
        if (exists) {
            val updated = entries.filter { it.pageIndex != pageIndex }.sortedBy { it.pageIndex }
            return Pair(updated, false)
        }
        val added = PdfBookmarkEntry(
            pageIndex = pageIndex,
            note = "",
            savedVersionFingerprint = versionFingerprint,
            updatedAtMs = nowMs
        )
        val updated = (entries + added).sortedBy { it.pageIndex }
        return Pair(updated, true)
    }

    fun updateNote(
        entries: List<PdfBookmarkEntry>,
        pageIndex: Int,
        newNote: String,
        versionFingerprint: String,
        nowMs: Long
    ): List<PdfBookmarkEntry> {
        val normalized = normalizeNote(newNote)
        val existing = entries.firstOrNull { it.pageIndex == pageIndex }
        val updatedEntry = if (existing != null) {
            existing.copy(
                note = normalized,
                savedVersionFingerprint = if (existing.savedVersionFingerprint.isNotBlank()) {
                    existing.savedVersionFingerprint
                } else {
                    versionFingerprint
                },
                updatedAtMs = nowMs
            )
        } else {
            PdfBookmarkEntry(
                pageIndex = pageIndex,
                note = normalized,
                savedVersionFingerprint = versionFingerprint,
                updatedAtMs = nowMs
            )
        }
        val filtered = entries.filter { it.pageIndex != pageIndex }
        return (filtered + updatedEntry).sortedBy { it.pageIndex }
    }

    fun upgradeLegacyPages(pages: Collection<Int>): List<PdfBookmarkEntry> {
        return pages.filter { it >= 0 }
            .distinct()
            .sorted()
            .map { PdfBookmarkEntry(pageIndex = it) }
    }
}
