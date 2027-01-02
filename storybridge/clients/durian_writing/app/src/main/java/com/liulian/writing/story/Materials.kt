package com.liulian.writing

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private data class MaterialEntry(
    val title: String,
    val note: Knowledge? = null,
    val picture: Illustration? = null,
    val reference: ReferenceVolume? = null,
    val memoId: String? = null,
    val chapterMemo: Boolean = false,
    val caption: String = "",
) {
    val selectionKey: String
        get() =
            when {
                picture != null -> "image:${picture.id}"
                reference != null -> "reference:${reference.title}"
                note != null -> "text:${note.id}"
                chapterMemo -> "chapterMemo:$memoId"
                else -> "memo:$memoId"
            }

    val selectable: Boolean
        get() = !chapterMemo
}

private val materialTypes = listOf("全部类型", "文字", "图片", "灵感便签", "参考小说")

internal data class MaterialMemo(
    val id: String,
    val title: String,
    val text: String,
    val ink: Int,
    val chapter: String?,
    val inks: List<MemoInk>,
    val global: Boolean = false,
)

internal fun Book.findMemo(id: String, linked: Boolean): MaterialMemo? =
    if (linked) chapters.firstOrNull { it.id == id }?.let { MaterialMemo(id, it.memoTitle, it.memo, it.memoInk, it.title, it.memoInks) }
    else memos.firstOrNull { it.id == id }?.let { MaterialMemo(id, it.title, it.text, it.ink, null, it.inks) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Materials(
    vm: Notebook,
    open: (Page) -> Unit,
    pick: () -> Unit,
    back: (() -> Unit)?,
    memo: MaterialMemo?,
    selectMemo: (String?, Boolean, Boolean) -> Unit,
) {
    val book = vm.book
    val materials = vm.library.materials
    val c = MaterialTheme.colorScheme
    // 底部主入口默认打开总素材库；从对话内跳转时默认打开当前作品素材。
    var globalScope by rememberSaveable(back == null) { mutableStateOf(back == null) }
    var query by rememberSaveable(book.id, globalScope) { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var byName by rememberSaveable { mutableStateOf(false) }
    var panel by remember(book.id, globalScope) { mutableStateOf("") }
    var selected by remember(book.id, globalScope) { mutableStateOf<MaterialEntry?>(null) }

    var selecting by remember(book.id, globalScope) { mutableStateOf(false) }
    var pickedKeys by remember(book.id, globalScope) { mutableStateOf<Set<String>>(emptySet()) }
    var rangeMode by remember(book.id, globalScope) { mutableStateOf(false) }
    var rangeAnchor by remember(book.id, globalScope) { mutableStateOf<String?>(null) }
    var batchScan by remember { mutableStateOf<FolderScanResult?>(null) }
    var batchInitialMode by remember { mutableStateOf(BatchDocMode.Auto) }
    var confirmBulkDelete by remember { mutableStateOf(false) }

    fun showMemo(id: String, chapter: Boolean, isGlobal: Boolean = false) {
        panel = ""
        selectMemo(id, chapter, isGlobal)
    }

    if (memo != null) {
        if (memo.global) {
            fun updateGlobal(title: String? = null, text: String? = null, ink: Int? = null, inks: List<MemoInk>? = null) {
                val next = vm.library.materials.updateMemo(memo.id, title, text, ink, inks)
                vm.save(vm.library.copy(materials = next))
            }
            val closeMemo = { selectMemo(null, false, false) }
            MemoPage(
                memo.id,
                memo.title,
                memo.text,
                null,
                { updateGlobal(title = it) },
                { text, inks -> updateGlobal(text = text, inks = inks) },
                closeMemo,
                inkIndex = memo.ink,
                inks = memo.inks,
                setInk = { updateGlobal(ink = it) },
                remove = {
                    val next = vm.library.materials.copy(memos = vm.library.materials.memos.filterNot { it.id == memo.id })
                    vm.save(vm.library.copy(materials = next), now = true)
                    closeMemo()
                },
            )
        } else {
            val linked = memo.chapter != null
            fun update(title: String? = null, text: String? = null, ink: Int? = null, inks: List<MemoInk>? = null) {
                if (vm.book.id == book.id) vm.edit(vm.book.updateMemo(memo.id, linked, title, text, ink, inks))
            }
            val closeMemo = { selectMemo(null, false, false) }
            MemoPage(
                memo.id,
                memo.title,
                memo.text,
                memo.chapter,
                { update(title = it) },
                { text, inks -> update(text = text, inks = inks) },
                closeMemo,
                inkIndex = memo.ink,
                inks = memo.inks,
                setInk = { update(ink = it) },
                remove = {
                    if (linked) update("", "", DEFAULT_MEMO_INK)
                    else if (vm.book.id == book.id) vm.edit(vm.book.copy(memos = vm.book.memos.filterNot { it.id == memo.id }))
                    closeMemo()
                },
            )
        }
        return
    }

    val close = { panel = "" }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var importing by remember { mutableStateOf(false) }
    var rememberedFolder by remember(panel) { mutableStateOf(MaterialFolderPrefs.load(context)) }

    fun scanFolder(treeUri: Uri, initialMode: BatchDocMode = BatchDocMode.Auto) {
        scope.launch {
            importing = true
            try {
                val result = scanMaterialFolder(context.contentResolver, treeUri)
                MaterialFolderPrefs.remember(context, treeUri, result.folderName)
                rememberedFolder = RememberedFolder(treeUri, result.folderName)
                if (result.files.isEmpty()) {
                    vm.notify(
                        if (result.skippedUnsupported > 0) "文件夹内暂无支持的素材文件（跳过 ${result.skippedUnsupported} 项）"
                        else "所选文件夹为空"
                    )
                } else {
                    batchInitialMode = initialMode
                    batchScan = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                MaterialFolderPrefs.clear(context)
                rememberedFolder = null
                vm.notify("无法读取该文件夹，请重新选择")
            } finally {
                importing = false
            }
        }
    }

    val photoPicker =
        rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                scope.launch {
                    importing = true
                    try {
                        val loaded =
                            withContext(Dispatchers.IO) {
                                uris.mapNotNull { uri ->
                                    runCatching {
                                        val name = context.contentResolver.documentName(uri) ?: "图片素材"
                                        val encoded = loadCover(context, uri)
                                        if (encoded.isBlank()) null else Illustration(name, encoded)
                                    }.getOrNull()
                                }
                            }
                        if (loaded.isEmpty()) {
                            vm.notify("无法读取图片")
                        } else {
                            val (nextLib, report) =
                                applyBatchPayloadsToLibrary(
                                    library = vm.library,
                                    payloads = emptyList(),
                                    images = loaded,
                                    saveToGlobal = globalScope,
                                    targetBookId = if (globalScope) null else book.id,
                                )
                            vm.save(nextLib, now = true)
                            filter = 0
                            query = ""
                            val failed = uris.size - loaded.size
                            vm.notify(report.copy(failed = failed).summaryText())
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        vm.notify("无法读取图片，请换较小的图片重试")
                    } finally {
                        importing = false
                    }
                }
            }
        }

    val multiDocPicker =
        rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                scope.launch {
                    importing = true
                    try {
                        val result = inspectPickedUris(context.contentResolver, uris)
                        if (result.files.isEmpty()) {
                            vm.notify("所选文件格式暂不支持，请选择 TXT、MD、DOCX、EPUB、JSON 或图片")
                        } else {
                            batchScan = result
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        vm.notify("无法读取所选文件")
                    } finally {
                        importing = false
                    }
                }
            }
        }

    val folderPicker =
        rememberLauncherForActivityResult(OpenDocumentTree()) { treeUri ->
            if (treeUri != null) scanFolder(treeUri, batchInitialMode)
        }

    fun launchFolderPicker(mode: BatchDocMode = BatchDocMode.Auto) {
        batchInitialMode = mode
        close()
        try {
            folderPicker.launch(null)
        } catch (_: ActivityNotFoundException) {
            vm.notify("未找到系统文件管理器")
        }
    }

    fun launchMultiDocPicker(mode: BatchDocMode = BatchDocMode.Auto) {
        batchInitialMode = mode
        close()
        try {
            multiDocPicker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            vm.notify("未找到系统文件管理器")
        }
    }

    fun launchPhotoPicker() {
        close()
        try {
            photoPicker.launch(arrayOf("image/*"))
        } catch (_: ActivityNotFoundException) {
            vm.notify("未找到系统文件管理器")
        }
    }

    fun exitSelection() {
        selecting = false
        pickedKeys = emptySet()
        rangeMode = false
        rangeAnchor = null
    }

    val bookKnowledge = remember(book.story.knowledge, book.current, book.chapters) { book.visibleKnowledge() }
    val activeKnowledge = if (globalScope) materials.knowledge else bookKnowledge
    val volumes = remember(activeKnowledge) { activeKnowledge.referenceVolumes() }
    val activeImages = if (globalScope) materials.images else book.images
    val activeMemos = if (globalScope) materials.memos else book.memos
    val globalCount = remember(materials) { materials.entryCount() }
    val uncollectedCount = remember(vm.library) { if (globalScope) vm.library.uncollectedBookMaterialCount() else 0 }

    val entries =
        remember(globalScope, activeKnowledge, volumes, activeImages, activeMemos, book.chapters, query, filter, byName) {
            val q = query.trim()
            val values = buildList {
                if (filter == 0 || filter == 3) {
                    if (!globalScope) {
                        book.chapters.forEach { ch ->
                            if (
                                (ch.memo.isNotBlank() || ch.memoTitle.isNotBlank()) &&
                                    listOf(ch.title, ch.memoTitle, ch.memo).any { it.contains(q, true) }
                            ) {
                                add(
                                    MaterialEntry(
                                        ch.memoTitle.ifBlank { ch.title },
                                        memoId = ch.id,
                                        chapterMemo = true,
                                        caption = "${ch.title} · ${ch.memo.editorCount()} 字",
                                    )
                                )
                            }
                        }
                    }
                    activeMemos.forEach { note ->
                        if (note.title.contains(q, true) || note.text.contains(q, true)) {
                            add(
                                MaterialEntry(
                                    note.title.ifBlank {
                                        note.text.lineSequence().firstOrNull()?.take(36).orEmpty().ifBlank { "未命名便签" }
                                    },
                                    memoId = note.id,
                                    caption = "独立便签 · ${note.text.editorCount()} 字",
                                )
                            )
                        }
                    }
                }
                if (filter == 0 || filter == 2) {
                    activeImages
                        .filter { it.matchesMaterial(q) }
                        .forEach {
                            add(
                                MaterialEntry(
                                    it.displayTitle,
                                    picture = it,
                                    caption = it.description.trim().ifBlank { "图片 · 本地预览" },
                                )
                            )
                        }
                }
                if (filter == 0 || filter == 4) {
                    volumes
                        .filter { it.matches(q) }
                        .forEach {
                            add(MaterialEntry(it.title, reference = it, caption = "参考小说 · ${it.chapters.size} 章"))
                        }
                }
                if (filter == 0 || filter == 1) {
                    activeKnowledge
                        .filter { it.sourceTitle.isBlank() && it.matchesMaterial(q) }
                        .forEach { add(MaterialEntry(it.title, note = it)) }
                }
            }
            if (byName) values.sortedBy { it.title.lowercase() } else values
        }

    val selectableIds = remember(entries) { entries.filter { it.selectable }.map { it.selectionKey } }
    val allSelected =
        remember(selectableIds, pickedKeys) { selectableIds.isNotEmpty() && selectableIds.all { it in pickedKeys } }

    fun collectAll() {
        val (next, result) = vm.library.collectAllBookMaterials()
        if (result.added > 0) {
            vm.save(next, now = true)
            vm.notify("已归集 ${result.added} 项素材到总库" + if (result.skipped > 0) "（跳过重复 ${result.skipped} 项）" else "")
        } else {
            vm.notify("各作品素材均已在总库中")
        }
    }

    Box(Modifier.fillMaxSize()) {
        InkMargin()
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize().align(Alignment.TopCenter).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) IconButton(onClick = back) { Icon(InkIcon.ArrowLeft, "返回") }
                Text("素材库", style = MaterialTheme.typography.headlineMedium)
                if (!globalScope) {
                    Row(
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .clickable(enabled = !vm.busy && !importing) { panel = "books" },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(
                            book.title,
                            Modifier.weight(1f, false).padding(horizontal = 6.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Icon(InkIcon.ChevronDown, "切换作品", Modifier.size(18.dp))
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InkChoice(
                    selected = globalScope,
                    onClick = {
                        globalScope = true
                        exitSelection()
                    },
                    label = { Text("总素材库") },
                    modifier = Modifier.weight(1f),
                )
                InkChoice(
                    selected = !globalScope,
                    onClick = {
                        globalScope = false
                        exitSelection()
                    },
                    label = { Text("作品素材") },
                    modifier = Modifier.weight(1f),
                )
            }
            if (importing) InkProgress(Modifier.fillMaxWidth())
            LazyColumn(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(top = 10.dp, bottom = 96.dp),
            ) {
                item {
                    if (globalScope) {
                        if (uncollectedCount > 0 && !selecting) {
                            PaperPanel(Modifier.fillMaxWidth(), 16) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(InkIcon.Copy, null, tint = c.tertiary, modifier = Modifier.size(20.dp))
                                    Text(
                                        "已有作品中有 $uncollectedCount 项素材未收录",
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    TextButton(onClick = ::collectAll) { Text("一键归集") }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    } else {
                        PaperPanel(Modifier.fillMaxWidth(), 16) {
                            Row(
                                Modifier.fillMaxWidth().clickable { showMemo(book.chapter.id, true) }.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(InkIcon.Lightbulb, null, tint = c.tertiary)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("灵感便签", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        book.chapter.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = c.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(InkIcon.SquarePen, null, Modifier.size(20.dp), tint = c.primary)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        PaperPanel(Modifier.fillMaxWidth(), 16) {
                            ActionLine(
                                InkIcon.LibraryBig,
                                "从总素材库导入",
                                if (globalCount > 0) "总库共 $globalCount 项 · 多选一键导入" else "总库暂无素材，可先导入或新建",
                            ) { panel = "fromGlobal" }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    InkSearch(query, { query = it }, "搜索素材", Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { panel = "filter" }) {
                            Text(materialTypes[filter])
                            Icon(InkIcon.ChevronDown, null, Modifier.size(18.dp))
                        }
                        Text(
                            "${entries.size} 项",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.onSurfaceVariant,
                        )
                        TextButton(onClick = { byName = !byName }) {
                            Text(if (byName) "名称" else "默认")
                            Icon(InkIcon.ArrowDownWideNarrow, "切换排序", Modifier.size(18.dp))
                        }
                        if (selectableIds.isNotEmpty()) {
                            TextButton(onClick = { if (selecting) exitSelection() else selecting = true }) {
                                Text(if (selecting) "完成" else "多选")
                            }
                        }
                    }
                    if (selecting) {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    pickedKeys =
                                        if (allSelected) pickedKeys - selectableIds.toSet()
                                        else pickedKeys + selectableIds
                                    rangeAnchor = null
                                }
                            ) { Text(if (allSelected) "取消全选" else "全选") }
                            InkChoice(
                                selected = rangeMode,
                                onClick = {
                                    rangeMode = !rangeMode
                                    rangeAnchor = null
                                },
                                label = { Text("连选") },
                            )
                            Spacer(Modifier.weight(1f))
                            Text("已选 ${pickedKeys.size} 项", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                        if (rangeMode) {
                            Text(
                                if (rangeAnchor == null) "连选模式：点击起点素材，再点击终点素材勾选区间"
                                else "已选起点，请点击终点素材",
                                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.tertiary,
                            )
                        }
                    }
                    FormRule()
                }
                if (entries.isEmpty()) {
                    item {
                        Text(
                            when {
                                query.isNotBlank() || filter != 0 -> "无匹配素材"
                                globalScope -> "总素材库暂无素材，点下方添加或从作品归集"
                                else -> "暂无素材"
                            },
                            Modifier.padding(horizontal = 20.dp, vertical = 32.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                    }
                }
                items(entries, key = { it.selectionKey }) { entry ->
                    val key = entry.selectionKey
                    val checked = key in pickedKeys
                    val isAnchor = selecting && rangeMode && rangeAnchor == key
                    Row(
                        Modifier.fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (selecting) {
                                        if (!entry.selectable) {
                                            vm.notify("章节灵感便签跟随章节保存，暂不支持批量操作")
                                        } else if (rangeMode) {
                                            val (next, anchor) = toggleRangeSelection(selectableIds, pickedKeys, rangeAnchor, key)
                                            pickedKeys = next
                                            rangeAnchor = anchor
                                        } else {
                                            pickedKeys = if (checked) pickedKeys - key else pickedKeys + key
                                        }
                                    } else if (entry.memoId != null) {
                                        showMemo(entry.memoId, entry.chapterMemo, isGlobal = globalScope && !entry.chapterMemo)
                                    } else {
                                        selected = entry
                                        panel = "detail"
                                    }
                                },
                                onLongClick = {
                                    if (entry.selectable) {
                                        selecting = true
                                        pickedKeys = pickedKeys + key
                                    }
                                },
                            )
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (selecting) {
                            Icon(
                                if (checked) InkIcon.CircleCheck else InkIcon.Circle,
                                null,
                                Modifier.size(22.dp),
                                when {
                                    !entry.selectable -> c.outline.copy(alpha = 0.4f)
                                    isAnchor || checked -> c.tertiary
                                    else -> c.outline
                                },
                            )
                        }
                        if (entry.picture != null) {
                            CoverImage(
                                entry.picture.image,
                                Modifier.size(72.dp).clip(MaterialTheme.shapes.small),
                            )
                        } else {
                            Icon(
                                when {
                                    entry.memoId != null -> InkIcon.Lightbulb
                                    entry.reference != null -> InkIcon.BookMarked
                                    else -> InkIcon.FileText
                                },
                                null,
                                Modifier.size(44.dp)
                                    .background(c.surfaceContainer, MaterialTheme.shapes.small)
                                    .padding(9.dp),
                                c.primary,
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                entry.title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val baseCaption = entry.note?.let { "文字 · ${it.content.editorCount()} 字" } ?: entry.caption
                            Text(
                                if (isAnchor) "$baseCaption · 起点" else baseCaption,
                                maxLines = if (entry.picture != null) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isAnchor) c.tertiary else c.onSurfaceVariant,
                                style = if (entry.picture != null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (!selecting) Icon(InkIcon.ChevronRight, null, tint = c.outline)
                    }
                }
            }
        }
        if (selecting) {
            Surface(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                shape = NoteShape,
                tonalElevation = 4.dp,
                shadowElevation = 4.dp,
                color = c.surface,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        enabled = pickedKeys.isNotEmpty(),
                        onClick = { confirmBulkDelete = true },
                    ) { Text("删除", color = if (pickedKeys.isNotEmpty()) c.error else c.outline) }
                    Spacer(Modifier.weight(1f))
                    InkButton(
                        enabled = pickedKeys.isNotEmpty(),
                        onClick = {
                            if (globalScope) {
                                panel = "distribute"
                            } else {
                                val (nextGlobal, result) = vm.library.materials.collectFromBook(book, pickedKeys)
                                if (result.added > 0) {
                                    vm.save(vm.library.copy(materials = nextGlobal), now = true)
                                    vm.notify(
                                        "已收录 ${result.added} 项到总库" +
                                            if (result.skipped > 0) "（跳过重复 ${result.skipped} 项）" else ""
                                    )
                                } else {
                                    vm.notify("所选素材均已在总库中")
                                }
                                exitSelection()
                            }
                        },
                    ) {
                        Text(
                            if (globalScope) "导入到作品 (${pickedKeys.size})"
                            else "收录到总库 (${pickedKeys.size})"
                        )
                    }
                }
            }
        } else {
            CreateFab("添加素材", Modifier.align(Alignment.BottomCenter).padding(20.dp)) { panel = "add" }
        }
    }

    when (panel) {
        "filter" ->
            PaperSheet("素材类型", close) {
                materialTypes.forEachIndexed { i, v ->
                    ActionLine(if (filter == i) InkIcon.CircleCheck else InkIcon.Circle, v) {
                        filter = i
                        close()
                    }
                }
            }
        "books" ->
            ChatBookSheet(vm.library, close) { id ->
                val next = vm.library.selectChatBook(id, vm.busy || importing)
                if (next !== vm.library) vm.save(next, now = true)
                close()
            }
        "setting" ->
            BookDetail("作品设定", book, close) {
                Outline(book, 0, vm::edit) {
                    close()
                    vm.ask(it)
                    open(Page.Chat)
                }
            }
        "knowledge" -> BookDetail("知识库", book, close) { KnowledgeList(book, StoryView(book), vm::edit, vm.library.font) }
        "add" ->
            if (globalScope) {
                PaperSheet("添加到总素材库", close) {
                    rememberedFolder?.let { folder ->
                        ActionLine(
                            InkIcon.FolderOpen,
                            "上次文件夹：${folder.label}",
                            "跳过系统文件管理器，直接多选导入",
                        ) {
                            close()
                            scanFolder(folder.uri, BatchDocMode.Auto)
                        }
                    }
                    ToolGrid(columns = 3) {
                        tile(InkIcon.FolderOpen, "选择文件夹", "多选或一键导入") { launchFolderPicker(BatchDocMode.Auto) }
                        tile(InkIcon.FileInput, "多选文件导入", "TXT/Word/EPUB/MD") { launchMultiDocPicker(BatchDocMode.Auto) }
                        tile(InkIcon.ImagePlus, "批量导入图片", "可连续多选") { launchPhotoPicker() }
                        tile(InkIcon.SquarePen, "新建文字素材", "写法/情节模板") { panel = "new" }
                        tile(InkIcon.Lightbulb, "独立便签", "灵感与笔记") {
                            val note = LooseMemo()
                            val next = vm.library.materials.copy(memos = listOf(note) + vm.library.materials.memos)
                            vm.save(vm.library.copy(materials = next), now = true)
                            filter = 0
                            query = ""
                            showMemo(note.id, false, isGlobal = true)
                        }
                        tile(InkIcon.Copy, "从作品归集", "汇入已有素材") {
                            close()
                            collectAll()
                        }
                    }
                }
            } else {
                PaperSheet("添加到《${book.title}》", close) {
                    rememberedFolder?.let { folder ->
                        ActionLine(
                            InkIcon.FolderOpen,
                            "上次文件夹：${folder.label}",
                            "直接多选导入",
                        ) {
                            close()
                            scanFolder(folder.uri, BatchDocMode.Auto)
                        }
                    }
                    ToolGrid(columns = 3) {
                        tile(InkIcon.Lightbulb, "独立便签", "不发给模型") {
                            val note = LooseMemo()
                            vm.edit(book.copy(memos = listOf(note) + book.memos))
                            filter = 0
                            query = ""
                            showMemo(note.id, false)
                        }
                        tile(InkIcon.SquarePen, "新建文字素材", "本章起可供 AI 检索") {
                            panel = "new"
                        }
                        tile(InkIcon.FolderOpen, "知识库") { panel = "knowledge" }
                        tile(InkIcon.NotebookText, "作品设定") { panel = "setting" }
                        tile(InkIcon.Image, "导入图片", "仅存预览，不发给模型") {
                            if (!importing) launchPhotoPicker()
                        }
                        tile(InkIcon.FileInput, "导入参考小说", "选「只加入知识库」") {
                            launchMultiDocPicker(BatchDocMode.Reference)
                        }
                        tile(InkIcon.LibraryBig, "从总素材库导入", "多选复用总库素材") {
                            panel = "fromGlobal"
                        }
                        tile(InkIcon.FolderOpen, "选择文件夹", "多选或一键导入") {
                            launchFolderPicker(BatchDocMode.Auto)
                        }
                        tile(InkIcon.FilePlus2, "多选文件导入", "连续多选一键导入") {
                            launchMultiDocPicker(BatchDocMode.Auto)
                        }
                    }
                }
            }
        "new" ->
            PaperSheet("新建文字素材", close) {
                var title by remember { mutableStateOf("") }
                var text by remember { mutableStateOf("") }
                PaperField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("素材标题") }, singleLine = true)
                PaperField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("素材内容") }, minLines = 5, maxLines = 10)
                InkButton(
                    {
                        if (globalScope) {
                            val next = vm.library.materials.updateMaterial(Knowledge(title.trim(), text, chapterId = null))
                            vm.save(vm.library.copy(materials = next), now = true)
                        } else {
                            vm.edit(book.updateMaterial(Knowledge(title.trim(), text, book.chapter.id)))
                        }
                        close()
                        filter = 0
                        query = ""
                    },
                    Modifier.fillMaxWidth(),
                    enabled = title.isNotBlank() && text.isNotBlank(),
                ) { Text("保存素材") }
            }
        "detail" ->
            selected?.let { item ->
                if (globalScope) {
                    val readerBook = remember(materials) { materials.toReaderBook() }
                    MaterialReader(
                        readerBook,
                        vm.library.font,
                        { updated -> vm.save(vm.library.copy(materials = updated.toMaterialLibrary()), now = true) },
                        close,
                        imageId = item.picture?.id,
                        noteId = item.note?.id,
                        reference = volumes.firstOrNull { it.title == item.reference?.title },
                        initialSearch = query.trim(),
                        globalMode = true,
                    )
                } else {
                    MaterialReader(
                        book,
                        vm.library.font,
                        vm::edit,
                        close,
                        imageId = item.picture?.id,
                        noteId = item.note?.id,
                        reference = volumes.firstOrNull { it.title == item.reference?.title },
                        initialSearch = query.trim(),
                        onCover = { vm.notify("已设为本书封面") },
                    )
                }
            }
        "distribute" ->
            TargetBooksSheet(vm.library, pickedKeys, close) { targetIds ->
                val (nextLib, result) = vm.library.distributeGlobalMaterials(pickedKeys, targetIds)
                vm.save(nextLib, now = true)
                vm.notify(
                    "已向 ${result.bookCount} 部作品导入 ${result.addedTotal} 项" +
                        if (result.skippedTotal > 0) "（跳过重复 ${result.skippedTotal} 项）" else ""
                )
                close()
                exitSelection()
            }
        "fromGlobal" ->
            ImportFromGlobalSheet(book, materials, close) { keys ->
                val (nextBook, result) = book.importFromGlobal(materials, keys)
                if (result.added > 0) {
                    vm.edit(nextBook)
                    vm.save(now = true)
                    vm.notify(
                        "已导入 ${result.added} 项到《${book.title}》" +
                            if (result.skipped > 0) "（跳过重复 ${result.skipped} 项）" else ""
                    )
                } else {
                    vm.notify("所选素材均已在《${book.title}》中")
                }
                close()
            }
    }

    batchScan?.let { scan ->
        BatchImportDialog(
            scan = scan,
            fromGlobal = globalScope,
            bookTitle = book.title,
            initialMode = batchInitialMode,
            onDismiss = { batchScan = null },
        ) { files, mode, saveToGlobal, saveToBook, onProgress ->
            val (payloads, images, failInfo) = importScannedMaterials(context, files, mode, onProgress)
            val (nextLib, baseReport) =
                applyBatchPayloadsToLibrary(
                    library = vm.library,
                    payloads = payloads,
                    images = images,
                    saveToGlobal = saveToGlobal,
                    targetBookId = if (saveToBook) book.id else null,
                )
            val report = baseReport.copy(failed = failInfo.first, firstError = failInfo.second)
            if (report.textCount + report.referenceCount + report.imageCount > 0) {
                vm.save(nextLib, now = true)
                filter = 0
                query = ""
            }
            vm.notify(report.summaryText())
            report
        }
    }

    if (confirmBulkDelete) {
        Confirm(
            if (globalScope) "删除所选 ${pickedKeys.size} 项全局素材？" else "删除所选 ${pickedKeys.size} 项素材？",
            if (globalScope) "不影响已导入各作品中的副本。" else "不影响总素材库及正文。",
            { confirmBulkDelete = false },
        ) {
            if (globalScope) {
                val next = vm.library.materials.removeKeys(pickedKeys)
                vm.save(vm.library.copy(materials = next), now = true)
            } else {
                vm.edit(book.removeMaterialKeys(pickedKeys))
                vm.save(now = true)
            }
            confirmBulkDelete = false
            exitSelection()
        }
    }
}
