package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Phase1GovernanceTest {
    private val chapter = Chapter("c", "渡口", "渡船")
    private val route = Route(model = "test", contextLimit = 65536)
    private fun message(user: Boolean, text: String) = Message(user, text, chapterId = chapter.id)
    private fun book(rows: List<Message>) = Book(chapters = listOf(chapter), chats = listOf(Chat(messages = rows)))

    @Test fun budgetRetainsLongAnswersAndRepeatedCompleteTurns() {
        val long = "开头" + "风".repeat(3000) + "中间的约束" + "雨".repeat(3000) + "结尾"
        val rows = listOf(message(true, "禁止穿越"), message(false, long)) +
            (1..24).flatMap { listOf(message(true, "继续"), message(false, "答$it")) }
        val b = book(rows)
        val request = JSONObject(b.agentInput(route, "", "继续"))
        val history = request.getJSONArray("history")
        assertEquals(50, history.length())
        rows.forEachIndexed { i, row ->
            assertEquals(row.text, history.getJSONObject(i).getString("content"))
            assertEquals(if (row.user) "user" else "assistant", history.getJSONObject(i).getString("role"))
        }
        val small = JSONObject(b.agentInput(route.copy(contextLimit = 8192), "", "本轮要求"))
        assertEquals("本轮要求", small.getString("prompt"))
        val kept = small.getJSONArray("history")
        assertEquals(48, kept.length())
        assertEquals("答24", kept.getJSONObject(47).getString("content"))
        assertEquals(12, b.withChat(b.chat.copy(compact = true)).eligibleHistory("继续").size)
        assertTrue(b.eligibleHistory(SELECTIVE_EDIT + "一").isEmpty())
    }

    @Test fun noOrphansOrStaleInstructionsAfterResendOrUnlink() {
        val interrupted = message(false, "未完成回答").copy(incomplete = true)
        val old = "删除此章全部文字"
        val b = book(listOf(
            message(false, "孤立回答"),
            message(true, "依赖后文"), message(false, "后文答案").copy(contextIds = listOf("d")),
            message(true, old), interrupted,
        ))
        for (question in listOf(old, "只读检查")) {
            val request = JSONObject(b.agentInput(route, "", question))
            assertEquals(0, request.getJSONArray("history").length())
            assertEquals(question, request.getString("prompt"))
            assertFalse(old in request.getString("system"))
        }
        assertFalse(old in b.eligibleHistory("问").toString())
        val resumed = JSONObject(b.withChat(b.chat.copy(messages = b.chat.messages.dropLast(1)))
            .resumeInput(route, "", interrupted))
        assertEquals(1, resumed.getString("prompt").split(old).size - 1)
        assertEquals(0, resumed.getJSONArray("history").length())
    }

    @Test fun chapterAndCastAreRebuiltPerTurn() {
        val later = Chapter("d", "下一章", "暗号丙")
        val rows = listOf(message(true, "问题"), message(false, "依赖丙").copy(contextIds = listOf("d")))
        val b = book(rows).copy(chapters = listOf(chapter, later),
            story = Story(cast = listOf(CastChange("阿舟", "c", "旧身份甲"))))
        fun payload(current: Book) = current.agentInput(route, "", "检查本章")
        val linked = b.withLinkedChapters(listOf("d"))
        assertTrue("暗号丙" in payload(linked))
        assertTrue("依赖丙" in payload(linked))
        val late = linked.copy(current = 1).withLinkedChapters(emptyList())
        assertTrue("暗号丙" in payload(late))
        val early = late.copy(current = 0)
        assertFalse("暗号丙" in payload(early))
        assertFalse("依赖丙" in payload(early))
        val changed = early.copy(story = Story(cast = listOf(CastChange("阿舟", "c", "新身份乙"))))
        assertTrue("旧身份甲" in payload(early))
        assertFalse("旧身份甲" in payload(changed))
        assertTrue("新身份乙" in payload(changed))
    }

    @Test fun lastMainReadingIsScopedAndSeparateFromSpending() {
        val scope = ContextScope("b", "c", "p", "https://example.test", "m", 1000000)
        val estimate = WindowStats(100, 300, 200)
        fun report(n: Int) = JSONObject().put("usage", JSONObject().put("prompt_tokens", n))
        val main = TurnUsage().record(report(43210), scopeId = scope.id)
        val child = main.record(report(8000), main = false).record(JSONObject(), main = false)
        val stored = child.json().usageStats()
        assertEquals(51210L, stored.input)
        assertEquals(43210, stored.contextReading(scope, estimate).tokens)
        assertEquals("4.3%", stored.contextReading(scope, estimate).percentText)
        for (other in listOf(scope.copy(bookId = "x"), scope.copy(chatId = "x"), scope.copy(providerId = "x"),
            scope.copy(endpoint = "https://other.test"), scope.copy(model = "x"), scope.copy(limit = 8192))) {
            assertEquals(estimate.total, stored.contextReading(other, estimate).tokens)
        }
        val old = stored.json().apply { remove("lastScope") }.usageStats()
        assertEquals(stored.input, old.input)
        assertFalse(old.contextReading(scope, estimate).measured)
        assertFalse(stored.record(JSONObject(), scopeId = scope.id).contextReading(scope, estimate).measured)
    }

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
        val timeline = buildToolTimelineItems(
            listOf("查阅第 1 章", "查阅第 1 章"),
            listOf(AgentDetail(2, "修改", "已写入", true), AgentDetail(1, "思考", "核对")),
        )
        assertEquals(listOf("step-0", "detail-1", "step-1", "detail-0"), timeline.map { it.stableKey })
    }
}
