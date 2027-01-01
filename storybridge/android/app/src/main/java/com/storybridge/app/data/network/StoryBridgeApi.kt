package com.storybridge.app.data.network

import com.storybridge.app.data.local.AuthStore
import com.storybridge.app.data.local.SavedSession
import com.storybridge.app.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val statusCode: Int, val detail: String) : IOException(
    when (statusCode) {
        401 -> "认证失败或登录已过期（$detail）"
        404 -> "目标资源不存在（$detail）"
        502 -> "上游创作服务暂不可达（$detail）"
        else -> "请求失败 ($statusCode)：$detail"
    }
)

class StoryBridgeApi(
    private val authStore: AuthStore,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun baseUrl(): String = authStore.getApiBaseUrl().trimEnd('/')

    private fun bearer(): String = authStore.getSession()?.accessToken.orEmpty()

    private fun extractErrorDetail(rawText: String, fallback: String): String {
        if (rawText.isBlank()) return fallback
        return runCatching {
            json.parseToJsonElement(rawText).jsonObject["detail"]?.jsonPrimitive?.content
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: rawText.take(160)
    }

    private suspend fun executeRaw(
        method: String,
        path: String,
        bodyJson: String? = null,
        multipart: MultipartBody? = null,
        requireAuth: Boolean = true,
        retryOn401: Boolean = true,
    ): ByteArray = withContext(Dispatchers.IO) {
        val url = "${baseUrl()}$path"
        val reqBuilder = Request.Builder().url(url)
        if (requireAuth) {
            val token = bearer()
            if (token.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $token")
            }
        }
        val body = when {
            multipart != null -> multipart
            bodyJson != null -> bodyJson.toRequestBody(jsonMediaType)
            method in listOf("POST", "PUT", "PATCH") -> "{}".toRequestBody(jsonMediaType)
            else -> null
        }
        reqBuilder.method(method, body)

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (resp.code == 401 && requireAuth && retryOn401 && tryRefreshToken()) {
                return@withContext executeRaw(method, path, bodyJson, multipart, requireAuth = true, retryOn401 = false)
            }
            if (!resp.isSuccessful) {
                val detail = extractErrorDetail(bytes.decodeToString(), resp.message)
                throw ApiException(resp.code, detail)
            }
            bytes
        }
    }

    private fun tryRefreshToken(): Boolean {
        val session = authStore.getSession() ?: return false
        return runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}/api/auth/refresh")
                .post(json.encodeToString(RefreshRequestDto(session.refreshToken)).toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val payload = json.decodeFromString<TokenResponseDto>(resp.body?.string().orEmpty())
                authStore.saveSession(
                    SavedSession(
                        apiBaseUrl = baseUrl(),
                        accessToken = payload.accessToken,
                        refreshToken = payload.refreshToken,
                        account = payload.account,
                    )
                )
                true
            }
        }.getOrDefault(false)
    }

    suspend fun login(username: String, password: String): TokenResponseDto {
        val raw = executeRaw(
            method = "POST",
            path = "/api/auth/login",
            bodyJson = json.encodeToString(LoginRequestDto(username, password)),
            requireAuth = false,
            retryOn401 = false,
        )
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun createSsoTicket(target: String): SsoTicketResponseDto {
        val raw = executeRaw("POST", "/api/sso/tickets", json.encodeToString(SsoTicketRequestDto(target)))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun listModels(): ModelListResponseDto {
        val raw = executeRaw("GET", "/api/models")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun getModelPreferences(): ModelPreferencesDto {
        val raw = executeRaw("GET", "/api/preferences/models")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun updateModelPreferences(prefs: ModelPreferencesDto): ModelPreferencesDto {
        val raw = executeRaw("PUT", "/api/preferences/models", json.encodeToString(prefs))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun getAssetsSnapshot(): AssetSnapshotDto {
        val raw = executeRaw("GET", "/api/assets/snapshot")
        return json.decodeFromString(raw.decodeToString())
    }

    // --- Worldbooks & Entries ---

    suspend fun createWorldbook(wb: WorldbookDto): WorldbookDto {
        val raw = executeRaw("POST", "/api/worldbooks", json.encodeToString(wb))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun updateWorldbook(id: String, wb: WorldbookDto): WorldbookDto {
        val raw = executeRaw("PUT", "/api/worldbooks/$id", json.encodeToString(wb))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun deleteWorldbook(id: String) {
        executeRaw("DELETE", "/api/worldbooks/$id")
    }

    suspend fun createWorldbookEntry(wbId: String, entry: WorldbookEntryDto): WorldbookEntryDto {
        val raw = executeRaw("POST", "/api/worldbooks/$wbId/entries", json.encodeToString(entry))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun updateWorldbookEntry(wbId: String, entryId: String, entry: WorldbookEntryDto): WorldbookEntryDto {
        val raw = executeRaw("PUT", "/api/worldbooks/$wbId/entries/$entryId", json.encodeToString(entry))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun deleteWorldbookEntry(wbId: String, entryId: String) {
        executeRaw("DELETE", "/api/worldbooks/$wbId/entries/$entryId")
    }

    suspend fun importWorldbookJson(fileName: String, rawBytes: ByteArray): WorldbookDto {
        val mp = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, rawBytes.toRequestBody("application/json".toMediaType()))
            .build()
        val raw = executeRaw("POST", "/api/worldbooks/import", multipart = mp)
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun exportWorldbookJson(id: String): ByteArray =
        executeRaw("GET", "/api/worldbooks/$id/export")

    // --- Characters ---

    suspend fun createCharacter(character: CharacterDto): CharacterDto {
        val raw = executeRaw("POST", "/api/characters", json.encodeToString(character))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun updateCharacter(id: String, character: CharacterDto): CharacterDto {
        val raw = executeRaw("PUT", "/api/characters/$id", json.encodeToString(character))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun deleteCharacter(id: String) {
        executeRaw("DELETE", "/api/characters/$id")
    }

    /** Losslessly uploads raw bytes (PNG/JSON) directly without bitmap recompression. */
    suspend fun importCharacterRawBytes(fileName: String, rawBytes: ByteArray, mimeType: String): CharacterDto {
        val mp = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, rawBytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val raw = executeRaw("POST", "/api/characters/import", multipart = mp)
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun downloadCharacterAvatar(id: String): ByteArray =
        executeRaw("GET", "/api/characters/$id/avatar")

    suspend fun exportCharacterPng(id: String): ByteArray =
        executeRaw("GET", "/api/characters/$id/export/png")

    // --- Scripts ---

    suspend fun createScript(script: ScriptDto): ScriptDto {
        val raw = executeRaw("POST", "/api/scripts", json.encodeToString(script))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun updateScript(id: String, script: ScriptDto): ScriptDto {
        val raw = executeRaw("PUT", "/api/scripts/$id", json.encodeToString(script))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun importScriptRawBytes(fileName: String, rawBytes: ByteArray): ScriptDto {
        val mp = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, rawBytes.toRequestBody("text/plain".toMediaType()))
            .build()
        val raw = executeRaw("POST", "/api/scripts/import", multipart = mp)
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun deleteScript(id: String) {
        executeRaw("DELETE", "/api/scripts/$id")
    }

    // --- Presets ---

    suspend fun createPreset(preset: PresetDto): PresetDto {
        val raw = executeRaw("POST", "/api/presets", json.encodeToString(preset))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun updatePreset(id: String, preset: PresetDto): PresetDto {
        val raw = executeRaw("PUT", "/api/presets/$id", json.encodeToString(preset))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun deletePreset(id: String) {
        executeRaw("DELETE", "/api/presets/$id")
    }

    // --- Reverse Sync & Novels ---

    suspend fun scanSillyTavern(): SyncScanResponseDto {
        val raw = executeRaw("POST", "/api/sync/sillytavern/scan")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun pullSillyTavern(itemKeys: List<String>): SyncPullResponseDto {
        val raw = executeRaw("POST", "/api/sync/sillytavern/pull", json.encodeToString(SyncPullRequestDto(itemKeys)))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun listNovelProjects(): List<NovelProjectDto> {
        val raw = executeRaw("GET", "/api/novel/projects")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun listProjectChapters(projectId: String): List<NovelChapterDto> {
        val raw = executeRaw("GET", "/api/novel/projects/$projectId/chapters")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun scanMuMuProject(projectId: String): SyncScanResponseDto {
        val raw = executeRaw("POST", "/api/sync/mumu/$projectId/scan")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun pullMuMuProject(projectId: String, itemKeys: List<String>): SyncPullResponseDto {
        val raw = executeRaw("POST", "/api/sync/mumu/$projectId/pull", json.encodeToString(SyncPullRequestDto(itemKeys)))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun getOfflineNovelBundle(): OfflineNovelBundleDto {
        val raw = executeRaw("GET", "/api/novel/offline-bundle")
        return json.decodeFromString(raw.decodeToString())
    }

    // --- Workflows ---

    suspend fun scriptToNovel(req: ScriptToNovelRequestDto): ScriptToNovelResponseDto {
        val raw = executeRaw("POST", "/api/workflows/script-to-novel", json.encodeToString(req))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun novelToTavern(req: NovelToTavernRequestDto): NovelToTavernResponseDto {
        val raw = executeRaw("POST", "/api/workflows/novel-to-tavern", json.encodeToString(req))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun listTavernSessions(): List<TavernSessionDto> {
        val raw = executeRaw("GET", "/api/workflows/tavern/sessions")
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun tavernToNovelPreview(req: TavernToNovelPreviewRequestDto): TavernToNovelPreviewResponseDto {
        val raw = executeRaw("POST", "/api/workflows/tavern-to-novel/preview", json.encodeToString(req))
        return json.decodeFromString(raw.decodeToString())
    }

    suspend fun tavernToNovelCommit(req: TavernToNovelCommitRequestDto): TavernToNovelCommitResponseDto {
        val raw = executeRaw("POST", "/api/workflows/tavern-to-novel/commit", json.encodeToString(req))
        return json.decodeFromString(raw.decodeToString())
    }
}
