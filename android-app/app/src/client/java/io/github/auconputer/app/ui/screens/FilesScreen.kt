package io.github.auconputer.app.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.auconputer.app.data.*
import io.github.auconputer.app.service.MediaPlaybackService
import io.github.auconputer.app.service.TransferLiveState
import io.github.auconputer.app.service.TransferService
import io.github.auconputer.app.ui.glass.iosBouncySpring
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * 文件页入口、账号状态、目录加载及副作用。
 * 展示布局见 FilesScreenComponents，操作与预览见 FilesScreenDialogs，数据变换见 FilesScreenHelpers。
 * 切换账号时销毁整棵文件页及其协程，不能沿用旧账号的选中项、密码输入或阅读器。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(
    config: ServerConfig,
    onBackToHome: () -> Unit = {},
    isActiveTab: Boolean = true,
    onInternalBackActiveChange: (Boolean) -> Unit = {}
) {
    val account = remember(config) { StudyWorkspaceStore.computeAccountScopeKey(
        config.lanHost, config.directHost, config.tailscaleHost, config.nasPort, config.nasUsername
    ) }
    key(account) {
        AccountFilesScreen(config, account, onBackToHome, isActiveTab, onInternalBackActiveChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AccountFilesScreen(
    config: ServerConfig, account: String, onBackToHome: () -> Unit, isActiveTab: Boolean,
    onInternalBackActiveChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extrasStore = remember { NasExtrasStore(context) }
    val studyStore = remember { StudyWorkspaceStore.get(context) }
    val configuration = LocalConfiguration.current
    val tablet = configuration.smallestScreenWidthDp >= 600 ||
        (context.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) / it.density } >= 600f) ||
        (android.os.Build.VERSION.SDK_INT >= 30 && context.getSystemService(android.view.WindowManager::class.java)?.maximumWindowMetrics?.bounds?.let {
            minOf(it.width(), it.height()) / context.resources.displayMetrics.density >= 600f
        } == true)
    val wide = configuration.screenWidthDp >= 840
    val trashState = remember(account, config.isConfigured) {
        AccountTrashState(context, account, config.isConfigured, extrasStore.asTrashStatePort())
    }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(account) {
        withContext(Dispatchers.IO) { studyStore.setActiveScope(account) }
        ready = true
    }
    if (!ready) return

    // 先完成学习工作区的账号切换，再订阅列表。传递 State 而不是一次性的 value，
    // 让进度条等高频变化只触发真正读取它的组合，而不重建会话。
    val currentConfig = rememberUpdatedState(config)
    val largeDisplay = rememberUpdatedState(tablet || wide)
    val recents = studyStore.recents.collectAsState()
    val favorites = studyStore.favorites.collectAsState()
    val pins = studyStore.pinnedItems.collectAsState()
    val tagStore = remember { FileTagAndColorStore.get(context) }
    val version = tagStore.version.collectAsState()
    val tagScope = studyStore.activeScope.collectAsState()
    val transfer = TransferService.state.collectAsState()
    val session = remember(account, context, trashState) {
        FilesSession(
            context, scope, account, currentConfig, largeDisplay, studyStore, extrasStore, trashState, tagStore,
            recents, favorites, pins, version, tagScope, transfer
        )
    }
    session.FilesEffects(isActiveTab, onInternalBackActiveChange)
    session.TrashDialogs()
    session.MetadataDialogs()
    session.FileOperationDialogs()
    session.WebAndArchivePreviews()
    session.ArchiveDialogs()
    session.ItemActionsSheet()
    session.FilesContent()
    session.DocumentPreviews()
    session.HistoryAndIndexDialogs()
    session.OfficeAndSplitPreviews()
    session.WorkspaceSheets()
}

/**
 * 账号级状态的唯一持有者。只由上面的 remember 创建，不跨 Activity 保存，也不写入 Bundle。
 * 各文件中的扩展函数共用此接收者，异步回调能读取最新目录，而不是各自维护一份镜像。
 * 需要冻结操作对象时，仍在挂起前取路径、文件等局部快照。
 */
internal class FilesSession(
    val context: Context,
    val scope: CoroutineScope,
    val account: String,
    currentConfig: State<ServerConfig>,
    largeDisplay: State<Boolean>,
    val studyStore: StudyWorkspaceStore,
    val extrasStore: NasExtrasStore,
    val trashState: AccountTrashState,
    val tagStore: FileTagAndColorStore,
    recents: State<List<RecentItem>>,
    favorites: State<List<FavoriteItem>>,
    pins: State<List<PinnedItem>>,
    version: State<Int>,
    tagScope: State<String>,
    transfer: State<TransferLiveState>
) {
    val config by currentConfig
    val openDocumentsDirectly by largeDisplay
    val recentItems by recents
    val favoriteItems by favorites
    val pinnedItems by pins
    val tagVersion by version
    val activeTagScope by tagScope
    val transferState by transfer
    val client = OpenListClient()
    val hubClient = HomeHubClient()

    var showPending by mutableStateOf(false)
    var showTransfers by mutableStateOf(false)
    var showRenamePlan by mutableStateOf(false)
    var trashReport by mutableStateOf<List<String>>(emptyList())
    // 待核对操作保存在账号自己的回收站中，互斥锁防止删除与恢复同时改写记录。
    var pending by mutableStateOf(trashState.getPendings())
    val trashMutex = Mutex()
    var showRecentsSheet by mutableStateOf(false)
    var showFavoritesSheet by mutableStateOf(false)
    var showPinnedSheet by mutableStateOf(false)

    // 地址、目录、文件和错误是一组展示状态；只有当前请求可以提交新的目录结果。
    var activeHost by mutableStateOf("")
    var activeRouteType by mutableStateOf(RouteType.NONE)
    var currentPath by mutableStateOf("/")
    var files by mutableStateOf<List<NasFileItem>>(emptyList())
    var loading by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)

    // 搜索、排序、类型筛选
    var showSearchBar by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var globalSearchResults by mutableStateOf<List<GlobalSearchItem>?>(null)
    var searchingGlobal by mutableStateOf(false)
    var sortMode by mutableStateOf(FileSortMode.NAME_ASC)
    var showSortMenu by mutableStateOf(false)
    var typeFilter by mutableStateOf(FileTypeFilter.ALL)
    var viewMode by mutableStateOf(FileViewMode.LIST)
    var studyPairMode by mutableStateOf(false)
    var activeTagFilter by mutableStateOf<String?>(null)
    var tagEditTarget by mutableStateOf<Pair<String, String>?>(null)
    var colorPickTarget by mutableStateOf<Pair<String, String>?>(null)
    var showTagFilterMenu by mutableStateOf(false)

    // 离线下载 & 相册备份面板
    var showOfflineDialog by mutableStateOf(false)
    var showPhotoBackupDialog by mutableStateOf(false)

    // 多选与剪贴板状态
    var multiSelectMode by mutableStateOf(false)
    var selectedNames by mutableStateOf<Set<String>>(emptySet())
    var clipboard by mutableStateOf<NasClipboard?>(null)
    var showBatchDeleteConfirm by mutableStateOf(false)
    var showEmptyTrashConfirm by mutableStateOf(false)

    // 各弹窗使用明确的目标而非列表下标，避免排序后操作错行。
    var selectedItem by mutableStateOf<NasFileItem?>(null)
    var propertiesTarget by mutableStateOf<Triple<String, String, Boolean>?>(null)
    var showMkdirDialog by mutableStateOf(false)
    var showCreateMenu by mutableStateOf(false)
    var createItemKind by mutableStateOf(NewItemKind.FOLDER)
    var mkdirName by mutableStateOf("")
    var mkdirError by mutableStateOf<String?>(null)
    var isCreatingItem by mutableStateOf(false)
    var createInitialBytes by mutableStateOf<ByteArray>(ByteArray(0))
    var pendingCreatedFileToOpen by mutableStateOf<Pair<String, String>?>(null)
    var textStartInEditMode by mutableStateOf(false)
    var textInitialHighlightLine by mutableStateOf<Int?>(null)
    var textInitialSearchQuery by mutableStateOf<String?>(null)
    var invalidFavoritePaths by mutableStateOf<Set<String>>(emptySet())
    var relocateFavTarget by mutableStateOf<FavoriteItem?>(null)
    var relocateInputPath by mutableStateOf("")
    var renameTarget by mutableStateOf<NasFileItem?>(null)
    var renameText by mutableStateOf("")
    var moveTargets by mutableStateOf<List<String>?>(null)
    var compressPromptTargets by mutableStateOf<List<String>?>(null)
    var compressPasswordInput by mutableStateOf("")
    var extractPasswordTarget by mutableStateOf<Pair<String, String>?>(null)
    var extractPasswordInput by mutableStateOf("")
    var vaultLockTarget by mutableStateOf<Pair<String, String>?>(null)
    var vaultLockPwd1 by mutableStateOf("")
    var vaultLockPwd2 by mutableStateOf("")
    var vaultLockRemoveSrc by mutableStateOf(true)
    var vaultUnlockTarget by mutableStateOf<Pair<String, String>?>(null)
    var vaultUnlockPwd by mutableStateOf("")
    var vaultUnlockRemoveVault by mutableStateOf(false)
    // 0ms 瞬时隐私文件夹锁（不压缩，点文件夹输密码直接进入）
    var privatePaths by mutableStateOf<Set<String>>(emptySet())
    var privatePathsLoaded by mutableStateOf(false)
    var unlockedPrivatePaths by mutableStateOf<Set<String>>(emptySet())
    var privateEnterTarget by mutableStateOf<Pair<String, String>?>(null) // lockRoot to targetPath
    var privateEnterPwd by mutableStateOf("")
    var privateSetupTarget by mutableStateOf<Pair<String, String>?>(null) // fullPath to dirName
    var privateSetupPwd1 by mutableStateOf("")
    var privateSetupPwd2 by mutableStateOf("")
    var privateRemoveTarget by mutableStateOf<Pair<String, String>?>(null) // fullPath to dirName
    var privateRemovePwd by mutableStateOf("")
    var archiveProgress by mutableStateOf<ArchiveProgressResult?>(null)
    var busyLabel by mutableStateOf<String?>(null)
    // 阅读器共享一个可取消的打开任务；切换目录时清理所有预览目标。
    var previewGallery by mutableStateOf<Pair<List<GalleryPhotoItem>, Int>?>(null)
    var previewText by mutableStateOf<Triple<String, String, String>?>(null)
    var previewPdf by mutableStateOf<Triple<String, String, String>?>(null)
    var previewOffice by mutableStateOf<Triple<String, String, String>?>(null)
    var previewHtml by mutableStateOf<Triple<String, String, String>?>(null)
    var previewEpub by mutableStateOf<Triple<String, String, String>?>(null)
    var previewArchive by mutableStateOf<Triple<String, String, String>?>(null)
    var dualSplitSession by mutableStateOf<DualSplitSession?>(null)

    // 历史版本 (B4b) 状态
    var versionTarget by mutableStateOf<Pair<String, String>?>(null) // fullPath to fileName
    var versionLoading by mutableStateOf(false)
    var versionResult by mutableStateOf<FileVersionListResult?>(null)
    var versionError by mutableStateOf<String?>(null)
    var versionBusyId by mutableStateOf<String?>(null)

    // 跨设备阅读同步 (D6e) 状态
    val localDeviceId = run {
        android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
            ?.ifBlank { android.os.Build.MODEL } ?: android.os.Build.MODEL
    }
    val localDeviceName = run {
        val m = android.os.Build.MODEL.orEmpty().trim()
        val b = android.os.Build.BRAND.orEmpty().trim()
        if (m.startsWith(b, ignoreCase = true) || b.isBlank()) m.ifBlank { "Android 设备" } else "$b $m"
    }
    var pdfInitialPageOverride by mutableStateOf<Int?>(null)
    var pdfCloudRelay by mutableStateOf<Pair<String, Int>?>(null) // label to zeroBasedPage

    // 六科学习资料全文搜索 (D4) 状态
    var ftsContentMode by mutableStateOf(false)
    var ftsSearching by mutableStateOf(false)
    var ftsHits by mutableStateOf<List<FtsSearchHit>?>(null)
    var showFtsManager by mutableStateOf(false)
    var ftsStatus by mutableStateOf<FtsStatusResult?>(null)
    var ftsStatusLoading by mutableStateOf(false)
    var ftsRebuilding by mutableStateOf(false)
    var ftsError by mutableStateOf<String?>(null)

    var openedItem by mutableStateOf<NasFileItem?>(null)
    var openJob by mutableStateOf<kotlinx.coroutines.Job?>(null)
    var playingRequest by mutableStateOf<Pair<String, Long>?>(null)

    private var dirLoadSeq by mutableIntStateOf(0)

    // 目录进场与返回手势分用两个动画值，取消手势只回弹后者。
    val dirBackProgress = Animatable(0f)
    var dirBackEdge by mutableIntStateOf(BackEventCompat.EDGE_LEFT)
    val dirEntryScale = Animatable(1f)
    var prevAnimatedPath by mutableStateOf(currentPath)

    val isTrashMode get() = currentPath == TRASH_DIR

    // 只有筛选输入改变才重新排序。批量操作始终取可见交集，不把被搜索隐藏的文件算进去。
    val displayedFiles by derivedStateOf {
        val tagPaths = activeTagFilter?.let { tag ->
            // 标签存储本身不是快照状态，需要订阅版本号才能感知同一路径的标签修改。
            tagVersion
            tagStore.filterPathsByTag(activeTagScope, tag, privatePaths)
        }
        filteredDirectory(tagPaths)
    }
    val visibleNames by derivedStateOf { displayedFiles.map { it.name }.toSet() }
    val effectiveSelected by derivedStateOf { selectedNames.intersect(visibleNames) }
    val allSelected get() = visibleNames.isNotEmpty() && visibleNames.all { it in selectedNames }

    fun toast(message: CharSequence?) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    fun longToast(message: CharSequence?) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun closeReaders() {
        previewGallery = null
        previewPdf = null
        previewText = null
        previewOffice = null
        previewHtml = null
        previewEpub = null
        previewArchive = null
        dualSplitSession = null
    }

    /** 隐私清单尚未就绪时，不向最近打开、标签或剪贴板放行路径。 */
    fun protectedPath(path: String) = !privatePathsLoaded || StudyWorkspaceStore.isPathProtected(path, privatePaths)
    fun record(path: String, name: String, kind: PreviewKind, size: Long) {
        if (studyStore.currentScopeKey() == account && !protectedPath(path)) studyStore.recordRecent(path, name, kind.name, size)
    }

    fun exitMultiSelect() {
        multiSelectMode = false
        selectedNames = emptySet()
    }

    fun findLockedPrivateRoot(path: String): String? {
        val norm = if (path == "/") "/" else path.trimEnd('/')
        return privatePaths.firstOrNull { locked ->
            (norm == locked || norm.startsWith("$locked/")) && locked !in unlockedPrivatePaths
        }
    }

    /** 缓存与网络共用同一提交点。只有真正换目录才重置预览与视图偏好，原地刷新不跳视图。 */
    private fun applyDirListing(host: String, routeType: RouteType, path: String, list: List<NasFileItem>) {
        files = when (path) {
            "/" -> list.filter { it.name != ".Trash" }
            TRASH_DIR -> list.filter { !it.name.startsWith(".staging_") }
            else -> list
        }
        val enteredDirectory = currentPath != path
        if (currentPath != path) {
            openJob?.cancel()
            closeReaders()
            showRenamePlan = false
        }
        currentPath = path
        errorMsg = null
        selectedNames = emptySet()
        globalSearchResults = null
        val fileOnly = list.filter { !it.isDir }
        val imgCount = fileOnly.count { detectPreviewKind(it.name) == PreviewKind.IMAGE }
        if (enteredDirectory) {
            val isEligible = DirPreferenceEngine.isEligibleDirectory(
                normPath = path, isProtected = protectedPath(path), isTrash = path == TRASH_DIR || path.startsWith("$TRASH_DIR/"),
                isSearchOrFilterActive = false
            )
            val savedPref = if (isEligible) studyStore.getDirPreference(path) else null
            val resolvedSortName = DirPreferenceEngine.resolveSortMode(savedPref, FileSortMode.NAME_ASC.name)
            sortMode = FileSortMode.entries.firstOrNull { it.name == resolvedSortName } ?: FileSortMode.NAME_ASC
            val resolvedViewName = DirPreferenceEngine.resolveViewMode(
                saved = savedPref, enteredDirectory = true, imageCount = imgCount, fileCount = fileOnly.size,
                defaultViewModeName = FileViewMode.LIST.name
            )
            viewMode = FileViewMode.entries.firstOrNull { it.name == resolvedViewName } ?: FileViewMode.LIST
        }
        if (imgCount > 0) {
            // 仅局域网触发全目录服务端预热，避免户外弱网抢占前景带宽
            if (routeType == RouteType.LAN) {
                scope.launch { hubClient.warmupDirThumbs(host, config.hubPort, config.hubToken, path) }
            }
        }
    }

    /**
     * 每次有效导航领取递增序号；路由探测和目录请求都可能乱序结束。
     * 旧请求不提交列表、连接错误或 loading 状态。命中缓存先展示，再用网络结果校正。
     * 文件打开任务和目录请求彼此独立，不能用取消预览来替代序号检查。
     */
    suspend fun loadDir(path: String = currentPath, forceRefresh: Boolean = false) {
        val config = this.config
        if (!config.isConfigured) {
            errorMsg = "请先在「设置」页填写服务器 IP 与网盘密码"
            return
        }
        val lockedRoot = findLockedPrivateRoot(path)
        if (lockedRoot != null) {
            privateEnterPwd = ""
            privateEnterTarget = lockedRoot to path
            return
        }
        val mySeq = ++dirLoadSeq
        val ep = SmartEndpointResolver.resolve(config, forceRefresh = forceRefresh)
        if (mySeq != dirLoadSeq) return
        activeHost = ep.host
        activeRouteType = ep.routeType
        if (ep.host.isBlank()) {
            errorMsg = "无法连接服务器"
            loading = false
            return
        }
        // 隐私目录列表优先命中缓存；进入非根目录前若仍未加载则同步拉取一次。
        HomeHubClient.getCachedPrivateFolders(ep.host, config.hubPort)?.let { cachedPrivate ->
            privatePaths = cachedPrivate
            privatePathsLoaded = true
            studyStore.updatePrivatePathsAndPurge(cachedPrivate)
        }
        val normTargetPath = StudyWorkspaceStore.normalizeNasPath(path)
        var syncedPrivateThisLoad = false
        if (normTargetPath != "/" && !privatePathsLoaded) {
            hubClient.fetchPrivateFolders(ep.host, config.hubPort, config.hubToken, forceRefresh = forceRefresh)
                .onSuccess { latest ->
                    if (mySeq != dirLoadSeq) return@onSuccess
                    privatePaths = latest
                    privatePathsLoaded = true
                    studyStore.updatePrivatePathsAndPurge(latest)
                    syncedPrivateThisLoad = true
                }
        }
        if (mySeq != dirLoadSeq) return
        val postSyncLockedRoot = findLockedPrivateRoot(path)
        if (postSyncLockedRoot != null) {
            loading = false
            privateEnterPwd = ""
            privateEnterTarget = postSyncLockedRoot to path
            return
        }
        // SWR 目录秒开：命中内存缓存立即渲染 0ms 出列表，后台静默拉取最新列表
        val cachedList = if (!forceRefresh) OpenListClient.getCachedDir(ep.host, config.nasPort, config.nasUsername, path) else null
        if (cachedList != null) {
            applyDirListing(ep.host, ep.routeType, path, cachedList)
            loading = false
        } else {
            loading = true
        }
        if (!syncedPrivateThisLoad) {
            scope.launch {
                hubClient.fetchPrivateFolders(ep.host, config.hubPort, config.hubToken, forceRefresh = forceRefresh)
                    .onSuccess { latest ->
                        // 旧线路的隐私清单不能覆盖更新请求得到的权限状态。
                        if (mySeq != dirLoadSeq) return@onSuccess
                        privatePaths = latest
                        privatePathsLoaded = true
                        studyStore.updatePrivatePathsAndPurge(latest)
                        val newlyLocked = findLockedPrivateRoot(currentPath)
                        if (newlyLocked != null) {
                            openJob?.cancel()
                            closeReaders()
                            files = emptyList()
                            privateEnterPwd = ""
                            privateEnterTarget = newlyLocked to currentPath
                        }
                    }
            }
        }
        if (path == TRASH_DIR) client.mkdir(ep.host, config.nasPort, config.nasUsername, config.nasPassword, TRASH_DIR)
        client.listDir(ep.host, config.nasPort, config.nasUsername, config.nasPassword, path, forceRefresh)
            .onSuccess { list ->
                if (mySeq != dirLoadSeq) return@onSuccess
                // 后台隐私清单可能先于文件列表到达，提交前再核对一次，避免把刚清空的目录重新显示。
                val locked = findLockedPrivateRoot(path)
                if (locked != null) {
                    privateEnterPwd = ""
                    privateEnterTarget = locked to path
                    return@onSuccess
                }
                if (cachedList == null || cachedList != list || currentPath != path) {
                    applyDirListing(ep.host, ep.routeType, path, list)
                }
            }
            .onFailure {
                if (mySeq != dirLoadSeq) return@onFailure
                SmartEndpointResolver.invalidate()
                if (cachedList == null) errorMsg = it.message ?: "读取目录失败"
            }
        if (mySeq == dirLoadSeq) loading = false
    }
}

/** 只负责有生命周期的订阅和导航；普通事件由会话方法处理，不在组合阶段发网络请求。 */
@Composable
private fun FilesSession.FilesEffects(
    isActiveTab: Boolean,
    onInternalBackActiveChange: (Boolean) -> Unit
) {
    LaunchedEffect(account) {
        MediaPlaybackService.uiState.collect { state ->
            val request = playingRequest ?: return@collect
            if (request.first == state.remotePath && state.isPlaying && state.active) {
                playingRequest = null
                record(state.remotePath, state.remotePath.substringAfterLast('/'),
                    if (state.isVideo) PreviewKind.VIDEO else PreviewKind.AUDIO, request.second)
            } else if (state.errorMessage != null && state.remotePath == request.first) playingRequest = null
        }
    }

    // 拦截网盘内部的系统可预测返回手势：优先退出多选/搜索/回收站/返回上级目录；根目录交由主容器可预测返回首页
    val hasInternalBack = dualSplitSession != null || multiSelectMode || showSearchBar || globalSearchResults != null || isTrashMode || currentPath != "/"
    LaunchedEffect(hasInternalBack) {
        onInternalBackActiveChange(hasInternalBack)
    }

    LaunchedEffect(currentPath) {
        if (currentPath != prevAnimatedPath) {
            prevAnimatedPath = currentPath
            dirEntryScale.snapTo(0.955f)
            dirEntryScale.animateTo(1f, animationSpec = iosBouncySpring())
        }
    }

    PredictiveBackHandler(enabled = isActiveTab && hasInternalBack) { progressFlow ->
        try {
            progressFlow.collect { event ->
                dirBackEdge = event.swipeEdge
                dirBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            when {
                dualSplitSession != null -> dualSplitSession = null
                multiSelectMode -> exitMultiSelect()
                showSearchBar || globalSearchResults != null -> {
                    showSearchBar = false
                    searchQuery = ""
                    globalSearchResults = null
                }
                isTrashMode -> scope.launch { loadDir("/", false) }
                currentPath != "/" -> {
                    val parent = currentPath.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
                    scope.launch { loadDir(parent, false) }
                }
                else -> Unit
            }
            scope.launch {
                if (dirBackProgress.value < 0.05f) dirBackProgress.snapTo(0.42f)
                dirBackProgress.animateTo(0f, animationSpec = iosBouncySpring())
            }
        } catch (e: CancellationException) {
            scope.launch { dirBackProgress.animateTo(0f, animationSpec = iosBouncySpring()) }
        }
    }

    // 连接参数变化才重新选路；搜索、动画和切换弹窗不会触发根目录请求。
    val connKey = remember(
        config.lanHost, config.directHost, config.directTlsPort, config.directUseHttps,
        config.tailscaleHost, config.hubPort, config.hubToken,
        config.nasPort, config.nasUsername, config.nasPassword
    ) {
        listOf(
            config.lanHost, config.directHost, config.directTlsPort, config.directUseHttps,
            config.tailscaleHost, config.hubPort, config.hubToken,
            config.nasPort, config.nasUsername, config.nasPassword
        ).joinToString("|")
    }
    LaunchedEffect(connKey) {
        loadDir("/", false)
        if (activeHost.isNotBlank()) reconcileTrash()
    }

    LaunchedEffect(transferState.finishedVersion) {
        val msg = transferState.finishedMessage
        if (transferState.finishedVersion > 0 && !msg.isNullOrBlank()) {
            longToast(msg)
            loadDir(currentPath, forceRefresh = true)
        }
    }

    LaunchedEffect(pendingCreatedFileToOpen) {
        val pair = pendingCreatedFileToOpen ?: return@LaunchedEffect
        pendingCreatedFileToOpen = null
        // C4: 传入 known = null，强制获取远端真实 remoteModified，使新建空文档首次可直接覆盖保存
        openFileFromWorkspace(fullPath = pair.first, name = pair.second, size = 0L, known = null)
    }
}
