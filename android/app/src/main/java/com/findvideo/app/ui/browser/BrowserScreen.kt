package com.findvideo.app.ui.browser

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.findvideo.app.ui.theme.FindBlue
import com.findvideo.app.ui.theme.FindBlueSoft
import com.findvideo.app.ui.theme.FindBorder
import com.findvideo.app.ui.theme.FindMuted
import kotlinx.coroutines.launch

private val BiliPink = Color(0xFFFB7299)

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
    val activeTab = tabManager.activeTab()
    val isBiliActive = activeTab?.isBilibili == true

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
                modifier = Modifier.width(308.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(16.dp)
                ) {
                    // Header: 标签 + 新建 X / 新建 B站
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "标签",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    tabManager.createNewTab(BrowserTab.URL_X_HOME)
                                    scope.launch { drawerState.close() }
                                },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Black)
                            ) {
                                Text("新建 X")
                            }
                            Button(
                                onClick = {
                                    tabManager.createNewTab(BrowserTab.URL_BILI_HOME)
                                    scope.launch { drawerState.close() }
                                },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = BiliPink)
                            ) {
                                Text("新建 B站")
                            }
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
                                            .background(if (tab.isBilibili) BiliPink else Color.Black),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (tab.isBilibili) "B" else "X",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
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
                                            text = tab.url,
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

                    // Bottom <- / -> navigation pills + 关闭其他标签
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                tabManager.goBack()
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, FindBorder),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "后退")
                        }
                        OutlinedButton(
                            onClick = {
                                tabManager.goForward()
                                scope.launch { drawerState.close() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, FindBorder),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "前进")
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
                // Clean top bar without left drawer button (re-tap bottom 「浏览」 tab to open drawer)
                Surface(
                    color = Color.White,
                    shadowElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (isBiliActive) BiliPink else Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isBiliActive) "B" else "X",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeTab?.title ?: if (isBiliActive) "哔哩哔哩" else "X (Twitter)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isBiliActive) {
                                    "登录后点右下角粉色按钮下载高画质 · 再点底部「浏览」开标签"
                                } else {
                                    "点右下角下载媒体 · 再点底部「浏览」开标签页历史"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = FindMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilterChip(
                            selected = isBiliActive,
                            onClick = { tabManager.switchOrCreateSiteTab(!isBiliActive) },
                            label = {
                                Text(
                                    text = if (isBiliActive) "切到 X" else "B站",
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BiliPink.copy(alpha = 0.14f),
                                selectedLabelColor = BiliPink
                            )
                        )
                        IconButton(onClick = { tabManager.reload() }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "刷新")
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
                            text = "检测到外链，可转交解析台提取",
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
                            Text("发送到「解析」Tab")
                        }
                    }
                }
            }
        }
    }
}
