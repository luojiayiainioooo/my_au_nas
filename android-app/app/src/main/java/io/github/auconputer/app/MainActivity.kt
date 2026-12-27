package io.github.auconputer.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.SmartEndpointResolver
import io.github.auconputer.app.data.ThemeAppearanceConfig
import io.github.auconputer.app.data.ThemeAppearanceStore
import io.github.auconputer.app.edition.EditionRuntime
import io.github.auconputer.app.ui.PiPController
import io.github.auconputer.app.ui.glass.AppleCardRadius
import io.github.auconputer.app.ui.glass.AuroraMeshBackground
import io.github.auconputer.app.ui.glass.DockTabItem
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidGlassCard
import io.github.auconputer.app.ui.glass.LiquidGlassDock
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.MyAuConputerTheme
import io.github.auconputer.app.ui.glass.iosBouncySpring
import io.github.auconputer.app.ui.glass.lerpFloat
import io.github.auconputer.app.ui.glass.predictiveBackGraphicsLayer
import io.github.auconputer.app.ui.screens.DashboardScreen
import io.github.auconputer.app.ui.screens.ThemeStudioDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

data class PendingIncomingShare(
    val cachedFiles: List<Pair<String, String>>,
    val presetTargetDir: String = "/Inbox",
    val id: String = UUID.randomUUID().toString()
)

data class PendingAiEventModal(
    val id: String,
    val title: String,
    val body: String,
    val isApproval: Boolean
)

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_EXTERNAL_UPLOAD = "io.github.auconputer.action.UPLOAD"
        const val EXTRA_TARGET_DIR = "target_dir"
        const val EXTRA_OPEN_TAB = "open_tab"
        const val EXTRA_AI_EVENT_ID = "extra_ai_event_id"
        const val EXTRA_AI_EVENT_TITLE = "extra_ai_event_title"
        const val EXTRA_AI_EVENT_BODY = "extra_ai_event_body"
        const val EXTRA_AI_EVENT_IS_APPROVAL = "extra_ai_event_is_approval"
    }

    private val incomingShareQueue = MutableStateFlow<List<PendingIncomingShare>>(emptyList())
    private val requestedTabFlow = MutableStateFlow<Int?>(null)
    private val pendingAiEventFlow = MutableStateFlow<PendingAiEventModal?>(null)

    private val permissionHistory by lazy { getSharedPreferences("permission_education", MODE_PRIVATE) }
    private var requestingPermissions by mutableStateOf(false)

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        requestingPermissions = false
        // 仅在系统确认授予连接权限后补启独立桥接；拒绝蓝牙不影响其他页面。
        if (BuildConfig.IS_HUB_EDITION && grants[Manifest.permission.BLUETOOTH_CONNECT] == true) {
            EditionRuntime.getBleController(applicationContext)?.start()
        }
        if (!BuildConfig.IS_HUB_EDITION &&
            (grants[Manifest.permission.POST_NOTIFICATIONS] == true || hasNotificationPermission())
        ) {
            lifecycleScope.launch {
                val cfg = ServerConfigStore(applicationContext).getCurrent()
                if (cfg.aiPushEnabled && cfg.isConfigured) {
                    EditionRuntime.syncAiPushService(applicationContext, true)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val configStore = ServerConfigStore(applicationContext)
        val themeStore = ThemeAppearanceStore(applicationContext)
        // 支持一次性本地预配文件（不进 Git 源码，加载完自动清除）
        lifecycleScope.launch {
            val preFile = File(getExternalFilesDir(null), "preconfig.json")
            if (preFile.exists()) {
                runCatching {
                    val imported = ServerConfig.fromJsonString(preFile.readText(Charsets.UTF_8))
                    configStore.save(imported)
                    preFile.delete()
                }
            }
        }

        SmartEndpointResolver.registerNetworkWatcher(applicationContext)
        if (!BuildConfig.IS_HUB_EDITION) {
            lifecycleScope.launch(Dispatchers.IO) {
                EditionRuntime.loadTransfers(applicationContext)
            }
            handleIncomingShareIntent(intent)
            handleAiEventIntent(intent)
            EditionRuntime.triggerAutoPhotoBackupIfEnabled(applicationContext)
        }
        handleRequestedTabIntent(intent)

        setContent {
            val appearance by themeStore.appearanceFlow.collectAsState(initial = ThemeAppearanceConfig(hasPickedInitialSkin = true))
            val appearanceLoaded by themeStore.appearanceFlow.collectAsState(initial = null)
            var dismissedWelcomeSkin by remember { androidx.compose.runtime.mutableStateOf(false) }

            MyAuConputerTheme(appearance = appearance) {
                // 说明只覆盖本次缺失的权限。记住的是「已解释」，绝不把它当成授权状态。
                val missing = remember { missingRuntimePermissions() }
                var explain by remember {
                    mutableStateOf(missing.isNotEmpty() && !permissionHistory.getBoolean("explained_v1", false))
                }
                val configLoaded by configStore.configFlow.collectAsState(initial = null)
                val config = configLoaded ?: ServerConfig()
                val pendingShareQueue by incomingShareQueue.collectAsState()
                val pendingShare = pendingShareQueue.firstOrNull()
                val reqTab by requestedTabFlow.collectAsState()
                val aiEventModal by pendingAiEventFlow.collectAsState()
                val pageCount = if (BuildConfig.IS_HUB_EDITION) 2 else 3
                val maxTabIdx = pageCount - 1
                val pagerState = rememberPagerState(initialPage = 0, pageCount = { pageCount })
                var pagerWidthPx by remember { mutableFloatStateOf(0f) }
                var dockHeightPx by remember { mutableIntStateOf(0) }
                var filesConsumesBack by remember { mutableStateOf(false) }
                val isInPipMode by PiPController.isInPipMode.collectAsState()

                var hubClockMode by remember { mutableStateOf(BuildConfig.IS_HUB_EDITION) }
                LaunchedEffect(Unit) {
                    if (BuildConfig.IS_HUB_EDITION) {
                        hubClockMode = EditionRuntime.shouldDefaultLaunchClock(applicationContext)
                    }
                }
                var tunnelRefreshTick by remember { mutableIntStateOf(0) }
                val scope = rememberCoroutineScope()

                val dockDragChannel = remember { Channel<Float>(Channel.UNLIMITED) }
                LaunchedEffect(pagerState) {
                    for (deltaPages in dockDragChannel) {
                        if (pagerWidthPx > 0f) {
                            pagerState.scroll(MutatePriority.UserInput) {
                                var total = deltaPages
                                while (true) {
                                    val more = dockDragChannel.tryReceive().getOrNull() ?: break
                                    total += more
                                }
                                scrollBy(total * pagerWidthPx)
                            }
                        }
                    }
                }

                val navigateToTab: (Int) -> Unit = { target ->
                    val safeTarget = target.coerceIn(0, maxTabIdx)
                    scope.launch {
                        pagerState.animateScrollToPage(safeTarget, animationSpec = iosBouncySpring())
                    }
                }

                LaunchedEffect(reqTab) {
                    reqTab?.let { target ->
                        pagerState.animateScrollToPage(target.coerceIn(0, maxTabIdx), animationSpec = iosBouncySpring())
                        requestedTabFlow.value = null
                    }
                }

                // 客户端打开时，若处于户外非家庭 Wi-Fi，自动尝试拉起 Tailscale 隧道
                androidx.compose.runtime.LaunchedEffect(config.lanHost, config.tailscaleHost, config.autoTailscaleOnOutdoor) {
                    if (!BuildConfig.IS_HUB_EDITION) {
                        EditionRuntime.getTailscaleController()?.checkAndEnsureTunnel(applicationContext, config, forceBroadcast = false)
                        if (config.tailscaleBackgroundGuard) {
                            EditionRuntime.getTailscaleController()?.syncBackgroundGuard(applicationContext, true)
                        }
                    }
                }

                // 客户端 AI 助手系统通知常驻服务按开关与配置自动拉起/停止（等待 DataStore 加载完成再同步，避免与 onResume 竞态触发 FGS 异常）
                androidx.compose.runtime.LaunchedEffect(
                    configLoaded?.aiPushEnabled,
                    configLoaded?.lanHost,
                    configLoaded?.directHost,
                    configLoaded?.tailscaleHost
                ) {
                    val loadedCfg = configLoaded ?: return@LaunchedEffect
                    if (!BuildConfig.IS_HUB_EDITION) {
                        val shouldRun = loadedCfg.aiPushEnabled && loadedCfg.isConfigured && hasNotificationPermission()
                        EditionRuntime.syncAiPushService(applicationContext, shouldRun)
                    }
                }

                // 客户端配置加载或账号/主机变更时，联动同步逻辑账号 scope 至 传输持久化队列
                LaunchedEffect(
                    configLoaded?.lanHost,
                    configLoaded?.directHost,
                    configLoaded?.tailscaleHost,
                    configLoaded?.nasPort,
                    configLoaded?.nasUsername
                ) {
                    val loadedCfg = configLoaded ?: return@LaunchedEffect
                    if (!BuildConfig.IS_HUB_EDITION) {
                        val scopeKey = computeAccountScopeKey(loadedCfg)
                        withContext(Dispatchers.IO) {
                            EditionRuntime.syncTransferAccount(applicationContext, scopeKey)
                        }
                    }
                }

                val tabs = remember {
                    if (BuildConfig.IS_HUB_EDITION) {
                        listOf(
                            DockTabItem("中枢", Icons.Rounded.Router),
                            DockTabItem("配置", Icons.Rounded.Settings)
                        )
                    } else {
                        listOf(
                            DockTabItem("终端", Icons.Rounded.Home),
                            DockTabItem("网盘", Icons.Rounded.Folder),
                            DockTabItem("设置", Icons.Rounded.Settings)
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (BuildConfig.IS_HUB_EDITION && hubClockMode) {
                        val clockBackProgress = remember { Animatable(0f) }
                        var clockBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
                        PredictiveBackHandler(enabled = true) { progressFlow ->
                            try {
                                progressFlow.collect { event ->
                                    clockBackEdge = event.swipeEdge
                                    clockBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
                                }
                                hubClockMode = false
                                scope.launch {
                                    pagerState.scrollToPage(0)
                                    clockBackProgress.snapTo(0f)
                                }
                            } catch (e: CancellationException) {
                                scope.launch {
                                    clockBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .predictiveBackGraphicsLayer(
                                    progress = clockBackProgress.value,
                                    swipeEdge = clockBackEdge,
                                    maxCornerDp = 24f
                                )
                        ) {
                            EditionRuntime.RenderHubClockScreen(
                                config = config,
                                onOpenDashboard = {
                                    hubClockMode = false
                                    scope.launch { pagerState.scrollToPage(0) }
                                }
                            )
                        }
                    } else {
                        val mainBackProgress = remember { Animatable(0f) }
                        var mainBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
                    val onFilesTab = !BuildConfig.IS_HUB_EDITION && pagerState.currentPage == 1
                    val shouldMainHandleBack = pagerState.currentPage != 0 && !(onFilesTab && filesConsumesBack)

                        PredictiveBackHandler(enabled = shouldMainHandleBack) { progressFlow ->
                            try {
                                progressFlow.collect { event ->
                                    mainBackEdge = event.swipeEdge
                                    mainBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
                                }
                                scope.launch {
                                    launch {
                                        mainBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
                                    }
                                    pagerState.animateScrollToPage(0, animationSpec = iosBouncySpring())
                                }
                            } catch (e: CancellationException) {
                                scope.launch {
                                    mainBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
                                }
                            }
                        }

                        AuroraMeshBackground()

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                        ) {
                            if (!BuildConfig.IS_HUB_EDITION) {
                                EditionRuntime.RenderClientOutdoorBanner(
                                    config = config,
                                    onTunnelReady = { tunnelRefreshTick++ }
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                                    .predictiveBackGraphicsLayer(
                                        progress = mainBackProgress.value,
                                        swipeEdge = mainBackEdge,
                                        maxCornerDp = 24f
                                    )
                            ) {
                                HorizontalPager(
                                    state = pagerState,
                                    // 网盘内横滑仅交给内容，主页面通过底栏点按切换。
                                    userScrollEnabled = BuildConfig.IS_HUB_EDITION || pagerState.settledPage != 1,
                                    beyondViewportPageCount = if (BuildConfig.IS_HUB_EDITION) 1 else 0,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .onSizeChanged { pagerWidthPx = it.width.toFloat() }
                                ) { page ->
                                    val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                    val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                                    val pageScale = lerpFloat(0.95f, 1f, 1f - absOffset)
                                    val pageAlpha = lerpFloat(0.86f, 1f, 1f - absOffset)
                                    val pageCornerDp = lerpFloat(20f, 0f, 1f - absOffset)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                scaleX = pageScale
                                                scaleY = pageScale
                                                alpha = pageAlpha
                                                if (pageCornerDp > 0.5f) {
                                                    shape = RoundedCornerShape(pageCornerDp.dp)
                                                    clip = true
                                                }
                                            }
                                    ) {
                                        if (BuildConfig.IS_HUB_EDITION) {
                                            when (page) {
                                                0 -> EditionRuntime.RenderHubHomeScreen(
                                                    config = config,
                                                    onOpenSettings = { navigateToTab(1) },
                                                    onOpenClock = { hubClockMode = true }
                                                )
                                                1 -> EditionRuntime.RenderHubSettingsScreen(
                                                    config = config,
                                                    onSave = { updated ->
                                                        scope.launch {
                                                            // 手动保存与备份恢复共用持久化事务。提交后才提示成功。
                                                            val result = try {
                                                                configStore.save(updated)
                                                                SmartEndpointResolver.invalidate()
                                                                "中枢配置已保存"
                                                            } catch (e: CancellationException) {
                                                                throw e
                                                            } catch (_: Exception) {
                                                                "保存失败，请检查设备存储和密钥状态"
                                                            }
                                                            Toast.makeText(applicationContext, result, Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                )
                                            }
                                        } else {
                                            when (page) {
                                                0 -> DashboardScreen(
                                                    config = config,
                                                    onOpenSettings = { navigateToTab(2) },
                                                    onOpenFiles = { navigateToTab(1) },
                                                    onUpdatePcName = { newName ->
                                                        scope.launch { configStore.save(config.copy(pcName = newName)) }
                                                    }
                                                )
                                                1 -> {
                                                    // 仅在有目录层级、搜索或多选等内部返回状态时保留离屏网盘页。
                                                    val container = LocalPinnableContainer.current
                                                    DisposableEffect(container, filesConsumesBack) {
                                                        val handle = if (filesConsumesBack) container?.pin() else null
                                                        onDispose { handle?.release() }
                                                    }
                                                    EditionRuntime.RenderClientFilesScreen(
                                                        config = config,
                                                        onBackToHome = { navigateToTab(0) },
                                                        isActiveTab = pagerState.currentPage == 1,
                                                        onInternalBackActiveChange = { filesConsumesBack = it }
                                                    )
                                                }
                                                2 -> EditionRuntime.RenderClientSettingsScreen(
                                                    config = config,
                                                    onSave = { updated -> scope.launch { configStore.save(updated) } }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val pagePosition = pagerState.currentPage + pagerState.currentPageOffsetFraction
                        if (!isInPipMode) {
                            LiquidGlassDock(
                                items = tabs,
                                selectedIndex = pagerState.currentPage,
                                pagePosition = pagePosition,
                                onSelect = { navigateToTab(it) },
                                onDragOffset = { deltaPages -> if (BuildConfig.IS_HUB_EDITION || pagerState.settledPage != 1) dockDragChannel.trySend(deltaPages) },
                                onDragEnd = { targetPage -> if (BuildConfig.IS_HUB_EDITION || pagerState.settledPage != 1) navigateToTab(targetPage) },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(bottom = 14.dp)
                                    .onSizeChanged { dockHeightPx = it.height }
                            )
                        }
                    }

                    if (!BuildConfig.IS_HUB_EDITION) {
                        EditionRuntime.RenderClientMediaHost(
                            config = config,
                            dockHeightPx = dockHeightPx,
                            isInPipMode = isInPipMode
                        )
                    }

                    if (explain && !isInPipMode) {
                        PermissionEducationDialog(missing) { grant ->
                            permissionHistory.edit().putBoolean("explained_v1", true).apply()
                            explain = false
                            // 按下确认时重查，防止从系统设置返回后重复申请已授予的项目。
                            if (grant) {
                                val needed = missingRuntimePermissions().filter { it in missing }
                                if (needed.isNotEmpty()) {
                                    requestingPermissions = true
                                    permLauncher.launch(needed.toTypedArray())
                                }
                            }
                        }
                    }

                    // 首次启动弹出皮肤与个性化向导（全屏时钟模式下延后到中枢页再展示）
                    if (!explain && !requestingPermissions && !isInPipMode && appearanceLoaded != null && !appearanceLoaded!!.hasPickedInitialSkin && !dismissedWelcomeSkin && !(BuildConfig.IS_HUB_EDITION && hubClockMode)) {
                        ThemeStudioDialog(
                            current = appearanceLoaded!!,
                            isFirstLaunch = true,
                            onDismiss = { dismissedWelcomeSkin = true }
                        )
                    }

                    // 其他 App 分享文件过来时，按 FIFO 队列依次弹出目标目录选择框并入队后台上传至 NAS
                    if (!explain && !requestingPermissions) pendingShare?.let { share ->
                        key(share.id) {
                            val previewNames = share.cachedFiles.joinToString("、") { it.second }
                            val queueHint = if (pendingShareQueue.size > 1) "（队列剩余 ${pendingShareQueue.size - 1} 批）" else ""
                            EditionRuntime.RenderUploadDirectoryPicker(
                                title = "上传到 ${config.terminalName}",
                                subtitle = "共 ${share.cachedFiles.size} 个文件$queueHint：$previewNames",
                                confirmText = "立即上传",
                                initialPath = share.presetTargetDir,
                                config = config,
                                onConfirm = { targetDir ->
                                    val prev = incomingShareQueue.getAndUpdate { list ->
                                        list.filterNot { it.id == share.id }
                                    }
                                    if (prev.any { it.id == share.id }) {
                                        EditionRuntime.startUploadCachedFiles(applicationContext, targetDir, share.cachedFiles)
                                        navigateToTab(1)
                                        Toast.makeText(
                                            applicationContext,
                                            "已加入后台上传队列 (${share.cachedFiles.size} 个文件) -> $targetDir",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                onDismiss = {
                                    val prev = incomingShareQueue.getAndUpdate { list ->
                                        list.filterNot { it.id == share.id }
                                    }
                                    if (prev.any { it.id == share.id }) {
                                        lifecycleScope.launch(Dispatchers.IO) {
                                            share.cachedFiles.forEach { runCatching { File(it.first).delete() } }
                                        }
                                    }
                                }
                            )
                        }
                    }

                    // 点击系统通知弹出纯净液态玻璃「通知全文阅读弹窗」
                    if (!explain && !requestingPermissions) aiEventModal?.let { ev ->
                        AiEventFullReaderDialog(
                            event = ev,
                            onApprove = { handleAiEventDecision(ev, "approve") },
                            onDeny = { handleAiEventDecision(ev, "deny") },
                            onDone = { handleAiEventDecision(ev, "done") },
                            onDismiss = { pendingAiEventFlow.value = null }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isInPictureInPictureMode && PiPController.isInPipMode.value) {
            PiPController.setInPipMode(false)
        }
        if (!BuildConfig.IS_HUB_EDITION) {
            lifecycleScope.launch {
                val cfg = ServerConfigStore(applicationContext).getCurrent()
                EditionRuntime.getTailscaleController()?.checkAndEnsureTunnel(applicationContext, cfg, forceBroadcast = false)
                val shouldRun = cfg.aiPushEnabled && cfg.isConfigured && hasNotificationPermission()
                EditionRuntime.syncAiPushService(applicationContext, shouldRun)
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PiPController.setInPipMode(isInPictureInPictureMode)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!BuildConfig.IS_HUB_EDITION &&
            PiPController.canAutoEnterPip &&
            !PiPController.isInPipMode.value
        ) {
            PiPController.requestEnterPip(this)
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!BuildConfig.IS_HUB_EDITION) {
            handleIncomingShareIntent(intent)
            handleAiEventIntent(intent)
        }
        handleRequestedTabIntent(intent)
    }

    private fun handleAiEventIntent(intent: Intent?) {
        if (intent == null) return
        val eventId = intent.getStringExtra(EXTRA_AI_EVENT_ID)?.trim().orEmpty()
        if (eventId.isEmpty()) return
        val title = intent.getStringExtra(EXTRA_AI_EVENT_TITLE)?.takeIf { it.isNotBlank() } ?: "AI 助手通知"
        val body = intent.getStringExtra(EXTRA_AI_EVENT_BODY).orEmpty()
        val isApproval = intent.getBooleanExtra(EXTRA_AI_EVENT_IS_APPROVAL, false)
        pendingAiEventFlow.value = PendingAiEventModal(
            id = eventId,
            title = title,
            body = body,
            isApproval = isApproval
        )
        intent.removeExtra(EXTRA_AI_EVENT_ID)
    }

    private fun handleAiEventDecision(ev: PendingAiEventModal, action: String) {
        pendingAiEventFlow.value = null
        EditionRuntime.dismissAiAlertNotification(applicationContext, ev.id)
        lifecycleScope.launch(Dispatchers.IO) {
            val cfg = ServerConfigStore(applicationContext).getCurrent()
            if (!cfg.isConfigured) return@launch
            val ep = SmartEndpointResolver.resolve(cfg)
            if (ep.host.isBlank()) return@launch
            val client = HomeHubClient()
            when (action) {
                "approve", "deny" -> client.decideAiEvent(ep.host, ep.hubPort, cfg.hubToken, ev.id, action)
                else -> client.deleteAiEvent(ep.host, ep.hubPort, cfg.hubToken, id = ev.id)
            }
        }
    }

    private fun handleRequestedTabIntent(intent: Intent?) {
        val tab = intent?.getIntExtra(EXTRA_OPEN_TAB, -1) ?: -1
        if (tab in 0..3) {
            requestedTabFlow.value = tab
        }
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE && action != ACTION_EXTERNAL_UPLOAD) {
            return
        }
        val targetDir = intent.getStringExtra(EXTRA_TARGET_DIR)?.takeIf { it.isNotBlank() } ?: "/Inbox"
        val uris = mutableListOf<Uri>()
        when (action) {
            Intent.ACTION_SEND, ACTION_EXTERNAL_UPLOAD -> {
                @Suppress("DEPRECATION")
                val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (single != null) uris += single
                intent.data?.let { if (it !in uris) uris += it }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val multi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!multi.isNullOrEmpty()) uris.addAll(multi)
            }
        }
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)

        if (uris.isEmpty() && sharedText.isNullOrBlank()) return

        // 立刻将外部 App 传入的 URI 安全拷贝到应用私有暂存目录，避免后台上传时源 App 回收 URI 读权限
        lifecycleScope.launch {
            val cached = withContext(Dispatchers.IO) {
                val dir = File(cacheDir, "incoming_share").apply { mkdirs() }
                val outList = mutableListOf<Pair<String, String>>()
                uris.forEachIndexed { idx, uri ->
                    runCatching {
                        val displayName = resolveUriDisplayName(uri) ?: "shared_${System.currentTimeMillis()}_$idx"
                        val safeName = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        val dst = File(dir, "${System.nanoTime()}_${idx}_$safeName")
                        contentResolver.openInputStream(uri)?.use { input ->
                            dst.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                        }
                        if (dst.exists() && dst.length() > 0L) {
                            outList += dst.absolutePath to safeName
                        }
                    }
                }
                if (outList.isEmpty() && !sharedText.isNullOrBlank()) {
                    val name = "shared_note_${System.currentTimeMillis()}.txt"
                    val dst = File(dir, "${System.nanoTime()}_$name")
                    dst.writeText(sharedText, Charsets.UTF_8)
                    outList += dst.absolutePath to name
                }
                outList
            }
            if (cached.isNotEmpty()) {
                incomingShareQueue.update { it + PendingIncomingShare(cached, targetDir) }
            } else {
                Toast.makeText(applicationContext, "无法读取分享的文件内容", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun missingRuntimePermissions(): List<String> {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed += Manifest.permission.POST_NOTIFICATIONS
            }
        }
        // 仅服务端请求本地 BLE 蓝牙扫描与连接权限（客户端完全不索要蓝牙扫描权限）
        if (BuildConfig.IS_HUB_EDITION && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed += Manifest.permission.BLUETOOTH_SCAN
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed += Manifest.permission.BLUETOOTH_CONNECT
            }
        }
        // Android 17 (API 37) 局域网直连运行时权限
        if (Build.VERSION.SDK_INT >= 37) {
            val lanPerm = "android.permission.ACCESS_LOCAL_NETWORK"
            if (ContextCompat.checkSelfPermission(this, lanPerm) != PackageManager.PERMISSION_GRANTED) {
                needed += lanPerm
            }
        }
        return needed
    }

    private fun computeAccountScopeKey(cfg: ServerConfig): String {
        val cleanLan = cfg.lanHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        val cleanTailscale = cfg.tailscaleHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        val cleanDirect = cfg.directHost.trim().trim('[', ']').lowercase(Locale.ROOT)
        val primaryHost = cleanLan.ifBlank { cleanTailscale }.ifBlank { cleanDirect }
        val cleanUser = cfg.nasUsername.trim()
        val raw = "$primaryHost|${cfg.nasPort}|$cleanUser"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

@androidx.compose.runtime.Composable
private fun PermissionEducationDialog(missing: List<String>, onChoice: (Boolean) -> Unit) {
    Dialog(onDismissRequest = { onChoice(false) }) {
        LiquidGlassCard(
            cornerRadius = AppleCardRadius,
            contentPadding = 20.dp,
            baseAlpha = if (LiquidPalette.IsLightTheme) 0.94f else 0.84f,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("让设备协同工作", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = LiquidPalette.TextPrimary)
                if (Manifest.permission.POST_NOTIFICATIONS in missing) {
                    Text("通知 · 显示服务运行状态和任务提醒。拒绝后，通知栏可能不显示这些消息。",
                        color = LiquidPalette.TextPrimary)
                }
                if ("android.permission.ACCESS_LOCAL_NETWORK" in missing) {
                    Text("本地网络 · 连接家里的中枢和 NAS。拒绝后，局域网直连可能不可用。",
                        color = LiquidPalette.TextPrimary)
                }
                if (Manifest.permission.BLUETOOTH_SCAN in missing) {
                    Text("蓝牙扫描 · 查找附近的灯带，不用于定位。拒绝后无法发现新灯带。",
                        color = LiquidPalette.TextPrimary)
                }
                if (Manifest.permission.BLUETOOTH_CONNECT in missing) {
                    Text("蓝牙连接 · 绑定灯带并控制颜色。拒绝后，本机控灯和桥接不可用。",
                        color = LiquidPalette.TextPrimary)
                }
                Text("零遥测 · 不上报权限选择或使用统计。可稍后在系统设置中逐项授权。",
                    color = LiquidPalette.TextSecondary, fontSize = 13.sp)
                LiquidGlassButton(
                    text = "去授权", icon = Icons.Rounded.Check, accentStart = LiquidPalette.FireflyTeal,
                    modifier = Modifier.fillMaxWidth(), onClick = { onChoice(true) }
                )
                androidx.compose.material3.TextButton(
                    onClick = { onChoice(false) }, modifier = Modifier.fillMaxWidth()
                ) { Text("暂不授权", color = LiquidPalette.TextSecondary) }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun AiEventFullReaderDialog(
    event: PendingAiEventModal,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            LiquidGlassCard(
                cornerRadius = AppleCardRadius,
                contentPadding = 20.dp,
                baseAlpha = if (LiquidPalette.IsLightTheme) 0.92f else 0.78f,
                intensity = 1.25f,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = LiquidPalette.FireflyTeal,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = event.title,
                            color = LiquidPalette.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = LiquidPalette.TextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                IosHairlineDivider(startIndent = 0.dp)
                Spacer(Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = event.body.ifBlank { "无详细正文" },
                        color = LiquidPalette.TextPrimary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp
                    )
                }

                Spacer(Modifier.height(16.dp))

                if (event.isApproval) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassButton(
                            text = "批准",
                            icon = Icons.Rounded.Check,
                            accentStart = LiquidPalette.SystemGreen,
                            modifier = Modifier.weight(1f),
                            onClick = onApprove
                        )
                        LiquidGlassButton(
                            text = "拒绝",
                            icon = Icons.Rounded.Close,
                            accentStart = LiquidPalette.SystemRed,
                            modifier = Modifier.weight(1f),
                            onClick = onDeny
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LiquidGlassButton(
                        text = "已完成",
                        icon = Icons.Rounded.DoneAll,
                        accentStart = LiquidPalette.SecondarySurface,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDone
                    )
                } else {
                    LiquidGlassButton(
                        text = "已完成",
                        icon = Icons.Rounded.Check,
                        accentStart = LiquidPalette.FireflyTeal,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDone
                    )
                }
            }
        }
    }
}
