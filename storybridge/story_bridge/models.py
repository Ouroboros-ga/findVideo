from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, Field


# --- Auth & SSO ---

class LoginRequest(BaseModel):
    username: str
    password: str
    access_code: str = ""


class RefreshRequest(BaseModel):
    refresh_token: str


class AccountOut(BaseModel):
    id: str
    username: str
    display_name: str
    slot: int
    st_handle: str
    new_api_admin_url: str = ""


class TokenResponse(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_in: int
    account: AccountOut


class SsoTicketRequest(BaseModel):
    target: Literal["tavern", "novel"]


class SsoTicketResponse(BaseModel):
    ticket: str
    target: Literal["tavern", "novel"]
    expires_in: int
    callback_path: str
    callback_url: str


# --- Models, Providers & Generation Defaults ---

class GenerationParams(BaseModel):
    context_window: int = Field(default=262144, ge=1024, le=4000000)
    max_tokens: int = Field(default=32768, ge=0, le=200000)
    temperature: float = Field(default=0.8, ge=0.0, le=2.0)
    top_p: float = Field(default=0.95, ge=0.0, le=1.0)
    presence_penalty: float = Field(default=0.0, ge=-2.0, le=2.0)
    frequency_penalty: float = Field(default=0.0, ge=-2.0, le=2.0)
    timeout_seconds: int = Field(default=180, ge=10, le=600)


class LlmProviderCreate(BaseModel):
    name: str = Field(min_length=1, max_length=80)
    provider_type: str = Field(default="openai_compat", max_length=40)
    base_url: str = Field(min_length=1, max_length=300)
    api_key: str = Field(min_length=1, max_length=500)
    models: list[str] = Field(default_factory=list)
    enabled: bool = True
    params: GenerationParams = Field(default_factory=GenerationParams)
    extra_headers: dict[str, str] = Field(default_factory=dict)


class LlmProviderUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=80)
    provider_type: str | None = Field(default=None, max_length=40)
    base_url: str | None = Field(default=None, min_length=1, max_length=300)
    api_key: str | None = Field(default=None, max_length=500)
    models: list[str] | None = None
    enabled: bool | None = None
    params: GenerationParams | None = None
    extra_headers: dict[str, str] | None = None


class LlmProviderOut(BaseModel):
    id: str
    name: str
    provider_type: str
    base_url: str
    api_key_masked: str
    has_api_key: bool
    models: list[str]
    enabled: bool
    params: GenerationParams
    extra_headers: dict[str, str] = Field(default_factory=dict)
    created_at: str
    updated_at: str


class LlmProviderProbeRequest(BaseModel):
    provider_id: str | None = None
    base_url: str = ""
    api_key: str = ""
    extra_headers: dict[str, str] = Field(default_factory=dict)


class LlmProviderProbeResponse(BaseModel):
    ok: bool
    latency_ms: int
    models: list[str] = Field(default_factory=list)
    message: str = ""


class LlmProviderChatTestRequest(BaseModel):
    model: str = ""
    prompt: str = "请简短回复：连接正常"


class LlmProviderChatTestResponse(BaseModel):
    ok: bool
    model: str
    latency_ms: int
    reply: str = ""
    applied_params: dict[str, Any] = Field(default_factory=dict)
    error: str = ""


class GatewayKeyOut(BaseModel):
    has_key: bool
    key_preview: str = ""
    full_key: str = ""
    openai_base_url: str = ""
    updated_at: str = ""


class ModelItem(BaseModel):
    id: str
    owned_by: str = ""
    provider_id: str = ""
    context_window: int = 262144
    max_tokens: int = 32768
    temperature: float = 0.8
    top_p: float = 0.95
    presence_penalty: float = 0.0
    frequency_penalty: float = 0.0


class ModelListResponse(BaseModel):
    models: list[ModelItem]


class ModelPreferencesIn(BaseModel):
    planning_model: str = ""
    writing_model: str = ""
    roleplay_model: str = ""
    embedding_model: str = ""


class ModelPreferencesOut(ModelPreferencesIn):
    account_id: str
    updated_at: str = ""


# --- Worldbooks ---

class WorldbookEntryIn(BaseModel):
    uid: int = 0
    comment: str = ""
    content: str = ""
    keys: list[str] = Field(default_factory=list)
    secondary_keys: list[str] = Field(default_factory=list)
    constant: bool = False
    selective: bool = True
    enabled: bool = True
    position: int = 0
    sort_order: int = 100
    extra: dict[str, Any] = Field(default_factory=dict)


class WorldbookEntryOut(WorldbookEntryIn):
    id: str
    worldbook_id: str
    created_at: str
    updated_at: str


class WorldbookCreate(BaseModel):
    name: str
    description: str = ""
    tags: list[str] = Field(default_factory=list)
    extra: dict[str, Any] = Field(default_factory=dict)
    entries: list[WorldbookEntryIn] = Field(default_factory=list)


class WorldbookUpdate(BaseModel):
    name: str | None = None
    description: str | None = None
    tags: list[str] | None = None
    extra: dict[str, Any] | None = None
    entries: list[WorldbookEntryIn] | None = None


class WorldbookOut(BaseModel):
    id: str
    name: str
    description: str
    tags: list[str]
    version: int
    extra: dict[str, Any]
    entries: list[WorldbookEntryOut] = Field(default_factory=list)
    created_at: str
    updated_at: str


# --- Characters ---

class CharacterCreate(BaseModel):
    name: str
    description: str = ""
    personality: str = ""
    scenario: str = ""
    first_mes: str = ""
    mes_example: str = ""
    alternate_greetings: list[str] = Field(default_factory=list)
    tags: list[str] = Field(default_factory=list)
    creator_notes: str = ""
    system_prompt: str = ""
    post_history_instructions: str = ""
    v2_extensions: dict[str, Any] = Field(default_factory=dict)


class CharacterUpdate(BaseModel):
    name: str | None = None
    description: str | None = None
    personality: str | None = None
    scenario: str | None = None
    first_mes: str | None = None
    mes_example: str | None = None
    alternate_greetings: list[str] | None = None
    tags: list[str] | None = None
    creator_notes: str | None = None
    system_prompt: str | None = None
    post_history_instructions: str | None = None
    v2_extensions: dict[str, Any] | None = None


class CharacterOut(BaseModel):
    id: str
    name: str
    description: str
    personality: str
    scenario: str
    first_mes: str
    mes_example: str
    alternate_greetings: list[str]
    tags: list[str]
    creator_notes: str
    system_prompt: str
    post_history_instructions: str
    has_avatar: bool
    avatar_url: str = ""
    v2_extensions: dict[str, Any]
    version: int
    created_at: str
    updated_at: str


# --- Scripts ---

class ScriptCreate(BaseModel):
    title: str
    content: str = ""
    summary: str = ""
    bound_worldbook_ids: list[str] = Field(default_factory=list)
    bound_character_ids: list[str] = Field(default_factory=list)
    bound_preset_id: str | None = None


class ScriptUpdate(BaseModel):
    title: str | None = None
    content: str | None = None
    summary: str | None = None
    bound_worldbook_ids: list[str] | None = None
    bound_character_ids: list[str] | None = None
    bound_preset_id: str | None = None


class ScriptOut(BaseModel):
    id: str
    title: str
    content: str
    summary: str
    bound_worldbook_ids: list[str]
    bound_character_ids: list[str]
    bound_preset_id: str | None
    version: int
    created_at: str
    updated_at: str


# --- Presets ---

class PresetCreate(BaseModel):
    name: str
    system_prompt: str = ""
    style_guide: str = ""
    banned_words: list[str] = Field(default_factory=list)
    sampling_params: dict[str, Any] = Field(default_factory=dict)
    extra: dict[str, Any] = Field(default_factory=dict)


class PresetUpdate(BaseModel):
    name: str | None = None
    system_prompt: str | None = None
    style_guide: str | None = None
    banned_words: list[str] | None = None
    sampling_params: dict[str, Any] | None = None
    extra: dict[str, Any] | None = None


class PresetOut(BaseModel):
    id: str
    name: str
    system_prompt: str
    style_guide: str
    banned_words: list[str]
    sampling_params: dict[str, Any]
    extra: dict[str, Any]
    version: int
    created_at: str
    updated_at: str


class AssetSnapshotOut(BaseModel):
    account_id: str
    generated_at: str
    worldbooks: list[WorldbookOut]
    characters: list[CharacterOut]
    scripts: list[ScriptOut]
    presets: list[PresetOut]


# --- Reverse Sync ---

class SyncDiffItem(BaseModel):
    item_key: str
    asset_type: Literal["worldbook", "character"]
    name: str
    status: Literal["new", "modified", "unchanged"]
    existing_asset_id: str | None = None
    summary: str = ""
    external_ref: str


class SyncScanResponse(BaseModel):
    source: str
    items: list[SyncDiffItem]


class SyncPullRequest(BaseModel):
    item_keys: list[str]


class SyncPullResultItem(BaseModel):
    item_key: str
    asset_type: Literal["worldbook", "character"]
    asset_id: str
    action: Literal["created", "updated"]
    version: int


class SyncPullResponse(BaseModel):
    pulled: list[SyncPullResultItem]


# --- Novel & Offline Bundle ---

class NovelChapterOut(BaseModel):
    id: str
    project_id: str
    chapter_number: int
    title: str
    outline: str = ""
    content: str = ""
    updated_at: str = ""


class NovelProjectOut(BaseModel):
    id: str
    title: str
    summary: str = ""
    status: str = ""
    chapter_count: int = 0
    updated_at: str = ""


class OfflineNovelBundleOut(BaseModel):
    account_id: str
    generated_at: str
    projects: list[NovelProjectOut]
    chapters: list[NovelChapterOut]


# --- Cross-End Workflows ---

class ScriptToNovelRequest(BaseModel):
    script_id: str
    title: str | None = None
    worldbook_ids: list[str] | None = None
    character_ids: list[str] | None = None
    preset_id: str | None = None
    planning_model: str | None = None


class ScriptToNovelResponse(BaseModel):
    project_id: str
    title: str
    outline_task_id: str
    status: str
    bound_worldbook_ids: list[str]
    bound_character_ids: list[str]
    bound_preset_id: str | None = None


class NovelToTavernRequest(BaseModel):
    project_id: str
    chapter_id: str
    custom_opening: str | None = None


class NovelToTavernResponse(BaseModel):
    scene_card_id: str
    character_file: str
    worldbook_file: str
    character_name: str
    worldbook_name: str


class TavernSessionOut(BaseModel):
    session_id: str
    character_name: str
    file_name: str
    message_count: int
    last_message_preview: str = ""
    updated_at: str = ""


class TavernToNovelPreviewRequest(BaseModel):
    session_id: str
    last_n_turns: int = Field(default=6, ge=1, le=50)
    preset_id: str | None = None
    model: str | None = None
    extra_instructions: str = ""


class TavernToNovelPreviewResponse(BaseModel):
    session_id: str
    used_turns: int
    model: str
    draft_content: str
    source_excerpt: str


class TavernToNovelCommitRequest(BaseModel):
    project_id: str
    chapter_id: str
    content: str
    mode: Literal["append", "replace"] = "append"


class TavernToNovelCommitResponse(BaseModel):
    project_id: str
    chapter_id: str
    mode: Literal["append", "replace"]
    chapter_title: str
    final_length: int
    content: str
