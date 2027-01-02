package com.liulian.writing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal class StoryBridgeHttpException(
    val statusCode: Int,
    message: String,
) : IOException(message)

internal const val STORYBRIDGE_DEFAULT_BASE_URL = "https://"
internal const val STORYBRIDGE_PROVIDER_ID = "storybridge"
internal const val STORYBRIDGE_DEFAULT_CONTEXT = 262_144
internal const val STORYBRIDGE_DEFAULT_MAX_OUTPUT = 32_768

internal data class StoryBridgeModelSpec(
    val id: String,
    val contextWindow: Int = STORYBRIDGE_DEFAULT_CONTEXT,
    val maxTokens: Int = STORYBRIDGE_DEFAULT_MAX_OUTPUT,
    val temperature: Double? = null,
    val topP: Double? = null,
    val presencePenalty: Double? = null,
    val frequencyPenalty: Double? = null,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("context_window", contextWindow)
            .put("max_tokens", maxTokens)
            .apply {
                temperature?.let { put("temperature", it) }
                topP?.let { put("top_p", it) }
                presencePenalty?.let { put("presence_penalty", it) }
                frequencyPenalty?.let { put("frequency_penalty", it) }
            }

    companion object {
        fun fromJson(obj: JSONObject): StoryBridgeModelSpec? {
            val id = obj.optString("id").trim()
            if (id.isEmpty()) return null
            val cw =
                if (obj.has("context_window") && !obj.isNull("context_window")) {
                    obj.optInt("context_window", STORYBRIDGE_DEFAULT_CONTEXT)
                } else {
                    STORYBRIDGE_DEFAULT_CONTEXT
                }
            val mt =
                if (obj.has("max_tokens") && !obj.isNull("max_tokens")) {
                    obj.optInt("max_tokens", STORYBRIDGE_DEFAULT_MAX_OUTPUT)
                } else {
                    STORYBRIDGE_DEFAULT_MAX_OUTPUT
                }
            fun optNum(key: String): Double? =
                if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key).takeIf { !it.isNaN() } else null
            return StoryBridgeModelSpec(
                id = id,
                contextWindow = cw,
                maxTokens = mt,
                temperature = optNum("temperature"),
                topP = optNum("top_p"),
                presencePenalty = optNum("presence_penalty"),
                frequencyPenalty = optNum("frequency_penalty"),
            )
        }
    }
}

internal fun parseStoryBridgeModelSpecs(array: JSONArray): List<StoryBridgeModelSpec> {
    val result = mutableListOf<StoryBridgeModelSpec>()
    val seen = mutableSetOf<String>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val spec = StoryBridgeModelSpec.fromJson(obj) ?: continue
        if (seen.add(spec.id)) result.add(spec)
    }
    return result
}

internal fun buildStoryBridgeModelOptions(
    specs: List<StoryBridgeModelSpec>,
    extraModelIds: List<String> = emptyList(),
): List<ModelOption> {
    val map = linkedMapOf<String, ModelOption>()
    for (spec in specs) {
        val id = spec.id.trim()
        if (id.isEmpty() || id in map) continue
        val limit = spec.contextWindow.coerceIn(8192, 2_000_000)
        val cap = if (spec.maxTokens <= 0) 0 else spec.maxTokens.coerceIn(1, limit - 1)
        map[id] = ModelOption(id = id, contextLimit = limit, maxOutput = cap)
    }
    for (raw in extraModelIds) {
        val id = raw.trim()
        if (id.isEmpty() || id in map) continue
        map[id] = ModelOption(id = id, contextLimit = STORYBRIDGE_DEFAULT_CONTEXT, maxOutput = STORYBRIDGE_DEFAULT_MAX_OUTPUT)
    }
    return map.values.toList().ifEmpty {
        listOf(ModelOption(id = "gpt-4o", contextLimit = STORYBRIDGE_DEFAULT_CONTEXT, maxOutput = STORYBRIDGE_DEFAULT_MAX_OUTPUT))
    }
}

internal data class StoryBridgeAccount(
    val id: String,
    val username: String,
    val displayName: String,
    val slot: Int,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("username", username)
            .put("display_name", displayName)
            .put("slot", slot)

    companion object {
        fun fromJson(obj: JSONObject): StoryBridgeAccount =
            StoryBridgeAccount(
                id = obj.optString("id"),
                username = obj.optString("username"),
                displayName = obj.optString("display_name").ifBlank { obj.optString("username") },
                slot = obj.optInt("slot", 1),
            )
    }
}

internal data class StoryBridgeGateway(
    val openaiBaseUrl: String,
    val apiKey: String,
    val models: List<String>,
    val preferredModel: String,
    val modelSpecs: List<StoryBridgeModelSpec> = emptyList(),
)

internal data class StoryBridgeSession(
    val baseUrl: String,
    val account: StoryBridgeAccount?,
    val gatewayUrl: String,
    val models: List<String>,
    val lastSyncAt: String,
    val modelSpecs: List<StoryBridgeModelSpec> = emptyList(),
) {
    val isLoggedIn: Boolean get() = account != null
}

internal data class StoryBridgeSyncSummary(
    val characters: Int = 0,
    val worldEntries: Int = 0,
    val scripts: Int = 0,
    val presets: Int = 0,
    val novels: Int = 0,
    val chapters: Int = 0,
    val failed: Int = 0,
    val errors: List<String> = emptyList(),
)

internal data class ParsedCharacterCardBody(
    val description: String,
    val personality: String? = null,
    val scenario: String? = null,
)

internal fun splitCharacterCardBody(body: String): ParsedCharacterCardBody {
    val normalized = body.replace("\r\n", "\n")
    val blocks = normalized.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
    val descParts = mutableListOf<String>()
    var personality: String? = null
    var scenario: String? = null
    for (block in blocks) {
        when {
            block.startsWith("性格：") -> personality = block.removePrefix("性格：").trim()
            block.startsWith("背景：") -> scenario = block.removePrefix("背景：").trim()
            else -> descParts.add(block)
        }
    }
    return ParsedCharacterCardBody(
        description = descParts.joinToString("\n\n"),
        personality = personality,
        scenario = scenario,
    )
}

internal data class ParsedSbWorldbookId(
    val worldbookId: String,
    val entryId: String?,
)

internal fun parseSbWorldbookItemId(localId: String): ParsedSbWorldbookId? {
    if (!localId.startsWith("sb_wb_")) return null
    val rest = localId.removePrefix("sb_wb_")
    if (rest.isBlank()) return null
    val idx = rest.indexOf('_')
    return if (idx < 0) {
        ParsedSbWorldbookId(worldbookId = rest, entryId = null)
    } else {
        val wbId = rest.substring(0, idx)
        if (wbId.isBlank()) null
        else ParsedSbWorldbookId(
            worldbookId = wbId,
            entryId = rest.substring(idx + 1).takeIf { it.isNotBlank() },
        )
    }
}

internal fun normalizeStoryBridgeUrl(raw: String): String {
    var trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "https://" || trimmed == "http://") {
        throw IOException("请填写后端 HTTPS 地址（例如 https://your-domain.com）")
    }
    if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
        trimmed = "https://$trimmed"
    }
    while (trimmed.endsWith('/')) {
        trimmed = trimmed.dropLast(1)
    }
    val parsed = trimmed.toHttpUrlOrNull()
    if (parsed == null || parsed.host.isBlank()) {
        throw IOException("请填写后端 HTTPS 地址（例如 https://your-domain.com）")
    }
    return trimmed
}

internal class StoryBridgeSyncClient(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("storybridge-sync", 0)
    private val keyAlias = "novel.storybridge.v1"
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http =
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private fun putSecret(name: String, value: String) {
        if (value.isEmpty()) {
            prefs.edit().remove(name).apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        prefs.edit().putString(name, encrypted).apply()
    }

    private fun getSecret(name: String): String {
        val raw = prefs.getString(name, null) ?: return ""
        return runCatching {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun loadSession(): StoryBridgeSession {
        val savedUrl = prefs.getString("base_url", null).orEmpty().trim()
        val account =
            prefs.getString("account_json", null)
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { StoryBridgeAccount.fromJson(JSONObject(it)) }.getOrNull() }
        val gatewayUrl = prefs.getString("gateway_url", null).orEmpty()
        val specsRaw = prefs.getString("model_specs_json", null).orEmpty()
        val modelSpecs =
            if (specsRaw.isBlank()) emptyList()
            else runCatching { parseStoryBridgeModelSpecs(JSONArray(specsRaw)) }.getOrDefault(emptyList())
        val modelsRaw = prefs.getString("models_json", null).orEmpty()
        val models =
            if (modelSpecs.isNotEmpty()) modelSpecs.map { it.id }
            else if (modelsRaw.isBlank()) emptyList()
            else runCatching {
                val arr = JSONArray(modelsRaw)
                List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
        val lastSyncAt = prefs.getString("last_sync_at", null).orEmpty()
        return StoryBridgeSession(
            baseUrl = savedUrl.ifEmpty { STORYBRIDGE_DEFAULT_BASE_URL },
            account = account,
            gatewayUrl = gatewayUrl,
            models = models,
            lastSyncAt = lastSyncAt,
            modelSpecs = modelSpecs,
        )
    }

    fun logout() {
        putSecret("access_token", "")
        putSecret("refresh_token", "")
        putSecret("gateway_key", "")
        prefs.edit()
            .remove("account_json")
            .remove("gateway_url")
            .remove("models_json")
            .remove("model_specs_json")
            .apply()
    }

    private fun savedBaseUrlOrThrow(): String =
        normalizeStoryBridgeUrl(prefs.getString("base_url", null).orEmpty())

    private fun refreshAccessToken(): Boolean {
        val refreshToken = getSecret("refresh_token")
        if (refreshToken.isBlank()) return false
        val baseUrl = runCatching { savedBaseUrlOrThrow() }.getOrNull() ?: return false
        val body = JSONObject().put("refresh_token", refreshToken).toString().toRequestBody(jsonMedia)
        val req = Request.Builder().url("$baseUrl/api/auth/refresh").post(body).build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val data = JSONObject(resp.body?.string().orEmpty())
                val newAccess = data.optString("access_token")
                val newRefresh = data.optString("refresh_token")
                if (newAccess.isBlank()) return@use false
                putSecret("access_token", newAccess)
                if (newRefresh.isNotBlank()) putSecret("refresh_token", newRefresh)
                true
            }
        }.getOrDefault(false)
    }

    private fun authedCall(
        method: String,
        path: String,
        jsonBody: String? = null,
        retryOn401: Boolean = true,
    ): String {
        val token = getSecret("access_token")
        if (token.isBlank()) throw IOException("请先登录 StoryBridge 账号")
        val baseUrl = savedBaseUrlOrThrow()
        val reqBuilder =
            Request.Builder()
                .url("$baseUrl$path")
                .header("Authorization", "Bearer $token")
        when (method) {
            "POST" -> reqBuilder.post((jsonBody ?: "{}").toRequestBody(jsonMedia))
            "PUT" -> reqBuilder.put((jsonBody ?: "{}").toRequestBody(jsonMedia))
            else -> reqBuilder.get()
        }
        http.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code == 401 && retryOn401 && refreshAccessToken()) {
                return authedCall(method, path, jsonBody, retryOn401 = false)
            }
            if (!resp.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrDefault("")
                throw StoryBridgeHttpException(resp.code, detail.ifBlank { "请求失败 (HTTP ${resp.code})" })
            }
            return text
        }
    }

    private fun normalizeGatewayUrl(rawGatewayUrl: String, baseUrl: String): String {
        val trimmed = rawGatewayUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "$baseUrl/v1"
        if (baseUrl.startsWith("https://") && trimmed.startsWith("http://")) {
            return "$baseUrl/v1"
        }
        return trimmed
    }

    suspend fun loginAccount(baseUrl: String, username: String, password: String): StoryBridgeAccount =
        withContext(Dispatchers.IO) {
            val normalized = normalizeStoryBridgeUrl(baseUrl)
            val payload =
                JSONObject()
                    .put("username", username.trim())
                    .put("password", password)
                    .toString()
                    .toRequestBody(jsonMedia)
            val req = Request.Builder().url("$normalized/api/auth/login").post(payload).build()
            val (accessToken, refreshToken, account) =
                http.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val detail = runCatching { JSONObject(text).optString("detail") }.getOrDefault("")
                        throw StoryBridgeHttpException(resp.code, detail.ifBlank { "登录失败 (HTTP ${resp.code})" })
                    }
                    val data = JSONObject(text)
                    val access = data.optString("access_token")
                    if (access.isBlank()) throw IOException("登录响应缺少 access_token")
                    val refresh = data.optString("refresh_token")
                    val acct = StoryBridgeAccount.fromJson(data.optJSONObject("account") ?: JSONObject())
                    Triple(access, refresh, acct)
                }
            prefs.edit()
                .putString("base_url", normalized)
                .putString("account_json", account.toJson().toString())
                .apply()
            putSecret("access_token", accessToken)
            putSecret("refresh_token", refreshToken)
            account
        }

    suspend fun login(baseUrl: String, username: String, password: String): Pair<StoryBridgeAccount, StoryBridgeGateway> {
        val account = loginAccount(baseUrl, username, password)
        val gateway = fetchGateway()
        return account to gateway
    }

    suspend fun fetchGateway(): StoryBridgeGateway = withContext(Dispatchers.IO) { fetchGatewayBlocking() }

    private fun fetchGatewayBlocking(): StoryBridgeGateway {
        val baseUrl = savedBaseUrlOrThrow()
        var gatewayKey = ""
        var gatewayUrl = "$baseUrl/v1"

        try {
            val reveal = JSONObject(authedCall("POST", "/api/providers/gateway-key/reveal"))
            gatewayKey = reveal.optString("full_key").trim()
            gatewayUrl = normalizeGatewayUrl(reveal.optString("openai_base_url"), baseUrl)
        } catch (e: StoryBridgeHttpException) {
            if (e.statusCode != 404 && e.statusCode != 405) throw e
            // Fallback for older deployed backends without /gateway-key/reveal
            runCatching {
                val info = JSONObject(authedCall("GET", "/api/providers/gateway-key"))
                gatewayUrl = normalizeGatewayUrl(info.optString("openai_base_url"), baseUrl)
            }

            val cachedKey = getSecret("gateway_key").trim()
            if (cachedKey.isNotEmpty()) {
                val ok = runCatching {
                    val probeReq =
                        Request.Builder()
                            .url("${gatewayUrl.trimEnd('/')}/models")
                            .header("Authorization", "Bearer $cachedKey")
                            .get()
                            .build()
                    http.newCall(probeReq).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) gatewayKey = cachedKey
            }

            if (gatewayKey.isBlank()) {
                runCatching {
                    val rotated = JSONObject(authedCall("POST", "/api/providers/gateway-key/rotate"))
                    gatewayKey = rotated.optString("full_key").trim()
                    gatewayUrl = normalizeGatewayUrl(rotated.optString("openai_base_url"), baseUrl)
                }
            }

            if (gatewayKey.isBlank()) {
                gatewayKey = getSecret("access_token").trim()
            }
        }

        if (gatewayKey.isBlank()) throw IOException("后端未返回有效的网关密钥")
        putSecret("gateway_key", gatewayKey)
        prefs.edit().putString("gateway_url", gatewayUrl).apply()

        var modelSpecs = emptyList<StoryBridgeModelSpec>()
        runCatching {
            val req =
                Request.Builder()
                    .url("${gatewayUrl.trimEnd('/')}/models")
                    .header("Authorization", "Bearer $gatewayKey")
                    .get()
                    .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: JSONArray()
                    modelSpecs = parseStoryBridgeModelSpecs(arr)
                }
            }
        }
        if (modelSpecs.isEmpty()) {
            runCatching {
                val arr = JSONObject(authedCall("GET", "/api/models")).optJSONArray("models") ?: JSONArray()
                modelSpecs = parseStoryBridgeModelSpecs(arr)
            }
        }
        val models = modelSpecs.map { it.id }

        var preferred = ""
        runCatching {
            val pref = JSONObject(authedCall("GET", "/api/preferences/models"))
            preferred = pref.optString("writing_model").trim()
                .ifEmpty { pref.optString("planning_model").trim() }
        }
        if (preferred.isEmpty() && models.isNotEmpty()) preferred = models.first()
        prefs.edit()
            .putString("models_json", JSONArray(models).toString())
            .putString("model_specs_json", JSONArray(modelSpecs.map { it.toJson() }).toString())
            .apply()
        return StoryBridgeGateway(
            openaiBaseUrl = gatewayUrl,
            apiKey = gatewayKey,
            models = models,
            preferredModel = preferred,
            modelSpecs = modelSpecs,
        )
    }

    fun applyGatewayToNotebook(
        vm: Notebook,
        gateway: StoryBridgeGateway,
        overrideModel: String? = null,
        onDone: () -> Unit = {},
    ) {
        val options = buildStoryBridgeModelOptions(gateway.modelSpecs, listOfNotNull(overrideModel, gateway.preferredModel))
        val modelList = options.map { it.id }
        val provider =
            Provider(
                id = STORYBRIDGE_PROVIDER_ID,
                name = "StoryBridge 聚合网关",
                endpoint = gateway.openaiBaseUrl,
                models = options,
                key = gateway.apiKey,
            )
        val chosen =
            overrideModel?.trim()?.takeIf { it in modelList }
                ?: gateway.preferredModel.takeIf { it in modelList }
                ?: modelList.first()
        val nextBook = vm.models.update(provider, activate = true).copy(model = chosen)
        vm.configure(nextBook, onDone)
    }

    suspend fun pullSharedAssets(vm: Notebook): StoryBridgeSyncSummary =
        withContext(Dispatchers.IO) {
            val snapshot = JSONObject(authedCall("GET", "/api/assets/snapshot"))
            val remoteChars = snapshot.optJSONArray("characters") ?: JSONArray()
            val remoteWbs = snapshot.optJSONArray("worldbooks") ?: JSONArray()
            val remoteScripts = snapshot.optJSONArray("scripts") ?: JSONArray()
            val remotePresets = snapshot.optJSONArray("presets") ?: JSONArray()

            val nextCards = vm.book.cards.toMutableList()
            fun upsertCard(card: WritingCard) {
                val idx = nextCards.indexOfFirst { it.id == card.id }
                if (idx >= 0) nextCards[idx] = card else nextCards.add(card)
            }

            var charCount = 0
            for (i in 0 until remoteChars.length()) {
                val c = remoteChars.optJSONObject(i) ?: continue
                val rid = c.optString("id")
                if (rid.isBlank()) continue
                val parts =
                    listOfNotNull(
                        c.optString("description").takeIf { it.isNotBlank() },
                        c.optString("personality").takeIf { it.isNotBlank() }?.let { "性格：$it" },
                        c.optString("scenario").takeIf { it.isNotBlank() }?.let { "背景：$it" },
                    )
                upsertCard(
                    WritingCard(
                        kind = CardKind.Character,
                        title = c.optString("name").ifBlank { "未命名角色" },
                        body = parts.joinToString("\n\n"),
                        id = "sb_char_$rid",
                    )
                )
                charCount++
            }

            var scriptCount = 0
            for (i in 0 until remoteScripts.length()) {
                val s = remoteScripts.optJSONObject(i) ?: continue
                val rid = s.optString("id")
                if (rid.isBlank()) continue
                val summary = s.optString("summary").trim()
                val content = s.optString("content").trim()
                val body = if (summary.isNotEmpty()) "$summary\n\n$content" else content
                upsertCard(
                    WritingCard(
                        kind = CardKind.Outline,
                        title = s.optString("title").ifBlank { "未命名剧本" },
                        body = body,
                        id = "sb_script_$rid",
                    )
                )
                scriptCount++
            }

            val nextKnowledge = vm.book.story.knowledge.toMutableList()
            fun upsertKnowledge(item: Knowledge) {
                val idx = nextKnowledge.indexOfFirst { it.id == item.id }
                if (idx >= 0) nextKnowledge[idx] = item else nextKnowledge.add(item)
            }

            var worldCount = 0
            for (i in 0 until remoteWbs.length()) {
                val wb = remoteWbs.optJSONObject(i) ?: continue
                val wbId = wb.optString("id")
                val wbName = wb.optString("name").ifBlank { "世界书" }
                val entries = wb.optJSONArray("entries") ?: JSONArray()
                if (entries.length() == 0 && wbId.isNotBlank()) {
                    upsertKnowledge(
                        Knowledge(
                            title = wbName,
                            content = wb.optString("description"),
                            id = "sb_wb_$wbId",
                            sourceTitle = wbName,
                        )
                    )
                    worldCount++
                    continue
                }
                for (j in 0 until entries.length()) {
                    val e = entries.optJSONObject(j) ?: continue
                    val eid = e.optString("id")
                    if (eid.isBlank()) continue
                    val comment = e.optString("comment").trim()
                    upsertKnowledge(
                        Knowledge(
                            title = comment.ifEmpty { wbName },
                            content = e.optString("content"),
                            id = "sb_wb_${wbId}_$eid",
                            sourceTitle = wbName,
                        )
                    )
                    worldCount++
                }
            }

            val nextPrompts = vm.library.prompts.toMutableList()
            var presetCount = 0
            for (i in 0 until remotePresets.length()) {
                val p = remotePresets.optJSONObject(i) ?: continue
                val pid = p.optString("id")
                if (pid.isBlank()) continue
                val body =
                    listOfNotNull(
                        p.optString("system_prompt").takeIf { it.isNotBlank() },
                        p.optString("style_guide").takeIf { it.isNotBlank() }?.let { "文风：$it" },
                    ).joinToString("\n\n")
                val card =
                    WritingCard(
                        kind = CardKind.Prompt,
                        title = p.optString("name").ifBlank { "文风预设" },
                        body = body,
                        id = "sb_preset_$pid",
                    )
                val idx = nextPrompts.indexOfFirst { it.id == card.id }
                if (idx >= 0) nextPrompts[idx] = card else nextPrompts.add(card)
                presetCount++
            }

            withContext(Dispatchers.Main) {
                val updatedBook =
                    vm.book.copy(
                        cards = nextCards,
                        story = vm.book.story.copy(knowledge = nextKnowledge),
                    )
                vm.save(vm.library.select(updatedBook).copy(prompts = nextPrompts), now = true)
            }
            markSynced()
            StoryBridgeSyncSummary(
                characters = charCount,
                worldEntries = worldCount,
                scripts = scriptCount,
                presets = presetCount,
            )
        }

    suspend fun pullOfflineNovels(vm: Notebook): StoryBridgeSyncSummary =
        withContext(Dispatchers.IO) {
            val bundle = JSONObject(authedCall("GET", "/api/novel/offline-bundle"))
            val projects = bundle.optJSONArray("projects") ?: JSONArray()
            val chapters = bundle.optJSONArray("chapters") ?: JSONArray()

            val chaptersByProj = mutableMapOf<String, MutableList<Chapter>>()
            var chapCount = 0
            for (i in 0 until chapters.length()) {
                val ch = chapters.optJSONObject(i) ?: continue
                val pid = ch.optString("project_id")
                val cid = ch.optString("id")
                if (pid.isBlank() || cid.isBlank()) continue
                chaptersByProj
                    .getOrPut(pid) { mutableListOf() }
                    .add(
                        Chapter(
                            id = "sb_chap_$cid",
                            title = ch.optString("title").ifBlank { "未命名章节" },
                            body = ch.optString("content"),
                            plan = ch.optString("outline"),
                            modified = System.currentTimeMillis(),
                        )
                    )
                chapCount++
            }

            val existingBooks = vm.library.books.toMutableList()
            var novelCount = 0
            for (i in 0 until projects.length()) {
                val proj = projects.optJSONObject(i) ?: continue
                val pid = proj.optString("id")
                if (pid.isBlank()) continue
                val localId = "sb_novel_$pid"
                val syncedChapters = chaptersByProj[pid].orEmpty().ifEmpty { listOf(Chapter(title = "第一章")) }
                val existingIdx = existingBooks.indexOfFirst { it.id == localId }
                val nextBook =
                    if (existingIdx >= 0) {
                        val old = existingBooks[existingIdx]
                        old.copy(
                            title = proj.optString("title").ifBlank { old.title },
                            blurb = proj.optString("summary").ifBlank { old.blurb },
                            chapters = syncedChapters,
                            current = old.current.coerceIn(0, syncedChapters.lastIndex),
                        )
                    } else {
                        Book(
                            id = localId,
                            title = proj.optString("title").ifBlank { "未命名小说" },
                            blurb = proj.optString("summary"),
                            folder = "StoryBridge 云端",
                            chapters = syncedChapters,
                        )
                    }
                if (existingIdx >= 0) existingBooks[existingIdx] = nextBook else existingBooks.add(nextBook)
                novelCount++
            }

            if (novelCount > 0) {
                withContext(Dispatchers.Main) {
                    vm.save(vm.library.copy(books = existingBooks), now = true)
                }
            }
            markSynced()
            StoryBridgeSyncSummary(novels = novelCount, chapters = chapCount)
        }

    private fun loadStringMap(prefKey: String): MutableMap<String, String> {
        val raw = prefs.getString(prefKey, null).orEmpty()
        if (raw.isBlank()) return mutableMapOf()
        return runCatching {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) map[k] = v
            }
            map
        }.getOrDefault(mutableMapOf())
    }

    private fun saveStringMap(prefKey: String, map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(prefKey, obj.toString()).apply()
    }

    suspend fun pushBookMaterials(vm: Notebook): StoryBridgeSyncSummary =
        withContext(Dispatchers.IO) {
            val book = vm.book
            var pushedChars = 0
            var pushedWorld = 0
            val errors = mutableListOf<String>()

            // 1. Characters: idempotent PUT for both pulled sb_char_* and previously pushed local cards
            val charIdMap = loadStringMap("char_id_map")
            val characterCards = book.cards.filter { it.kind == CardKind.Character }
            for (ch in characterCards) {
                val isPulled = ch.id.startsWith("sb_char_")
                val remoteId = if (isPulled) ch.id.removePrefix("sb_char_") else charIdMap[ch.id]
                val parsed = splitCharacterCardBody(ch.body)
                val basePayload =
                    JSONObject()
                        .put("name", ch.title)
                        .put("description", parsed.description)
                        .apply {
                            parsed.personality?.let { put("personality", it) }
                            parsed.scenario?.let { put("scenario", it) }
                        }
                val createBody = JSONObject(basePayload.toString()).put("tags", JSONArray().put("durian-writing")).toString()
                val putBody = basePayload.toString()

                fun createChar() {
                    val created = JSONObject(authedCall("POST", "/api/characters", createBody))
                    val newId = created.optString("id")
                    if (!isPulled && newId.isNotBlank()) {
                        charIdMap[ch.id] = newId
                    }
                    pushedChars++
                }

                runCatching {
                    if (!remoteId.isNullOrBlank()) {
                        try {
                            authedCall("PUT", "/api/characters/$remoteId", putBody)
                            pushedChars++
                        } catch (e: StoryBridgeHttpException) {
                            if (e.statusCode == 404) {
                                if (!isPulled) charIdMap.remove(ch.id)
                                createChar()
                            } else {
                                throw e
                            }
                        }
                    } else {
                        createChar()
                    }
                }.onFailure { e ->
                    errors.add("角色「${ch.title}」: ${e.message ?: "推送失败"}")
                }
            }
            saveStringMap("char_id_map", charIdMap)

            // 2. Local knowledge items: upsert single worldbook per book via book_wb_id_map
            val localKnowledge = book.story.knowledge.filterNot { it.id.startsWith("sb_wb_") }
            val bookWbIdMap = loadStringMap("book_wb_id_map")
            if (localKnowledge.isNotEmpty()) {
                val entries = JSONArray()
                localKnowledge.forEachIndexed { idx, k ->
                    entries.put(
                        JSONObject()
                            .put("uid", idx)
                            .put("comment", k.title)
                            .put("content", k.content)
                            .put("keys", JSONArray().put(k.title))
                            .put("constant", false)
                            .put("selective", true)
                            .put("enabled", true)
                            .put("position", 0)
                            .put("sort_order", 100 + idx)
                    )
                }
                val wbBody =
                    JSONObject()
                        .put("name", "《${book.title}》同步设定")
                        .put("description", "由小说工坊（榴莲写作）推送的本地设定条目")
                        .put("tags", JSONArray().put("durian-writing"))
                        .put("entries", entries)
                        .toString()

                fun createWb() {
                    val created = JSONObject(authedCall("POST", "/api/worldbooks", wbBody))
                    val newId = created.optString("id")
                    if (newId.isNotBlank()) {
                        bookWbIdMap[book.id] = newId
                    }
                    pushedWorld += localKnowledge.size
                }

                val existingWbId = bookWbIdMap[book.id]
                runCatching {
                    if (!existingWbId.isNullOrBlank()) {
                        try {
                            authedCall("PUT", "/api/worldbooks/$existingWbId", wbBody)
                            pushedWorld += localKnowledge.size
                        } catch (e: StoryBridgeHttpException) {
                            if (e.statusCode == 404) {
                                bookWbIdMap.remove(book.id)
                                createWb()
                            } else {
                                throw e
                            }
                        }
                    } else {
                        createWb()
                    }
                }.onFailure { e ->
                    errors.add("本地设定集: ${e.message ?: "推送失败"}")
                }
                saveStringMap("book_wb_id_map", bookWbIdMap)
            }

            // 3. Cloud-pulled sb_wb_* knowledge: push back only changed entries/descriptions
            val pulledByWb =
                book.story.knowledge
                    .mapNotNull { k -> parseSbWorldbookItemId(k.id)?.let { k to it } }
                    .groupBy { it.second.worldbookId }

            for ((wbId, items) in pulledByWb) {
                runCatching {
                    val remoteWb = JSONObject(authedCall("GET", "/api/worldbooks/$wbId"))
                    val wbName = remoteWb.optString("name")
                    val wbDesc = remoteWb.optString("description")
                    val remoteEntries = remoteWb.optJSONArray("entries") ?: JSONArray()
                    val entryMap = mutableMapOf<String, JSONObject>()
                    for (i in 0 until remoteEntries.length()) {
                        val entry = remoteEntries.optJSONObject(i) ?: continue
                        val eid = entry.optString("id")
                        if (eid.isNotBlank()) entryMap[eid] = entry
                    }

                    for ((k, parsedId) in items) {
                        if (parsedId.entryId == null) {
                            if (k.title != wbName || k.content != wbDesc) {
                                val putWb =
                                    JSONObject()
                                        .put("name", k.title)
                                        .put("description", k.content)
                                        .toString()
                                authedCall("PUT", "/api/worldbooks/$wbId", putWb)
                                pushedWorld++
                            }
                        } else {
                            val remoteEntry = entryMap[parsedId.entryId] ?: continue
                            val remoteTitle = remoteEntry.optString("comment").ifBlank { wbName }
                            val remoteContent = remoteEntry.optString("content")
                            if (k.title != remoteTitle || k.content != remoteContent) {
                                val putEntry =
                                    JSONObject()
                                        .put("uid", remoteEntry.optInt("uid", 0))
                                        .put("comment", k.title)
                                        .put("content", k.content)
                                        .put("keys", remoteEntry.optJSONArray("keys") ?: JSONArray())
                                        .put("secondary_keys", remoteEntry.optJSONArray("secondary_keys") ?: JSONArray())
                                        .put("constant", remoteEntry.optBoolean("constant", false))
                                        .put("selective", remoteEntry.optBoolean("selective", true))
                                        .put("enabled", remoteEntry.optBoolean("enabled", true))
                                        .put("position", remoteEntry.optInt("position", 0))
                                        .put("sort_order", remoteEntry.optInt("sort_order", 100))
                                        .put("extra", remoteEntry.optJSONObject("extra") ?: JSONObject())
                                        .toString()
                                authedCall("PUT", "/api/worldbooks/$wbId/entries/${parsedId.entryId}", putEntry)
                                pushedWorld++
                            }
                        }
                    }
                }.onFailure { e ->
                    errors.add("云端世界书($wbId): ${e.message ?: "推送失败"}")
                }
            }

            markSynced()
            StoryBridgeSyncSummary(
                characters = pushedChars,
                worldEntries = pushedWorld,
                failed = errors.size,
                errors = errors,
            )
        }

    private fun markSynced() {
        prefs.edit().putString("last_sync_at", Instant.now().toString()).apply()
    }
}
