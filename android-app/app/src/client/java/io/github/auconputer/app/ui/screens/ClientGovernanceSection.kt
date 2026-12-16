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
import io.github.auconputer.app.data.SharedHttpPool
import io.github.auconputer.app.data.SmartEndpointResolver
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
    val hubPort = config.hubPort
    val hubToken = config.hubToken
    val scope = rememberCoroutineScope()
    val hasAnyHost = remember(config) {
        config.lanHost.isNotBlank() || config.directHost.isNotBlank() || config.tailscaleHost.isNotBlank()
    }

    suspend fun <T> callWithSmartHost(
        action: suspend (host: String) -> Result<T>
    ): Result<T> {
        // 确保所有信任主机（LAN / DirectV6 / Tailscale）与令牌均已同步至 SharedHttpPool
        if (hasAnyHost) {
            SharedHttpPool.configureEnterpriseSecurity(
                directHost = config.directHost,
                certSha256Pin = config.directTlsPinSha256,
                hubToken = config.hubToken,
                hmacSecret = config.hmacSecret,
                tlsPort = config.directTlsPort,
                useHttps = config.directUseHttps,
                extraTrustedHosts = listOf(config.lanHost, config.tailscaleHost)
            )
        }
        val firstEp = runCatching { SmartEndpointResolver.resolve(config, forceRefresh = false) }.getOrNull()
        val candidates = buildList {
            firstEp?.host?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            config.lanHost.trim().takeIf { it.isNotBlank() && it !in this }?.let { add(it) }
            config.directHost.trim().takeIf { it.isNotBlank() && it !in this }?.let { add(it) }
            config.tailscaleHost.trim().takeIf { it.isNotBlank() && it !in this }?.let { add(it) }
        }
        if (candidates.isEmpty()) {
            return Result.failure(IllegalStateException("请先在设置中配置服务器地址"))
        }
        var lastErr: Throwable? = null
        for ((idx, host) in candidates.withIndex()) {
            val res = action(host)
            if (res.isSuccess) return res
            val err = res.exceptionOrNull()
            lastErr = err
            // 鉴权失败或已触发 429 封禁直接返回，不盲目切换线路继续轰炸
            val msg = err?.message.orEmpty()
            if (msg.contains("401") || msg.contains("404") || msg.contains("429") || msg.contains("HMAC") || msg.contains("防爆破") || msg.contains("令牌") || msg.contains("Token")) {
                return res
            }
            if (idx == 0) {
                SmartEndpointResolver.invalidate()
            }
        }
        return Result.failure(lastErr ?: IllegalStateException("所有线路均无法连接到 Hub 服务端"))
    }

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
        if (!hasAnyHost) {
            Toast.makeText(context, "请先配置服务器地址", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    fun loadTrashPreview(days: Int) {
        trashLoading = true
        trashError = null
        scope.launch {
            callWithSmartHost { host -> hubClient.fetchTrashCleanupPreview(host, hubPort, hubToken, days) }
                .onSuccess {
                    trashPreview = it
                    trashAuto = it.autoCleanupEnabled
                    if (days <= 0) {
                        trashDays = it.policyRetentionDays
                    }
                }
                .onFailure { trashError = it.message ?: "加载失败" }
            trashLoading = false
        }
    }

    fun loadVersionUsage() {
        versionLoading = true
        versionError = null
        scope.launch {
            callWithSmartHost { host -> hubClient.fetchVersionUsage(host, hubPort, hubToken) }
                .onSuccess { versionUsage = it }
                .onFailure { versionError = it.message ?: "加载失败" }
            versionLoading = false
        }
    }

    fun loadSpaceAnalysis() {
        spaceLoading = true
        spaceError = null
        scope.launch {
            callWithSmartHost { host -> hubClient.fetchSpaceAnalysis(host, hubPort, hubToken) }
                .onSuccess { spaceReport = it }
                .onFailure { spaceError = it.message ?: "加载失败" }
            spaceLoading = false
        }
    }

    fun loadHealthHistory(days: Int) {
        healthLoading = true
        healthError = null
        scope.launch {
            callWithSmartHost { host -> hubClient.fetchHealthHistory(host, hubPort, hubToken, days) }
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
                    loadTrashPreview(0)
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
                val prevDays = trashDays
                trashDays = days
                trashLoading = true
                trashError = null
                scope.launch {
                    val saveRes = callWithSmartHost { host ->
                        hubClient.updateTrashPolicy(host, hubPort, hubToken, trashAuto, days)
                    }
                    if (saveRes.isFailure) {
                        trashDays = prevDays
                        trashError = saveRes.exceptionOrNull()?.message ?: "保存保留天数失败"
                        trashLoading = false
                    } else {
                        Toast.makeText(context, "已设置保留 ${days} 天", Toast.LENGTH_SHORT).show()
                        callWithSmartHost { host -> hubClient.fetchTrashCleanupPreview(host, hubPort, hubToken, days) }
                            .onSuccess {
                                trashPreview = it.copy(policyRetentionDays = days)
                                trashAuto = it.autoCleanupEnabled
                            }
                            .onFailure { trashError = it.message ?: "加载失败" }
                        trashLoading = false
                    }
                }
            },
            onToggleAuto = { auto ->
                val prevAuto = trashAuto
                trashAuto = auto
                trashError = null
                scope.launch {
                    callWithSmartHost { host -> hubClient.updateTrashPolicy(host, hubPort, hubToken, auto, trashDays) }
                        .onSuccess {
                            trashPreview = trashPreview?.copy(autoCleanupEnabled = auto, policyRetentionDays = trashDays)
                            Toast.makeText(context, if (auto) "已开启自动清理" else "已关闭自动清理", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            trashAuto = prevAuto
                            trashPreview = trashPreview?.copy(autoCleanupEnabled = prevAuto)
                            trashError = it.message ?: "更新失败"
                        }
                }
            },
            onRefreshPreview = { loadTrashPreview(trashDays) },
            onConfirmCleanup = { confirmDays ->
                scope.launch {
                    trashLoading = true
                    callWithSmartHost { host -> hubClient.executeTrashCleanup(host, hubPort, hubToken, confirmDays) }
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