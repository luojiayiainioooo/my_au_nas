package io.github.auconputer.app.data

data class StudyFileRef(
    val name: String,
    val fullPath: String,
    val size: Long,
    val modified: String,
    val isDir: Boolean
)

sealed class StudyViewEntry {
    data class PairedCard(
        val stem: String,
        val primary: StudyFileRef,
        val secondary: StudyFileRef
    ) : StudyViewEntry()

    data class SingleItem(val item: StudyFileRef) : StudyViewEntry()
}

object StudyPairCardEngine {
    fun isEligibleForPairing(dirPath: String, isProtected: Boolean, isTrash: Boolean): Boolean {
        val trimmedPath = dirPath.trim()
        return !isProtected &&
            !isTrash &&
            trimmedPath != "/.Trash" &&
            !trimmedPath.startsWith("/.Trash/")
    }

    fun buildStudyViewEntries(
        items: List<StudyFileRef>,
        dirPath: String,
        isProtected: Boolean,
        isTrash: Boolean
    ): List<StudyViewEntry> {
        if (!isEligibleForPairing(dirPath, isProtected, isTrash)) {
            return items.map { StudyViewEntry.SingleItem(it) }
        }

        val eligibleFiles = items.filter { isPairEligibleFile(it) }
        val filesByStem = eligibleFiles.groupBy { lowercaseStem(it.name) }

        val validPairStems = filesByStem.filter { (_, files) ->
            val pdfCount = files.count { isPdf(it.name) }
            val mdCount = files.count { isMd(it.name) }
            pdfCount == 1 && mdCount == 1
        }.keys

        val emittedPairStems = mutableSetOf<String>()
        val result = mutableListOf<StudyViewEntry>()

        for (item in items) {
            if (!isPairEligibleFile(item)) {
                result.add(StudyViewEntry.SingleItem(item))
                continue
            }

            val stemKey = lowercaseStem(item.name)

            if (stemKey !in validPairStems) {
                result.add(StudyViewEntry.SingleItem(item))
                continue
            }

            if (stemKey in emittedPairStems) {
                continue
            }

            val files = filesByStem.getValue(stemKey)
            val pdfFile = files.first { isPdf(it.name) }
            val mdFile = files.first { isMd(it.name) }

            result.add(
                StudyViewEntry.PairedCard(
                    stem = removeExtension(item.name),
                    primary = mdFile,
                    secondary = pdfFile
                )
            )
            emittedPairStems.add(stemKey)
        }

        return result
    }

    private fun isPairEligibleFile(file: StudyFileRef): Boolean {
        if (file.isDir) return false
        return when (extensionLower(file.name)) {
            "pdf", "md", "markdown" -> true
            else -> false
        }
    }

    private fun isPdf(name: String): Boolean = extensionLower(name) == "pdf"

    private fun isMd(name: String): Boolean {
        val extension = extensionLower(name)
        return extension == "md" || extension == "markdown"
    }

    private fun extensionLower(name: String): String {
        val lastDotIndex = name.lastIndexOf('.')
        return if (lastDotIndex >= 0 && lastDotIndex < name.length - 1) {
            name.substring(lastDotIndex + 1).lowercase()
        } else {
            ""
        }
    }

    private fun removeExtension(name: String): String {
        val lastDotIndex = name.lastIndexOf('.')
        return if (lastDotIndex >= 0) {
            name.substring(0, lastDotIndex)
        } else {
            name
        }
    }

    private fun lowercaseStem(name: String): String =
        removeExtension(name).lowercase()
}
