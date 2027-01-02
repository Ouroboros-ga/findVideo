package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// 标签和图标共用一份注册表，兼容历史记录里的 MCP 原名及旧中文标签。
private val tools by lazy {
    mapOf(
        "todo_write" to ("更新任务清单" to InkIcon.ListChecks),
        "subagent" to ("收到子代理回复" to InkIcon.Workflow),
        "write_book" to ("处理作品修改" to InkIcon.PenLine),
        "write_catalog" to ("修改作品目录" to InkIcon.PenLine),
        "write_profile" to ("修改作品信息" to InkIcon.PenLine),
        "read_book" to ("查阅最新稿件与素材" to InkIcon.BookOpen),
        "write_material" to ("处理素材修改" to InkIcon.PenLine),
        "get_preferences" to ("查看写作设置" to InkIcon.Settings),
        "set_preferences" to ("调整写作设置" to InkIcon.Settings),
        "list_books" to ("查阅书架" to InkIcon.LibraryBig),
        "trash_books" to ("处理作品回收请求" to InkIcon.Trash),
        "restore_books" to ("处理作品恢复请求" to InkIcon.ArchiveRestore),
        "word_repetition" to ("检查用词复现" to InkIcon.Copy),
        "character_index" to ("统计人物出场" to InkIcon.UsersRound),
        "web_search" to ("联网搜索" to InkIcon.Globe),
        "read_web" to ("读取网页" to InkIcon.Link),
        "app_state" to ("查看工作区状态" to InkIcon.Info),
        "add_skill" to ("添加写作技能" to InkIcon.WandSparkles),
        "terminal" to ("本机文本处理" to InkIcon.Panel),
        "install_apk" to ("交给系统安装" to InkIcon.Download),
    )
}

internal fun stepTitle(step: String) = if (step.startsWith("MCP · ")) tools[step.drop(6)]?.first ?: step else step

internal fun stepIcon(label: String): ImageVector = tools.values.firstOrNull { it.first == label }?.second ?: when {
    label.startsWith("使用技能") -> InkIcon.Sparkles
    label.startsWith("委派") -> InkIcon.Workflow
    label.startsWith("已写入") || label.startsWith("已确认作品") || label.startsWith("修改作品") -> InkIcon.PenLine
    label.startsWith("查阅第") || label.startsWith("通读") -> InkIcon.BookOpen
    label.startsWith("本轮") || label.startsWith("全书记忆") -> InkIcon.BookMarked
    label.startsWith("查阅本书目录") -> InkIcon.ListOrdered
    label.startsWith("查阅本书设定") -> InkIcon.NotebookText
    label.startsWith("检索本书") -> InkIcon.TextSearch
    label.startsWith("查看对话文件") -> InkIcon.FolderOpen
    label.startsWith("生成 ") -> InkIcon.FileText
    label.startsWith("读取 ") -> InkIcon.FileInput
    label.startsWith("修订 ") -> InkIcon.SquarePen
    label.startsWith("校验地图") -> InkIcon.Map
    label.startsWith("校验五个") -> InkIcon.Bookmark
    label.startsWith("已压缩") -> InkIcon.FileArchive
    label.startsWith("MCP · ") -> InkIcon.LayoutGrid
    else -> InkIcon.Lightbulb
}

internal fun stepCategory(rawStep: String): String {
    val label = stepTitle(rawStep).trim()
    return when {
        label.startsWith("查阅") || label.startsWith("读取 ") || label.startsWith("查看") || label.startsWith("通读") -> "查阅"
        label.startsWith("检索") || label.startsWith("联网搜索") || label.startsWith("检查用词") || label.startsWith("统计人物") -> "检索"
        label.startsWith("处理作品修改") ||
            label.startsWith("处理素材修改") ||
            label.startsWith("修改作品") ||
            label.startsWith("已写入") ||
            label.startsWith("已确认作品") ||
            label.startsWith("修订 ") ||
            label.startsWith("生成 ") ||
            label.startsWith("调整写作") ||
            label.startsWith("添加写作技能") -> "修改"
        label.startsWith("更新任务") -> "计划"
        label.startsWith("委派") || label.startsWith("收到子代理") -> "子代理"
        label.startsWith("使用技能") -> "技能"
        label.startsWith("分批阅读") || label.startsWith("汇总笔记") || label.startsWith("全书记忆") -> "阅读"
        label.startsWith("已压缩") -> "压缩"
        label.startsWith("处理作品回收") || label.startsWith("处理作品恢复") -> "书架"
        label.length <= 8 && label.isNotEmpty() -> label
        else -> "其他"
    }
}

internal fun summarizeToolSteps(steps: List<String>, running: Boolean = false): String {
    if (steps.isEmpty()) return ""
    if (running) return "正在执行第 ${steps.size} 步 · ${stepTitle(steps.last())}"
    if (steps.size == 1) return "已执行 1 个步骤（${stepTitle(steps.first())}）"
    val counts = LinkedHashMap<String, Int>()
    for (step in steps) {
        val category = stepCategory(step)
        counts[category] = (counts[category] ?: 0) + 1
    }
    val entries = counts.entries.toList()
    val shown = entries.take(4).joinToString(" · ") { (cat, count) -> "$cat ×$count" }
    val suffix = if (entries.size > 4) " 等" else ""
    return "已执行 ${steps.size} 个步骤（$shown$suffix）"
}

internal data class CompactStepRun(val label: String, val count: Int, val firstIndex: Int, val lastIndex: Int)

internal sealed class ToolTimelineItem(val stableKey: String) {
    data class Detail(val index: Int, val detail: AgentDetail) : ToolTimelineItem("detail-$index")
    data class Step(val run: CompactStepRun) : ToolTimelineItem("step-${run.firstIndex}")
}

internal fun compactStepsForDisplay(
    steps: List<String>,
    detailPositions: Set<Int> = emptySet(),
): List<CompactStepRun> {
    if (steps.isEmpty()) return emptyList()
    val result = mutableListOf<CompactStepRun>()
    for (i in steps.indices) {
        val label = stepTitle(steps[i])
        val prev = result.lastOrNull()
        if (prev != null && prev.label == label && i !in detailPositions) {
            result[result.lastIndex] = prev.copy(count = prev.count + 1, lastIndex = i)
        } else {
            result.add(CompactStepRun(label, 1, i, i))
        }
    }
    return result
}

internal fun buildToolTimelineItems(
    steps: List<String>,
    details: List<AgentDetail>,
): List<ToolTimelineItem> {
    val grouped = details.withIndex().groupBy { it.value.position.coerceIn(0, steps.size) }
    val runs = compactStepsForDisplay(steps, grouped.keys)
    return buildList {
        for (run in runs) {
            for ((index, detail) in grouped[run.firstIndex].orEmpty()) add(ToolTimelineItem.Detail(index, detail))
            add(ToolTimelineItem.Step(run))
        }
        for ((index, detail) in grouped[steps.size].orEmpty()) add(ToolTimelineItem.Detail(index, detail))
    }
}

@Composable
internal fun ToolStep(step: String, count: Int = 1) {
    val label = stepTitle(step)
    val icon = stepIcon(label)
    val colors = MaterialTheme.colorScheme
    val tint = when (icon) {
        InkIcon.Trash -> colors.error
        InkIcon.PenLine, InkIcon.SquarePen, InkIcon.Sparkles, InkIcon.Lightbulb -> colors.tertiary
        InkIcon.Workflow, InkIcon.UsersRound, InkIcon.LayoutGrid -> colors.secondary
        else -> colors.primary
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(26.dp).background(tint.copy(.10f), RoundedCornerShape(8.dp)).padding(5.dp), tint)
        Text(
            label,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        if (count > 1) {
            Text(
                "×$count",
                Modifier.background(tint.copy(.12f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ToolRunGroup(
    steps: List<String>,
    details: List<AgentDetail>,
    running: Boolean,
) {
    var expanded by rememberSaveable(running) { mutableStateOf(running) }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val summary = remember(steps, running) { summarizeToolSteps(steps, running) }
    val headerIcon = remember(steps, running) { if (running) stepIcon(stepTitle(steps.last())) else InkIcon.ListChecks }
    val headerTint = if (running) colors.primary else colors.onSurfaceVariant
    val timeline = remember(steps, details) { buildToolTimelineItems(steps, details) }

    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(shape)
            .background(LocalMist.current.card.copy(alpha = .055f))
            .border(.75.dp, colors.outline.copy(alpha = .38f), shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (expanded) "收起步骤" else "展开步骤",
                ) { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                headerIcon,
                null,
                Modifier.size(26.dp).background(headerTint.copy(.12f), RoundedCornerShape(8.dp)).padding(5.dp),
                headerTint,
            )
            Text(
                summary,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                if (expanded) InkIcon.ChevronDown else InkIcon.ChevronRight,
                null,
                Modifier.size(18.dp),
                colors.onSurfaceVariant,
            )
        }
        if (expanded) {
            HorizontalDivider(color = colors.outline.copy(alpha = .24f))
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                for (item in timeline) {
                    key(item.stableKey) {
                        when (item) {
                            is ToolTimelineItem.Detail ->
                                AgentDisclosure(item.detail.label, item.detail.details, item.detail.change)
                            is ToolTimelineItem.Step ->
                                ToolStep(item.run.label, item.run.count)
                        }
                    }
                }
            }
        }
    }
}
