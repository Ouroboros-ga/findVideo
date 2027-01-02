package com.liulian.writing

import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

data class Route(
    val endpoint: String = "",
    val model: String = "",
    val key: String = "",
    val extra: String = "",
    val depth: String = "DEFAULT",
    val contextLimit: Int = 65536,
    val thinkingProtocol: String = ModelOption(model).protocol.name,
    val maxOutput: Int = 0,
    val vision: Boolean = true,
    val account: AccountSession? = null,
) {
    val configured get() = model.isNotBlank() && (account?.active ?: key.isNotBlank())
    override fun toString() = "Route(redacted)"

    fun url(): HttpUrl {
        val url = endpoint.trimEnd('/').toHttpUrlOrNull()
        require(
            url != null &&
                url.isHttps &&
                url.username.isEmpty() &&
                url.password.isEmpty() &&
                url.query == null &&
                url.fragment == null
        ) {
            "请填写 HTTPS 接口地址，不含查询参数或凭据"
        }
        if (account != null) {
            require(endpoint == account.kind.endpoint)
            when (account.kind) {
                LoginKind.DeepSeek -> return url.newBuilder().addPathSegments("anthropic/v1/messages").build()
                LoginKind.Codex -> return url.newBuilder().addPathSegment("responses").build()
                LoginKind.Go -> Unit
            }
        }
        return if (url.encodedPath.endsWith("/chat/completions")) url
        else url.newBuilder().addPathSegments("chat/completions").build()
    }
}

internal object StoryBridgeAuthRecovery {
    @Volatile
    var refreshGatewayKey: (suspend (endpoint: String, failedKey: String) -> String?)? = null
}

private class StoryBridgeKeyExpired : IOException("StoryBridge gateway key expired")

internal const val MAX_MODEL_RETRIES = 3
internal const val MAX_RETRY_DELAY_MS = 10_000L
internal val RETRYABLE_HTTP_CODES = setOf(429, 502, 503, 504)

internal class RetryableModelError(
    message: String,
    val retryAfterMs: Long? = null,
    val reasonLabel: String = "网络波动",
) : IOException(message)

internal fun parseRetryAfterMs(header: String?, nowEpochMs: Long = System.currentTimeMillis()): Long? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    value.toLongOrNull()?.let { seconds ->
        return (seconds.coerceAtLeast(0L) * 1000L).coerceAtMost(MAX_RETRY_DELAY_MS)
    }
    return runCatching {
        val target = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        (target - nowEpochMs).coerceIn(0L, MAX_RETRY_DELAY_MS)
    }.getOrNull()
}

internal fun computeRetryDelayMs(
    attempt: Int,
    retryAfterMs: Long? = null,
    jitterUnit: Double = Math.random(),
): Long {
    val safeAttempt = attempt.coerceAtLeast(1)
    if (retryAfterMs != null) return retryAfterMs.coerceIn(0L, MAX_RETRY_DELAY_MS)
    val shift = (safeAttempt - 1).coerceAtMost(10)
    val base = (1000L shl shift).coerceAtMost(MAX_RETRY_DELAY_MS)
    val factor = 0.8 + jitterUnit.coerceIn(0.0, 1.0) * 0.4 // 0.8x .. 1.2x
    return (base * factor).toLong().coerceIn(200L, MAX_RETRY_DELAY_MS)
}

internal fun retryStatusText(reasonLabel: String, attempt: Int, maxRetries: Int = MAX_MODEL_RETRIES): String =
    "$reasonLabel，正在重试 ($attempt/$maxRetries)…"

private fun extractErrorDetail(response: Response): String =
    runCatching {
        val raw = response.peekBody(2048).string().trim()
        if (raw.isEmpty() || raw.startsWith("<")) return@runCatching ""
        val parsed =
            runCatching {
                val obj = JSONObject(raw)
                obj.optString("detail").ifBlank {
                    obj.optJSONObject("error")?.optString("message").orEmpty()
                }.ifBlank {
                    obj.optString("message")
                }
            }.getOrDefault("")
        (if (parsed.isNotBlank()) parsed else raw)
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(160)
    }.getOrDefault("")

// 下一轮可以沿用已有连接，不必每次都重新握手。密钥和自定义请求头仍按本轮渠道填写。
// 读空闲超时 180s（对齐 StoryBridge 网关），不设 4 分钟 callTimeout 硬切断，由外层 30 分钟预算与用户取消兜底。
internal val modelTransport by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()
}

class ModelClient internal constructor(
    private val route: Route,
    transport: OkHttpClient,
    conversation: String? = null,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
    private val jitter: () -> Double = { Math.random() },
) {
    constructor(route: Route) : this(route, modelTransport)

    // 共用连接池和工作线程，但每轮单独排队。停止一轮不能取消别的写作或校对请求。
    private val http = transport.newBuilder().dispatcher(Dispatcher(transport.dispatcher.executorService)).build()
    private val url by lazy { route.url() }
    // 每轮会重建客户端。只发送固定长度的会话标识，不直接使用从备份导入的对话 ID。
    private val session = conversation?.let {
        java.util.UUID.nameUUIDFromBytes("durian:go:$it".toByteArray()).toString()
    } ?: java.util.UUID.randomUUID().toString()
    private val messages = if (route.account?.kind == LoginKind.DeepSeek) DeepSeekMessages() else null
    @Volatile
    var failure: String? = null
        private set

    fun stop() = http.dispatcher.cancelAll()

    @Volatile private var usageRejected = false

    suspend fun request(json: String, progress: (String) -> Unit): String = request(json, {}, {}, progress)

    internal suspend fun request(json: String, reasoning: (String) -> Unit, progress: (String) -> Unit): String =
        request(json, reasoning, {}, progress)

    internal suspend fun request(
        json: String,
        reasoning: (String) -> Unit,
        onStatus: (String) -> Unit,
        progress: (String) -> Unit,
    ): String =
        withContext(Dispatchers.IO) {
            val login = route.account
            if (login == null) return@withContext chat(json, route.headers(), reasoning, onStatus, progress)
            try {
                login.authorized(route) { grant ->
                    if (login.kind == LoginKind.Codex) CodexResponses.request(route, http, grant, json, reasoning, progress)
                    else chat(json, login.headers(grant, session), reasoning, onStatus, progress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.loginMessage() ?: failure ?: "账号请求失败，请检查网络或重新登录"
                failure = message
                throw IOException(message)
            }
        }

    private suspend fun chat(
        json: String,
        headers: Headers,
        reasoning: (String) -> Unit,
        onStatus: (String) -> Unit,
        progress: (String) -> Unit,
    ): String {
        val request = messages?.body(route, json) ?: route.body(json)
        if (route.account != null) request.put("model", route.model)
        val options = request.optJSONObject("stream_options") ?: JSONObject()
        val askUsage = messages == null && !usageRejected && !options.has("include_usage")
        if (askUsage) request.put("stream_options", options.put("include_usage", true))
        suspend fun sendOnce(activeHeaders: Headers, canFallback: Boolean, canRetryAuth: Boolean): String? {
            val body = request.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val call = http.newCall(Request.Builder().url(url).headers(activeHeaders).post(body).build())
            return awaitReply(call, json, progress, reasoning, canFallback, canRetryAuth)
        }
        suspend fun sendWithRetry(activeHeaders: Headers, canFallback: Boolean, canRetryAuth: Boolean): String? {
            var attempt = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                try {
                    val result = sendOnce(activeHeaders, canFallback, canRetryAuth)
                    failure = null
                    return result
                } catch (e: RetryableModelError) {
                    currentCoroutineContext().ensureActive()
                    if (attempt >= MAX_MODEL_RETRIES) {
                        val msg = e.message ?: "无法连接模型，请检查网络和接口地址"
                        failure = msg
                        throw IOException(msg)
                    }
                    attempt++
                    val waitMs = computeRetryDelayMs(attempt, e.retryAfterMs, jitter())
                    onStatus(retryStatusText(e.reasonLabel, attempt, MAX_MODEL_RETRIES))
                    retryDelay(waitMs)
                }
            }
        }
        suspend fun sendWithAuthRetry(activeHeaders: Headers, canFallback: Boolean): String? =
            try {
                sendWithRetry(activeHeaders, canFallback, canRetryAuth = route.account == null && StoryBridgeAuthRecovery.refreshGatewayKey != null)
            } catch (_: StoryBridgeKeyExpired) {
                val freshKey =
                    runCatching { StoryBridgeAuthRecovery.refreshGatewayKey?.invoke(route.endpoint, route.key) }
                        .getOrNull()
                if (!freshKey.isNullOrBlank() && freshKey != route.key) {
                    val refreshedHeaders = activeHeaders.newBuilder().set("Authorization", "Bearer $freshKey").build()
                    sendWithRetry(refreshedHeaders, canFallback, canRetryAuth = false)
                } else {
                    sendWithRetry(activeHeaders, canFallback, canRetryAuth = false)
                }
            }
        return sendWithAuthRetry(headers, askUsage) ?: run {
            // 只撤回本次自动添加的参数。成功但无用量、已输出内容后断流或不可恢复错误都不重发。
            usageRejected = true
            options.remove("include_usage")
            if (options.length() == 0) request.remove("stream_options")
            checkNotNull(sendWithAuthRetry(headers, false))
        }
    }

    private suspend fun awaitReply(
        call: Call,
        json: String,
        progress: (String) -> Unit,
        reasoning: (String) -> Unit,
        canFallback: Boolean,
        canRetryAuth: Boolean,
    ): String? = suspendCancellableCoroutine { future ->
        future.invokeOnCancellation { call.cancel() }
        if (!future.isActive) return@suspendCancellableCoroutine
        fun fail(msg: String) {
            failure = msg
            future.resumeWithException(IOException(msg))
        }
        fun retryable(msg: String, retryAfterMs: Long? = null, reasonLabel: String = "网络波动") {
            failure = msg
            future.resumeWithException(RetryableModelError(msg, retryAfterMs, reasonLabel))
        }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled() || !future.isActive) fail("无法连接模型，请检查网络和接口地址")
                    else retryable("无法连接模型，请检查网络和接口地址")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (canFallback && (it.code == 400 || it.code == 422)) {
                            val reason = runCatching { response.peekBody(4096).string().lowercase() }.getOrNull().orEmpty()
                            if ("stream_options" in reason || "include_usage" in reason) return future.resume(null)
                        }
                        if (route.account != null && it.code == 401) return future.resumeWithException(AccountRejected())
                        if (route.account == null && canRetryAuth && it.code == 401 && StoryBridgeAuthRecovery.refreshGatewayKey != null) {
                            return future.resumeWithException(StoryBridgeKeyExpired())
                        }
                        if (it.code in RETRYABLE_HTTP_CODES) {
                            val retryAfter = parseRetryAfterMs(it.header("Retry-After"))
                            val msg = when (it.code) {
                                429 -> "请求过于频繁，请稍后再试"
                                else -> "模型服务暂时不可用（HTTP ${it.code}），请稍后重试"
                            }
                            val label = if (it.code == 429) "请求限流" else "服务繁忙"
                            return retryable(msg, retryAfter, label)
                        }
                        if (!it.isSuccessful)
                            return fail(
                                when (it.code) {
                                    401,
                                    403 ->
                                        if (route.account == null) {
                                            val detail = extractErrorDetail(it)
                                            if (detail.isNotBlank()) "授权失败（HTTP ${it.code}）：$detail"
                                            else "授权失败，请检查 API Key 和模型权限"
                                        } else {
                                            "请检查账号套餐和模型权限"
                                        }
                                    402 -> "模型账户余额不足"
                                    413 -> "模型请求过大，请减少附件或参考内容"
                                    400,
                                    415,
                                    422 ->
                                        if ("jpeg;base64," in json) "模型拒绝图片请求（HTTP ${it.code}），请检查视觉与工具调用支持，或移除附件"
                                        else "请求失败（HTTP ${it.code}），请检查模型名称和工具调用支持"
                                    else -> "请求失败（HTTP ${it.code}），请检查模型名称和工具调用支持"
                                }
                            )
                        try {
                            val stream = it.body ?: error("响应为空")
                            if (messages != null) {
                                val result = messages.read(stream.source(), { if (future.isActive) reasoning(it) },
                                    { if (future.isActive) progress(it) })
                                return future.resume(result)
                            }
                            if (stream.contentType()?.subtype == "json") {
                                val raw = try {
                                    stream.string()
                                } catch (_: IOException) {
                                    return if (call.isCanceled() || !future.isActive) fail("回复中断或格式不兼容，请重试")
                                    else retryable("回复连接中断，请重试")
                                }
                                val choice = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                                val message = choice?.optJSONObject("message")
                                ((message?.opt("reasoning_content") as? String) ?: (message?.opt("reasoning") as? String))
                                    ?.let { reasoning(it.extractEnds(REASONING_PREVIEW_LIMIT)) }
                                (message?.opt("content") as? String)?.let(progress)
                                check(choice?.optString("finish_reason") !in setOf("length", "content_filter"))
                                return future.resume(raw)
                            }
                            val parts = CompletionStream().apply { onReasoning = reasoning }
                            val reader = stream.source()
                            var done = false
                            try {
                                // finish_reason 后面可能还有用量，收到 [DONE] 就结束，不等服务端关连接。
                                while (future.isActive) {
                                    val line = reader.readUtf8Line() ?: break
                                    if (!line.startsWith("data:")) continue
                                    val data = line.substring(if (line.startsWith("data: ")) 6 else 5).trim()
                                    if (data == "[DONE]") {
                                        done = true
                                        break
                                    }
                                    if (data.isNotEmpty()) parts.push(data, progress)
                                }
                            } catch (e: IOException) {
                                if (future.isActive) parts.flush(progress)
                                if (!parts.hasSubstantiveOutput && !call.isCanceled() && future.isActive) {
                                    return retryable("流式连接中断，请重试")
                                }
                                return fail("回复中断或格式不兼容，请重试")
                            } finally {
                                // 也照顾只发 [DONE] 的渠道和中途断线的草稿，取消后不再推送。
                                if (future.isActive) parts.flush(progress)
                            }
                            if (future.isActive) {
                                val payload = try {
                                    parts.result(done)
                                } catch (e: StreamBlockedException) {
                                    return fail("回复中断或格式不兼容，请重试")
                                } catch (e: IllegalStateException) {
                                    if (!parts.hasSubstantiveOutput && !call.isCanceled()) {
                                        return retryable("连接中断，请重试")
                                    }
                                    return fail("回复中断或格式不兼容，请重试")
                                }
                                future.resume(payload)
                            }
                        } catch (e: LoginProblem) {
                            fail(e.message ?: "DeepSeek 未完成回复")
                        } catch (_: JSONException) {
                            fail("回复中断或格式不兼容，请重试")
                        } catch (_: Exception) {
                            fail("回复中断或格式不兼容，请重试")
                        }
                    }
                }
            }
        )
    }
}
