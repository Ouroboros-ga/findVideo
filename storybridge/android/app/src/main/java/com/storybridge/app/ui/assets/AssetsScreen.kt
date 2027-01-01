package com.storybridge.app.ui.assets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.storybridge.app.data.local.*
import com.storybridge.app.data.model.NovelProjectDto
import com.storybridge.app.data.model.SyncDiffItemDto
import com.storybridge.app.data.model.WorldbookEntryDto
import com.storybridge.app.ui.MainUiState
import com.storybridge.app.ui.MainViewModel
import java.io.File

private data class DeleteConfirmTarget(val label: String, val onConfirm: () -> Unit)

@Composable
fun AssetsScreen(
    state: MainUiState,
    viewModel: MainViewModel,
    onPickRawFileForImport: (category: String) -> Unit,
    onSaveExportedBytes: (suggestedFileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onOpenWorkflowSheet: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showMuMuPicker by remember { mutableStateOf(false) }

    var editingWorldbookId by remember { mutableStateOf<String?>(null) }
    var editingCharacterId by remember { mutableStateOf<String?>(null) }
    var editingScriptId by remember { mutableStateOf<String?>(null) }
    var editingPresetId by remember { mutableStateOf<String?>(null) }
    var scriptToNovelTarget by remember { mutableStateOf<ScriptEntity?>(null) }
    var deleteConfirm by remember { mutableStateOf<DeleteConfirmTarget?>(null) }

    val isOffline = state.isOfflineReadOnly
    val tabLabels = listOf(
        "世界书(${state.worldbooks.size})",
        "角色卡(${state.characters.size})",
        "剧本(${state.scripts.size})",
        "预设(${state.presets.size})",
    )

    Column(modifier = Modifier.fillMaxSize()) {
        if (isOffline) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_readonly_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "离线只读模式（展示 Room 缓存，已禁用写入与联动）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.refreshAssets() }) {
                        Text("重连")
                    }
                }
            }
        }

        // Search & Refresh bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索世界书、角色、剧本或预设...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "清除搜索", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = { viewModel.refreshAssets() },
                modifier = Modifier.testTag("refresh_assets_btn"),
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "刷新资产库")
            }
        }

        // Horizontally scrollable action strip — crisp on all phone widths
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = { showCreateDialog = true },
                enabled = !isOffline,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("create_asset_btn"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建")
            }
            OutlinedButton(
                onClick = {
                    val cat = when (selectedTab) {
                        0 -> "worldbook"
                        1 -> "character"
                        else -> "script"
                    }
                    onPickRawFileForImport(cat)
                },
                enabled = !isOffline && selectedTab != 3,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("import_asset_btn"),
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    when (selectedTab) {
                        0 -> "导入 JSON"
                        1 -> "导入 PNG/JSON"
                        2 -> "导入剧本"
                        else -> "导入"
                    }
                )
            }
            OutlinedButton(
                onClick = { viewModel.scanSillyTavern() },
                enabled = !isOffline && !state.isBusy,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("scan_st_btn"),
            ) {
                Text("收录酒馆")
            }
            OutlinedButton(
                onClick = {
                    viewModel.refreshOnlineNovelProjects()
                    showMuMuPicker = true
                },
                enabled = !isOffline && !state.isBusy,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("scan_mumu_btn"),
            ) {
                Text("收录小说")
            }
            OutlinedButton(
                onClick = onOpenWorkflowSheet,
                enabled = !isOffline,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("open_workflow_btn"),
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("跨端联动")
            }
        }

        TabRow(selectedTabIndex = selectedTab, modifier = Modifier.padding(top = 8.dp)) {
            tabLabels.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        val q = searchQuery.trim().lowercase()
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (selectedTab) {
                0 -> {
                    val filtered = state.worldbooks.filter {
                        q.isBlank() || it.name.lowercase().contains(q) || it.description.lowercase().contains(q) || it.entriesJson.lowercase().contains(q)
                    }
                    if (filtered.isEmpty()) {
                        item {
                            EmptyAssetHint(
                                title = "暂无共享世界书",
                                body = "世界书同时服务于小说设定集与酒馆 World Info，支持常驻条目与关键词递归触发，保存后自动原子下发。",
                                actionLabel = "新建世界书",
                                enabled = !isOffline,
                                onAction = { showCreateDialog = true },
                            )
                        }
                    } else {
                        items(filtered, key = { it.id }) { wb ->
                            val entries = remember(wb.entriesJson) { viewModel.decodeEntries(wb) }
                            val tags = remember(wb.tagsJson) { viewModel.decodeStringList(wb.tagsJson) }
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingWorldbookId = wb.id }
                                    .testTag("worldbook_card_${wb.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(wb.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                            SmallPill("${entries.size} 条目")
                                            SmallPill("v${wb.version}")
                                        }
                                        Text(
                                            wb.description.ifBlank { "点击查看或编辑世界书条目" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (tags.isNotEmpty()) {
                                            Text(
                                                tags.joinToString(" · ") { "#$it" },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            deleteConfirm = DeleteConfirmTarget("世界书「${wb.name}」") {
                                                viewModel.deleteWorldbook(wb.id)
                                            }
                                        },
                                        enabled = !isOffline,
                                        modifier = Modifier.testTag("delete_wb_${wb.id}"),
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除世界书")
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    val filtered = state.characters.filter {
                        q.isBlank() || it.name.lowercase().contains(q) || it.description.lowercase().contains(q) || it.tagsJson.lowercase().contains(q)
                    }
                    if (filtered.isEmpty()) {
                        item {
                            EmptyAssetHint(
                                title = "暂无共享角色卡",
                                body = "支持直接从手机无损导入 SillyTavern V2 PNG 角色卡（绝不压缩丢失元数据），一份人设跨小说与酒馆共享。",
                                actionLabel = "新建角色卡",
                                enabled = !isOffline,
                                onAction = { showCreateDialog = true },
                            )
                        }
                    } else {
                        items(filtered, key = { it.id }) { ch ->
                            val tags = remember(ch.tagsJson) { viewModel.decodeStringList(ch.tagsJson) }
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingCharacterId = ch.id }
                                    .testTag("character_card_${ch.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (ch.localAvatarPath.isNotBlank() && File(ch.localAvatarPath).exists()) {
                                        AsyncImage(
                                            model = File(ch.localAvatarPath),
                                            contentDescription = ch.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(RoundedCornerShape(12.dp)),
                                        )
                                    } else {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.size(52.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = ch.name.take(1).ifBlank { "角" },
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(ch.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                            if (ch.hasV2Extensions) SmallPill("V2扩展")
                                        }
                                        Text(
                                            ch.description.ifBlank { ch.personality }.ifBlank { "点击查看或编辑完整角色人设" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (tags.isNotEmpty()) {
                                            Text(
                                                tags.joinToString(" · ") { "#$it" },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            deleteConfirm = DeleteConfirmTarget("角色卡「${ch.name}」") {
                                                viewModel.deleteCharacter(ch.id)
                                            }
                                        },
                                        enabled = !isOffline,
                                        modifier = Modifier.testTag("delete_char_${ch.id}"),
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除角色卡")
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    val filtered = state.scripts.filter {
                        q.isBlank() || it.title.lowercase().contains(q) || it.summary.lowercase().contains(q) || it.content.lowercase().contains(q)
                    }
                    if (filtered.isEmpty()) {
                        item {
                            EmptyAssetHint(
                                title = "暂无剧本原稿",
                                body = "编写或导入 Markdown/文本剧本并绑定世界书、角色卡与文风预设，即可一键在小说工坊开书并自动规划大纲。",
                                actionLabel = "新建剧本",
                                enabled = !isOffline,
                                onAction = { showCreateDialog = true },
                            )
                        }
                    } else {
                        items(filtered, key = { it.id }) { sc ->
                            val wbCount = remember(sc.boundWorldbookIdsJson) { viewModel.decodeStringList(sc.boundWorldbookIdsJson).size }
                            val chCount = remember(sc.boundCharacterIdsJson) { viewModel.decodeStringList(sc.boundCharacterIdsJson).size }
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingScriptId = sc.id }
                                    .testTag("script_card_${sc.id}"),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            sc.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f),
                                        )
                                        FilledTonalButton(
                                            onClick = { scriptToNovelTarget = sc },
                                            enabled = !isOffline && !state.isBusy,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.testTag("script_to_novel_${sc.id}"),
                                        ) {
                                            Text("一键开书", style = MaterialTheme.typography.labelMedium)
                                        }
                                        IconButton(
                                            onClick = {
                                                deleteConfirm = DeleteConfirmTarget("剧本「${sc.title}」") {
                                                    viewModel.deleteScript(sc.id)
                                                }
                                            },
                                            enabled = !isOffline,
                                        ) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "删除剧本")
                                        }
                                    }
                                    Text(
                                        sc.summary.ifBlank { sc.content.take(100) },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SmallPill("世界书 $wbCount")
                                        SmallPill("角色 $chCount")
                                        SmallPill(if (sc.boundPresetId != null) "已绑定预设" else "未绑定预设")
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    val filtered = state.presets.filter {
                        q.isBlank() || it.name.lowercase().contains(q) || it.styleGuide.lowercase().contains(q)
                    }
                    if (filtered.isEmpty()) {
                        item {
                            EmptyAssetHint(
                                title = "暂无文风与提示词预设",
                                body = "统一沉淀系统提示词、文风指导、防 AI 味禁词表与采样参数，保证小说续写与酒馆润色文风一致。",
                                actionLabel = "新建预设",
                                enabled = !isOffline,
                                onAction = { showCreateDialog = true },
                            )
                        }
                    } else {
                        items(filtered, key = { it.id }) { pr ->
                            val banned = remember(pr.bannedWordsJson) { viewModel.decodeStringList(pr.bannedWordsJson) }
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingPresetId = pr.id }
                                    .testTag("preset_card_${pr.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(pr.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                            if (banned.isNotEmpty()) SmallPill("${banned.size} 禁词")
                                        }
                                        Text(
                                            pr.styleGuide.ifBlank { pr.systemPrompt }.ifBlank { "点击查看或编辑完整预设参数" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            deleteConfirm = DeleteConfirmTarget("文风预设「${pr.name}」") {
                                                viewModel.deletePreset(pr.id)
                                            }
                                        },
                                        enabled = !isOffline,
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除预设")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // === Create Dialog ===
    if (showCreateDialog && !isOffline) {
        CreateAssetDialog(
            tabIndex = selectedTab,
            worldbooks = state.worldbooks,
            characters = state.characters,
            presets = state.presets,
            onDismiss = { showCreateDialog = false },
            onConfirmWorldbook = { n, d, tags ->
                viewModel.createWorldbook(n, d, tags)
                showCreateDialog = false
            },
            onConfirmCharacter = { n, d, p, sc, fm ->
                viewModel.createCharacter(n, d, p, sc, fm)
                showCreateDialog = false
            },
            onConfirmScript = { t, c, wbIds, charIds, presetId ->
                viewModel.createScript(t, c, wbIds, charIds, presetId)
                showCreateDialog = false
            },
            onConfirmPreset = { n, sp, sg, bw, temp, topP ->
                viewModel.createPreset(n, sg, bw, sp, temp, topP)
                showCreateDialog = false
            },
        )
    }

    // === Detail & Edit Dialogs ===
    editingWorldbookId?.let { id ->
        state.worldbooks.firstOrNull { it.id == id }?.let { wb ->
            WorldbookDetailDialog(
                wb = wb,
                entries = viewModel.decodeEntries(wb),
                tags = viewModel.decodeStringList(wb.tagsJson),
                readOnly = isOffline,
                onDismiss = { editingWorldbookId = null },
                onSaveMeta = { name, desc, tagsCsv -> viewModel.updateWorldbook(wb.id, name, desc, tagsCsv) },
                onSaveEntry = { existingId, uid, comment, content, keysCsv, secCsv, constant, enabled, order ->
                    viewModel.saveWorldbookEntry(wb.id, existingId, uid, comment, content, keysCsv, secCsv, constant, enabled, order)
                },
                onDeleteEntry = { entryId -> viewModel.deleteWorldbookEntry(wb.id, entryId) },
                onExportJson = { viewModel.exportWorldbookJson(wb.id, wb.name, onSaveExportedBytes) },
            )
        }
    }

    editingCharacterId?.let { id ->
        state.characters.firstOrNull { it.id == id }?.let { ch ->
            CharacterDetailDialog(
                ch = ch,
                tags = viewModel.decodeStringList(ch.tagsJson),
                readOnly = isOffline,
                onDismiss = { editingCharacterId = null },
                onSave = { name, desc, pers, scen, fm, ex, tagsCsv, notes, sys, post ->
                    viewModel.updateCharacter(ch.id, name, desc, pers, scen, fm, ex, tagsCsv, notes, sys, post)
                    editingCharacterId = null
                },
                onExportPng = { viewModel.exportCharacterPng(ch.id, ch.name, onSaveExportedBytes) },
            )
        }
    }

    editingScriptId?.let { id ->
        state.scripts.firstOrNull { it.id == id }?.let { sc ->
            ScriptDetailDialog(
                sc = sc,
                initialWbIds = viewModel.decodeStringList(sc.boundWorldbookIdsJson),
                initialCharIds = viewModel.decodeStringList(sc.boundCharacterIdsJson),
                allWorldbooks = state.worldbooks,
                allCharacters = state.characters,
                allPresets = state.presets,
                readOnly = isOffline,
                onDismiss = { editingScriptId = null },
                onSave = { title, summary, content, wbIds, charIds, presetId ->
                    viewModel.updateScript(sc.id, title, summary, content, wbIds, charIds, presetId)
                    editingScriptId = null
                },
            )
        }
    }

    editingPresetId?.let { id ->
        state.presets.firstOrNull { it.id == id }?.let { pr ->
            PresetDetailDialog(
                pr = pr,
                initialBanned = viewModel.decodeStringList(pr.bannedWordsJson).joinToString("，"),
                initialTemp = viewModel.decodeSamplingParam(pr.samplingParamsJson, "temperature", "0.85"),
                initialTopP = viewModel.decodeSamplingParam(pr.samplingParamsJson, "top_p", "0.92"),
                readOnly = isOffline,
                onDismiss = { editingPresetId = null },
                onSave = { name, sys, style, banned, temp, topP ->
                    viewModel.updatePreset(pr.id, name, sys, style, banned, temp, topP)
                    editingPresetId = null
                },
            )
        }
    }

    // === Script-to-Novel Confirmation Dialog ===
    scriptToNovelTarget?.let { sc ->
        val wbIds = remember(sc.id) { viewModel.decodeStringList(sc.boundWorldbookIdsJson) }
        val chIds = remember(sc.id) { viewModel.decodeStringList(sc.boundCharacterIdsJson) }
        var bookTitle by remember(sc.id) { mutableStateOf(sc.title) }
        AlertDialog(
            onDismissRequest = { scriptToNovelTarget = null },
            title = { Text("剧本一键开书") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "将在当前账号隔离的小说工坊槽位创建新书，自动注入已绑定设定并启动大纲规划。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = bookTitle,
                        onValueChange = { bookTitle = it },
                        label = { Text("小说书名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "将随剧本注入：${wbIds.size} 部世界书 · ${chIds.size} 张角色卡 · ${if (sc.boundPresetId != null) "1 套文风预设" else "默认文风"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.triggerScriptToNovel(sc.id, bookTitle, wbIds, chIds, sc.boundPresetId)
                        scriptToNovelTarget = null
                    },
                    enabled = bookTitle.isNotBlank(),
                ) { Text("立即开书并生成大纲") }
            },
            dismissButton = { TextButton(onClick = { scriptToNovelTarget = null }) { Text("取消") } },
        )
    }

    // === MuMu Project Picker for Reverse Scan ===
    if (showMuMuPicker) {
        val projects: List<NovelProjectDto> = if (state.onlineProjects.isNotEmpty()) {
            state.onlineProjects
        } else {
            state.novelProjects.map { NovelProjectDto(it.id, it.title, it.summary, it.status, it.chapterCount, it.updatedAt) }
        }
        AlertDialog(
            onDismissRequest = { showMuMuPicker = false },
            title = { Text("选择要扫描的小说项目") },
            text = {
                if (projects.isEmpty()) {
                    Text("当前槽位尚无小说项目。")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(projects, key = { it.id }) { proj ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showMuMuPicker = false
                                        viewModel.scanMuMuProject(proj.id, proj.title)
                                    },
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(proj.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${proj.chapterCount} 章 · ${proj.summary.ifBlank { "点击扫描新增角色与世界设定" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMuMuPicker = false }) { Text("关闭") } },
        )
    }

    // === Reverse Scan Diff Dialog ===
    if (state.scanSource != null) {
        ReverseScanDialog(
            sourceLabel = state.scanDisplayLabel.ifBlank { state.scanSource },
            items = state.scanItems,
            onDismiss = { viewModel.dismissScanDialog() },
            onPullSelected = { keys -> viewModel.pullSelectedScanItems(keys) },
        )
    }

    // === Delete Confirmation Dialog ===
    deleteConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text("确认删除") },
            text = { Text("确定要删除${target.label}吗？删除后也会同步移除对应酒馆目录中的已下发文件，此操作不可恢复。") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        target.onConfirm()
                        deleteConfirm = null
                    },
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { deleteConfirm = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SmallPill(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EmptyAssetHint(
    title: String,
    body: String,
    actionLabel: String,
    enabled: Boolean,
    onAction: () -> Unit,
) {
    Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(onClick = onAction, enabled = enabled) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(actionLabel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateAssetDialog(
    tabIndex: Int,
    worldbooks: List<WorldbookEntity>,
    characters: List<CharacterEntity>,
    presets: List<PresetEntity>,
    onDismiss: () -> Unit,
    onConfirmWorldbook: (String, String, String) -> Unit,
    onConfirmCharacter: (String, String, String, String, String) -> Unit,
    onConfirmScript: (String, String, List<String>, List<String>, String?) -> Unit,
    onConfirmPreset: (String, String, String, String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var extra1 by remember { mutableStateOf("") }
    var extra2 by remember { mutableStateOf("") }
    var extra3 by remember { mutableStateOf("") }
    var temp by remember { mutableStateOf("0.85") }
    var topP by remember { mutableStateOf("0.92") }

    val selectedWbs = remember { mutableStateListOf<String>() }
    val selectedChars = remember { mutableStateListOf<String>() }
    var selectedPresetId by remember { mutableStateOf<String?>(null) }

    val title = when (tabIndex) {
        0 -> "新建共享世界书"
        1 -> "新建共享角色卡"
        2 -> "新建剧本原稿"
        else -> "新建文风与提示词预设"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (tabIndex == 2) "剧本标题" else "名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = {
                        Text(
                            when (tabIndex) {
                                0 -> "世界观简介"
                                1 -> "外貌与背景描述"
                                2 -> "剧本正文（支持 Markdown）"
                                else -> "文风指导"
                            }
                        )
                    },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                when (tabIndex) {
                    0 -> OutlinedTextField(
                        value = extra1,
                        onValueChange = { extra1 = it },
                        label = { Text("标签（逗号分隔，可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    1 -> {
                        OutlinedTextField(
                            value = extra1,
                            onValueChange = { extra1 = it },
                            label = { Text("性格特征") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = extra2,
                            onValueChange = { extra2 = it },
                            label = { Text("默认场景（可选）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = extra3,
                            onValueChange = { extra3 = it },
                            label = { Text("开场白 first_mes（可选）") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    2 -> {
                        if (worldbooks.isNotEmpty()) {
                            Text("绑定世界书（开书时自动注入）", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                worldbooks.forEach { wb ->
                                    val checked = wb.id in selectedWbs
                                    FilterChip(
                                        selected = checked,
                                        onClick = { if (checked) selectedWbs.remove(wb.id) else selectedWbs.add(wb.id) },
                                        label = { Text(wb.name) },
                                    )
                                }
                            }
                        }
                        if (characters.isNotEmpty()) {
                            Text("绑定出场角色", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                characters.forEach { ch ->
                                    val checked = ch.id in selectedChars
                                    FilterChip(
                                        selected = checked,
                                        onClick = { if (checked) selectedChars.remove(ch.id) else selectedChars.add(ch.id) },
                                        label = { Text(ch.name) },
                                    )
                                }
                            }
                        }
                        if (presets.isNotEmpty()) {
                            Text("绑定文风预设", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                presets.forEach { pr ->
                                    val checked = selectedPresetId == pr.id
                                    FilterChip(
                                        selected = checked,
                                        onClick = { selectedPresetId = if (checked) null else pr.id },
                                        label = { Text(pr.name) },
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        OutlinedTextField(
                            value = extra1,
                            onValueChange = { extra1 = it },
                            label = { Text("系统提示词 System Prompt") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = extra2,
                            onValueChange = { extra2 = it },
                            label = { Text("防 AI 味禁词表（逗号分隔）") },
                            placeholder = { Text("不禁, 一丝, 仿佛") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = temp,
                                onValueChange = { temp = it },
                                label = { Text("Temperature") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = topP,
                                onValueChange = { topP = it },
                                label = { Text("Top P") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        when (tabIndex) {
                            0 -> onConfirmWorldbook(name, body, extra1)
                            1 -> onConfirmCharacter(name, body, extra1, extra2, extra3)
                            2 -> onConfirmScript(name, body, selectedWbs.toList(), selectedChars.toList(), selectedPresetId)
                            else -> onConfirmPreset(name, extra1, body, extra2, temp, topP)
                        }
                    }
                },
                enabled = name.isNotBlank(),
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun WorldbookDetailDialog(
    wb: WorldbookEntity,
    entries: List<WorldbookEntryDto>,
    tags: List<String>,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onSaveMeta: (String, String, String) -> Unit,
    onSaveEntry: (String?, Int, String, String, String, String, Boolean, Boolean, Int) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onExportJson: () -> Unit,
) {
    var name by remember(wb.id, wb.version) { mutableStateOf(wb.name) }
    var desc by remember(wb.id, wb.version) { mutableStateOf(wb.description) }
    var tagsCsv by remember(wb.id, wb.version) { mutableStateOf(tags.joinToString("，")) }
    var editingEntry by remember { mutableStateOf<WorldbookEntryDto?>(null) }
    var addingNewEntry by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(if (readOnly) "世界书详情（只读）" else "编辑世界书", modifier = Modifier.weight(1f))
                if (!readOnly) {
                    TextButton(onClick = onExportJson) { Text("导出 JSON") }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !readOnly, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, enabled = !readOnly, label = { Text("简介") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = tagsCsv, onValueChange = { tagsCsv = it }, enabled = !readOnly, label = { Text("标签（逗号分隔）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (!readOnly) {
                    Button(
                        onClick = { onSaveMeta(name, desc, tagsCsv) },
                        enabled = name.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("保存世界书基本信息") }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("世界书条目 (${entries.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (!readOnly) {
                        FilledTonalButton(onClick = { addingNewEntry = true }) { Text("+ 新增条目") }
                    }
                }
                if (entries.isEmpty()) {
                    Text("暂无设定条目。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    entries.forEach { entry ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editingEntry = entry },
                        ) {
                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(entry.comment.ifBlank { "条目 #${entry.uid}" }, style = MaterialTheme.typography.labelLarge)
                                        SmallPill(if (entry.constant) "常驻" else "关键词")
                                        if (!entry.enabled) SmallPill("已停用")
                                    }
                                    if (entry.keys.isNotEmpty()) {
                                        Text("触发词：${entry.keys.joinToString(" / ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(entry.content, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (!readOnly && entry.id.isNotBlank()) {
                                    IconButton(onClick = { onDeleteEntry(entry.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除条目", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    if (addingNewEntry || editingEntry != null) {
        val target = editingEntry
        var comment by remember(target) { mutableStateOf(target?.comment.orEmpty()) }
        var content by remember(target) { mutableStateOf(target?.content.orEmpty()) }
        var keysCsv by remember(target) { mutableStateOf(target?.keys?.joinToString("，").orEmpty()) }
        var secKeysCsv by remember(target) { mutableStateOf(target?.secondaryKeys?.joinToString("，").orEmpty()) }
        var constant by remember(target) { mutableStateOf(target?.constant ?: false) }
        var enabled by remember(target) { mutableStateOf(target?.enabled ?: true) }
        var sortOrder by remember(target) { mutableStateOf((target?.sortOrder ?: 100).toString()) }

        AlertDialog(
            onDismissRequest = { addingNewEntry = false; editingEntry = null },
            title = { Text(if (target == null) "新增世界书条目" else if (readOnly) "条目详情" else "编辑世界书条目") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(value = comment, onValueChange = { comment = it }, enabled = !readOnly, label = { Text("条目标题 / 备注") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = keysCsv, onValueChange = { keysCsv = it }, enabled = !readOnly, label = { Text("主触发关键词（逗号分隔）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = secKeysCsv, onValueChange = { secKeysCsv = it }, enabled = !readOnly, label = { Text("次级关键词（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = content, onValueChange = { content = it }, enabled = !readOnly, label = { Text("注入设定正文") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sortOrder, onValueChange = { sortOrder = it }, enabled = !readOnly, label = { Text("排序权重（越小越靠前）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("常驻注入 (Constant)")
                        Switch(checked = constant, onCheckedChange = { if (!readOnly) constant = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("启用该条目")
                        Switch(checked = enabled, onCheckedChange = { if (!readOnly) enabled = it })
                    }
                }
            },
            confirmButton = {
                if (!readOnly) {
                    Button(
                        onClick = {
                            onSaveEntry(
                                target?.id?.takeIf { it.isNotBlank() },
                                target?.uid ?: entries.size,
                                comment,
                                content,
                                keysCsv,
                                secKeysCsv,
                                constant,
                                enabled,
                                sortOrder.toIntOrNull() ?: 100,
                            )
                            addingNewEntry = false
                            editingEntry = null
                        }
                    ) { Text("保存条目") }
                }
            },
            dismissButton = { TextButton(onClick = { addingNewEntry = false; editingEntry = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun CharacterDetailDialog(
    ch: CharacterEntity,
    tags: List<String>,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String, String, String, String, String) -> Unit,
    onExportPng: () -> Unit,
) {
    var name by remember(ch.id, ch.version) { mutableStateOf(ch.name) }
    var desc by remember(ch.id, ch.version) { mutableStateOf(ch.description) }
    var pers by remember(ch.id, ch.version) { mutableStateOf(ch.personality) }
    var scen by remember(ch.id, ch.version) { mutableStateOf(ch.scenario) }
    var firstMes by remember(ch.id, ch.version) { mutableStateOf(ch.firstMes) }
    var mesExample by remember(ch.id, ch.version) { mutableStateOf(ch.mesExample) }
    var tagsCsv by remember(ch.id, ch.version) { mutableStateOf(tags.joinToString("，")) }
    var notes by remember(ch.id, ch.version) { mutableStateOf(ch.creatorNotes) }
    var sysPrompt by remember(ch.id, ch.version) { mutableStateOf(ch.systemPrompt) }
    var postHist by remember(ch.id, ch.version) { mutableStateOf(ch.postHistoryInstructions) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(if (readOnly) "角色卡详情（只读）" else "编辑角色卡", modifier = Modifier.weight(1f))
                if (!readOnly) {
                    TextButton(onClick = onExportPng) { Text("导出 PNG") }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ch.hasV2Extensions) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "已检测到 SillyTavern V2 扩展字段，保存编辑时将自动无损保留。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !readOnly, label = { Text("角色名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, enabled = !readOnly, label = { Text("外貌与背景描述") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = pers, onValueChange = { pers = it }, enabled = !readOnly, label = { Text("性格特征") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = scen, onValueChange = { scen = it }, enabled = !readOnly, label = { Text("场景设定") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = firstMes, onValueChange = { firstMes = it }, enabled = !readOnly, label = { Text("开场白 (first_mes)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = mesExample, onValueChange = { mesExample = it }, enabled = !readOnly, label = { Text("示例对话 (mes_example)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = tagsCsv, onValueChange = { tagsCsv = it }, enabled = !readOnly, label = { Text("标签（逗号分隔）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = sysPrompt, onValueChange = { sysPrompt = it }, enabled = !readOnly, label = { Text("角色专属系统提示词") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = postHist, onValueChange = { postHist = it }, enabled = !readOnly, label = { Text("历史后置指令") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, enabled = !readOnly, label = { Text("作者备注") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (!readOnly) {
                Button(
                    onClick = { onSave(name, desc, pers, scen, firstMes, mesExample, tagsCsv, notes, sysPrompt, postHist) },
                    enabled = name.isNotBlank(),
                ) { Text("保存并同步") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScriptDetailDialog(
    sc: ScriptEntity,
    initialWbIds: List<String>,
    initialCharIds: List<String>,
    allWorldbooks: List<WorldbookEntity>,
    allCharacters: List<CharacterEntity>,
    allPresets: List<PresetEntity>,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, List<String>, List<String>, String?) -> Unit,
) {
    var title by remember(sc.id, sc.version) { mutableStateOf(sc.title) }
    var summary by remember(sc.id, sc.version) { mutableStateOf(sc.summary) }
    var content by remember(sc.id, sc.version) { mutableStateOf(sc.content) }
    val selectedWbs = remember(sc.id, sc.version) { mutableStateListOf<String>().apply { addAll(initialWbIds) } }
    val selectedChars = remember(sc.id, sc.version) { mutableStateListOf<String>().apply { addAll(initialCharIds) } }
    var selectedPresetId by remember(sc.id, sc.version) { mutableStateOf(sc.boundPresetId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (readOnly) "剧本详情（只读）" else "编辑剧本与设定绑定") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(value = title, onValueChange = { title = it }, enabled = !readOnly, label = { Text("剧本标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = summary, onValueChange = { summary = it }, enabled = !readOnly, label = { Text("故事概要") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = content, onValueChange = { content = it }, enabled = !readOnly, label = { Text("剧本正文") }, minLines = 4, modifier = Modifier.fillMaxWidth())

                if (allWorldbooks.isNotEmpty()) {
                    Text("绑定世界书", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        allWorldbooks.forEach { wb ->
                            val checked = wb.id in selectedWbs
                            FilterChip(
                                selected = checked,
                                enabled = !readOnly,
                                onClick = { if (checked) selectedWbs.remove(wb.id) else selectedWbs.add(wb.id) },
                                label = { Text(wb.name) },
                            )
                        }
                    }
                }
                if (allCharacters.isNotEmpty()) {
                    Text("绑定角色卡", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        allCharacters.forEach { ch ->
                            val checked = ch.id in selectedChars
                            FilterChip(
                                selected = checked,
                                enabled = !readOnly,
                                onClick = { if (checked) selectedChars.remove(ch.id) else selectedChars.add(ch.id) },
                                label = { Text(ch.name) },
                            )
                        }
                    }
                }
                if (allPresets.isNotEmpty()) {
                    Text("绑定文风预设", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        allPresets.forEach { pr ->
                            val checked = selectedPresetId == pr.id
                            FilterChip(
                                selected = checked,
                                enabled = !readOnly,
                                onClick = { selectedPresetId = if (checked) null else pr.id },
                                label = { Text(pr.name) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!readOnly) {
                Button(
                    onClick = { onSave(title, summary, content, selectedWbs.toList(), selectedChars.toList(), selectedPresetId) },
                    enabled = title.isNotBlank(),
                ) { Text("保存剧本") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun PresetDetailDialog(
    pr: PresetEntity,
    initialBanned: String,
    initialTemp: String,
    initialTopP: String,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String) -> Unit,
) {
    var name by remember(pr.id, pr.version) { mutableStateOf(pr.name) }
    var sysPrompt by remember(pr.id, pr.version) { mutableStateOf(pr.systemPrompt) }
    var styleGuide by remember(pr.id, pr.version) { mutableStateOf(pr.styleGuide) }
    var banned by remember(pr.id, pr.version) { mutableStateOf(initialBanned) }
    var temp by remember(pr.id, pr.version) { mutableStateOf(initialTemp) }
    var topP by remember(pr.id, pr.version) { mutableStateOf(initialTopP) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (readOnly) "文风预设详情（只读）" else "编辑文风预设") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !readOnly, label = { Text("预设名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = sysPrompt, onValueChange = { sysPrompt = it }, enabled = !readOnly, label = { Text("系统提示词") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = styleGuide, onValueChange = { styleGuide = it }, enabled = !readOnly, label = { Text("文风指导") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = banned, onValueChange = { banned = it }, enabled = !readOnly, label = { Text("防 AI 味禁词表（逗号分隔）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = temp, onValueChange = { temp = it }, enabled = !readOnly, label = { Text("Temperature") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = topP, onValueChange = { topP = it }, enabled = !readOnly, label = { Text("Top P") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            if (!readOnly) {
                Button(
                    onClick = { onSave(name, sysPrompt, styleGuide, banned, temp, topP) },
                    enabled = name.isNotBlank(),
                ) { Text("保存预设") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun ReverseScanDialog(
    sourceLabel: String,
    items: List<SyncDiffItemDto>,
    onDismiss: () -> Unit,
    onPullSelected: (List<String>) -> Unit,
) {
    val selected = remember(items) {
        mutableStateMapOf<String, Boolean>().apply {
            items.filter { it.status != "unchanged" }.forEach { put(it.itemKey, true) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("差异预览 · $sourceLabel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "仅收录你勾选的条目；未勾选的资产绝不会覆盖共享资产库主设定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (items.isEmpty()) {
                    Text("未检测到任何新增或变更资产。", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(items, key = { it.itemKey }) { item ->
                            val statusText = when (item.status) {
                                "new" -> "新增"
                                "modified" -> "有变更"
                                else -> "未变化"
                            }
                            val typeText = if (item.assetType == "worldbook") "世界书" else "角色卡"
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                ) {
                                    Checkbox(
                                        checked = selected[item.itemKey] == true,
                                        onCheckedChange = { checked -> selected[item.itemKey] = checked },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(item.name, style = MaterialTheme.typography.labelLarge)
                                            SmallPill("$typeText · $statusText")
                                        }
                                        if (item.summary.isNotBlank()) {
                                            Text(
                                                item.summary,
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
        },
        confirmButton = {
            Button(
                onClick = { onPullSelected(selected.filterValues { it }.keys.toList()) },
                enabled = selected.values.any { it },
            ) { Text("收录勾选项 (${selected.values.count { it }})") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
