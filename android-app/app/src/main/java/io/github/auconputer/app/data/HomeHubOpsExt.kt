package io.github.auconputer.app.data

import org.json.JSONObject

data class TrashCleanupCandidate(
    val trashName: String,
    val originalName: String,
    val deletedAtMs: Long,
    val size: Long,
)

data class TrashCleanupPreviewResult(
    val retentionDays: Int,
    val autoCleanupEnabled: Boolean,
    val eligibleCount: Int,
    val eligibleBytes: Long,
    val skippedCount: Int,
    val items: List<TrashCleanupCandidate>,
    val policyRetentionDays: Int = retentionDays,
)

data class VersionUsageFileItem(
    val relPath: String,
    val versionCount: Int,
    val totalBytes: Long,
)

data class VersionUsageResult(
    val totalBytes: Long,
    val totalVersions: Int,
    val trackedFiles: Int,
    val budgetBytes: Long,
    val hardCapBytes: Long,
    val topFiles: List<VersionUsageFileItem>,
)

data class SpaceLargeFileItem(
    val relPath: String,
    val size: Long,
    val modifiedMs: Long,
)

data class SpaceDuplicateGroupItem(
    val sha256: String,
    val size: Long,
    val paths: List<String>,
    val reclaimableBytes: Long,
)

data class SpaceAnalysisResult(
    val scannedFiles: Int,
    val scannedBytes: Long,
    val truncated: Boolean,
    val largestFiles: List<SpaceLargeFileItem>,
    val duplicateGroups: List<SpaceDuplicateGroupItem>,
    val emptyDirs: List<String>,
)

data class HealthSamplePoint(
    val tsMs: Long,
    val freeBytes: Long,
    val totalBytes: Long,
    val tempC: Float,
    val batteryPct: Int,
)

data class HealthAlertItem(
    val code: String,
    val level: String,
    val message: String,
    val tsMs: Long,
)

data class HealthHistoryResult(
    val days: Int,
    val sampleCount: Int,
    val samples: List<HealthSamplePoint>,
    val gapCount: Int,
    val alerts: List<HealthAlertItem>,
    val latest: HealthSamplePoint?,
)

private fun JSONObject.countOf(name: String): Int {
    val array = optJSONArray(name)
    if (array != null) return array.length()
    val obj = optJSONObject(name)
    if (obj != null) return obj.length()
    return optInt(name, 0)
}

private fun JSONObject.toTrashCleanupCandidate(): TrashCleanupCandidate =
    TrashCleanupCandidate(
        trashName = optString("trash_name", ""),
        originalName = optString("original_name", ""),
        deletedAtMs = optLong("deleted_at_ms", 0L),
        size = optLong("size", 0L),
    )

private fun JSONObject.toVersionUsageFileItem(): VersionUsageFileItem =
    VersionUsageFileItem(
        relPath = optString("rel_path", ""),
        versionCount = optInt("version_count", 0),
        totalBytes = optLong("bytes", 0L),
    )

private fun JSONObject.toSpaceLargeFileItem(): SpaceLargeFileItem =
    SpaceLargeFileItem(
        relPath = optString("rel_path", ""),
        size = optLong("size", 0L),
        modifiedMs = optLong("modified_ms", 0L),
    )

private fun JSONObject.toSpaceDuplicateGroupItem(): SpaceDuplicateGroupItem {
    val pathsArray = optJSONArray("paths")
    val paths = mutableListOf<String>()
    if (pathsArray != null) {
        for (i in 0 until pathsArray.length()) {
            paths.add(pathsArray.optString(i, ""))
        }
    }
    return SpaceDuplicateGroupItem(
        sha256 = optString("sha256", ""),
        size = optLong("size", 0L),
        paths = paths,
        reclaimableBytes = optLong("reclaimable_bytes", 0L),
    )
}

private fun JSONObject.toHealthSamplePoint(): HealthSamplePoint =
    HealthSamplePoint(
        tsMs = optLong("ts_ms", 0L),
        freeBytes = optLong("free_bytes", 0L),
        totalBytes = optLong("total_bytes", 0L),
        tempC = optDouble("temp_c", 0.0).toFloat(),
        batteryPct = optInt("battery_pct", 0),
    )

private fun JSONObject.toHealthAlertItem(): HealthAlertItem =
    HealthAlertItem(
        code = optString("code", ""),
        level = optString("level", ""),
        message = optString("message", ""),
        tsMs = optLong("ts_ms", 0L),
    )

suspend fun HomeHubClient.fetchTrashCleanupPreview(
    host: String,
    port: Int,
    token: String,
    retentionDays: Int,
): Result<TrashCleanupPreviewResult> =
    try {
        val meta = requestJson(
            http = HomeHubClient.opsHttp,
            host = host,
            port = port,
            path = "/api/nas/trash/meta",
            token = token,
        )
        val policyObj = meta.optJSONObject("policy")
        val autoCleanupEnabled = policyObj?.optBoolean("auto_cleanup_enabled", false) ?: false
        val policyRetentionDays = policyObj?.optInt("retention_days", if (retentionDays > 0) retentionDays else 30)
            ?.takeIf { it > 0 } ?: if (retentionDays > 0) retentionDays else 30
        val effectiveDays = if (retentionDays > 0) retentionDays else policyRetentionDays

        val preview = requestJson(
            http = HomeHubClient.opsHttp,
            host = host,
            port = port,
            path = "/api/nas/trash/cleanup_preview?retention_days=$effectiveDays",
            token = token,
        )

        val totalRecords = meta.countOf("records")
        val eligibleCount = preview.optInt("eligible_count", 0)
        val eligibleBytes = preview.optLong("eligible_bytes", 0L)
        val skippedCount = (totalRecords - eligibleCount).coerceAtLeast(0)

        val items = mutableListOf<TrashCleanupCandidate>()
        val itemsArray = preview.optJSONArray("items")
        if (itemsArray != null) {
            for (i in 0 until itemsArray.length()) {
                val item = itemsArray.optJSONObject(i)
                if (item != null) items.add(item.toTrashCleanupCandidate())
            }
        }

        Result.success(
            TrashCleanupPreviewResult(
                retentionDays = preview.optInt("retention_days", effectiveDays),
                autoCleanupEnabled = autoCleanupEnabled,
                eligibleCount = eligibleCount,
                eligibleBytes = eligibleBytes,
                skippedCount = skippedCount,
                items = items,
                policyRetentionDays = policyRetentionDays,
            )
        )
    } catch (t: Throwable) {
        Result.failure(t)
    }

suspend fun HomeHubClient.updateTrashPolicy(
    host: String,
    port: Int,
    token: String,
    autoCleanupEnabled: Boolean,
    retentionDays: Int,
): Result<Boolean> =
    try {
        requestJson(
            http = HomeHubClient.opsHttp,
            host = host,
            port = port,
            path = "/api/nas/trash/policy",
            token = token,
            postBody = JSONObject()
                .put("enabled", autoCleanupEnabled)
                .put("retention_days", retentionDays),
        )
        Result.success(true)
    } catch (t: Throwable) {
        Result.failure(t)
    }

suspend fun HomeHubClient.executeTrashCleanup(
    host: String,
    port: Int,
    token: String,
    retentionDays: Int,
): Result<Pair<Int, Long>> =
    try {
        val response = requestJson(
            http = HomeHubClient.opsHttp,
            host = host,
            port = port,
            path = "/api/nas/trash/cleanup_execute",
            token = token,
            postBody = JSONObject().put("retention_days", retentionDays),
        )
        Result.success(
            response.optInt("deleted_count", 0) to response.optLong("freed_bytes", 0L)
        )
    } catch (t: Throwable) {
        Result.failure(t)
    }

suspend fun HomeHubClient.fetchVersionUsage(
    host: String,
    port: Int,
    token: String,
): Result<VersionUsageResult> =
    try {
        val response = requestJson(
            http = HomeHubClient.opsHttp,
            host = host,
            port = port,
            path = "/api/nas/versions/usage",
            token = token,
        )

        val files = mutableListOf<VersionUsageFileItem>()
        val filesArray = response.optJSONArray("files")
        if (filesArray != null) {
            for (i in 0 until filesArray.length()) {
                val file = filesArray.optJSONObject(i)
                if (file != null) files.add(file.toVersionUsageFileItem())
            }
        }

        Result.success(
            VersionUsageResult(
                totalBytes = response.optLong("total_bytes", 0L),
                totalVersions = response.optInt("total_versions", 0),
                trackedFiles = files.size,
                budgetBytes = response.optLong("budget_bytes", 0L),
                hardCapBytes = 2L * 1024 * 1024 * 1024,
                topFiles = files,
            )
        )
    } catch (t: Throwable) {
        Result.failure(t)
    }

suspend fun HomeHubClient.fetchSpaceAnalysis(
    host: String,
    port: Int,
    token: String,
): Result<SpaceAnalysisResult> =
    try {
        val response = requestJson(
            http = HomeHubClient.opsHttp,
            host = host,
            port = port,
            path = "/api/nas/space/analyze",
            token = token,
        )
        val report = response.optJSONObject("report") ?: JSONObject()

        val largestFiles = mutableListOf<SpaceLargeFileItem>()
        val largestFilesArray = report.optJSONArray("largest_files")
        if (largestFilesArray != null) {
            for (i in 0 until largestFilesArray.length()) {
                val file = largestFilesArray.optJSONObject(i)
                if (file != null) largestFiles.add(file.toSpaceLargeFileItem())
            }
        }

        val duplicateGroups = mutableListOf<SpaceDuplicateGroupItem>()
        val duplicateGroupsArray = report.optJSONArray("duplicate_groups")
        if (duplicateGroupsArray != null) {
            for (i in 0 until duplicateGroupsArray.length()) {
                val group = duplicateGroupsArray.optJSONObject(i)
                if (group != null) duplicateGroups.add(group.toSpaceDuplicateGroupItem())
            }
        }

        val emptyDirs = mutableListOf<String>()
        val emptyDirsArray = report.optJSONArray("empty_dirs")
        if (emptyDirsArray != null) {
            for (i in 0 until emptyDirsArray.length()) {
                emptyDirs.add(emptyDirsArray.optString(i, ""))
            }
        }

        Result.success(
            SpaceAnalysisResult(
                scannedFiles = report.optInt("scanned_files", 0),
                scannedBytes = report.optLong("scanned_bytes", 0L),
                truncated = report.optBoolean("truncated", false),
                largestFiles = largestFiles,
                duplicateGroups = duplicateGroups,
                emptyDirs = emptyDirs,
            )
        )
    } catch (t: Throwable) {
        Result.failure(t)
    }

suspend fun HomeHubClient.fetchHealthHistory(
    host: String,
    port: Int,
    token: String,
    days: Int = 7,
): Result<HealthHistoryResult> =
    try {
        val response = requestJson(
            http = HomeHubClient.statusHttp,
            host = host,
            port = port,
            path = "/api/hub/health/history?days=$days",
            token = token,
        )
        val history = response.optJSONObject("history") ?: JSONObject()

        val samples = mutableListOf<HealthSamplePoint>()
        val samplesArray = history.optJSONArray("samples")
        if (samplesArray != null) {
            for (i in 0 until samplesArray.length()) {
                val sample = samplesArray.optJSONObject(i)
                if (sample != null) samples.add(sample.toHealthSamplePoint())
            }
        }

        val alerts = mutableListOf<HealthAlertItem>()
        val alertsArray = history.optJSONArray("alerts")
        if (alertsArray != null) {
            for (i in 0 until alertsArray.length()) {
                val alert = alertsArray.optJSONObject(i)
                if (alert != null) alerts.add(alert.toHealthAlertItem())
            }
        }

        Result.success(
            HealthHistoryResult(
                days = history.optInt("days", days),
                sampleCount = history.optInt("sample_count", samples.size),
                samples = samples,
                gapCount = history.countOf("gaps"),
                alerts = alerts,
                latest = history.optJSONObject("latest")?.toHealthSamplePoint(),
            )
        )
    } catch (t: Throwable) {
        Result.failure(t)
    }
