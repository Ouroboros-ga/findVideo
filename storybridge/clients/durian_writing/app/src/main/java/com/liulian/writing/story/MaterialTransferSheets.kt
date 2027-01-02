package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private data class GlobalPickerItem(
    val key: String,
    val title: String,
    val caption: String,
    val typeIndex: Int, // 1=文字, 2=图片, 3=独立便签, 4=参考小说
    val alreadyInBook: Boolean,
    val searchable: String,
)

private val pickerTypes = listOf("全部", "文字", "图片", "便签", "参考小说")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TargetBooksSheet(
    library: Library,
    selectedKeys: Set<String>,
    close: () -> Unit,
    confirm: (Set<String>) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val allBooks = remember(library.books) { library.books.filterNot { it.trash } }
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by remember(allBooks) {
        mutableStateOf(if (allBooks.size == 1) setOf(allBooks.single().id) else emptySet())
    }
    val visible =
        remember(allBooks, query) {
            val q = query.trim()
            if (q.isEmpty()) allBooks
            else allBooks.filter { it.title.contains(q, true) || it.folder.contains(q, true) }
        }
    val allVisibleChosen =
        remember(visible, chosen) { visible.isNotEmpty() && visible.all { it.id in chosen } }

    InkSheet(close) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭选择作品") } }) {
                Text("导入到作品", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                "已选 ${selectedKeys.size} 项总库素材，勾选目标作品后一键复制导入",
                Modifier.padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
            if (allBooks.size > 4) {
                InkSearch(query, { query = it }, "搜索作品或分组", Modifier.fillMaxWidth().padding(bottom = 6.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = visible.isNotEmpty(),
                    onClick = {
                        chosen =
                            if (allVisibleChosen) chosen - visible.map { it.id }.toSet()
                            else chosen + visible.map { it.id }
                    },
                ) { Text(if (allVisibleChosen) "取消全选" else "全选作品") }
                Spacer(Modifier.weight(1f))
                Text("已选 ${chosen.size} 部", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (visible.isEmpty()) {
                    item {
                        Text(
                            if (query.isBlank()) "书架暂无作品" else "没有匹配的作品",
                            Modifier.padding(16.dp),
                            color = c.onSurfaceVariant,
                        )
                    }
                }
                items(visible, key = { it.id }) { target ->
                    val checked = target.id in chosen
                    val newCount = remember(target, selectedKeys, library.materials) {
                        selectedKeys.count { !target.hasGlobalEntry(it, library.materials) }
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { chosen = if (checked) chosen - target.id else chosen + target.id }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            if (checked) InkIcon.CircleCheck else InkIcon.Circle,
                            null,
                            Modifier.size(22.dp),
                            if (checked) c.tertiary else c.outline,
                        )
                        ShelfThumbnail(target)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    target.title.ifBlank { "未命名作品" },
                                    Modifier.weight(1f, false),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (target.id == library.book.id) {
                                    Text("当前作品", style = MaterialTheme.typography.labelSmall, color = c.tertiary)
                                }
                            }
                            Text(
                                if (newCount > 0) "将新增 $newCount 项" else "所选素材均已存在",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (newCount > 0) c.onSurfaceVariant else c.outline,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            InkButton(
                onClick = { confirm(chosen) },
                modifier = Modifier.fillMaxWidth(),
                enabled = chosen.isNotEmpty(),
            ) {
                Text("导入到 ${chosen.size} 部作品")
            }
        }
    }
}

@Composable
internal fun ImportFromGlobalSheet(
    book: Book,
    global: MaterialLibrary,
    close: () -> Unit,
    confirm: (Set<String>) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rangeMode by remember { mutableStateOf(false) }
    var rangeAnchor by remember { mutableStateOf<String?>(null) }

    val volumes = remember(global.knowledge) { global.knowledge.referenceVolumes() }
    val allItems =
        remember(global, volumes, book) {
            buildList {
                global.memos.forEach { m ->
                    val key = "memo:${m.id}"
                    val title = m.title.ifBlank { m.text.lineSequence().firstOrNull()?.take(36).orEmpty().ifBlank { "未命名便签" } }
                    add(
                        GlobalPickerItem(
                            key = key,
                            title = title,
                            caption = "独立便签 · ${m.text.editorCount()} 字",
                            typeIndex = 3,
                            alreadyInBook = book.hasGlobalEntry(key, global),
                            searchable = "${m.title}\n${m.text}",
                        )
                    )
                }
                global.images.forEach { img ->
                    val key = "image:${img.id}"
                    add(
                        GlobalPickerItem(
                            key = key,
                            title = img.displayTitle,
                            caption = img.description.trim().ifBlank { "图片素材" },
                            typeIndex = 2,
                            alreadyInBook = book.hasGlobalEntry(key, global),
                            searchable = "${img.displayTitle}\n${img.description}\n${img.name}",
                        )
                    )
                }
                volumes.forEach { v ->
                    val key = "reference:${v.title}"
                    add(
                        GlobalPickerItem(
                            key = key,
                            title = v.title,
                            caption = "参考小说 · ${v.chapters.size} 章",
                            typeIndex = 4,
                            alreadyInBook = book.hasGlobalEntry(key, global),
                            searchable = v.title,
                        )
                    )
                }
                global.knowledge
                    .filter { it.sourceTitle.isBlank() }
                    .forEach { n ->
                        val key = "text:${n.id}"
                        add(
                            GlobalPickerItem(
                                key = key,
                                title = n.title,
                                caption = "文字 · ${n.content.editorCount()} 字",
                                typeIndex = 1,
                                alreadyInBook = book.hasGlobalEntry(key, global),
                                searchable = "${n.title}\n${n.content}",
                            )
                        )
                    }
            }
        }
    val visible =
        remember(allItems, query, filter) {
            val q = query.trim()
            allItems.filter { item ->
                (filter == 0 || item.typeIndex == filter) &&
                    (q.isEmpty() || item.searchable.contains(q, true))
            }
        }
    val orderedIds = remember(visible) { visible.map { it.key } }
    val unimportedIds = remember(visible) { visible.filterNot { it.alreadyInBook }.map { it.key } }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            PagePaper()
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                    PaperHeader(leading = { NavIcon(InkIcon.X, "关闭从总库导入", click = close) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("从总素材库导入", style = MaterialTheme.typography.titleMedium)
                            Text("目标：《${book.title}》", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    FormRule()
                    Spacer(Modifier.height(8.dp))
                    InkSearch(query, { query = it }, "搜索总库素材", Modifier.fillMaxWidth())
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        pickerTypes.forEachIndexed { i, label ->
                            InkChoice(selected = filter == i, onClick = { filter = i }, label = { Text(label) })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = unimportedIds.isNotEmpty(),
                            onClick = {
                                val allIn = unimportedIds.all { it in selected }
                                selected = if (allIn) selected - unimportedIds.toSet() else selected + unimportedIds
                                rangeAnchor = null
                            },
                        ) {
                            val allIn = unimportedIds.isNotEmpty() && unimportedIds.all { it in selected }
                            Text(if (allIn) "取消全选" else "全选未导入")
                        }
                        InkChoice(
                            selected = rangeMode,
                            onClick = {
                                rangeMode = !rangeMode
                                rangeAnchor = null
                            },
                            label = { Text("连选") },
                        )
                        Spacer(Modifier.weight(1f))
                        Text("已选 ${selected.size} 项", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                    if (rangeMode) {
                        Text(
                            if (rangeAnchor == null) "连选模式：点击起点素材，再点击终点素材勾选区间"
                            else "已选起点，请点击终点素材",
                            Modifier.padding(bottom = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.tertiary,
                        )
                    }
                    FormRule()
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
                        if (visible.isEmpty()) {
                            item {
                                Text(
                                    if (allItems.isEmpty()) "总素材库暂无内容，请先到「总素材库」导入或新建" else "无匹配素材",
                                    Modifier.padding(24.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.onSurfaceVariant,
                                )
                            }
                        }
                        items(visible, key = { it.key }) { item ->
                            val checked = item.key in selected
                            val isAnchor = rangeMode && rangeAnchor == item.key
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        if (rangeMode) {
                                            val (next, anchor) = toggleRangeSelection(orderedIds, selected, rangeAnchor, item.key)
                                            selected = next
                                            rangeAnchor = anchor
                                        } else {
                                            selected = if (checked) selected - item.key else selected + item.key
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    if (checked) InkIcon.CircleCheck else InkIcon.Circle,
                                    null,
                                    Modifier.size(22.dp),
                                    if (isAnchor || checked) c.tertiary else c.outline,
                                )
                                Icon(
                                    when (item.typeIndex) {
                                        2 -> InkIcon.Image
                                        3 -> InkIcon.Lightbulb
                                        4 -> InkIcon.BookMarked
                                        else -> InkIcon.FileText
                                    },
                                    null,
                                    Modifier.size(20.dp),
                                    c.primary,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        item.caption +
                                            if (item.alreadyInBook) " · 已在当前作品" else "" +
                                            if (isAnchor) " · 起点" else "",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isAnchor) c.tertiary else c.onSurfaceVariant,
                                    )
                                }
                            }
                            FormRule()
                        }
                    }
                    FormRule()
                    InkButton(
                        onClick = { confirm(selected) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        enabled = selected.isNotEmpty(),
                    ) {
                        Text("导入所选 (${selected.size} 项) 到《${book.title}》")
                    }
                }
            }
        }
    }
}
