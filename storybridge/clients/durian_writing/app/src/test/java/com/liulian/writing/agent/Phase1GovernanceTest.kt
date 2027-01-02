package com.liulian.writing

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Phase1GovernanceTest {

    // --- 1. 历史消息角色交替规范化（AgentInput.kt） ---

    @Test
    fun normalizeHistoryStripsLeadingAssistantAndMergesConsecutiveSameRole() {
        val raw =
            listOf(
                "assistant" to "孤立开场",
                "user" to "第一问",
                "user" to "补充第一问",
                "assistant" to "第一答",
                "assistant" to "补充第一答",
                "user" to "重复问",
                "user" to "重复问",
                "assistant" to "   ",
                "user" to "紧接提问",
            )
        val normalized = normalizeHistoryRoles(raw)
        assertEquals(
            listOf(
                "user" to "第一问\n\n补充第一问",
                "assistant" to "第一答\n\n补充第一答",
                "user" to "重复问\n\n紧接提问",
            ),
            normalized,
        )
        // 验证严格交替，不存在相邻同角色
        for (i in 1 until normalized.size) {
            assertNotEquals(normalized[i - 1].first, normalized[i].first)
        }
    }

    @Test
    fun eligibleHistoryHandlesInterruptedResendLaterMemoryFilterAndReEdit() {
        val ch1 = Chapter("c1", "第一章", "雨夜渡口。")
        val ch2 = Chapter("c2", "第二章", "天明启程。")
        val messages =
            listOf(
                // 开头孤立助手
                Message(false, "残留开场", chapterId = "c1"),
                // 正常问答后，助手因引用未关联后文 c2 被 laterMemoryIds 过滤
                Message(true, "分析第一章伏笔", chapterId = "c1"),
                Message(false, "引用后文的分析", chapterId = "c1", contextIds = listOf("c2")),
                // 中断重发路径
                Message(true, "重新分析渡口场景", chapterId = "c1"),
                Message(false, "断流残句", incomplete = true, chapterId = "c1"),
                // 重新编辑再次发送同一提问
                Message(true, "重新分析渡口场景", chapterId = "c1"),
                Message(false, "渡口伏笔有三处。", chapterId = "c1"),
                // 末尾再次中断后的重发
                Message(true, "扩写渡口对话", chapterId = "c1"),
                Message(false, "未完成草稿", incomplete = true, chapterId = "c1"),
            )
        val book = Book(chapters = listOf(ch1, ch2), current = 0, chats = listOf(Chat(messages = messages)))

        val history = book.eligibleHistory("继续扩写渡口对话")
        assertEquals(
            listOf(
                "user" to "分析第一章伏笔\n\n重新分析渡口场景",
                "assistant" to "渡口伏笔有三处。",
                "user" to "扩写渡口对话",
            ),
            history,
        )

        // agentInput 将末尾孤立 user 并入本轮 prompt，使传给桥接层的 history 严格以 assistant 结尾
        val input = JSONObject(book.agentInput(Route(model = "test"), "", "继续扩写渡口对话"))
        val wireHistory = input.getJSONArray("history")
        assertEquals(2, wireHistory.length())
        assertEquals("user", wireHistory.getJSONObject(0).getString("role"))
        assertEquals("assistant", wireHistory.getJSONObject(1).getString("role"))
        assertEquals("扩写渡口对话\n\n继续扩写渡口对话", input.getString("prompt"))

        // 重新编辑发送完全相同提问时不重复拼接
        val samePromptInput = JSONObject(book.agentInput(Route(model = "test"), "", "扩写渡口对话"))
        assertEquals("扩写渡口对话", samePromptInput.getString("prompt"))
    }

    // --- 2. 混合上下文口径与模型切换校验（ContextWindow.kt） ---

    @Test
    fun hybridContextPrefersMeasuredWithDeltaAndInvalidatesOnModelOrWindowSwitch() {
        val reply = JSONObject("""{"usage":{"prompt_tokens":42000,"completion_tokens":320}}""")
        val recorded = TurnUsage().record(reply, elapsedNanos = 2_000_000_000L, model = "deepseek-v4", contextLimit = 262_144)
        assertEquals("deepseek-v4", recorded.lastModel)
        assertEquals(262_144, recorded.lastLimit)
        assertEquals(recorded, recorded.json().usageStats())

        val estimate = WindowStats(system = 6000, messages = 2000, tools = 2350)

        // 同模型同窗口：使用实测基线 + 本轮工具增量
        val live = resolveContextReading(recorded, estimate, "deepseek-v4", 262_144, inTurnDeltaTokens = 8000)
        assertTrue(live.measured)
        assertEquals(42000, live.measuredBase)
        assertEquals(8000, live.pendingDelta)
        assertEquals(50000, live.tokens)
        assertEquals("19%", live.percentText)

        // 切换模型后，旧模型的 usage.last 失效，回退静态估算
        val switchedModel = resolveContextReading(recorded, estimate, "gpt-4o", 262_144, inTurnDeltaTokens = 8000)
        assertFalse(switchedModel.measured)
        assertEquals(estimate.total, switchedModel.tokens)
        assertEquals("3%", switchedModel.percentText)

        // 切换窗口上限后，旧 usage.last 同样失效
        val switchedWindow = resolveContextReading(recorded, estimate, "deepseek-v4", 65_536)
        assertFalse(switchedWindow.measured)
        assertEquals(estimate.total, switchedWindow.tokens)

        // 兼容旧版未记录 lastModel/lastLimit 的 TurnUsage
        val legacy = TurnUsage(input = 100_000, reports = 2, calls = 2, last = 16_384)
        val legacyReading = resolveContextReading(legacy, estimate, "any-model", 65_536)
        assertTrue(legacyReading.measured)
        assertEquals(16_384, legacyReading.tokens)
        assertEquals("25%", legacyReading.percentText)
    }

    // --- 3. ModelClient 超时、Retry-After 与有界重试边界（ModelClient.kt） ---

    @Test
    fun transportTimeoutsAndRetryBackoffBounds() {
        assertEquals(180_000, modelTransport.readTimeoutMillis)
        assertEquals(0, modelTransport.callTimeoutMillis)

        assertEquals(3_000L, parseRetryAfterMs("3"))
        assertEquals(MAX_RETRY_DELAY_MS, parseRetryAfterMs("60"))
        assertEquals(0L, parseRetryAfterMs("0"))
        assertNull(parseRetryAfterMs("not-a-date"))

        assertEquals(5_000L, computeRetryDelayMs(attempt = 1, retryAfterMs = 5_000L, jitterUnit = 0.5))
        assertEquals(MAX_RETRY_DELAY_MS, computeRetryDelayMs(attempt = 3, retryAfterMs = 99_000L, jitterUnit = 0.5))
        assertTrue(computeRetryDelayMs(attempt = 1, jitterUnit = 0.0) in 800L..1200L)
        assertTrue(computeRetryDelayMs(attempt = 2, jitterUnit = 1.0) in 1600L..2400L)
        assertTrue(computeRetryDelayMs(attempt = 3, jitterUnit = 0.5) in 3200L..4800L)
    }

    @Test
    fun modelClientRetriesTransientErrorsAndEarlyStreamDropsWithStatusUpdates() = runBlocking {
        val attempts = AtomicInteger()
        val delays = mutableListOf<Long>()
        val statuses = mutableListOf<String>()
        val transport =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    when (attempts.incrementAndGet()) {
                        1 -> throw SocketTimeoutException("read timed out")
                        2 ->
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(429)
                                .message("Too Many Requests")
                                .header("Retry-After", "2")
                                .body("""{"error":{"message":"rate limit"}}""".toResponseBody("application/json".toMediaType()))
                                .build()
                        3 ->
                            // 无实质正文输出前断流（无 [DONE] 无 finish_reason）
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("data: {\"choices\":[{\"delta\":{}}]}\n\n".toResponseBody("text/event-stream".toMediaType()))
                                .build()
                        else ->
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(
                                    "data: {\"choices\":[{\"delta\":{\"content\":\"渡口雪停\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                                        .toResponseBody("text/event-stream".toMediaType())
                                )
                                .build()
                    }
                }
                .build()
        val client =
            ModelClient(
                Route("https://example.org/v1", "writer", key = "k"),
                transport,
                retryDelay = { delays.add(it) },
                jitter = { 0.5 },
            )
        val result = client.request("{}", {}, { statuses.add(it) }) {}
        assertEquals(4, attempts.get())
        assertEquals(3, delays.size)
        assertEquals(2_000L, delays[1]) // 尊重 Retry-After: 2
        assertEquals(3, statuses.size)
        assertTrue(statuses[0].contains("正在重试 (1/3)"))
        assertTrue(statuses[1].contains("正在重试 (2/3)"))
        assertTrue(statuses[2].contains("正在重试 (3/3)"))
        assertTrue("渡口雪停" in result)
        assertNull(client.failure)
    }

    @Test
    fun modelClientDoesNotRetryNonRecoverableOrMidStreamAfterOutput() = runBlocking {
        // 不可恢复的 HTTP 状态码（400/401/403/413）绝不重放
        for (code in listOf(400, 401, 403, 413)) {
            val attempts = AtomicInteger()
            val transport =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        attempts.incrementAndGet()
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(code)
                            .message("err")
                            .body("""{"error":{"message":"bad"}}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    .build()
            val client = ModelClient(Route("https://example.org/v1", "writer", key = "k"), transport, retryDelay = {})
            val res = runCatching { client.request("{}") {} }
            assertTrue("HTTP $code should fail", res.isFailure)
            assertEquals("HTTP $code must not retry", 1, attempts.get())
        }

        // 已产出正文后的断流绝不重放
        val midStreamAttempts = AtomicInteger()
        val midStreamTransport =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    midStreamAttempts.incrementAndGet()
                    val failingSource =
                        object : ForwardingSource(Buffer().writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"半句正文\"}}]}\n\n")) {
                            var emitted = false
                            override fun read(sink: Buffer, byteCount: Long): Long {
                                if (!emitted) {
                                    emitted = true
                                    return super.read(sink, byteCount)
                                }
                                throw IOException("connection reset")
                            }
                        }.buffer()
                    val body =
                        object : okhttp3.ResponseBody() {
                            override fun contentType() = "text/event-stream".toMediaType()
                            override fun contentLength() = -1L
                            override fun source(): BufferedSource = failingSource
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body)
                        .build()
                }
                .build()
        val midClient = ModelClient(Route("https://example.org/v1", "writer", key = "k"), midStreamTransport, retryDelay = {})
        assertTrue(runCatching { midClient.request("{}") {} }.isFailure)
        assertEquals(1, midStreamAttempts.get())

        // content_filter 绝不重放
        val filterAttempts = AtomicInteger()
        val filterTransport =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    filterAttempts.incrementAndGet()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\"}]}\n\ndata: [DONE]\n\n"
                                .toResponseBody("text/event-stream".toMediaType())
                        )
                        .build()
                }
                .build()
        val filterClient = ModelClient(Route("https://example.org/v1", "writer", key = "k"), filterTransport, retryDelay = {})
        assertTrue(runCatching { filterClient.request("{}") {} }.isFailure)
        assertEquals(1, filterAttempts.get())
    }

    @Test
    fun modelClientRespectsCancellationDuringRetryBackoff() = runBlocking {
        val attempts = AtomicInteger()
        val transport =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    attempts.incrementAndGet()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Unavailable")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        val client =
            ModelClient(
                Route("https://example.org/v1", "writer", key = "k"),
                transport,
                retryDelay = { delay(5_000L) },
            )
        val job = async { client.request("{}") {} }
        delay(80)
        job.cancelAndJoin()
        assertEquals(1, attempts.get())
        assertTrue(job.isCancelled)
    }

    // --- 4. 思考流 64K 缓冲上限与超长提示（CompletionStream.kt） ---

    @Test
    fun reasoningStreamAllows64KAndAppendsOverflowNoticeBeyondLimit() {
        var now = 0L
        val stream = CompletionStream { now }
        val snapshots = mutableListOf<String>()
        stream.onReasoning = { snapshots.add(it) }

        val chunk20k = "思".repeat(20_000)
        stream.push("""{"choices":[{"delta":{"reasoning_content":"$chunk20k"}}]}""") {}
        now += 200_000_000L
        stream.push("""{"choices":[{"delta":{"reasoning_content":"$chunk20k"}}]}""") {}
        now += 200_000_000L
        // 40,000 字超过旧 16,000 上限但未超 64,000：完整展示且不带超长提示
        assertEquals(40_000, snapshots.last().length)
        assertFalse(snapshots.last().contains("思考内容较长"))

        val chunk30k = "考".repeat(30_000)
        stream.push("""{"choices":[{"delta":{"reasoning_content":"$chunk30k"}}]}""") {}
        stream.push("""{"choices":[{"delta":{"content":"完稿"},"finish_reason":"stop"}]}""") {}
        stream.flush {}

        // 70,000 字超过 64,000：预览保留 64,000 并附明确提示，完整响应仍保留 70,000
        assertTrue(snapshots.last().endsWith(REASONING_OVERFLOW_SUFFIX))
        assertEquals(REASONING_PREVIEW_LIMIT + REASONING_OVERFLOW_SUFFIX.length, snapshots.last().length)
        val parsed = JSONObject(stream.result(true))
        val fullReasoning = parsed.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("reasoning_content")
        assertEquals(70_000, fullReasoning.length)
    }

    // --- 5. ToolRunGroup 摘要聚合与步骤去重（ToolStep.kt） ---

    @Test
    fun toolRunGroupSummarizesAndCompactsSteps() {
        val steps =
            listOf(
                "查阅第 1 章",
                "查阅第 1 章",
                "查阅第 2 章",
                "查阅本书设定",
                "MCP · write_book",
                "MCP · write_material",
            )
        assertEquals("正在执行第 6 步 · 处理素材修改", summarizeToolSteps(steps, running = true))
        assertEquals("已执行 6 个步骤（查阅 ×4 · 修改 ×2）", summarizeToolSteps(steps, running = false))
        assertEquals("已执行 1 个步骤（查阅第 3 章）", summarizeToolSteps(listOf("查阅第 3 章"), running = false))

        // 相邻重复标签合并，但在 detail 边界处保留分段
        val compacted = compactStepsForDisplay(steps, detailPositions = emptySet())
        assertEquals(
            listOf(
                CompactStepRun("查阅第 1 章", 2, 0, 1),
                CompactStepRun("查阅第 2 章", 1, 2, 2),
                CompactStepRun("查阅本书设定", 1, 3, 3),
                CompactStepRun("处理作品修改", 1, 4, 4),
                CompactStepRun("处理素材修改", 1, 5, 5),
            ),
            compacted,
        )
        val splitAtDetail = compactStepsForDisplay(listOf("查阅第 1 章", "查阅第 1 章"), detailPositions = setOf(1))
        assertEquals(2, splitAtDetail.size)
    }
}
