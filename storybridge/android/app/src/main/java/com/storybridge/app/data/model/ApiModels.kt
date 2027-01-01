package com.storybridge.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class LoginRequestDto(
    val username: String,
    val password: String,
)

@Serializable
data class RefreshRequestDto(
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
data class AccountDto(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    val slot: Int,
    @SerialName("st_handle") val stHandle: String,
    @SerialName("new_api_admin_url") val newApiAdminUrl: String = "",
)

@Serializable
data class TokenResponseDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String = "bearer",
    @SerialName("expires_in") val expiresIn: Int = 3600,
    val account: AccountDto,
)

@Serializable
data class SsoTicketRequestDto(
    val target: String,
)

@Serializable
data class SsoTicketResponseDto(
    val ticket: String,
    val target: String,
    @SerialName("expires_in") val expiresIn: Int,
    @SerialName("callback_path") val callbackPath: String,
    @SerialName("callback_url") val callbackUrl: String,
)

@Serializable
data class ModelItemDto(
    val id: String,
    @SerialName("owned_by") val ownedBy: String = "",
)

@Serializable
data class ModelListResponseDto(
    val models: List<ModelItemDto> = emptyList(),
)

@Serializable
data class ModelPreferencesDto(
    @SerialName("account_id") val accountId: String = "",
    @SerialName("planning_model") val planningModel: String = "",
    @SerialName("writing_model") val writingModel: String = "",
    @SerialName("roleplay_model") val roleplayModel: String = "",
    @SerialName("embedding_model") val embeddingModel: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class WorldbookEntryDto(
    val id: String = "",
    @SerialName("worldbook_id") val worldbookId: String = "",
    val uid: Int = 0,
    val comment: String = "",
    val content: String = "",
    val keys: List<String> = emptyList(),
    @SerialName("secondary_keys") val secondaryKeys: List<String> = emptyList(),
    val constant: Boolean = false,
    val selective: Boolean = true,
    val enabled: Boolean = true,
    val position: Int = 0,
    @SerialName("sort_order") val sortOrder: Int = 100,
    val extra: JsonObject = JsonObject(emptyMap()),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class WorldbookDto(
    val id: String = "",
    val name: String,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val version: Int = 1,
    val extra: JsonObject = JsonObject(emptyMap()),
    val entries: List<WorldbookEntryDto> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class CharacterDto(
    val id: String = "",
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    @SerialName("first_mes") val firstMes: String = "",
    @SerialName("mes_example") val mesExample: String = "",
    @SerialName("alternate_greetings") val alternateGreetings: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    @SerialName("creator_notes") val creatorNotes: String = "",
    @SerialName("system_prompt") val systemPrompt: String = "",
    @SerialName("post_history_instructions") val postHistoryInstructions: String = "",
    @SerialName("has_avatar") val hasAvatar: Boolean = false,
    @SerialName("avatar_url") val avatarUrl: String = "",
    @SerialName("v2_extensions") val v2Extensions: JsonObject = JsonObject(emptyMap()),
    val version: Int = 1,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class ScriptDto(
    val id: String = "",
    val title: String,
    val content: String = "",
    val summary: String = "",
    @SerialName("bound_worldbook_ids") val boundWorldbookIds: List<String> = emptyList(),
    @SerialName("bound_character_ids") val boundCharacterIds: List<String> = emptyList(),
    @SerialName("bound_preset_id") val boundPresetId: String? = null,
    val version: Int = 1,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class PresetDto(
    val id: String = "",
    val name: String,
    @SerialName("system_prompt") val systemPrompt: String = "",
    @SerialName("style_guide") val styleGuide: String = "",
    @SerialName("banned_words") val bannedWords: List<String> = emptyList(),
    @SerialName("sampling_params") val samplingParams: JsonObject = JsonObject(emptyMap()),
    val extra: JsonObject = JsonObject(emptyMap()),
    val version: Int = 1,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class AssetSnapshotDto(
    @SerialName("account_id") val accountId: String,
    @SerialName("generated_at") val generatedAt: String,
    val worldbooks: List<WorldbookDto> = emptyList(),
    val characters: List<CharacterDto> = emptyList(),
    val scripts: List<ScriptDto> = emptyList(),
    val presets: List<PresetDto> = emptyList(),
)

@Serializable
data class SyncDiffItemDto(
    @SerialName("item_key") val itemKey: String,
    @SerialName("asset_type") val assetType: String,
    val name: String,
    val status: String,
    @SerialName("existing_asset_id") val existingAssetId: String? = null,
    val summary: String = "",
    @SerialName("external_ref") val externalRef: String = "",
)

@Serializable
data class SyncScanResponseDto(
    val source: String,
    val items: List<SyncDiffItemDto> = emptyList(),
)

@Serializable
data class SyncPullRequestDto(
    @SerialName("item_keys") val itemKeys: List<String>,
)

@Serializable
data class SyncPullResultItemDto(
    @SerialName("item_key") val itemKey: String,
    @SerialName("asset_type") val assetType: String,
    @SerialName("asset_id") val assetId: String,
    val action: String,
    val version: Int,
)

@Serializable
data class SyncPullResponseDto(
    val pulled: List<SyncPullResultItemDto> = emptyList(),
)

@Serializable
data class NovelProjectDto(
    val id: String,
    val title: String,
    val summary: String = "",
    val status: String = "",
    @SerialName("chapter_count") val chapterCount: Int = 0,
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class NovelChapterDto(
    val id: String,
    @SerialName("project_id") val projectId: String,
    @SerialName("chapter_number") val chapterNumber: Int,
    val title: String,
    val outline: String = "",
    val content: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class OfflineNovelBundleDto(
    @SerialName("account_id") val accountId: String,
    @SerialName("generated_at") val generatedAt: String,
    val projects: List<NovelProjectDto> = emptyList(),
    val chapters: List<NovelChapterDto> = emptyList(),
)

@Serializable
data class ScriptToNovelRequestDto(
    @SerialName("script_id") val scriptId: String,
    val title: String? = null,
    @SerialName("worldbook_ids") val worldbookIds: List<String>? = null,
    @SerialName("character_ids") val characterIds: List<String>? = null,
    @SerialName("preset_id") val presetId: String? = null,
    @SerialName("planning_model") val planningModel: String? = null,
)

@Serializable
data class ScriptToNovelResponseDto(
    @SerialName("project_id") val projectId: String,
    val title: String,
    @SerialName("outline_task_id") val outlineTaskId: String,
    val status: String,
)

@Serializable
data class NovelToTavernRequestDto(
    @SerialName("project_id") val projectId: String,
    @SerialName("chapter_id") val chapterId: String,
    @SerialName("custom_opening") val customOpening: String? = null,
)

@Serializable
data class NovelToTavernResponseDto(
    @SerialName("scene_card_id") val sceneCardId: String,
    @SerialName("character_file") val characterFile: String,
    @SerialName("worldbook_file") val worldbookFile: String,
    @SerialName("character_name") val characterName: String,
    @SerialName("worldbook_name") val worldbookName: String,
)

@Serializable
data class TavernSessionDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("character_name") val characterName: String,
    @SerialName("file_name") val fileName: String,
    @SerialName("message_count") val messageCount: Int,
    @SerialName("last_message_preview") val lastMessagePreview: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class TavernToNovelPreviewRequestDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("last_n_turns") val lastNTurns: Int = 6,
    @SerialName("preset_id") val presetId: String? = null,
    val model: String? = null,
    @SerialName("extra_instructions") val extraInstructions: String = "",
)

@Serializable
data class TavernToNovelPreviewResponseDto(
    @SerialName("session_id") val sessionId: String,
    @SerialName("used_turns") val usedTurns: Int,
    val model: String,
    @SerialName("draft_content") val draftContent: String,
    @SerialName("source_excerpt") val sourceExcerpt: String = "",
)

@Serializable
data class TavernToNovelCommitRequestDto(
    @SerialName("project_id") val projectId: String,
    @SerialName("chapter_id") val chapterId: String,
    val content: String,
    val mode: String = "append",
)

@Serializable
data class TavernToNovelCommitResponseDto(
    @SerialName("project_id") val projectId: String,
    @SerialName("chapter_id") val chapterId: String,
    val mode: String,
    @SerialName("chapter_title") val chapterTitle: String,
    @SerialName("final_length") val finalLength: Int,
    val content: String,
)
