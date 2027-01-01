package com.findvideo.app.data.network

import android.webkit.CookieManager
import com.findvideo.app.data.model.AuthStatusDto
import com.findvideo.app.data.model.LoginRequestDto
import com.findvideo.app.data.model.ParseRequestDto
import com.findvideo.app.data.model.ParseResultDto
import com.findvideo.app.data.model.SettingsUpdateRequestDto
import com.findvideo.app.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
private data class ErrorBodyDto(
    val detail: String? = null
)

class BackendApiClient(
    private val settingsStore: SettingsStore
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val headHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private val contentLengthCache = ConcurrentHashMap<String, Long>()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun baseUrl(): String = settingsStore.state.value.activeBaseUrl.trimEnd('/')

    private fun extractErrorDetail(body: String?, statusCode: Int): String {
        if (!body.isNullOrBlank()) {
            val parsed = runCatching { json.decodeFromString<ErrorBodyDto>(body).detail }.getOrNull()
            if (!parsed.isNullOrBlank()) return parsed
        }
        return "服务端返回异常（HTTP $statusCode）"
    }

    suspend fun login(serverUrl: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = settingsStore.normalizeUrl(serverUrl)
            require(cleanBase.isNotBlank()) { "请填写后端地址" }
            val reqBody = json.encodeToString(LoginRequestDto.serializer(), LoginRequestDto(password))
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("$cleanBase/api/auth/login")
                .post(reqBody)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractErrorDetail(raw, resp.code))
                }
                val cookies = resp.headers("Set-Cookie")
                val fvSession = cookies.firstNotNullOfOrNull { header ->
                    header.split(";").firstOrNull()?.trim()?.takeIf { it.startsWith("fv_session=") }
                }
                if (fvSession != null) {
                    settingsStore.saveSessionCookie(fvSession)
                }
                settingsStore.updateServerUrls(activeUrl = cleanBase)
                settingsStore.markOnboardingDone(skippedBackend = false)
            }
        }
    }

    suspend fun checkAuthStatus(): Boolean = withContext(Dispatchers.IO) {
        val base = baseUrl()
        val cookie = settingsStore.state.value.sessionCookie
        if (base.isBlank() || cookie.isBlank()) return@withContext false
        runCatching {
            val req = Request.Builder()
                .url("$base/api/auth/status")
                .header("Cookie", cookie)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@use false
                json.decodeFromString(AuthStatusDto.serializer(), body).authenticated
            }
        }.getOrDefault(false)
    }

    suspend fun parse(text: String): Result<ParseResultDto> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl()
            require(base.isNotBlank()) { "尚未配置 FindVideo 后端地址" }
            val cookie = settingsStore.state.value.sessionCookie
            val payload = json.encodeToString(ParseRequestDto.serializer(), ParseRequestDto(text))
                .toRequestBody(jsonMediaType)
            val builder = Request.Builder()
                .url("$base/api/parse")
                .post(payload)
            if (cookie.isNotBlank()) {
                builder.header("Cookie", cookie)
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string()
                if (resp.code == 401) {
                    throw IllegalStateException("后端会话已过期，请点右上角设置重新验证访问密码")
                }
                if (!resp.isSuccessful || raw.isNullOrBlank()) {
                    throw IllegalStateException(extractErrorDetail(raw, resp.code))
                }
                json.decodeFromString(ParseResultDto.serializer(), raw)
            }
        }
    }

    suspend fun syncBilibiliCookie(cookieHeader: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl()
            require(base.isNotBlank()) { "尚未配置 FindVideo 后端地址" }
            require(cookieHeader.isNotBlank()) { "未检测到 B站登录 Cookie" }
            val sessionCookie = settingsStore.state.value.sessionCookie
            val payload = json.encodeToString(
                SettingsUpdateRequestDto.serializer(),
                SettingsUpdateRequestDto(bilibiliCookie = cookieHeader)
            ).toRequestBody(jsonMediaType)
            val builder = Request.Builder()
                .url("$base/api/settings")
                .put(payload)
            if (sessionCookie.isNotBlank()) {
                builder.header("Cookie", sessionCookie)
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string()
                if (resp.code == 401) {
                    throw IllegalStateException("后端会话已过期，请先在「解析」右上角设置中重新验证密码")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractErrorDetail(raw, resp.code))
                }
            }
        }
    }

    suspend fun fetchContentLength(url: String): Long? = withContext(Dispatchers.IO) {
        contentLengthCache[url]?.let { return@withContext it }
        runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .head()
                .header("Referer", "https://x.com/")
            val xCookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            if (!xCookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", xCookie)
            }
            headHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val len = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                if (len != null) {
                    if (contentLengthCache.size > 500) {
                        contentLengthCache.clear()
                    }
                    contentLengthCache[url] = len
                }
                len
            }
        }.getOrNull()
    }
}
