package com.findvideo.app.ui.browser

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerState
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindBlueSoft
import com.findvideo.app.ui.theme.FindBorder
import com.findvideo.app.ui.theme.FindMuted
import com.findvideo.app.ui.theme.FindRed
import kotlinx.coroutines.launch

private val BiliPink = Color(0xFFFB7299)

private data class HomeBookmark(
    val title: String,
    val badge: String,
    val badgeColor: Color,
    val url: String
)

private val HOME_BOOKMARKS = listOf(
    HomeBookmark("X", "X", Color.Black, BrowserTab.URL_X_HOME),
    HomeBookmark("B站 PC", "B", BiliPink, BrowserTab.URL_BILI_HOME),
    HomeBookmark("YouTube", "Y", Color(0xFFE11D48), "https://m.youtube.com/"),
    HomeBookmark("抖音", "抖", Color(0xFF1E293B), "https://www.douyin.com/"),
    HomeBookmark("小红书", "红", FindRed, "https://www.xiaohongshu.com/")
)

@Composable
fun BrowserScreen(
    tabManager: BrowserTabManager,
    drawerState: DrawerState,
    hasBiliCookie: Boolean,
    hasBackendUrl: Boolean,
    onSyncBiliCookieToBackend: () -> Unit,
    onSendExternalUrlToParser: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val activeTab = tabManager.activeTab()

    var addressText by remember(activeTab?.id, activeTab?.url) {
        mutableStateOf(if (activeTab?.isHomePage == true) "" else activeTab?.url.orEmpty())
    }
    var addressFocused by remember { mutableStateOf(false) }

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
                        text = "标签页与工具",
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
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) FindBlueSoft else Color(0xFFF8FAFC),
                                border = if (isSelected) BorderStroke(1.dp, FindBlue.copy(alpha = 0.35f)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        tabManager.selectTab(tab.id)
                                        scope.launch { drawerState.close() }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                            Text("同步 B站登录态到后端", color = BiliPink)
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
            if (activeTab == null || activeTab.isHomePage) {
                BrowserHomePage(
                    onNavigate = { target ->
                        focusManager.clearFocus()
                        tabManager.navigateActiveTab(target)
                    }
                )
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Auto-collapsing clean browser address bar (no X/Bilibili switcher or refresh button here)
                    AnimatedVisibility(
                        visible = tabManager.showAddressBar.value || addressFocused,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        Surface(
                            color = Color.White,
                            shadowElevation = 2.dp
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color(0xFFF1F5F9),
                                    border = BorderStroke(1.dp, if (addressFocused) FindBlue else Color.Transparent),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Public,
                                            contentDescription = null,
                                            tint = FindMuted,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        BasicTextField(
                                            value = addressText,
                                            onValueChange = { addressText = it },
                                            singleLine = true,
                                            textStyle = TextStyle(
                                                color = Color(0xFF0F172A),
                                                fontSize = 13.sp
                                            ),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                            keyboardActions = KeyboardActions(
                                                onGo = {
                                                    focusManager.clearFocus()
                                                    tabManager.navigateActiveTab(addressText)
                                                }
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .onFocusChanged { fs ->
                                                    addressFocused = fs.isFocused
                                                    if (!fs.isFocused) {
                                                        addressText = activeTab.url
                                                    }
                                                }
                                        )
                                        if (addressFocused && addressText.isNotEmpty()) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "清除网址",
                                                tint = FindMuted,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable { addressText = "" }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Active WebView container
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
                    color = Color(0xFF0F172A),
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
}

@Composable
private fun BrowserHomePage(
    onNavigate: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF8FAFC))
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "拾光浏览器",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF0F172A)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "标准浏览 · X 与 B站（PC桌面端）已内置一键下载",
            style = MaterialTheme.typography.bodySmall,
            color = FindMuted
        )

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("输入网址（如 www.bilibili.com）或搜索内容") },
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

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            HOME_BOOKMARKS.forEach { bm ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onNavigate(bm.url) }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(bm.badgeColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = bm.badge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                    Text(
                        text = bm.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF334155)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(32.dp))
        Text(
            text = "提示：再次点击底部「浏览」Tab 可展开多标签、刷新与前进/后退",
            style = MaterialTheme.typography.labelSmall,
            color = FindMuted
        )
    }
}
