package com.findvideo.app

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.findvideo.app.data.model.DownloadRecordMatcher
import com.findvideo.app.data.model.MediaItemDto
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.model.XMediaEntry
import com.findvideo.app.data.model.XVideoVariant
import com.findvideo.app.data.model.XTweetBundle
import com.findvideo.app.data.network.BiliExtractResult
import com.findvideo.app.data.network.XMediaResolver
import com.findvideo.app.data.storage.FilenameGenerator
import com.findvideo.app.ui.browser.BrowserScreen
import com.findvideo.app.ui.browser.BrowserTabManager
import com.findvideo.app.ui.browser.DownloadLoadingBottomSheet
import com.findvideo.app.ui.browser.MultiMediaSelectBottomSheet
import com.findvideo.app.ui.browser.SelectableXItem
import com.findvideo.app.ui.browser.VideoQualityBottomSheet
import com.findvideo.app.ui.downloads.DownloadedScreen
import com.findvideo.app.ui.downloads.DownloadingScreen
import com.findvideo.app.ui.onboarding.OnboardingScreen
import com.findvideo.app.ui.parser.ParserScreen
import com.findvideo.app.ui.preview.RemoteImagePreviewOverlay
import com.findvideo.app.ui.theme.FindRed
import com.findvideo.app.ui.theme.FindVideoTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var sharedTextState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.WHITE)
        )
        super.onCreate(savedInstanceState)
        extractSharedText(intent)?.let { sharedTextState.value = it }

        val app = application as FindVideoApp
        setContent {
            FindVideoTheme {
                MainRootScreen(
                    app = app,
                    sharedText = sharedTextState.value,
                    onConsumeSharedText = { sharedTextState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSharedText(intent)?.let { sharedTextState.value = it }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            return intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
        }
        return null
    }
}

private sealed class ActiveBrowserSheet {
    abstract val requestId: Long

    data class Loading(
        override val requestId: Long,
        val message: String
    ) : ActiveBrowserSheet()

    data class VideoQuality(
        override val requestId: Long,
        val platform: PlatformType,
        val referer: String,
        val thumbnailUrl: String,
        val durationMillis: Long,
        val filename: String,
        val variants: List<XVideoVariant>
    ) : ActiveBrowserSheet()

    data class MultiSelect(
        override val requestId: Long,
        val platform: PlatformType,
        val referer: String,
        val items: List<SelectableXItem>
    ) : ActiveBrowserSheet()
}

private data class ActiveImagePreview(
    val images: List<MediaItemDto>,
    val initialIndex: Int,
    val onDownload: (MediaItemDto) -> Unit
)

@Composable
private fun MainRootScreen(
    app: FindVideoApp,
    sharedText: String?,
    onConsumeSharedText: () -> Unit
) {
    val configState by app.settingsStore.state.collectAsState()

    if (!configState.onboardingCompleted && sharedText == null) {
        OnboardingScreen(
            settingsStore = app.settingsStore,
            apiClient = app.apiClient,
            storageManager = app.storageManager,
            onCompleted = { /* StateFlow updates automatically */ }
        )
        return
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val browserDrawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var selectedTab by remember { mutableIntStateOf(if (sharedText != null) 1 else 0) }
    var pendingParserText by remember { mutableStateOf(sharedText) }
    var activeSheet by remember { mutableStateOf<ActiveBrowserSheet?>(null) }
    var activeSheetJob by remember { mutableStateOf<Job?>(null) }
    var sheetSeq by remember { mutableLongStateOf(0L) }
    var activeSheetSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var activeImagePreview by remember { mutableStateOf<ActiveImagePreview?>(null) }

    if (sharedText != null && pendingParserText != sharedText) {
        pendingParserText = sharedText
        selectedTab = 1
    }

    val dao = app.database.downloadDao()
    val activeTasks by dao.observeActiveAndFailed().collectAsState(initial = emptyList())
    val completedTasks by dao.observeCompleted().collectAsState(initial = emptyList())
    val unreadCount by dao.observeUnreadCount().collectAsState(initial = 0)

    fun showToast(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    fun showUndoToast(msg: String, actionLabel: String, onUndo: () -> Unit) {
        scope.launch {
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = actionLabel,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                onUndo()
            }
        }
    }

    fun dismissActiveSheet() {
        activeSheetJob?.cancel()
        activeSheetJob = null
        activeSheet = null
        activeSheetSizes = emptyMap()
    }

    fun launchProgressiveSizeFetch(reqId: Long, urls: List<String>) {
        val candidates = urls.distinct().filter {
            it.isNotBlank() && !XMediaResolver.isHlsUrl(it) && !XMediaResolver.isVmapUrl(it)
        }
        if (candidates.isEmpty()) return
        candidates.forEach { url ->
            scope.launch {
                val size = app.apiClient.fetchContentLength(url) ?: return@launch
                if (activeSheet?.requestId == reqId) {
                    activeSheetSizes = activeSheetSizes + (url to size)
                }
            }
        }
    }

    fun openResolvedXTweetSheet(reqId: Long, bundle: XTweetBundle) {
        val media = bundle.media
        if (media.isEmpty()) {
            dismissActiveSheet()
            val msg = if (bundle.hasVideoElement) {
                "未捕获到该广告卡片视频流，请先点击播放 1~2 秒后再点下载按钮"
            } else {
                "未能从该推文中提取到图片或视频，请稍后刷新重试"
            }
            showToast(msg)
            return
        }

        val stem = FilenameGenerator.cleanTitleStem(
            rawText = bundle.text,
            platform = PlatformType.X,
            author = bundle.author,
            shortId = bundle.tweetId,
            maxLength = 30
        )

        if (media.size == 1 && media[0].kind == "image") {
            val single = media[0]
            val filename = FilenameGenerator.buildFilename(stem, single.ext)
            val sourceKey = DownloadRecordMatcher.mediaEntryKey(PlatformType.X, single)
            val downloaded = DownloadRecordMatcher.isDownloaded(completedTasks, single.url, sourceKey)
            activeSheet = ActiveBrowserSheet.MultiSelect(
                requestId = reqId,
                platform = PlatformType.X,
                referer = "https://x.com/",
                items = listOf(
                    SelectableXItem(
                        entry = single,
                        filename = filename,
                        selected = !downloaded,
                        sizeBytes = null,
                        isDownloaded = downloaded,
                        sourceKey = sourceKey
                    )
                )
            )
            launchProgressiveSizeFetch(reqId, listOf(single.url))
            return
        }

        if (media.size == 1 && (media[0].kind == "video" || media[0].kind == "gif")) {
            val entry = media[0]
            val filename = FilenameGenerator.buildFilename(stem, "mp4")
            val rawVariants = entry.variants.ifEmpty {
                listOf(XVideoVariant(label = "最佳画质", url = entry.url))
            }.take(4)
            activeSheet = ActiveBrowserSheet.VideoQuality(
                requestId = reqId,
                platform = PlatformType.X,
                referer = "https://x.com/",
                thumbnailUrl = entry.thumbnailUrl,
                durationMillis = entry.durationMillis.takeIf { it > 0L } ?: bundle.durationMillisHint,
                filename = filename,
                variants = rawVariants
            )
            launchProgressiveSizeFetch(reqId, rawVariants.map { it.url })
            return
        }

        val selectable = media.mapIndexed { idx, entry ->
            val file = FilenameGenerator.buildFilename(
                stem = stem,
                ext = entry.ext,
                index = idx + 1
            )
            val targetUrl = entry.variants.firstOrNull()?.url ?: entry.url
            val sourceKey = DownloadRecordMatcher.mediaEntryKey(PlatformType.X, entry)
            val downloaded = DownloadRecordMatcher.isDownloaded(completedTasks, targetUrl, sourceKey)
            SelectableXItem(
                entry = entry,
                filename = file,
                selected = !downloaded,
                sizeBytes = null,
                isDownloaded = downloaded,
                sourceKey = sourceKey
            )
        }
        activeSheet = ActiveBrowserSheet.MultiSelect(
            requestId = reqId,
            platform = PlatformType.X,
            referer = "https://x.com/",
            items = selectable
        )
        launchProgressiveSizeFetch(
            reqId,
            selectable.map { it.entry.variants.firstOrNull()?.url ?: it.entry.url }
        )
    }

    fun handleTweetMediaClick(
        rawBundle: XTweetBundle,
        observedStreams: com.findvideo.app.data.network.XObservedStreamStore
    ) {
        activeSheetJob?.cancel()
        val reqId = ++sheetSeq
        activeSheetSizes = emptyMap()

        val needsNetworkResolve = rawBundle.media.isEmpty() || rawBundle.media.any { entry ->
            if (entry.kind != "video" && entry.kind != "gif") {
                false
            } else {
                val vars = entry.variants.ifEmpty { listOf(XVideoVariant(label = "", url = entry.url)) }
                val hasVmap = vars.any { XMediaResolver.isVmapUrl(it.url) }
                val onlyHls = vars.isNotEmpty() && vars.all { XMediaResolver.isHlsUrl(it.url) }
                hasVmap || onlyHls
            }
        }

        if (!needsNetworkResolve) {
            openResolvedXTweetSheet(reqId, rawBundle)
            return
        }

        activeSheet = ActiveBrowserSheet.Loading(requestId = reqId, message = "正在解析视频资源...")
        activeSheetJob = scope.launch {
            val resolved = app.xMediaResolver.resolveBundle(rawBundle, observedStreams)
            if (activeSheet?.requestId != reqId) return@launch
            openResolvedXTweetSheet(reqId, resolved)
        }
    }

    fun handleBiliDownloadClick(pageUrl: String) {
        activeSheetJob?.cancel()
        val reqId = ++sheetSeq
        activeSheetSizes = emptyMap()
        activeSheet = ActiveBrowserSheet.Loading(requestId = reqId, message = "正在解析 B站清晰度...")

        activeSheetJob = scope.launch {
            app.biliClient.extractFromPageUrl(pageUrl).onSuccess { result ->
                if (activeSheet?.requestId != reqId) return@onSuccess
                when (result) {
                    is BiliExtractResult.Video -> {
                        val stem = FilenameGenerator.cleanTitleStem(
                            rawText = result.title,
                            platform = PlatformType.BILIBILI,
                            author = result.author,
                            maxLength = 34
                        )
                        val filename = FilenameGenerator.buildFilename(stem, "mp4")
                        if (!result.isLoggedIn) {
                            showToast("未登录状态仅开放部分画质，登录后可解锁 1080P/4K/大会员")
                        }
                        activeSheet = ActiveBrowserSheet.VideoQuality(
                            requestId = reqId,
                            platform = PlatformType.BILIBILI,
                            referer = result.referer,
                            thumbnailUrl = result.thumbnailUrl,
                            durationMillis = result.durationMillis,
                            filename = filename,
                            variants = result.variants
                        )
                    }
                    is BiliExtractResult.Images -> {
                        val stem = FilenameGenerator.cleanTitleStem(
                            rawText = result.title,
                            platform = PlatformType.BILIBILI,
                            author = result.author,
                            maxLength = 34
                        )
                        if (result.entries.size == 1) {
                            val single = result.entries.first()
                            val filename = FilenameGenerator.buildFilename(stem, single.ext)
                            val sourceKey = DownloadRecordMatcher.mediaEntryKey(PlatformType.BILIBILI, single)
                            val downloaded = DownloadRecordMatcher.isDownloaded(completedTasks, single.url, sourceKey)
                            activeSheet = ActiveBrowserSheet.MultiSelect(
                                requestId = reqId,
                                platform = PlatformType.BILIBILI,
                                referer = result.referer,
                                items = listOf(
                                    SelectableXItem(
                                        entry = single,
                                        filename = filename,
                                        selected = !downloaded,
                                        isDownloaded = downloaded,
                                        sourceKey = sourceKey
                                    )
                                )
                            )
                        } else {
                            val selectable = result.entries.mapIndexed { idx, entry ->
                                val sourceKey = DownloadRecordMatcher.mediaEntryKey(PlatformType.BILIBILI, entry)
                                val targetUrl = entry.variants.firstOrNull()?.url ?: entry.url
                                val downloaded = DownloadRecordMatcher.isDownloaded(completedTasks, targetUrl, sourceKey)
                                SelectableXItem(
                                    entry = entry,
                                    filename = FilenameGenerator.buildFilename(stem, entry.ext, index = idx + 1),
                                    selected = !downloaded,
                                    isDownloaded = downloaded,
                                    sourceKey = sourceKey
                                )
                            }
                            activeSheet = ActiveBrowserSheet.MultiSelect(
                                requestId = reqId,
                                platform = PlatformType.BILIBILI,
                                referer = result.referer,
                                items = selectable
                            )
                        }
                    }
                }
            }.onFailure { err ->
                if (activeSheet?.requestId != reqId) return@onFailure
                dismissActiveSheet()
                showToast(err.message ?: "B站资源提取失败")
            }
        }
    }

    lateinit var tabManagerRef: BrowserTabManager
    val tabManager = remember {
        BrowserTabManager(
            context = app,
            browserDataStore = app.browserDataStore,
            onTweetClicked = { bundle ->
                handleTweetMediaClick(bundle, tabManagerRef.observedXStreams)
            },
            onBiliDownloadClicked = { pageUrl ->
                handleBiliDownloadClick(pageUrl)
            },
            onPageVisited = { visitedUrl, visitedTitle ->
                app.browserDataStore.recordVisit(visitedUrl, visitedTitle)
            }
        ).also { tabManagerRef = it }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, tabManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                tabManager.persistSessionNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            tabManager.persistSessionNow()
            tabManager.destroyAll()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = {
                        if (selectedTab == 0) {
                            scope.launch {
                                if (browserDrawerState.isOpen) browserDrawerState.close()
                                else browserDrawerState.open()
                            }
                        } else {
                            selectedTab = 0
                        }
                    },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (tabManager.tabs.size > 1) {
                                    Badge { Text("${tabManager.tabs.size}") }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Layers, contentDescription = "浏览")
                        }
                    },
                    label = { Text("浏览") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = {
                        scope.launch { if (browserDrawerState.isOpen) browserDrawerState.close() }
                        selectedTab = 1
                    },
                    icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = "解析") },
                    label = { Text("解析") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = {
                        scope.launch { if (browserDrawerState.isOpen) browserDrawerState.close() }
                        selectedTab = 2
                    },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (activeTasks.isNotEmpty()) {
                                    Badge { Text("${activeTasks.size}") }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = "下载中")
                        }
                    },
                    label = { Text("下载中") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = {
                        scope.launch {
                            if (browserDrawerState.isOpen) browserDrawerState.close()
                            dao.clearAllUnread()
                        }
                        selectedTab = 3
                    },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (unreadCount > 0) {
                                    Badge(containerColor = FindRed, contentColor = Color.White) {
                                        Text("$unreadCount")
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Folder, contentDescription = "已下载")
                        }
                    },
                    label = { Text("已下载") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> BrowserScreen(
                    tabManager = tabManager,
                    drawerState = browserDrawerState,
                    browserDataStore = app.browserDataStore,
                    hasBiliCookie = app.biliClient.hasLoggedInSession(),
                    hasBackendUrl = configState.activeBaseUrl.isNotBlank(),
                    onSyncBiliCookieToBackend = {
                        scope.launch {
                            val cookie = app.biliClient.getMergedBilibiliCookie()
                            app.apiClient.syncBilibiliCookie(cookie)
                                .onSuccess { showToast("已将 B站登录态同步至后端服务器") }
                                .onFailure { showToast(it.message ?: "同步失败") }
                        }
                    },
                    onSendExternalUrlToParser = { extUrl ->
                        pendingParserText = extUrl
                        selectedTab = 1
                    },
                    onShowMessage = ::showToast,
                    onShowUndoMessage = ::showUndoToast
                )
                1 -> ParserScreen(
                    pendingSharedText = pendingParserText,
                    onConsumeSharedText = {
                        pendingParserText = null
                        onConsumeSharedText()
                    },
                    settingsStore = app.settingsStore,
                    apiClient = app.apiClient,
                    downloadManager = app.downloadManager,
                    completedTasks = completedTasks,
                    onShowMessage = ::showToast,
                    onOpenImagePreview = { images, idx, onDownload ->
                        activeImagePreview = ActiveImagePreview(images, idx, onDownload)
                    }
                )
                2 -> DownloadingScreen(
                    tasks = activeTasks,
                    downloadManager = app.downloadManager
                )
                3 -> DownloadedScreen(
                    items = completedTasks,
                    dao = dao,
                    storageManager = app.storageManager,
                    onShowMessage = ::showToast,
                    onShowUndoMessage = ::showUndoToast
                )
            }
        }
    }

        activeImagePreview?.let { preview ->
            RemoteImagePreviewOverlay(
                images = preview.images,
                initialIndex = preview.initialIndex,
                baseUrl = configState.activeBaseUrl.trimEnd('/'),
                cookie = configState.sessionCookie,
                onDownload = preview.onDownload,
                onDismiss = { activeImagePreview = null }
            )
        }
    }

    when (val sheet = activeSheet) {
        is ActiveBrowserSheet.Loading -> {
            DownloadLoadingBottomSheet(
                message = sheet.message,
                onDismiss = ::dismissActiveSheet
            )
        }
        is ActiveBrowserSheet.VideoQuality -> {
            VideoQualityBottomSheet(
                sheetId = sheet.requestId,
                thumbnailUrl = sheet.thumbnailUrl,
                durationMillis = sheet.durationMillis,
                defaultFilename = sheet.filename,
                variants = sheet.variants,
                sizeMap = activeSheetSizes,
                isVariantDownloaded = { variant ->
                    val key = DownloadRecordMatcher.videoVariantKey(sheet.platform, sheet.referer, variant)
                    DownloadRecordMatcher.isDownloaded(completedTasks, variant.url, key)
                },
                onDismiss = ::dismissActiveSheet,
                onDownload = { chosenVariant, finalName ->
                    dismissActiveSheet()
                    val key = DownloadRecordMatcher.videoVariantKey(sheet.platform, sheet.referer, chosenVariant)
                    app.downloadManager.enqueue(
                        url = chosenVariant.url,
                        platform = sheet.platform,
                        mediaType = "video",
                        mimeType = "video/mp4",
                        filename = finalName,
                        thumbnailUrl = sheet.thumbnailUrl,
                        referer = sheet.referer,
                        audioUrl = chosenVariant.audioUrl,
                        sourceKey = key,
                        useWebViewCookie = true
                    )
                    showToast("已开始下载：$finalName")
                }
            )
        }
        is ActiveBrowserSheet.MultiSelect -> {
            MultiMediaSelectBottomSheet(
                sheetId = sheet.requestId,
                initialItems = sheet.items,
                sizeMap = activeSheetSizes,
                onDismiss = ::dismissActiveSheet,
                onDownloadSelected = { chosenItems ->
                    dismissActiveSheet()
                    chosenItems.forEach { item ->
                        val isVideo = item.entry.kind != "image"
                        val dlUrl = item.entry.variants.firstOrNull()?.url ?: item.entry.url
                        val mime = if (isVideo) "video/mp4" else "image/${if (item.entry.ext == "jpg") "jpeg" else item.entry.ext}"
                        app.downloadManager.enqueue(
                            url = dlUrl,
                            platform = sheet.platform,
                            mediaType = if (isVideo) "video" else "image",
                            mimeType = mime,
                            filename = item.filename,
                            thumbnailUrl = item.entry.thumbnailUrl.ifBlank { item.entry.url },
                            referer = sheet.referer,
                            sourceKey = item.sourceKey,
                            useWebViewCookie = true
                        )
                    }
                    showToast("已将 ${chosenItems.size} 个文件加入下载队列")
                }
            )
        }
        null -> Unit
    }
}
