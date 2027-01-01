package com.storybridge.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storybridge.app.data.model.NovelChapterDto
import com.storybridge.app.data.model.NovelProjectDto
import com.storybridge.app.ui.assets.AssetsScreen
import com.storybridge.app.ui.reader.OfflineReaderScreen
import com.storybridge.app.ui.settings.SettingsScreen
import com.storybridge.app.ui.workbench.WorkbenchScreen
import com.storybridge.app.ui.workbench.WorkbenchWebViewHost

@Composable
fun StoryBridgeRoot(
    viewModel: MainViewModel,
    webViewHost: WorkbenchWebViewHost,
    onPickRawFileForImport: (category: String) -> Unit,
    onSaveExportedBytes: (suggestedFileName: String, mimeType: String, bytes: ByteArray) -> Unit = { _, _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.bannerMessage) {
        val msg = state.bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    if (state.session == null) {
        LoginScreen(
            appTitle = state.appTitle,
            workbenchTarget = state.workbenchTarget,
            initialBaseUrl = state.apiBaseUrl,
            isLoading = state.isLoading,
            snackbarHostState = snackbarHostState,
            onLogin = { url, user, pass -> viewModel.login(url, user, pass) },
        )
        return
    }

    var currentTab by remember { mutableIntStateOf(0) }
    var showOfflineReader by remember { mutableStateOf(false) }
    var showWorkflowDialog by remember { mutableStateOf(false) }

    if (showOfflineReader) {
        OfflineReaderScreen(
            projects = state.novelProjects,
            chapters = state.novelChapters,
            onBack = { showOfflineReader = false },
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Default.Public, contentDescription = null) },
                    label = { Text("主工作台") },
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Default.CollectionsBookmark, contentDescription = null) },
                    label = { Text("共享资产库") },
                )
                NavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("账号与设置") },
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (currentTab) {
                0 -> WorkbenchScreen(
                    appTitle = state.appTitle,
                    accountName = state.session?.account?.displayName.orEmpty(),
                    slot = state.session?.account?.slot ?: 1,
                    ssoUrl = state.ssoUrl,
                    ssoGeneration = state.ssoGeneration,
                    isOffline = state.isOfflineReadOnly,
                    webViewHost = webViewHost,
                    onRequestSsoRenew = { viewModel.refreshSsoUrl() },
                    onOpenQuickWorkflow = {
                        viewModel.prepareWorkflowData()
                        showWorkflowDialog = true
                    },
                    onOpenOfflineReader = { showOfflineReader = true },
                )

                1 -> AssetsScreen(
                    state = state,
                    viewModel = viewModel,
                    onPickRawFileForImport = onPickRawFileForImport,
                    onSaveExportedBytes = onSaveExportedBytes,
                    onOpenWorkflowSheet = {
                        viewModel.prepareWorkflowData()
                        showWorkflowDialog = true
                    },
                )

                else -> SettingsScreen(
                    state = state,
                    viewModel = viewModel,
                    onClearWebViewSession = { webViewHost.clearSessionOnly() },
                    onOpenOfflineReader = { showOfflineReader = true },
                )
            }
        }
    }

    if (showWorkflowDialog && !state.isOfflineReadOnly) {
        CrossEndWorkflowDialog(
            state = state,
            viewModel = viewModel,
            onDismiss = { showWorkflowDialog = false },
        )
    }
}

@Composable
private fun LoginScreen(
    appTitle: String,
    workbenchTarget: String,
    initialBaseUrl: String,
    isLoading: Boolean,
    snackbarHostState: SnackbarHostState,
    onLogin: (String, String, String) -> Unit,
) {
    var apiBaseUrl by remember { mutableStateOf(initialBaseUrl) }
    var showServerEditor by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    val isTavern = workbenchTarget == "tavern"
    val subtitle = if (isTavern) "细腻文风与沉浸角色推演 · 独立私密空间" else "剧本规划与长篇自动创作 · 独立创作空间"

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isTavern) Icons.Default.Nightlife else Icons.Default.AutoStories,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(appTitle, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))

            Card(
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("固定槽位账号") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("login_user_input"),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                )
                            }
                        },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("login_pass_input"),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showServerEditor = !showServerEditor }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Dns,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "服务器：$apiBaseUrl",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (showServerEditor) "收起" else "修改",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    AnimatedVisibility(visible = showServerEditor) {
                        OutlinedTextField(
                            value = apiBaseUrl,
                            onValueChange = { apiBaseUrl = it },
                            label = { Text("StoryBridge API 地址") },
                            supportingText = { Text("本地模拟器默认 http://10.0.2.2:8080") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_url_input"),
                        )
                    }

                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { onLogin(apiBaseUrl, username, password) },
                        enabled = !isLoading && username.isNotBlank() && password.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("login_submit_btn"),
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("正在连接工作台...")
                        } else {
                            Text("登录并进入工作台")
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "仅支持服务器预置的 1～3 号隔离账号登录，不开放公开注册。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CrossEndWorkflowDialog(
    state: MainUiState,
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
) {
    // Merge online projects with cached fallback so user ALWAYS picks by human title
    val projects: List<NovelProjectDto> = remember(state.onlineProjects, state.novelProjects) {
        if (state.onlineProjects.isNotEmpty()) {
            state.onlineProjects
        } else {
            state.novelProjects.map {
                NovelProjectDto(it.id, it.title, it.summary, it.status, it.chapterCount, it.updatedAt)
            }
        }
    }

    var workflowTab by remember { mutableIntStateOf(if (state.workbenchTarget == "tavern") 1 else 0) }
    var selectedProjectId by remember(projects) { mutableStateOf(projects.firstOrNull()?.id.orEmpty()) }

    LaunchedEffect(selectedProjectId) {
        if (selectedProjectId.isNotBlank() && state.onlineChaptersByProject[selectedProjectId] == null) {
            viewModel.loadOnlineChaptersForProject(selectedProjectId)
        }
    }

    val chapters: List<NovelChapterDto> = remember(selectedProjectId, state.onlineChaptersByProject, state.novelChapters) {
        val online = state.onlineChaptersByProject[selectedProjectId]
        if (!online.isNullOrEmpty()) {
            online
        } else {
            state.novelChapters
                .filter { it.projectId == selectedProjectId }
                .map { NovelChapterDto(it.id, it.projectId, it.chapterNumber, it.title, it.outline, it.content, it.updatedAt) }
        }
    }

    var selectedChapterId by remember(selectedProjectId, chapters) {
        mutableStateOf(chapters.firstOrNull()?.id.orEmpty())
    }
    var customOpening by remember { mutableStateOf("") }

    // Tavern -> Novel controls
    var selectedSessionId by remember(state.tavernSessions) {
        mutableStateOf(state.tavernSessions.firstOrNull()?.sessionId.orEmpty())
    }
    var lastNTurns by remember { mutableIntStateOf(6) }
    var selectedPresetId by remember(state.presets) {
        mutableStateOf<String?>(state.presets.firstOrNull()?.id)
    }
    var extraInstructions by remember { mutableStateOf("") }
    var draftEditable by remember(state.polishDraft) { mutableStateOf(state.polishDraft?.draftContent.orEmpty()) }
    var commitMode by remember { mutableStateOf("append") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("跨端动态联动", style = MaterialTheme.typography.titleLarge)
                Text(
                    "无缝衔接长篇规划与酒馆细腻推演",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TabRow(selectedTabIndex = workflowTab) {
                    Tab(
                        selected = workflowTab == 0,
                        onClick = { workflowTab = 0 },
                        text = { Text("送酒馆细演") },
                    )
                    Tab(
                        selected = workflowTab == 1,
                        onClick = { workflowTab = 1 },
                        text = { Text("润色写回小说") },
                    )
                }

                if (workflowTab == 0) {
                    Text(
                        "选择任意小说章节，系统将自动打包本章细纲、前文摘要、世界观与出场角色写入你的酒馆目录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    ProjectChapterPicker(
                        projects = projects,
                        selectedProjectId = selectedProjectId,
                        onSelectProject = { selectedProjectId = it },
                        chapters = chapters,
                        selectedChapterId = selectedChapterId,
                        onSelectChapter = { selectedChapterId = it },
                    )

                    OutlinedTextField(
                        value = customOpening,
                        onValueChange = { customOpening = it },
                        label = { Text("自定义场景开场白（可选）") },
                        placeholder = { Text("留空则自动沿用本章已有开头或细纲") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Button(
                        onClick = { viewModel.triggerNovelToTavern(selectedProjectId, selectedChapterId, customOpening) },
                        enabled = !state.isBusy && selectedProjectId.isNotBlank() && selectedChapterId.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workflow_novel_to_tavern_btn"),
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isBusy) "正在打包..." else "打包场景卡并送入酒馆")
                    }
                } else {
                    Text(
                        "选取最近的酒馆演出对话，先调用 new-api 按指定文风润色预览，确认后再追加或替换写回小说章节。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (state.tavernSessions.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "当前账号在酒馆中暂无可润色的聊天记录。",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        Text("1. 选择酒馆会话", style = MaterialTheme.typography.labelLarge)
                        state.tavernSessions.take(5).forEach { sess ->
                            val isSelected = sess.sessionId == selectedSessionId
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedSessionId = sess.sessionId },
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        "${sess.characterName} · ${sess.messageCount} 条消息",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    if (sess.lastMessagePreview.isNotBlank()) {
                                        Text(
                                            sess.lastMessagePreview,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        Text("2. 选取最近轮次与文风预设", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(4, 6, 10, 16).forEach { n ->
                                FilterChip(
                                    selected = lastNTurns == n,
                                    onClick = { lastNTurns = n },
                                    label = { Text("近 $n 轮") },
                                )
                            }
                        }

                        if (state.presets.isNotEmpty()) {
                            var presetMenu by remember { mutableStateOf(false) }
                            val currentPresetName = state.presets.firstOrNull { it.id == selectedPresetId }?.name ?: "默认文风（不使用预设）"
                            ExposedDropdownMenuBox(expanded = presetMenu, onExpandedChange = { presetMenu = !presetMenu }) {
                                OutlinedTextField(
                                    value = currentPresetName,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("润色文风预设") },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = presetMenu) },
                                    modifier = Modifier
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                        .fillMaxWidth(),
                                )
                                ExposedDropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("默认文风（不使用预设）") },
                                        onClick = { selectedPresetId = null; presetMenu = false },
                                    )
                                    state.presets.forEach { pr ->
                                        DropdownMenuItem(
                                            text = { Text(pr.name) },
                                            onClick = { selectedPresetId = pr.id; presetMenu = false },
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = extraInstructions,
                            onValueChange = { extraInstructions = it },
                            label = { Text("补充润色要求（可选）") },
                            placeholder = { Text("如：强化心理暗涌、放慢节奏") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Button(
                            onClick = {
                                viewModel.previewTavernToNovel(selectedSessionId, lastNTurns, selectedPresetId, extraInstructions)
                            },
                            enabled = !state.isBusy && selectedSessionId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (state.isBusy) "正在调用 new-api 润色..." else "生成第三人称润色预览")
                        }
                    }

                    if (state.polishDraft != null) {
                        HorizontalDivider()
                        Text(
                            "3. 审阅草稿并写回目标章节（模型：${state.polishDraft.model}）",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        OutlinedTextField(
                            value = draftEditable,
                            onValueChange = { draftEditable = it },
                            label = { Text("润色正文预览（可直接微调）") },
                            minLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ProjectChapterPicker(
                            projects = projects,
                            selectedProjectId = selectedProjectId,
                            onSelectProject = { selectedProjectId = it },
                            chapters = chapters,
                            selectedChapterId = selectedChapterId,
                            onSelectChapter = { selectedChapterId = it },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = commitMode == "append",
                                onClick = { commitMode = "append" },
                                label = { Text("追加到章尾") },
                            )
                            FilterChip(
                                selected = commitMode == "replace",
                                onClick = { commitMode = "replace" },
                                label = { Text("替换本章正文") },
                            )
                        }
                        Button(
                            onClick = { viewModel.commitTavernToNovel(selectedProjectId, selectedChapterId, draftEditable, commitMode) },
                            enabled = !state.isBusy && selectedProjectId.isNotBlank() && selectedChapterId.isNotBlank() && draftEditable.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("确认写回小说章节")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.clearPolishDraft()
                    onDismiss()
                }
            ) { Text("关闭") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectChapterPicker(
    projects: List<NovelProjectDto>,
    selectedProjectId: String,
    onSelectProject: (String) -> Unit,
    chapters: List<NovelChapterDto>,
    selectedChapterId: String,
    onSelectChapter: (String) -> Unit,
) {
    var projExpanded by remember { mutableStateOf(false) }
    var chapExpanded by remember { mutableStateOf(false) }

    val selectedProjTitle = projects.firstOrNull { it.id == selectedProjectId }?.title ?: "暂无可用小说项目"
    val selectedChapTitle = chapters.firstOrNull { it.id == selectedChapterId }?.let {
        "第${it.chapterNumber}章 · ${it.title}"
    } ?: "暂无可选章节"

    ExposedDropdownMenuBox(expanded = projExpanded, onExpandedChange = { projExpanded = !projExpanded }) {
        OutlinedTextField(
            value = selectedProjTitle,
            onValueChange = {},
            readOnly = true,
            label = { Text("目标小说项目") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = projExpanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        if (projects.isNotEmpty()) {
            ExposedDropdownMenu(expanded = projExpanded, onDismissRequest = { projExpanded = false }) {
                projects.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(p.title) },
                        onClick = {
                            onSelectProject(p.id)
                            projExpanded = false
                        },
                    )
                }
            }
        }
    }

    ExposedDropdownMenuBox(expanded = chapExpanded, onExpandedChange = { chapExpanded = !chapExpanded }) {
        OutlinedTextField(
            value = selectedChapTitle,
            onValueChange = {},
            readOnly = true,
            label = { Text("目标章节") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = chapExpanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        if (chapters.isNotEmpty()) {
            ExposedDropdownMenu(expanded = chapExpanded, onDismissRequest = { chapExpanded = false }) {
                chapters.forEach { ch ->
                    DropdownMenuItem(
                        text = { Text("第${ch.chapterNumber}章 · ${ch.title}") },
                        onClick = {
                            onSelectChapter(ch.id)
                            chapExpanded = false
                        },
                    )
                }
            }
        }
    }
}
