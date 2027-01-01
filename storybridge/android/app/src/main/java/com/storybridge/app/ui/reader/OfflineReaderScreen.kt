package com.storybridge.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storybridge.app.data.local.NovelChapterEntity
import com.storybridge.app.data.local.NovelProjectEntity

private enum class ReaderPalette(val label: String, val bg: Color, val fg: Color, val subtle: Color) {
    NIGHT_SAGE("深夜墨绿", Color(0xFF131916), Color(0xFFD7E0D9), Color(0xFF8EA194)),
    PARCHMENT("暖黄护眼", Color(0xFFF5EFE2), Color(0xFF2D271F), Color(0xFF776B59)),
    PURE_LIGHT("素白清晰", Color(0xFFFAFAFA), Color(0xFF1E1E1E), Color(0xFF6B6B6B)),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineReaderScreen(
    projects: List<NovelProjectEntity>,
    chapters: List<NovelChapterEntity>,
    onBack: () -> Unit,
) {
    var selectedProjectId by remember(projects) { mutableStateOf(projects.firstOrNull()?.id) }
    var selectedChapterId by remember { mutableStateOf<String?>(null) }
    var fontSizeSp by remember { mutableFloatStateOf(18f) }
    var palette by remember { mutableStateOf(ReaderPalette.NIGHT_SAGE) }
    var showOutline by remember { mutableStateOf(false) }

    val projChapters = remember(chapters, selectedProjectId) {
        chapters.filter { it.projectId == selectedProjectId }.sortedBy { it.chapterNumber }
    }
    val currentChapterIndex = projChapters.indexOfFirst { it.id == selectedChapterId }
    val selectedChapter = projChapters.getOrNull(currentChapterIndex)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = selectedChapter?.title ?: "离线章节阅读器",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectedChapter != null) {
                            selectedChapterId = null
                            showOutline = false
                        } else {
                            onBack()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (selectedChapter != null) {
                        TextButton(onClick = { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(13f) }) { Text("A-") }
                        TextButton(onClick = { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(28f) }) { Text("A+") }
                        IconButton(
                            onClick = {
                                val all = ReaderPalette.entries
                                palette = all[(all.indexOf(palette) + 1) % all.size]
                            },
                            modifier = Modifier.testTag("reader_theme_toggle"),
                        ) {
                            Icon(Icons.Default.Palette, contentDescription = "切换护眼配色（当前：${palette.label}）")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selectedChapter != null) {
                Surface(color = palette.bg, tonalElevation = 4.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = {
                                if (currentChapterIndex > 0) {
                                    selectedChapterId = projChapters[currentChapterIndex - 1].id
                                    showOutline = false
                                }
                            },
                            enabled = currentChapterIndex > 0,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("上一章")
                        }
                        Text(
                            text = "${currentChapterIndex + 1} / ${projChapters.size} · ${palette.label} · ${fontSizeSp.toInt()}sp",
                            color = palette.subtle,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        TextButton(
                            onClick = {
                                if (currentChapterIndex in 0 until projChapters.lastIndex) {
                                    selectedChapterId = projChapters[currentChapterIndex + 1].id
                                    showOutline = false
                                }
                            },
                            enabled = currentChapterIndex in 0 until projChapters.lastIndex,
                        ) {
                            Text("下一章")
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        if (selectedChapter != null) {
            val scrollState = rememberScrollState()
            LaunchedEffect(selectedChapter.id) {
                scrollState.scrollTo(0)
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(palette.bg)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 22.dp, vertical = 18.dp)
                    .testTag("offline_reader_content"),
            ) {
                Text(
                    text = selectedChapter.title,
                    color = palette.fg,
                    fontSize = (fontSizeSp + 5f).sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = (fontSizeSp * 1.45f).sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "约 ${selectedChapter.content.length} 字",
                        color = palette.subtle,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (selectedChapter.outline.isNotBlank()) {
                        Text(
                            text = if (showOutline) "收起细纲 ▲" else "查看本章细纲 ▼",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.clickable { showOutline = !showOutline },
                        )
                    }
                }
                AnimatedVisibility(visible = showOutline && selectedChapter.outline.isNotBlank()) {
                    Surface(
                        color = palette.subtle.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                    ) {
                        Text(
                            text = "【本章细纲】${selectedChapter.outline}",
                            color = palette.fg.copy(alpha = 0.85f),
                            fontSize = (fontSizeSp - 2f).coerceAtLeast(13f).sp,
                            lineHeight = (fontSizeSp * 1.4f).sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    text = selectedChapter.content.ifBlank { "（本章尚未生成正文内容）" },
                    color = palette.fg,
                    fontSize = fontSizeSp.sp,
                    lineHeight = (fontSizeSp * 1.75f).sp,
                )
                Spacer(Modifier.height(32.dp))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(14.dp),
            ) {
                if (projects.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Card(shape = RoundedCornerShape(20.dp)) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.Default.MenuBook,
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text("离线书架为空", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "请在联网状态下前往「账号与设置」点击「同步离线缓存」，即可在无网环境下离线追更所有已生成章节。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    ScrollableTabRow(
                        selectedTabIndex = projects.indexOfFirst { it.id == selectedProjectId }.coerceAtLeast(0),
                        edgePadding = 0.dp,
                    ) {
                        projects.forEach { proj ->
                            Tab(
                                selected = proj.id == selectedProjectId,
                                onClick = { selectedProjectId = proj.id },
                                text = { Text(proj.title) },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(projChapters, key = { it.id }) { ch ->
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedChapterId = ch.id }
                                    .testTag("offline_chapter_item_${ch.id}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = ch.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "${ch.content.length} 字",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Text(
                                        text = ch.content.take(100).ifBlank { ch.outline.take(100).ifBlank { "点击查看章节内容" } },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
