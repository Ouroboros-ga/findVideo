package com.findvideo.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.model.XMediaEntry
import com.findvideo.app.data.model.XTweetBundle
import com.findvideo.app.data.storage.FilenameGenerator
import com.findvideo.app.ui.browser.BrowserScreen
import com.findvideo.app.ui.browser.BrowserTabManager
import com.findvideo.app.ui.browser.MultiMediaSelectBottomSheet
import com.findvideo.app.ui.browser.SelectableXItem
import com.findvideo.app.ui.browser.VideoQualityBottomSheet
import com.findvideo.app.ui.downloads.DownloadedScreen
import com.findvideo.app.ui.downloads.DownloadingScreen
import com.findvideo.app.ui.onboarding.OnboardingScreen
import com.findvideo.app.ui.parser.ParserScreen
import com.findvideo.app.ui.theme.FindRed
import com.findvideo.app.ui.theme.FindVideoTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var sharedTextState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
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

private sealed class ActiveXSheet {
    data class VideoQuality(
        val entry: XMediaEntry,
        val filename: String,
        val variants: List<com.findvideo.app.data.model.XVideoVariant>
    ) : ActiveXSheet()

    data class MultiSelect(
        val items: List<SelectableXItem>
    ) : ActiveXSheet()
}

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
    var selectedTab by remember { mutableIntStateOf(if (sharedText != null) 1 else 0) }
    var pendingParserText by remember { mutableStateOf(sharedText) }
    var activeXSheet by remember { mutableStateOf<ActiveXSheet?>(null) }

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

    fun handleTweetMediaClick(bundle: XTweetBundle) {
        val media = bundle.media
        if (media.isEmpty()) {
            showToast("未能从该推文中提取到图片或视频，请稍后刷新重试")
            return
        }
        val stem = FilenameGenerator.cleanTitleStem(
            rawText = bundle.text,
            platform = PlatformType.X,
            author = bundle.author,
            shortId = bundle.tweetId,
            maxLength = 30
        )

        // Case A: Single image -> direct background download without interrupting scroll
        if (media.size == 1 && media[0].kind == "image") {
            val single = media[0]
            val filename = FilenameGenerator.buildFilename(stem, single.ext)
            app.downloadManager.enqueue(
                url = single.url,
                platform = PlatformType.X,
                mediaType = "image",
                mimeType = "image/${if (single.ext == "jpg") "jpeg" else single.ext}",
                filename = filename,
                thumbnailUrl = single.thumbnailUrl.ifBlank { single.url },
                referer = "https://x.com/",
                useWebViewCookie = true
            )
            showToast("已加入下载：$filename")
            return
        }

        // Case B: Single video or GIF -> fetch HEAD sizes concurrently & open quality sheet
        if (media.size == 1 && (media[0].kind == "video" || media[0].kind == "gif")) {
            val entry = media[0]
            val filename = FilenameGenerator.buildFilename(stem, "mp4")
            val rawVariants = entry.variants.ifEmpty {
                listOf(com.findvideo.app.data.model.XVideoVariant(label = "最佳画质", url = entry.url))
            }
            scope.launch {
                val withSizes = rawVariants.take(4).map { v ->
                    async {
                        val size = app.apiClient.fetchContentLength(v.url)
                        v.copy(sizeBytes = size)
                    }
                }.awaitAll()
                activeXSheet = ActiveXSheet.VideoQuality(
                    entry = entry,
                    filename = filename,
                    variants = withSizes
                )
            }
            return
        }

        // Case C: Multi-image or mixed tweet -> fetch sizes and open multi-select sheet
        scope.launch {
            val selectable = media.mapIndexed { idx, entry ->
                async {
                    val file = FilenameGenerator.buildFilename(
                        stem = stem,
                        ext = entry.ext,
                        index = idx + 1
                    )
                    val targetUrl = entry.variants.firstOrNull()?.url ?: entry.url
                    val size = app.apiClient.fetchContentLength(targetUrl)
                    SelectableXItem(
                        entry = entry,
                        filename = file,
                        selected = true,
                        sizeBytes = size
                    )
                }
            }.awaitAll()
            activeXSheet = ActiveXSheet.MultiSelect(selectable)
        }
    }

    val tabManager = remember {
        BrowserTabManager(app) { bundle ->
            scope.launch { handleTweetMediaClick(bundle) }
        }
    }

    DisposableEffect(Unit) {
        onDispose { tabManager.destroyAll() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Outlined.Layers, contentDescription = "浏览") },
                    label = { Text("浏览") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = "解析") },
                    label = { Text("解析") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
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
                        selectedTab = 3
                        scope.launch { dao.clearAllUnread() }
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
                    onSendExternalUrlToParser = { extUrl ->
                        pendingParserText = extUrl
                        selectedTab = 1
                    }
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
                    onShowMessage = ::showToast
                )
                2 -> DownloadingScreen(
                    tasks = activeTasks,
                    downloadManager = app.downloadManager
                )
                3 -> DownloadedScreen(
                    items = completedTasks,
                    dao = dao,
                    storageManager = app.storageManager,
                    onShowMessage = ::showToast
                )
            }
        }
    }

    when (val sheet = activeXSheet) {
        is ActiveXSheet.VideoQuality -> {
            VideoQualityBottomSheet(
                thumbnailUrl = sheet.entry.thumbnailUrl,
                durationMillis = sheet.entry.durationMillis,
                defaultFilename = sheet.filename,
                variants = sheet.variants,
                onDismiss = { activeXSheet = null },
                onDownload = { chosenVariant, finalName ->
                    activeXSheet = null
                    app.downloadManager.enqueue(
                        url = chosenVariant.url,
                        platform = PlatformType.X,
                        mediaType = "video",
                        mimeType = "video/mp4",
                        filename = finalName,
                        thumbnailUrl = sheet.entry.thumbnailUrl,
                        referer = "https://x.com/",
                        useWebViewCookie = true
                    )
                    showToast("已开始下载：$finalName")
                }
            )
        }
        is ActiveXSheet.MultiSelect -> {
            MultiMediaSelectBottomSheet(
                initialItems = sheet.items,
                onDismiss = { activeXSheet = null },
                onDownloadSelected = { chosenItems ->
                    activeXSheet = null
                    chosenItems.forEach { item ->
                        val isVideo = item.entry.kind != "image"
                        val dlUrl = item.entry.variants.firstOrNull()?.url ?: item.entry.url
                        val mime = if (isVideo) "video/mp4" else "image/${if (item.entry.ext == "jpg") "jpeg" else item.entry.ext}"
                        app.downloadManager.enqueue(
                            url = dlUrl,
                            platform = PlatformType.X,
                            mediaType = if (isVideo) "video" else "image",
                            mimeType = mime,
                            filename = item.filename,
                            thumbnailUrl = item.entry.thumbnailUrl.ifBlank { item.entry.url },
                            referer = "https://x.com/",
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
