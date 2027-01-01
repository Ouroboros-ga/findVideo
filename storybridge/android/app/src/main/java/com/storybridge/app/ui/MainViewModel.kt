package com.storybridge.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.storybridge.app.BuildConfig
import com.storybridge.app.data.local.*
import com.storybridge.app.data.model.*
import com.storybridge.app.data.repository.StoryBridgeRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

data class MainUiState(
    val apiBaseUrl: String = BuildConfig.DEFAULT_API_BASE_URL,
    val workbenchTarget: String = BuildConfig.WORKBENCH_TARGET,
    val appTitle: String = BuildConfig.APP_DISPLAY_NAME,
    val session: SavedSession? = null,
    val isLoading: Boolean = false,
    val isBusy: Boolean = false,
    val bannerMessage: String? = null,
    val isOfflineReadOnly: Boolean = false,
    val ssoUrl: String? = null,
    val ssoGeneration: Int = 0,

    // Shared Assets (SSOT online or Room offline read-only)
    val worldbooks: List<WorldbookEntity> = emptyList(),
    val characters: List<CharacterEntity> = emptyList(),
    val scripts: List<ScriptEntity> = emptyList(),
    val presets: List<PresetEntity> = emptyList(),

    // Models & preferences
    val availableModels: List<ModelItemDto> = emptyList(),
    val modelPreferences: ModelPreferencesDto = ModelPreferencesDto(),

    // Reverse scan diff
    val scanSource: String? = null,
    val scanDisplayLabel: String = "",
    val scanItems: List<SyncDiffItemDto> = emptyList(),

    // Novels (cached Room + online pickers) & offline reader
    val novelProjects: List<NovelProjectEntity> = emptyList(),
    val novelChapters: List<NovelChapterEntity> = emptyList(),
    val onlineProjects: List<NovelProjectDto> = emptyList(),
    val onlineChaptersByProject: Map<String, List<NovelChapterDto>> = emptyMap(),
    val tavernSessions: List<TavernSessionDto> = emptyList(),
    val polishDraft: TavernToNovelPreviewResponseDto? = null,
)

class MainViewModel(
    private val repo: StoryBridgeRepository,
    workbenchTarget: String = BuildConfig.WORKBENCH_TARGET,
    appTitle: String = BuildConfig.APP_DISPLAY_NAME,
) : ViewModel() {

    private val _state = MutableStateFlow(
        MainUiState(
            apiBaseUrl = repo.authStore.getApiBaseUrl(),
            workbenchTarget = workbenchTarget,
            appTitle = appTitle,
            session = repo.authStore.getSession(),
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        if (_state.value.session != null) {
            refreshAllAfterAuth()
        }
    }

    fun decodeEntries(wb: WorldbookEntity): List<WorldbookEntryDto> =
        runCatching { repo.api.json.decodeFromString<List<WorldbookEntryDto>>(wb.entriesJson) }.getOrDefault(emptyList())

    fun decodeStringList(rawJson: String): List<String> =
        runCatching { repo.api.json.decodeFromString<List<String>>(rawJson) }.getOrDefault(emptyList())

    fun decodeSamplingParam(rawJson: String, key: String, fallback: String): String =
        runCatching {
            val obj = repo.api.json.decodeFromString<JsonObject>(rawJson)
            obj[key]?.jsonPrimitive?.content ?: fallback
        }.getOrDefault(fallback)

    fun clearBanner() {
        _state.update { it.copy(bannerMessage = null) }
    }

    fun login(apiBaseUrl: String, username: String, password: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, bannerMessage = null) }
            runCatching {
                repo.login(apiBaseUrl, username.trim(), password)
            }.onSuccess { session ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        apiBaseUrl = session.apiBaseUrl,
                        session = session,
                        isOfflineReadOnly = false,
                    )
                }
                refreshAllAfterAuth()
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, bannerMessage = "登录失败：${err.message ?: "请检查网络或账号密码"}") }
            }
        }
    }

    fun logoutAndSwitchAccount(onCleared: () -> Unit = {}) {
        viewModelScope.launch {
            repo.logoutAndPurgeCurrentAccount()
            onCleared()
            _state.update {
                it.copy(
                    session = null,
                    ssoUrl = null,
                    isOfflineReadOnly = false,
                    worldbooks = emptyList(),
                    characters = emptyList(),
                    scripts = emptyList(),
                    presets = emptyList(),
                    novelProjects = emptyList(),
                    novelChapters = emptyList(),
                    onlineProjects = emptyList(),
                    onlineChaptersByProject = emptyMap(),
                    tavernSessions = emptyList(),
                    scanSource = null,
                    scanItems = emptyList(),
                    polishDraft = null,
                    bannerMessage = "已退出当前账号，本地缓存与工作台会话已彻底清空",
                )
            }
        }
    }

    fun refreshAllAfterAuth() {
        refreshSsoUrl()
        refreshAssets()
        refreshModelsAndPreferences()
        loadCachedNovels()
        refreshOnlineNovelProjects()
    }

    fun refreshSsoUrl() {
        val target = _state.value.workbenchTarget
        viewModelScope.launch {
            runCatching { repo.requestSsoUrl(target) }
                .onSuccess { url ->
                    _state.update {
                        it.copy(
                            ssoUrl = url,
                            ssoGeneration = it.ssoGeneration + 1,
                            isOfflineReadOnly = false,
                        )
                    }
                }
                .onFailure {
                    _state.update { it.copy(isOfflineReadOnly = true) }
                }
        }
    }

    fun refreshAssets() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true) }
            val result = repo.loadAssets()
            _state.update {
                it.copy(
                    isLoading = false,
                    isOfflineReadOnly = result.isOfflineReadOnly,
                    worldbooks = result.worldbooks,
                    characters = result.characters,
                    scripts = result.scripts,
                    presets = result.presets,
                    bannerMessage = if (result.isOfflineReadOnly) "网络不可用，已切换至离线只读模式" else it.bannerMessage,
                )
            }
        }
    }

    fun refreshModelsAndPreferences() {
        viewModelScope.launch {
            runCatching {
                val models = repo.api.listModels().models
                val prefs = repo.api.getModelPreferences()
                models to prefs
            }.onSuccess { (models, prefs) ->
                _state.update { it.copy(availableModels = models, modelPreferences = prefs) }
            }
        }
    }

    fun saveModelPreferences(prefs: ModelPreferencesDto) {
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.updateModelPreferences(prefs) }
                .onSuccess { updated ->
                    _state.update { it.copy(isBusy = false, modelPreferences = updated, bannerMessage = "默认模型偏好已保存") }
                }
                .onFailure { err ->
                    _state.update { it.copy(isBusy = false, bannerMessage = "保存失败：${err.message}") }
                }
        }
    }

    // === Worldbooks & Entries ===

    fun createWorldbook(name: String, description: String, tagsCsv: String = "") {
        if (_state.value.isOfflineReadOnly) return
        val tags = parseCsvTags(tagsCsv)
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.createWorldbook(WorldbookDto(name = name.trim(), description = description.trim(), tags = tags)) }
                .onSuccess {
                    _state.update { it.copy(isBusy = false, bannerMessage = "世界书已创建并原子同步至酒馆") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "创建失败：${err.message}") } }
        }
    }

    fun updateWorldbook(id: String, name: String, description: String, tagsCsv: String) {
        if (_state.value.isOfflineReadOnly) return
        val tags = parseCsvTags(tagsCsv)
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.updateWorldbook(id, WorldbookDto(id = id, name = name.trim(), description = description.trim(), tags = tags)) }
                .onSuccess {
                    _state.update { it.copy(isBusy = false, bannerMessage = "世界书已更新并同步") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "更新失败：${err.message}") } }
        }
    }

    fun saveWorldbookEntry(
        wbId: String,
        existingEntryId: String?,
        uid: Int,
        comment: String,
        content: String,
        keysCsv: String,
        secondaryKeysCsv: String,
        constant: Boolean,
        enabled: Boolean,
        sortOrder: Int,
    ) {
        if (_state.value.isOfflineReadOnly) return
        val dto = WorldbookEntryDto(
            id = existingEntryId.orEmpty(),
            worldbookId = wbId,
            uid = uid,
            comment = comment.trim(),
            content = content,
            keys = parseCsvTags(keysCsv),
            secondaryKeys = parseCsvTags(secondaryKeysCsv),
            constant = constant,
            selective = !constant,
            enabled = enabled,
            sortOrder = sortOrder,
        )
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                if (existingEntryId.isNullOrBlank()) {
                    repo.api.createWorldbookEntry(wbId, dto)
                } else {
                    repo.api.updateWorldbookEntry(wbId, existingEntryId, dto)
                }
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "世界书条目已保存并原子下发") }
                refreshAssets()
            }.onFailure { err ->
                _state.update { it.copy(isBusy = false, bannerMessage = "保存条目失败：${err.message}") }
            }
        }
    }

    fun deleteWorldbookEntry(wbId: String, entryId: String) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.deleteWorldbookEntry(wbId, entryId) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "条目已删除并同步") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(bannerMessage = "删除条目失败：${err.message}") } }
        }
    }

    fun deleteWorldbook(id: String) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.deleteWorldbook(id) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "世界书已删除") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(bannerMessage = "删除失败：${err.message}") } }
        }
    }

    fun exportWorldbookJson(id: String, suggestedName: String, onReady: (String, String, ByteArray) -> Unit) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.exportWorldbookJson(id) }
                .onSuccess { bytes ->
                    _state.update { it.copy(isBusy = false) }
                    onReady("${suggestedName.ifBlank { "worldbook" }}.json", "application/json", bytes)
                }
                .onFailure { err ->
                    _state.update { it.copy(isBusy = false, bannerMessage = "导出世界书失败：${err.message}") }
                }
        }
    }

    // === Characters ===

    fun createCharacter(
        name: String,
        description: String,
        personality: String,
        scenario: String = "",
        firstMes: String = "",
        tagsCsv: String = "",
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.createCharacter(
                    CharacterDto(
                        name = name.trim(),
                        description = description,
                        personality = personality,
                        scenario = scenario,
                        firstMes = firstMes,
                        tags = parseCsvTags(tagsCsv),
                    )
                )
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "角色卡已创建并下发至酒馆") }
                refreshAssets()
            }.onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "创建失败：${err.message}") } }
        }
    }

    fun updateCharacter(
        id: String,
        name: String,
        description: String,
        personality: String,
        scenario: String,
        firstMes: String,
        mesExample: String,
        tagsCsv: String,
        creatorNotes: String,
        systemPrompt: String,
        postHistoryInstructions: String,
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.updateCharacter(
                    id,
                    CharacterDto(
                        id = id,
                        name = name.trim(),
                        description = description,
                        personality = personality,
                        scenario = scenario,
                        firstMes = firstMes,
                        mesExample = mesExample,
                        tags = parseCsvTags(tagsCsv),
                        creatorNotes = creatorNotes,
                        systemPrompt = systemPrompt,
                        postHistoryInstructions = postHistoryInstructions,
                    )
                )
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "角色卡已更新（V2 扩展字段无损保留）") }
                refreshAssets()
            }.onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "更新失败：${err.message}") } }
        }
    }

    fun importCharacterRawBytes(fileName: String, rawBytes: ByteArray, mimeType: String = "image/png") {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.importCharacterRawBytes(fileName, rawBytes, mimeType) }
                .onSuccess { created ->
                    _state.update { it.copy(isBusy = false, bannerMessage = "已无损导入角色卡：${created.name}") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "导入失败：${err.message}") } }
        }
    }

    fun exportCharacterPng(id: String, suggestedName: String, onReady: (String, String, ByteArray) -> Unit) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.exportCharacterPng(id) }
                .onSuccess { bytes ->
                    _state.update { it.copy(isBusy = false) }
                    onReady("${suggestedName.ifBlank { "character" }}.png", "image/png", bytes)
                }
                .onFailure { err ->
                    _state.update { it.copy(isBusy = false, bannerMessage = "导出 PNG 失败：${err.message}") }
                }
        }
    }

    fun importWorldbookRawBytes(fileName: String, rawBytes: ByteArray) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.importWorldbookJson(fileName, rawBytes) }
                .onSuccess { created ->
                    _state.update { it.copy(isBusy = false, bannerMessage = "已导入世界书：${created.name}") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "导入失败：${err.message}") } }
        }
    }

    fun deleteCharacter(id: String) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.deleteCharacter(id) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "角色卡已删除") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(bannerMessage = "删除失败：${err.message}") } }
        }
    }

    // === Scripts ===

    fun createScript(
        title: String,
        content: String,
        wbIds: List<String>,
        charIds: List<String>,
        presetId: String?,
        summary: String = "",
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.createScript(
                    ScriptDto(
                        title = title.trim(),
                        content = content,
                        summary = summary.ifBlank { content.take(120).replace("\n", " ") },
                        boundWorldbookIds = wbIds,
                        boundCharacterIds = charIds,
                        boundPresetId = presetId,
                    )
                )
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "剧本原稿已保存") }
                refreshAssets()
            }.onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "创建失败：${err.message}") } }
        }
    }

    fun updateScript(
        id: String,
        title: String,
        summary: String,
        content: String,
        wbIds: List<String>,
        charIds: List<String>,
        presetId: String?,
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.updateScript(
                    id,
                    ScriptDto(
                        id = id,
                        title = title.trim(),
                        summary = summary.ifBlank { content.take(120).replace("\n", " ") },
                        content = content,
                        boundWorldbookIds = wbIds,
                        boundCharacterIds = charIds,
                        boundPresetId = presetId,
                    )
                )
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "剧本与绑定设定已更新") }
                refreshAssets()
            }.onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "更新失败：${err.message}") } }
        }
    }

    fun importScriptRawBytes(fileName: String, rawBytes: ByteArray) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.importScriptRawBytes(fileName, rawBytes) }
                .onSuccess {
                    _state.update { s -> s.copy(isBusy = false, bannerMessage = "已导入剧本：${it.title}") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "导入失败：${err.message}") } }
        }
    }

    fun deleteScript(id: String) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.deleteScript(id) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "剧本已删除") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(bannerMessage = "删除失败：${err.message}") } }
        }
    }

    // === Presets ===

    fun createPreset(
        name: String,
        styleGuide: String,
        bannedWordsCsv: String,
        systemPrompt: String = "",
        temperature: String = "0.85",
        topP: String = "0.92",
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.createPreset(
                    PresetDto(
                        name = name.trim(),
                        systemPrompt = systemPrompt,
                        styleGuide = styleGuide,
                        bannedWords = parseCsvTags(bannedWordsCsv),
                        samplingParams = buildSamplingJson(temperature, topP),
                    )
                )
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "文风预设已创建并下发") }
                refreshAssets()
            }.onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "创建失败：${err.message}") } }
        }
    }

    fun updatePreset(
        id: String,
        name: String,
        systemPrompt: String,
        styleGuide: String,
        bannedWordsCsv: String,
        temperature: String,
        topP: String,
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.updatePreset(
                    id,
                    PresetDto(
                        id = id,
                        name = name.trim(),
                        systemPrompt = systemPrompt,
                        styleGuide = styleGuide,
                        bannedWords = parseCsvTags(bannedWordsCsv),
                        samplingParams = buildSamplingJson(temperature, topP),
                    )
                )
            }.onSuccess {
                _state.update { it.copy(isBusy = false, bannerMessage = "文风预设已更新并同步") }
                refreshAssets()
            }.onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "更新失败：${err.message}") } }
        }
    }

    fun deletePreset(id: String) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.deletePreset(id) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "文风预设已删除") }
                    refreshAssets()
                }
                .onFailure { err -> _state.update { it.copy(bannerMessage = "删除失败：${err.message}") } }
        }
    }

    // === Reverse manual scan & selective pull ===

    fun scanSillyTavern() {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.scanSillyTavern() }
                .onSuccess { resp ->
                    _state.update {
                        it.copy(
                            isBusy = false,
                            scanSource = "sillytavern",
                            scanDisplayLabel = "私密酒馆目录",
                            scanItems = resp.items,
                        )
                    }
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "扫描酒馆失败：${err.message}") } }
        }
    }

    fun scanMuMuProject(projectId: String, projectTitle: String = projectId) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.api.scanMuMuProject(projectId) }
                .onSuccess { resp ->
                    _state.update {
                        it.copy(
                            isBusy = false,
                            scanSource = "mumu:$projectId",
                            scanDisplayLabel = "小说项目《$projectTitle》",
                            scanItems = resp.items,
                        )
                    }
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "扫描小说项目失败：${err.message}") } }
        }
    }

    fun pullSelectedScanItems(itemKeys: List<String>) {
        val src = _state.value.scanSource ?: return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                if (src == "sillytavern") {
                    repo.api.pullSillyTavern(itemKeys)
                } else {
                    repo.api.pullMuMuProject(src.removePrefix("mumu:"), itemKeys)
                }
            }.onSuccess { res ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        scanSource = null,
                        scanItems = emptyList(),
                        bannerMessage = "已收录 ${res.pulled.size} 项变更至共享资产库",
                    )
                }
                refreshAssets()
            }.onFailure { err ->
                _state.update { it.copy(isBusy = false, bannerMessage = "收录失败：${err.message}") }
            }
        }
    }

    fun dismissScanDialog() {
        _state.update { it.copy(scanSource = null, scanItems = emptyList()) }
    }

    // === Online Novel Pickers & Offline Novels Cache ===

    fun refreshOnlineNovelProjects() {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.listNovelProjects() }
                .onSuccess { projects ->
                    _state.update { it.copy(onlineProjects = projects) }
                    projects.firstOrNull()?.id?.let { loadOnlineChaptersForProject(it) }
                }
        }
    }

    fun loadOnlineChaptersForProject(projectId: String) {
        if (_state.value.isOfflineReadOnly || projectId.isBlank()) return
        viewModelScope.launch {
            runCatching { repo.api.listProjectChapters(projectId) }
                .onSuccess { chapters ->
                    _state.update { s ->
                        s.copy(onlineChaptersByProject = s.onlineChaptersByProject + (projectId to chapters))
                    }
                }
        }
    }

    fun syncOfflineNovels() {
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching { repo.syncOfflineNovels() }
                .onSuccess { (projects, chapters) ->
                    _state.update {
                        it.copy(
                            isBusy = false,
                            novelProjects = projects,
                            novelChapters = chapters,
                            bannerMessage = "已同步 ${projects.size} 本小说、${chapters.size} 个离线章节",
                        )
                    }
                }
                .onFailure { err -> _state.update { it.copy(isBusy = false, bannerMessage = "同步离线小说失败：${err.message}") } }
        }
    }

    fun loadCachedNovels() {
        viewModelScope.launch {
            val (projects, chapters) = repo.loadCachedNovels()
            _state.update { it.copy(novelProjects = projects, novelChapters = chapters) }
        }
    }

    fun clearOfflineCache() {
        viewModelScope.launch {
            repo.clearOfflineCache()
            _state.update {
                it.copy(
                    worldbooks = emptyList(),
                    characters = emptyList(),
                    scripts = emptyList(),
                    presets = emptyList(),
                    novelProjects = emptyList(),
                    novelChapters = emptyList(),
                    bannerMessage = "已清空当前账号本地离线缓存",
                )
            }
        }
    }

    // === Three Cross-End Workflows ===

    fun triggerScriptToNovel(
        scriptId: String,
        customTitle: String? = null,
        wbIds: List<String>? = null,
        charIds: List<String>? = null,
        presetId: String? = null,
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.scriptToNovel(
                    ScriptToNovelRequestDto(
                        scriptId = scriptId,
                        title = customTitle?.takeIf { it.isNotBlank() },
                        worldbookIds = wbIds,
                        characterIds = charIds,
                        presetId = presetId,
                    )
                )
            }.onSuccess { res ->
                _state.update { it.copy(isBusy = false, bannerMessage = "一键开书成功：《${res.title}》大纲规划已启动") }
                refreshOnlineNovelProjects()
                syncOfflineNovels()
            }.onFailure { err ->
                _state.update { it.copy(isBusy = false, bannerMessage = "一键开书失败：${err.message}") }
            }
        }
    }

    fun triggerNovelToTavern(projectId: String, chapterId: String, customOpening: String? = null) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.novelToTavern(
                    NovelToTavernRequestDto(
                        projectId = projectId,
                        chapterId = chapterId,
                        customOpening = customOpening?.takeIf { it.isNotBlank() },
                    )
                )
            }.onSuccess { res ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        bannerMessage = "已打包送入酒馆：角色卡「${res.characterName}」与专属世界书就绪",
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isBusy = false, bannerMessage = "送酒馆细演失败：${err.message}") }
            }
        }
    }

    fun prepareWorkflowData() {
        if (_state.value.isOfflineReadOnly) return
        loadTavernSessions()
        refreshOnlineNovelProjects()
    }

    fun loadTavernSessions() {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            runCatching { repo.api.listTavernSessions() }
                .onSuccess { list -> _state.update { it.copy(tavernSessions = list) } }
                .onFailure { err -> _state.update { it.copy(bannerMessage = "加载酒馆会话失败：${err.message}") } }
        }
    }

    fun previewTavernToNovel(
        sessionId: String,
        lastNTurns: Int,
        presetId: String?,
        extraInstructions: String = "",
    ) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.tavernToNovelPreview(
                    TavernToNovelPreviewRequestDto(
                        sessionId = sessionId,
                        lastNTurns = lastNTurns,
                        presetId = presetId,
                        extraInstructions = extraInstructions,
                    )
                )
            }.onSuccess { draft ->
                _state.update { it.copy(isBusy = false, polishDraft = draft) }
            }.onFailure { err ->
                _state.update { it.copy(isBusy = false, bannerMessage = "润色预览失败：${err.message}") }
            }
        }
    }

    fun commitTavernToNovel(projectId: String, chapterId: String, content: String, mode: String) {
        if (_state.value.isOfflineReadOnly) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true) }
            runCatching {
                repo.api.tavernToNovelCommit(
                    TavernToNovelCommitRequestDto(projectId = projectId, chapterId = chapterId, content = content, mode = mode)
                )
            }.onSuccess { res ->
                val modeLabel = if (mode == "replace") "替换" else "追加"
                _state.update {
                    it.copy(
                        isBusy = false,
                        polishDraft = null,
                        bannerMessage = "已按「$modeLabel」模式写回《${res.chapterTitle}》（共 ${res.finalLength} 字）",
                    )
                }
                syncOfflineNovels()
            }.onFailure { err ->
                _state.update { it.copy(isBusy = false, bannerMessage = "写回小说失败：${err.message}") }
            }
        }
    }

    fun clearPolishDraft() {
        _state.update { it.copy(polishDraft = null) }
    }

    fun postBanner(message: String) {
        _state.update { it.copy(bannerMessage = message) }
    }

    private fun parseCsvTags(raw: String): List<String> =
        raw.split(",", "，", "、", "\n").map { it.trim() }.filter { it.isNotBlank() }.distinct()

    private fun buildSamplingJson(tempStr: String, topPStr: String): JsonObject = buildJsonObject {
        tempStr.trim().toDoubleOrNull()?.let { put("temperature", JsonPrimitive(it)) }
        topPStr.trim().toDoubleOrNull()?.let { put("top_p", JsonPrimitive(it)) }
    }
}
