package com.storybridge.app.data.repository

import com.storybridge.app.data.local.*
import com.storybridge.app.data.model.*
import com.storybridge.app.data.network.StoryBridgeApi
import kotlinx.serialization.encodeToString

data class AssetsLoadResult(
    val isOfflineReadOnly: Boolean,
    val worldbooks: List<WorldbookEntity>,
    val characters: List<CharacterEntity>,
    val scripts: List<ScriptEntity>,
    val presets: List<PresetEntity>,
    val errorMessage: String? = null,
)

class StoryBridgeRepository(
    val authStore: AuthStore,
    val api: StoryBridgeApi,
    private val db: StoryBridgeDatabase,
    private val avatarCache: AvatarDiskCache,
) {
    private val dao = db.dao()
    private val json = api.json

    suspend fun login(apiBaseUrl: String, username: String, password: String): SavedSession {
        val previousAccountId = authStore.getSession()?.account?.id
        authStore.setApiBaseUrl(apiBaseUrl)
        val resp = api.login(username, password)
        val session = SavedSession(
            apiBaseUrl = apiBaseUrl.trim().trimEnd('/'),
            accessToken = resp.accessToken,
            refreshToken = resp.refreshToken,
            account = resp.account,
        )
        // If switching accounts, purge previous account's local Room & avatar cache for strict isolation
        if (previousAccountId != null && previousAccountId != resp.account.id) {
            dao.clearAllForAccount(previousAccountId)
            avatarCache.clearAccount(previousAccountId)
        }
        authStore.saveSession(session)
        return session
    }

    suspend fun logoutAndPurgeCurrentAccount() {
        val currentId = authStore.getSession()?.account?.id
        authStore.clearSession()
        if (currentId != null) {
            dao.clearAllForAccount(currentId)
            avatarCache.clearAccount(currentId)
        }
    }

    suspend fun requestSsoUrl(target: String): String {
        val ticket = api.createSsoTicket(target)
        return if (ticket.callbackUrl.startsWith("http://") || ticket.callbackUrl.startsWith("https://")) {
            ticket.callbackUrl
        } else {
            "${authStore.getApiBaseUrl().trimEnd('/')}${ticket.callbackPath}"
        }
    }

    /** Online-first snapshot fetch; automatically falls back to Room read-only cache when offline. */
    suspend fun loadAssets(): AssetsLoadResult {
        val accountId = authStore.getSession()?.account?.id
            ?: return AssetsLoadResult(true, emptyList(), emptyList(), emptyList(), emptyList(), "未登录")

        return try {
            val snap = api.getAssetsSnapshot()
            val wbEntities = snap.worldbooks.map { wb ->
                WorldbookEntity(
                    accountId = accountId,
                    id = wb.id,
                    name = wb.name,
                    description = wb.description,
                    tagsJson = json.encodeToString(wb.tags),
                    version = wb.version,
                    entriesJson = json.encodeToString(wb.entries),
                    updatedAt = wb.updatedAt,
                )
            }
            val charEntities = snap.characters.map { ch ->
                val avatarPath = if (ch.hasAvatar) {
                    val cached = avatarCache.getAvatarPath(accountId, ch.id, ch.version)
                    if (cached.isNotBlank()) {
                        cached
                    } else {
                        runCatching {
                            val bytes = api.downloadCharacterAvatar(ch.id)
                            avatarCache.saveAvatar(accountId, ch.id, bytes, ch.version)
                        }.getOrDefault("")
                    }
                } else {
                    ""
                }
                CharacterEntity(
                    accountId = accountId,
                    id = ch.id,
                    name = ch.name,
                    description = ch.description,
                    personality = ch.personality,
                    scenario = ch.scenario,
                    firstMes = ch.firstMes,
                    mesExample = ch.mesExample,
                    alternateGreetingsJson = json.encodeToString(ch.alternateGreetings),
                    tagsJson = json.encodeToString(ch.tags),
                    creatorNotes = ch.creatorNotes,
                    systemPrompt = ch.systemPrompt,
                    postHistoryInstructions = ch.postHistoryInstructions,
                    hasV2Extensions = ch.v2Extensions.isNotEmpty(),
                    localAvatarPath = avatarPath,
                    version = ch.version,
                    updatedAt = ch.updatedAt,
                )
            }
            val scriptEntities = snap.scripts.map { sc ->
                ScriptEntity(
                    accountId = accountId,
                    id = sc.id,
                    title = sc.title,
                    summary = sc.summary,
                    content = sc.content,
                    boundWorldbookIdsJson = json.encodeToString(sc.boundWorldbookIds),
                    boundCharacterIdsJson = json.encodeToString(sc.boundCharacterIds),
                    boundPresetId = sc.boundPresetId,
                    version = sc.version,
                    updatedAt = sc.updatedAt,
                )
            }
            val presetEntities = snap.presets.map { pr ->
                PresetEntity(
                    accountId = accountId,
                    id = pr.id,
                    name = pr.name,
                    systemPrompt = pr.systemPrompt,
                    styleGuide = pr.styleGuide,
                    bannedWordsJson = json.encodeToString(pr.bannedWords),
                    samplingParamsJson = json.encodeToString(pr.samplingParams),
                    version = pr.version,
                    updatedAt = pr.updatedAt,
                )
            }
            dao.replaceAssetsSnapshot(accountId, wbEntities, charEntities, scriptEntities, presetEntities)
            AssetsLoadResult(false, wbEntities, charEntities, scriptEntities, presetEntities)
        } catch (exc: Exception) {
            AssetsLoadResult(
                isOfflineReadOnly = true,
                worldbooks = dao.getWorldbooks(accountId),
                characters = dao.getCharacters(accountId),
                scripts = dao.getScripts(accountId),
                presets = dao.getPresets(accountId),
                errorMessage = exc.message,
            )
        }
    }

    suspend fun syncOfflineNovels(): Pair<List<NovelProjectEntity>, List<NovelChapterEntity>> {
        val accountId = authStore.getSession()?.account?.id ?: return emptyList<NovelProjectEntity>() to emptyList()
        val bundle = api.getOfflineNovelBundle()
        val projects = bundle.projects.map {
            NovelProjectEntity(accountId, it.id, it.title, it.summary, it.status, it.chapterCount, it.updatedAt)
        }
        val chapters = bundle.chapters.map {
            NovelChapterEntity(accountId, it.id, it.projectId, it.chapterNumber, it.title, it.outline, it.content, it.updatedAt)
        }
        dao.replaceNovelBundle(accountId, projects, chapters)
        return projects to chapters
    }

    suspend fun loadCachedNovels(): Pair<List<NovelProjectEntity>, List<NovelChapterEntity>> {
        val accountId = authStore.getSession()?.account?.id ?: return emptyList<NovelProjectEntity>() to emptyList()
        return dao.getNovelProjects(accountId) to dao.getAllChapters(accountId)
    }

    suspend fun clearOfflineCache() {
        val accountId = authStore.getSession()?.account?.id ?: return
        dao.clearAllForAccount(accountId)
        avatarCache.clearAccount(accountId)
    }
}
