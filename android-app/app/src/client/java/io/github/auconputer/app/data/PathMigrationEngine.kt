package io.github.auconputer.app.data

data class PathMoveRecord(val oldPath: String, val newPath: String, val isDir: Boolean)

object PathMigrationEngine {

    fun normalize(path: String): String {
        var p = path.trim()
        if (!p.startsWith("/")) p = "/$p"
        while (p.contains("//")) p = p.replace("//", "/")
        if (p.length > 1) p = p.trimEnd('/')
        return if (p.isEmpty()) "/" else p
    }

    fun remapPath(existingPath: String, move: PathMoveRecord): String? {
        val cur = normalize(existingPath)
        val oldP = normalize(move.oldPath)
        val newP = normalize(move.newPath)

        if (cur == oldP) return newP

        if (move.isDir) {
            if (oldP == "/") return null
            if (!cur.startsWith("$oldP/")) return null
            val suffix = cur.substring(oldP.length)
            return if (newP == "/") suffix else "$newP$suffix"
        }

        return null
    }

    fun remapKeyMap(
        map: Map<String, String>,
        move: PathMoveRecord,
        isTargetProtected: (String) -> Boolean
    ): Map<String, String> {
        val result = LinkedHashMap<String, String>(map.size)
        for ((k, v) in map) {
            val mapped = remapPath(k, move)
            if (mapped == null) {
                result[k] = v
                continue
            }
            if (isTargetProtected(mapped)) continue
            result[mapped] = v
        }
        return result
    }

    fun isAffected(existingPath: String, move: PathMoveRecord): Boolean {
        return remapPath(existingPath, move) != null
    }
}
