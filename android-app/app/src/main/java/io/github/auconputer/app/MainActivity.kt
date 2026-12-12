package io.github.auconputer.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.github.auconputer.app.data.NasExtrasStore
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.data.ServerConfigStore
import io.github.auconputer.app.data.ThemeAppearanceConfig
import io.github.auconputer.app.data.ThemeAppearanceStore
import io.github.auconputer.app.edition.EditionRuntime
import io.github.auconputer.app.service.PhotoBackupService
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.glass.AuroraMeshBackground
import io.github.auconputer.app.ui.glass.DockTabItem
import io.github.auconputer.app.ui.glass.LiquidGlassDock
import io.github.auconputer.app.ui.glass.MyAuConputerTheme
import io.github.auconputer.app.ui.screens.DashboardScreen
import io.github.auconputer.app.ui.screens.NasDirectoryPickerDialog
import io.github.auconputer.app.ui.screens.SettingsScreen
import io.github.auconputer.app.ui.screens.ThemeStudioDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PendingIncomingShare(
    val cachedFiles: List<Pair<String, String>>,
    val presetTargetDir: String = "/Inbox"
)

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_EXTERNAL_UPLOAD = "io.github.auconputer.action.UPLOAD"
        const val EXTRA_TARGET_DIR = "target_dir"
        const val EXTRA_OPEN_TAB = "open_tab"
    }

    private val incomingShareFlow = MutableStateFlow<PendingIncomingShare?>(null)
    private val requestedTabFlow = MutableStateFlow<Int?>(null)

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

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

        requestRuntimePermissions()
        if (!BuildConfig.IS_HUB_EDITION) {
            handleIncomingShareIntent(intent)
            triggerAutoPhotoBackupIfEnabled()
        }
        handleRequestedTabIntent(intent)

        setContent {
            val appearance by themeStore.appearanceFlow.collectAsState(initial = ThemeAppearanceConfig(hasPickedInitialSkin = true))
            val appearanceLoaded by themeStore.appearanceFlow.collectAsState(initial = null)
            var dismissedWelcomeSkin by remember { androidx.compose.runtime.mutableStateOf(false) }

            MyAuConputerTheme(appearance = appearance) {
                val config by configStore.configFlow.collectAsState(initial = ServerConfig())
                val pendingShare by incomingShareFlow.collectAsState()
                val reqTab by requestedTabFlow.collectAsState()
                var selectedTab by remember { mutableIntStateOf(0) }
                var hubClockMode by remember { androidx.compose.runtime.mutableStateOf(BuildConfig.IS_HUB_EDITION) }
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    if (BuildConfig.IS_HUB_EDITION) {
                        hubClockMode = EditionRuntime.shouldDefaultLaunchClock(applicationContext)
                    }
                }
                var tunnelRefreshTick by remember { mutableIntStateOf(0) }
                val scope = rememberCoroutineScope()

                val maxTabIdx = if (BuildConfig.IS_HUB_EDITION) 1 else 2
                androidx.compose.runtime.LaunchedEffect(reqTab) {
                    reqTab?.let { target ->
                        selectedTab = target.coerceIn(0, maxTabIdx)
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
                        BackHandler(enabled = true) {
                            hubClockMode = false
                            selectedTab = 0
                        }
                        EditionRuntime.RenderHubClockScreen(
                            config = config,
                            onOpenDashboard = {
                                hubClockMode = false
                                selectedTab = 0
                            }
                        )
                    } else {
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
                            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                if (BuildConfig.IS_HUB_EDITION) {
                                    when (selectedTab) {
                                        0 -> EditionRuntime.RenderHubHomeScreen(
                                            config = config,
                                            onOpenSettings = { selectedTab = 1 },
                                            onOpenClock = { hubClockMode = true }
                                        )
                                        1 -> {
                                            BackHandler(enabled = true) { selectedTab = 0 }
                                            EditionRuntime.RenderHubSettingsScreen(
                                                config = config,
                                                onSave = { updated -> scope.launch { configStore.save(updated) } }
                                            )
                                        }
                                    }
                                } else {
                                    when (selectedTab) {
                                        0 -> DashboardScreen(
                                            config = config,
                                            onOpenSettings = { selectedTab = 2 },
                                            onOpenFiles = { selectedTab = 1 },
                                            onUpdatePcName = { newName ->
                                                scope.launch { configStore.save(config.copy(pcName = newName)) }
                                            }
                                        )
                                        1 -> EditionRuntime.RenderClientFilesScreen(
                                            config = config,
                                            onBackToHome = { selectedTab = 0 }
                                        )
                                        2 -> {
                                            BackHandler(enabled = true) { selectedTab = 0 }
                                            SettingsScreen(
                                                config = config,
                                                onSave = { updated -> scope.launch { configStore.save(updated) } }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        LiquidGlassDock(
                            items = tabs,
                            selectedIndex = selectedTab,
                            onSelect = { selectedTab = it },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 14.dp)
                        )
                    }

                    // 首次启动弹出皮肤与个性化向导（全屏时钟模式下延后到中枢页再展示）
                    if (appearanceLoaded != null && !appearanceLoaded!!.hasPickedInitialSkin && !dismissedWelcomeSkin && !(BuildConfig.IS_HUB_EDITION && hubClockMode)) {
                        ThemeStudioDialog(
                            current = appearanceLoaded!!,
                            isFirstLaunch = true,
                            onDismiss = { dismissedWelcomeSkin = true }
                        )
                    }

                    // 其他 App 分享文件过来时，弹出目标目录选择框并直接后台上传至 NAS
                    pendingShare?.let { share ->
                        val previewNames = share.cachedFiles.joinToString("、") { it.second }
                        NasDirectoryPickerDialog(
                            title = "上传到 ${config.terminalName}",
                            subtitle = "共 ${share.cachedFiles.size} 个文件：$previewNames",
                            confirmText = "立即上传",
                            initialPath = share.presetTargetDir,
                            config = config,
                            onConfirm = { targetDir ->
                                incomingShareFlow.value = null
                                TransferService.startUploadCachedFiles(applicationContext, targetDir, share.cachedFiles)
                                selectedTab = 1
                                Toast.makeText(
                                    applicationContext,
                                    "📤 已开始后台上传 (${share.cachedFiles.size} 个文件) -> $targetDir",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onDismiss = {
                                incomingShareFlow.value = null
                                share.cachedFiles.forEach { runCatching { File(it.first).delete() } }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!BuildConfig.IS_HUB_EDITION) {
            lifecycleScope.launch {
                val cfg = ServerConfigStore(applicationContext).getCurrent()
                EditionRuntime.getTailscaleController()?.checkAndEnsureTunnel(applicationContext, cfg, forceBroadcast = false)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!BuildConfig.IS_HUB_EDITION) {
            handleIncomingShareIntent(intent)
        }
        handleRequestedTabIntent(intent)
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
                        val dst = File(dir, "${System.currentTimeMillis()}_${idx}_$safeName")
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
                    val dst = File(dir, name)
                    dst.writeText(sharedText, Charsets.UTF_8)
                    outList += dst.absolutePath to name
                }
                outList
            }
            if (cached.isNotEmpty()) {
                incomingShareFlow.value = PendingIncomingShare(cached, targetDir)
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

    private fun requestRuntimePermissions() {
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
        if (needed.isNotEmpty()) {
            permLauncher.launch(needed.toTypedArray())
        }
    }

    private fun triggerAutoPhotoBackupIfEnabled() {
        val extras = NasExtrasStore(applicationContext)
        if (!extras.photoAutoBackupEnabled) return
        val hasPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        if (hasPerm) {
            PhotoBackupService.startBackup(applicationContext, forceRun = false)
        }
    }
}
