package io.github.auconputer.app.data

data class DirViewPreference(
    val sortModeName: String? = null,
    val viewModeName: String? = null,
    val updatedAtMs: Long = 0L
)

enum class FavoriteProbeFailureKind {
    NETWORK_UNAVAILABLE,
    NOT_FOUND,
    OTHER
}

object DirPreferenceEngine {
    fun isEligibleDirectory(
        normPath: String,
        isProtected: Boolean,
        isTrash: Boolean,
        isSearchOrFilterActive: Boolean
    ): Boolean {
        return !isProtected &&
            !isTrash &&
            !isSearchOrFilterActive &&
            normPath.isNotBlank() &&
            normPath != "/.Trash" &&
            !normPath.startsWith("/.Trash/")
    }

    fun resolveSortMode(
        saved: DirViewPreference?,
        defaultSortModeName: String = "NAME_ASC"
    ): String {
        return saved?.sortModeName?.takeIf { it.isNotBlank() } ?: defaultSortModeName
    }

    fun resolveViewMode(
        saved: DirViewPreference?,
        enteredDirectory: Boolean,
        imageCount: Int,
        fileCount: Int,
        defaultViewModeName: String = "LIST"
    ): String {
        val savedViewModeName = saved?.viewModeName
        if (savedViewModeName != null && savedViewModeName.isNotBlank()) {
            return savedViewModeName
        }

        if (enteredDirectory && fileCount >= 3 && imageCount * 10 >= fileCount * 7) {
            return "TIMELINE"
        }

        return defaultViewModeName
    }
}

object FavoriteOrderingAndProbeEngine {
    fun <T> sortPinnedFirst(items: List<T>, isPinned: (T) -> Boolean): List<T> {
        val pinned = items.filter(isPinned)
        val nonPinned = items.filterNot(isPinned)
        return pinned + nonPinned
    }

    fun classifyOpenFailure(errorMessage: String?): FavoriteProbeFailureKind {
        val msg = errorMessage.orEmpty().lowercase()

        val networkKeywords = listOf(
            "timeout",
            "timed out",
            "connect",
            "unreachable",
            "unknownhost",
            "econnrefused",
            "socket",
            "network",
            "暂时无法连接",
            "ssl",
            "eof",
            "reset",
            "502",
            "503",
            "504"
        )
        if (networkKeywords.any { msg.contains(it) }) {
            return FavoriteProbeFailureKind.NETWORK_UNAVAILABLE
        }

        val notFoundKeywords = listOf(
            "object not found",
            "not found",
            "404",
            "no such file",
            "不存在",
            "已删除",
            "path not found"
        )
        if (notFoundKeywords.any { msg.contains(it) }) {
            return FavoriteProbeFailureKind.NOT_FOUND
        }

        return FavoriteProbeFailureKind.OTHER
    }

    fun userMessageForFailure(kind: FavoriteProbeFailureKind): String {
        return when (kind) {
            FavoriteProbeFailureKind.NETWORK_UNAVAILABLE -> "暂时无法连接"
            FavoriteProbeFailureKind.NOT_FOUND -> "源文件不存在，可重新定位或移除记录"
            FavoriteProbeFailureKind.OTHER -> "暂时无法打开该收藏项"
        }
    }
}
