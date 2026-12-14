package io.github.auconputer.app.ui.screens

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.auconputer.app.data.HealthHistoryResult
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SpaceAnalysisResult
import io.github.auconputer.app.data.TrashCleanupPreviewResult
import io.github.auconputer.app.data.VersionUsageResult
import io.github.auconputer.app.data.executeTrashCleanup
import io.github.auconputer.app.data.fetchHealthHistory
import io.github.auconputer.app.data.fetchSpaceAnalysis
import io.github.auconputer.app.data.fetchTrashCleanupPreview
import io.github.auconputer.app.data.fetchVersionUsage
import io.github.auconputer.app.data.updateTrashPolicy
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.LiquidPalette
import kotlinx.coroutines.launch

@Composable
fun ClientGovernanceSection() {
    val context = LocalContext.current
    val config by remember { ServerConfigStore(context).configFlow }.collectAsState(initial = ServerConfig())
    val hubClient = remember { HomeHubClient() }
    val activeHost = remember(config) {
        config.lanHost.ifBlank {
            config.directHost.ifBlank { config.tailscaleHost }
        }.trim()
    }
    val hubPort = config.hubPort
    val hubToken = config.hubToken
    val scope = rememberCoroutineScope()

    var showTrash by remember { mutableStateOf(false) }
    var trashLoading by remember { mutableStateOf(false) }
    var trashError by remember { mutableStateOf<String?>(null) }
    var trashPreview by remember { mutableStateOf<TrashCleanupPreviewResult?>(null) }
    var trashDays by remember { mutableStateOf(30) }
    var trashAuto by remember { mutableStateOf(false) }

    var showVersion by remember { mutableStateOf(false) }
    var versionLoading by remember { mutableStateOf(false) }
    var versionError by remember { mutableStateOf<String?>(null) }
    var versionUsage by remember { mutableStateOf<VersionUsageResult?>(null) }

    var showSpace by remember { mutableStateOf(false) }
    var spaceLoading by remember { mutableStateOf(false) }
    var spaceError by remember { mutableStateOf<String?>(null) }
    var spaceReport by remember { mutableStateOf<SpaceAnalysisResult?>(null) }

    var showHealth by remember { mutableStateOf(false) }
    var healthLoading by remember { mutableStateOf(false) }
    var healthError by remember { mutableStateOf<String?>(null) }
    var healthHistory by remember { mutableStateOf<HealthHistoryResult?>(null) }
    var healthDays by remember { mutableStateOf(30) }

    fun checkHost(): Boolean {
        if (activeHost.isBlank()) {
            Toast.makeText(context, "请先配置服务器地址", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    fun loadTrashPreview(days: Int) {
        trashLoading = true
        trashError = null
        scope.launch {
            hubClient.fetchTrashCleanupPreview(activeHost, hubPort, hubToken, days)
                .onSuccess { trashPreview = it }
                .onFailure { trashError = it.message ?: "加载失败" }
            trashLoading = false
        }
    }

    fun loadVersionUsage() {
        versionLoading = true
        versionError = null
        scope.launch {
            hubClient.fetchVersionUsage(activeHost, hubPort, hubToken)
                .onSuccess { versionUsage = it }
                .onFailure { versionError = it.message ?: "加载失败" }
            versionLoading = false
        }
    }

    fun loadSpaceAnalysis() {
        spaceLoading = true
        spaceError = null
        scope.launch {
            hubClient.fetchSpaceAnalysis(activeHost, hubPort, hubToken)
                .onSuccess { spaceReport = it }
                .onFailure { spaceError = it.message ?: "加载失败" }
            spaceLoading = false
        }
    }

    fun loadHealthHistory(days: Int) {
        healthLoading = true
        healthError = null
        scope.launch {
            hubClient.fetchHealthHistory(activeHost, hubPort, hubToken, days)
                .onSuccess { healthHistory = it }
                .onFailure { healthError = it.message ?: "加载失败" }
            healthLoading = false
        }
    }

    IosGroupedSection(
        title = "网盘治理与健康趋势",
        footer = "回收站清理需先预览确认；版本占用与空间分析均为只读展示，不自动删除文件。"
    ) {
        IosGroupedRow(
            title = "回收站过期清理",
            subtitle = "7/30/90 天预览与按需清理",
            icon = Icons.Rounded.DeleteSweep,
            onClick = {
                if (checkHost()) {
                    showTrash = true
                    loadTrashPreview(trashDays)
                }
            }
        )
        IosGroupedRow(
            title = "历史版本空间占用",
            subtitle = "查看版本库总占用与文件排行",
            icon = Icons.Rounded.History,
            onClick = {
                if (checkHost()) {
                    showVersion = true
                    loadVersionUsage()
                }
            }
        )
        IosGroupedRow(
            title = "空间分析与整理",
            subtitle = "大文件、重复候选与空目录（只读）",
            icon = Icons.Rounded.Storage,
            onClick = {
                if (checkHost()) {
                    showSpace = true
                    loadSpaceAnalysis()
                }
            }
        )
        IosGroupedRow(
            title = "设备健康趋势",
            subtitle = "7/30/90 天容量与温度历史提醒",
            icon = Icons.Rounded.MonitorHeart,
            onClick = {
                if (checkHost()) {
                    showHealth = true
                    loadHealthHistory(healthDays)
                }
            }
        )
    }

    if (showTrash) {
        TrashCleanupPolicyDialog(
            loading = trashLoading,
            error = trashError,
            preview = trashPreview,
            selectedDays = trashDays,
            onDismiss = { showTrash = false },
            onSelectDays = { days ->
                trashDays = days
                loadTrashPreview(days)
            },
            onToggleAuto = { auto ->
                trashAuto = auto
                scope.launch {
                    hubClient.updateTrashPolicy(activeHost, hubPort, hubToken, auto, trashDays)
                        .onSuccess {
                            trashPreview = trashPreview?.copy(autoCleanupEnabled = auto)
                            Toast.makeText(context, if (auto) "已开启自动清理" else "已关闭自动清理", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { trashError = it.message ?: "更新失败" }
                }
            },
            onRefreshPreview = { loadTrashPreview(trashDays) },
            onConfirmCleanup = { confirmDays ->
                scope.launch {
                    trashLoading = true
                    hubClient.executeTrashCleanup(activeHost, hubPort, hubToken, confirmDays)
                        .onFailure {
                            trashError = it.message ?: "清理失败"
                            trashLoading = false
                        }
                        .onSuccess { (deletedCount, freedBytes) ->
                            val mb = String.format(java.util.Locale.US, "%.1f MB", freedBytes / (1024.0 * 1024.0))
                            Toast.makeText(context, "已清理 $deletedCount 项，释放 $mb", Toast.LENGTH_SHORT).show()
                            loadTrashPreview(confirmDays)
                        }
                }
            }
        )
    }

    if (showVersion) {
        VersionUsageDialog(
            loading = versionLoading,
            error = versionError,
            usage = versionUsage,
            onDismiss = { showVersion = false },
            onRefresh = { loadVersionUsage() }
        )
    }

    if (showSpace) {
        SpaceAnalyzerDialog(
            loading = spaceLoading,
            error = spaceError,
            report = spaceReport,
            onDismiss = { showSpace = false },
            onRefresh = { loadSpaceAnalysis() }
        )
    }

    if (showHealth) {
        HealthTrendDialog(
            loading = healthLoading,
            error = healthError,
            selectedDays = healthDays,
            history = healthHistory,
            onSelectDays = { days ->
                healthDays = days
                loadHealthHistory(days)
            },
            onDismiss = { showHealth = false },
            onRefresh = { loadHealthHistory(healthDays) }
        )
    }
}