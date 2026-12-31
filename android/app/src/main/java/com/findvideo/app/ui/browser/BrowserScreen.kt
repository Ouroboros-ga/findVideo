package com.findvideo.app.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.findvideo.app.data.prefs.BrowserDataStore
import com.findvideo.app.data.prefs.HomeShortcutEntry
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindBlueSoft
import com.findvideo.app.ui.theme.FindBorder
import com.findvideo.app.ui.theme.FindMuted
import com.findvideo.app.ui.theme.FindRed
import kotlinx.coroutines.launch

private val BiliPink = Color(0xFFFB7299)
private val HeaderInk = Color(0xFF0F172A)
private val HeaderPillBg = Color(0xFFEEF1F8)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    tabManager: BrowserTabManager,
    drawerState: DrawerState,
    browserDataStore: BrowserDataStore,
    hasBiliCookie: Boolean,
    hasBackendUrl: Boolean,
    onSyncBiliCookieToBackend: () -> Unit,
    onSendExternalUrlToParser: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    onShowUndoMessage: (message: String, actionLabel: String, onUndo: () -> Unit) -> Unit = { msg, _, _ -> onShowMessage(msg) }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val activeTab = tabManager.activeTab()

    val historyEntries by browserDataStore.history.collectAsState()
    val bookmarkEntries by browserDataStore.bookmarks.collectAsState()
    val homeShortcuts by browserDataStore.homeShortcuts.collectAsState()
    val existingShortcutUrlKeys = remember(homeShortcuts) {
        homeShortcuts.map { BrowserDataStore.canonicalUrlKey(it.url) }.toSet()
    }

    var addressText by remember(activeTab?.id, activeTab?.url) {
        mutableStateOf(if (activeTab?.isHomePage == true) "" else activeTab?.url.orEmpty())
    }
    var addressFocused by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showAddBookmarkDialog by remember { mutableStateOf(false) }
    var addBookmarkPresetTitle by remember { mutableStateOf("") }
    var addBookmarkPresetUrl by remember { mutableStateOf("") }
    var activeShortcutMenu by remember { mutableStateOf<HomeShortcutEntry?>(null) }
    var editingShortcut by remember { mutableStateOf<HomeShortcutEntry?>(null) }
    var showShortcutDialog by remember { mutableStateOf(false) }

    fun togglePinTab(tab: BrowserTab) {
        if (tab.isHomePage) return
        val key = BrowserDataStore.canonicalUrlKey(tab.url)
        if (key in existingShortcutUrlKeys) {
            val removed = browserDataStore.removeShortcutByUrl(tab.url)
            if (removed != null) {
                onShowUndoMessage("已从首页移除「${removed.second.title}」", "撤销") {
                    browserDataStore.restoreShortcut(removed.second, removed.first)
                }
            }
        } else {
            val saved = browserDataStore.addOrUpdateShortcut(tab.title, tab.url)
            onShowMessage("已添加到首页快捷页：${saved.title}")
        }
    }

    LaunchedEffect(activeTab?.url) {
        if (!addressFocused) {
            addressText = if (activeTab?.isHomePage == true) "" else activeTab?.url.orEmpty()
        }
    }

    BackHandler(enabled = drawerState.isOpen || activeTab?.canGoBack == true) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            tabManager.goBack()
        }
    }

    val currentPageUrl = activeTab?.takeIf { !it.isHomePage }?.url
    val isCurrentBookmarked = currentPageUrl != null && bookmarkEntries.any { it.url == currentPageUrl }
    val isDesktopMode = activeTab?.isDesktopMode == true

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color.White,
                modifier = Modifier.width(312.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(16.dp)
                ) {
                    Text(
                        text = "标签",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Top quick-create buttons: 新建空标签页 | X | B站
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                tabManager.createNewTab(BrowserTab.URL_HOME)
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1.4f)
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("新建空标签页", maxLines = 1, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                tabManager.createNewTab(BrowserTab.URL_X_HOME)
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.Black),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("X", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                tabManager.createNewTab(BrowserTab.URL_BILI_HOME)
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BiliPink),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("B站", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(tabManager.tabs, key = { it.id }) { tab ->
                            val isSelected = tab.id == tabManager.activeTabId.value
                            val isPinnedToHome = !tab.isHomePage &&
                                BrowserDataStore.canonicalUrlKey(tab.url) in existingShortcutUrlKeys
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) FindBlueSoft else Color(0xFFF8FAFC),
                                border = if (isSelected) BorderStroke(1.dp, FindBlue.copy(alpha = 0.35f)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            tabManager.selectTab(tab.id)
                                            scope.launch { drawerState.close() }
                                        },
                                        onLongClick = {
                                            if (!tab.isHomePage) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                togglePinTab(tab)
                                            }
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                when {
                                                    tab.isBilibili -> BiliPink
                                                    tab.isX -> Color.Black
                                                    else -> FindBlue
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        when {
                                            tab.isBilibili -> Text("B", color = Color.White, fontWeight = FontWeight.Bold)
                                            tab.isX -> Text("X", color = Color.White, fontWeight = FontWeight.Bold)
                                            tab.isHomePage -> Icon(Icons.Outlined.Home, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                            else -> Icon(Icons.Outlined.Public, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tab.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (tab.isHomePage) "空白主页" else tab.url,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = FindMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (!tab.isHomePage) {
                                        IconButton(
                                            onClick = { togglePinTab(tab) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isPinnedToHome) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                                contentDescription = "添加到首页快捷页",
                                                tint = if (isPinnedToHome) FindBlue else FindMuted,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { tabManager.closeTab(tab.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "关闭标签", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (hasBiliCookie && hasBackendUrl) {
                        OutlinedButton(
                            onClick = {
                                onSyncBiliCookieToBackend()
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, BiliPink.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.Sync, contentDescription = null, tint = BiliPink, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("同步 B站登录态", color = BiliPink)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    // Page history controls: 后退 (<-) | 前进 (->) | 刷新
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                tabManager.goBack()
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, FindBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "网页后退", modifier = Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = {
                                tabManager.goForward()
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, FindBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "网页前进", modifier = Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = {
                                tabManager.reload()
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, FindBorder),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "刷新当前页", modifier = Modifier.size(18.dp))
                        }
                    }

                    TextButton(
                        onClick = { tabManager.closeOtherTabs() },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("关闭其他标签", color = FindMuted)
                    }
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Prototype 2 top browser header bar (without feedback button; auto-hides on web scroll)
                AnimatedVisibility(
                    visible = activeTab == null ||
                        activeTab.isHomePage ||
                        tabManager.showAddressBar.value ||
                        addressFocused ||
                        menuExpanded,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Surface(
                        color = Color.White,
                        shadowElevation = 1.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            // 1. Tab switcher square badge [N]
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { scope.launch { drawerState.open() } },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .border(
                                            width = 2.dp,
                                            color = HeaderInk,
                                            shape = RoundedCornerShape(5.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${tabManager.tabs.size.coerceAtMost(99)}",
                                        color = HeaderInk,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 11.sp
                                    )
                                }
                            }

                            // 2. Home button
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    tabManager.navigateActiveTabToHome()
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Home,
                                    contentDescription = "主页",
                                    tint = HeaderInk,
                                    modifier = Modifier.size(23.dp)
                                )
                            }

                            // 3. Pill URL bar with inline refresh / clear
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = HeaderPillBg,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (addressFocused) FindBlue else Color.Transparent
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.weight(1f),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (addressText.isEmpty()) {
                                            Text(
                                                text = "输入网址或搜索",
                                                color = FindMuted,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        BasicTextField(
                                            value = addressText,
                                            onValueChange = { addressText = it },
                                            singleLine = true,
                                            textStyle = TextStyle(
                                                color = HeaderInk,
                                                fontSize = 14.sp
                                            ),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                            keyboardActions = KeyboardActions(
                                                onGo = {
                                                    focusManager.clearFocus()
                                                    tabManager.navigateActiveTab(addressText)
                                                }
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onFocusChanged { fs ->
                                                    addressFocused = fs.isFocused
                                                    if (!fs.isFocused) {
                                                        addressText = if (activeTab?.isHomePage == true) "" else activeTab?.url.orEmpty()
                                                    }
                                                }
                                        )
                                    }

                                    if (addressFocused && addressText.isNotEmpty()) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "清除网址",
                                            tint = FindMuted,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clickable { addressText = "" }
                                        )
                                    } else if (activeTab != null && !activeTab.isHomePage) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = "刷新当前页",
                                            tint = HeaderInk,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clickable {
                                                    focusManager.clearFocus()
                                                    tabManager.reload()
                                                }
                                        )
                                    }
                                }
                            }

                            // 4. Overflow menu (⋮) matching Prototype 3 (no feedback button, no ads)
                            Box {
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "更多选项",
                                        tint = HeaderInk
                                    )
                                }

                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                    containerColor = Color.White,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.width(224.dp)
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("新建标签", fontSize = 15.sp, color = HeaderInk) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.AddBox, contentDescription = null, tint = FindMuted)
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            tabManager.createNewTab(BrowserTab.URL_HOME)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("分享", fontSize = 15.sp, color = HeaderInk) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Share, contentDescription = null, tint = FindMuted)
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            if (currentPageUrl.isNullOrBlank()) {
                                                onShowMessage("当前为主页，无可分享链接")
                                            } else {
                                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, activeTab?.title.orEmpty())
                                                    putExtra(Intent.EXTRA_TEXT, currentPageUrl)
                                                }
                                                context.startActivity(Intent.createChooser(sendIntent, "分享网页"))
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("历史记录", fontSize = 15.sp, color = HeaderInk) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.History, contentDescription = null, tint = FindMuted)
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            showHistorySheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("复制链接", fontSize = 15.sp, color = HeaderInk) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = FindMuted)
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            if (currentPageUrl.isNullOrBlank()) {
                                                onShowMessage("当前为主页，暂无网页链接")
                                            } else {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("url", currentPageUrl))
                                                onShowMessage("已复制链接")
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("书签列表", fontSize = 15.sp, color = HeaderInk) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.BookmarkBorder, contentDescription = null, tint = FindMuted)
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            showBookmarksSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (isCurrentBookmarked) "已添加书签" else "添加书签",
                                                fontSize = 15.sp,
                                                color = if (isCurrentBookmarked) FindBlue else HeaderInk
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isCurrentBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd,
                                                contentDescription = null,
                                                tint = if (isCurrentBookmarked) FindBlue else FindMuted
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            if (isCurrentBookmarked && currentPageUrl != null) {
                                                browserDataStore.removeBookmarkByUrl(currentPageUrl)
                                                onShowMessage("已移除书签")
                                            } else {
                                                addBookmarkPresetTitle = activeTab?.takeIf { !it.isHomePage }?.title.orEmpty()
                                                addBookmarkPresetUrl = currentPageUrl.orEmpty()
                                                showAddBookmarkDialog = true
                                            }
                                        }
                                    )
                                    HorizontalDivider(color = FindBorder.copy(alpha = 0.6f))
                                    DropdownMenuItem(
                                        text = { Text("电脑版网页", fontSize = 15.sp, color = HeaderInk) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.DesktopWindows,
                                                contentDescription = null,
                                                tint = if (isDesktopMode) FindBlue else FindMuted
                                            )
                                        },
                                        trailingIcon = {
                                            Checkbox(
                                                checked = isDesktopMode,
                                                onCheckedChange = null
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            val enabled = tabManager.toggleDesktopMode()
                                            onShowMessage(if (enabled) "已切换为电脑版网页" else "已切换为移动版网页")
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Body content: Home page or active WebView
                if (activeTab == null || activeTab.isHomePage) {
                    BrowserHomePage(
                        shortcuts = homeShortcuts,
                        modifier = Modifier.weight(1f),
                        onNavigate = { target ->
                            focusManager.clearFocus()
                            tabManager.navigateActiveTab(target)
                        },
                        onAddShortcutClick = {
                            editingShortcut = null
                            showShortcutDialog = true
                        },
                        onLongPressShortcut = { shortcut ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            activeShortcutMenu = shortcut
                        }
                    )
                } else {
                    val currentId = tabManager.activeTabId.value
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        key(currentId) {
                            AndroidView(
                                factory = { ctx ->
                                    FrameLayout(ctx).apply {
                                        val wv = tabManager.getOrCreateWebView(currentId)
                                        (wv.parent as? ViewGroup)?.removeView(wv)
                                        addView(
                                            wv,
                                            FrameLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            // External link quick handoff bar
            val extUrl = tabManager.externalUrlBanner.value
            if (!extUrl.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = HeaderInk,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(14.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "检测到媒体链接，可转交解析台提取",
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSendExternalUrlToParser(extUrl) },
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Icon(Icons.Outlined.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("发送到「解析」")
                        }
                    }
                }
            }
        }
    }

    if (showHistorySheet) {
        BrowserHistorySheet(
            history = historyEntries,
            onSelectUrl = { targetUrl ->
                showHistorySheet = false
                focusManager.clearFocus()
                tabManager.navigateActiveTab(targetUrl)
            },
            onDeleteItem = { url -> browserDataStore.deleteHistory(url) },
            onClearAll = {
                browserDataStore.clearHistory()
                onShowMessage("已清空浏览历史")
            },
            onDismiss = { showHistorySheet = false }
        )
    }

    if (showBookmarksSheet) {
        BrowserBookmarksSheet(
            bookmarks = bookmarkEntries,
            onSelectUrl = { targetUrl ->
                showBookmarksSheet = false
                focusManager.clearFocus()
                tabManager.navigateActiveTab(targetUrl)
            },
            onAddClick = {
                showBookmarksSheet = false
                addBookmarkPresetTitle = activeTab?.takeIf { !it.isHomePage }?.title.orEmpty()
                addBookmarkPresetUrl = currentPageUrl.orEmpty()
                showAddBookmarkDialog = true
            },
            onDeleteBookmark = { id -> browserDataStore.removeBookmark(id) },
            onDismiss = { showBookmarksSheet = false }
        )
    }

    if (showAddBookmarkDialog) {
        AddBookmarkDialog(
            initialTitle = addBookmarkPresetTitle,
            initialUrl = addBookmarkPresetUrl,
            onDismiss = { showAddBookmarkDialog = false },
            onConfirm = { title, url ->
                browserDataStore.addBookmark(title, url)
                showAddBookmarkDialog = false
                onShowMessage("已添加到书签")
            }
        )
    }

    activeShortcutMenu?.let { shortcut ->
        HomeShortcutActionSheet(
            shortcut = shortcut,
            onOpenInNewTab = {
                activeShortcutMenu = null
                tabManager.createNewTab(shortcut.url)
            },
            onEdit = {
                activeShortcutMenu = null
                editingShortcut = shortcut
                showShortcutDialog = true
            },
            onDelete = {
                activeShortcutMenu = null
                val removed = browserDataStore.removeShortcut(shortcut.id)
                if (removed != null) {
                    onShowUndoMessage("已删除快捷方式「${shortcut.title}」", "撤销") {
                        browserDataStore.restoreShortcut(removed.second, removed.first)
                    }
                }
            },
            onDismiss = { activeShortcutMenu = null }
        )
    }

    if (showShortcutDialog) {
        val openWebTabs = tabManager.tabs.filter { !it.isHomePage }
        AddOrEditHomeShortcutDialog(
            editing = editingShortcut,
            openWebTabs = openWebTabs,
            existingUrlKeys = existingShortcutUrlKeys,
            onDismiss = {
                showShortcutDialog = false
                editingShortcut = null
            },
            onConfirm = { title, url ->
                val saved = browserDataStore.addOrUpdateShortcut(
                    title = title,
                    url = url,
                    existingId = editingShortcut?.id
                )
                showShortcutDialog = false
                val wasEdit = editingShortcut != null
                editingShortcut = null
                onShowMessage(if (wasEdit) "已更新「${saved.title}」" else "已添加到首页快捷页：${saved.title}")
            },
            onQuickAddTab = { tab ->
                val saved = browserDataStore.addOrUpdateShortcut(tab.title, tab.url)
                onShowMessage("已添加到首页快捷页：${saved.title}")
            },
            onResetDefaults = {
                browserDataStore.resetDefaultShortcuts()
                showShortcutDialog = false
                editingShortcut = null
                onShowMessage("已恢复默认快捷页")
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserHomePage(
    shortcuts: List<HomeShortcutEntry>,
    modifier: Modifier = Modifier,
    onNavigate: (String) -> Unit,
    onAddShortcutClick: () -> Unit,
    onLongPressShortcut: (HomeShortcutEntry) -> Unit
) {
    var query by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFFF8FAFC))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "拾光",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = HeaderInk
        )

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("输入网址或搜索") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotBlank()) {
                    TextButton(onClick = { onNavigate(query) }) {
                        Text("前往")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(999.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onNavigate(query) }),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(28.dp))

        val tiles: List<HomeShortcutEntry?> = shortcuts + null
        val rows = tiles.chunked(4)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { shortcut ->
                        if (shortcut != null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(
                                        onClick = { onNavigate(shortcut.url) },
                                        onLongClick = { onLongPressShortcut(shortcut) }
                                    )
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(Color(shortcut.colorHex)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = shortcut.badgeText.ifBlank {
                                            BrowserDataStore.deriveBadgeText(shortcut.title, shortcut.url)
                                        },
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                }
                                Text(
                                    text = shortcut.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF334155),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onAddShortcutClick() }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFE2E8F0)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "添加快捷方式",
                                        tint = Color(0xFF334155),
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Text(
                                    text = "添加",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF475569),
                                    maxLines = 1,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                    repeat(4 - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
