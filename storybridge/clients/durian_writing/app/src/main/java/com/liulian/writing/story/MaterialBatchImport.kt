package com.liulian.writing

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class MaterialFileKind { Document, Image, Unsupported }

internal enum class BatchDocMode(val label: String, val hint: String) {
    Auto("智能识别", "多章存为参考小说，单篇存为文字素材"),
    Reference("参考小说", "全部按参考小说归档"),
    TextNote("文字素材", "全部作为单条文字素材"),
}

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
private val DOC_EXTENSIONS = setOf("txt", "md", "markdown", "docx", "epub", "json")

internal fun classifyMaterialFile(name: String, mimeType: String = ""): MaterialFileKind {
    val ext = name.substringAfterLast('.', "").lowercase()
    if (ext == "doc" || mimeType.equals("application/msword", ignoreCase = true)) {
        return MaterialFileKind.Unsupported
    }
    if (ext in IMAGE_EXTENSIONS || mimeType.startsWith("image/", ignoreCase = true)) {
        return MaterialFileKind.Image
    }
    if (
        ext in DOC_EXTENSIONS ||
            mimeType.startsWith("text/", ignoreCase = true) ||
            mimeType.equals("application/epub+zip", ignoreCase = true) ||
            mimeType.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ignoreCase = true)
    ) {
        return MaterialFileKind.Document
    }
    return MaterialFileKind.Unsupported
}

internal sealed class BatchMaterialPayload {
    data class TextEntry(val title: String, val content: String) : BatchMaterialPayload()

    data class ReferenceBook(val book: Book) : BatchMaterialPayload()
}

internal fun bookToBatchMaterial(source: Book, mode: BatchDocMode): BatchMaterialPayload {
    val nonBlank = source.chapters.filter { it.body.isNotBlank() }
    return when (mode) {
        BatchDocMode.Reference -> BatchMaterialPayload.ReferenceBook(source)
        BatchDocMode.TextNote -> {
            val combined =
                when {
                    nonBlank.isEmpty() -> ""
                    nonBlank.size == 1 -> nonBlank.single().body
                    else ->
                        nonBlank.joinToString("\n\n") { ch ->
                            if (ch.title.isBlank()) ch.body else "${ch.title}\n\n${ch.body}"
                        }
                }
            BatchMaterialPayload.TextEntry(source.title, combined)
        }
        BatchDocMode.Auto -> {
            if (nonBlank.size <= 1) {
                BatchMaterialPayload.TextEntry(source.title, nonBlank.firstOrNull()?.body.orEmpty())
            } else {
                BatchMaterialPayload.ReferenceBook(source)
            }
        }
    }
}

/** 连续多选区间计算：首次点击设为起点，再次点击勾选区间内全部条目并清空起点。 */
internal fun toggleRangeSelection(
    orderedIds: List<String>,
    currentSelected: Set<String>,
    anchorId: String?,
    clickedId: String,
): Pair<Set<String>, String?> {
    if (anchorId == null) {
        return (currentSelected + clickedId) to clickedId
    }
    val a = orderedIds.indexOf(anchorId)
    val b = orderedIds.indexOf(clickedId)
    if (a < 0 || b < 0) {
        return (currentSelected + clickedId) to clickedId
    }
    val start = minOf(a, b)
    val end = maxOf(a, b)
    return (currentSelected + orderedIds.subList(start, end + 1)) to null
}

internal data class BatchImportReport(
    val textCount: Int = 0,
    val referenceCount: Int = 0,
    val imageCount: Int = 0,
    val skippedDuplicate: Int = 0,
    val failed: Int = 0,
    val firstError: String = "",
) {
    fun summaryText(): String {
        val parts = buildList {
            if (textCount > 0) add("$textCount 条文字")
            if (referenceCount > 0) add("$referenceCount 本参考小说")
            if (imageCount > 0) add("$imageCount 张图片")
        }
        val main = if (parts.isEmpty()) "未新增素材" else "已导入 ${parts.joinToString("、")}"
        val extras = buildList {
            if (skippedDuplicate > 0) add("跳过重复 $skippedDuplicate 项")
            if (failed > 0) add("失败 $failed 项")
        }
        return if (extras.isEmpty()) main else "$main（${extras.joinToString("，")}）"
    }
}

internal fun applyBatchPayloadsToLibrary(
    library: Library,
    payloads: List<BatchMaterialPayload>,
    images: List<Illustration>,
    saveToGlobal: Boolean,
    targetBookId: String?,
): Pair<Library, BatchImportReport> {
    var nextGlobal = library.materials
    var nextBooks = library.books
    var textCount = 0
    var referenceCount = 0
    var imageCount = 0
    var skipped = 0

    fun addToBook(bookId: String, updater: (Book) -> Pair<Book, Boolean>): Boolean {
        var added = false
        nextBooks =
            nextBooks.map { b ->
                if (b.id != bookId) b
                else {
                    val (updated, ok) = updater(b)
                    added = ok
                    updated
                }
            }
        return added
    }

    for (payload in payloads) {
        when (payload) {
            is BatchMaterialPayload.TextEntry -> {
                if (payload.content.isBlank()) {
                    skipped++
                    continue
                }
                var addedGlobal = false
                var addedBook = false
                if (saveToGlobal) {
                    val (g, ok) = nextGlobal.addTextMaterialIfAbsent(payload.title, payload.content)
                    nextGlobal = g
                    addedGlobal = ok
                }
                if (targetBookId != null) {
                    val globalRefId =
                        if (saveToGlobal) {
                            nextGlobal.knowledge.firstOrNull {
                                it.sourceTitle.isBlank() && it.title == payload.title.trim() && it.content == payload.content
                            }?.id.orEmpty()
                        } else ""
                    addedBook =
                        addToBook(targetBookId) { b ->
                            val cleanTitle = payload.title.trim().ifBlank { "未命名素材" }
                            val exists =
                                b.story.knowledge.any {
                                    it.sourceTitle.isBlank() &&
                                        ((globalRefId.isNotBlank() && it.originId == globalRefId) ||
                                            (it.title == cleanTitle && it.content == payload.content))
                                }
                            if (exists) b to false
                            else {
                                val entry =
                                    Knowledge(
                                        title = cleanTitle,
                                        content = payload.content,
                                        chapterId = null,
                                        originId = globalRefId,
                                    )
                                b.updateMaterial(entry) to true
                            }
                        }
                }
                if (addedGlobal || addedBook) textCount++ else skipped++
            }
            is BatchMaterialPayload.ReferenceBook -> {
                val src = payload.book
                if (src.chapters.none { it.body.isNotBlank() }) {
                    skipped++
                    continue
                }
                var addedGlobal = false
                var addedBook = false
                if (saveToGlobal) {
                    val (g, ok) = nextGlobal.addReferenceIfAbsent(src)
                    nextGlobal = g
                    addedGlobal = ok
                }
                if (targetBookId != null) {
                    addedBook =
                        addToBook(targetBookId) { b ->
                            if (b.story.knowledge.any { it.sourceTitle == src.title }) b to false
                            else b.addReference(src) to true
                        }
                }
                if (addedGlobal || addedBook) referenceCount++ else skipped++
            }
        }
    }

    for (img in images) {
        if (img.image.isBlank()) {
            skipped++
            continue
        }
        var addedGlobal = false
        var addedBook = false
        if (saveToGlobal) {
            val (g, ok) = nextGlobal.addImageIfAbsent(img)
            nextGlobal = g
            addedGlobal = ok
        }
        if (targetBookId != null) {
            val globalRefId =
                if (saveToGlobal) {
                    nextGlobal.images.firstOrNull {
                        it.image == img.image && it.displayTitle == img.displayTitle
                    }?.id.orEmpty()
                } else ""
            addedBook =
                addToBook(targetBookId) { b ->
                    val exists =
                        b.images.any {
                            (globalRefId.isNotBlank() && it.originId == globalRefId) ||
                                (it.image == img.image && it.displayTitle == img.displayTitle)
                        }
                    if (exists) b to false
                    else b.copy(images = listOf(img.copy(id = uid(), originId = globalRefId)) + b.images) to true
                }
        }
        if (addedGlobal || addedBook) imageCount++ else skipped++
    }

    val updated = library.copy(books = nextBooks, materials = nextGlobal)
    return updated to
        BatchImportReport(
            textCount = textCount,
            referenceCount = referenceCount,
            imageCount = imageCount,
            skippedDuplicate = skipped,
        )
}

internal data class ScannedMaterialFile(
    val uri: Uri,
    val name: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isImage: Boolean,
)

internal data class FolderScanResult(
    val folderName: String,
    val files: List<ScannedMaterialFile>,
    val skippedUnsupported: Int,
    val truncated: Boolean,
)

internal data class RememberedFolder(val uri: Uri, val label: String)

internal object MaterialFolderPrefs {
    private const val PREFS = "material-import-folder"
    private const val KEY_URI = "uri"
    private const val KEY_LABEL = "label"

    fun remember(context: Context, treeUri: Uri, label: String) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URI, treeUri.toString())
            .putString(KEY_LABEL, label.ifBlank { "素材文件夹" }.take(80))
            .apply()
    }

    fun load(context: Context): RememberedFolder? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_URI, null)?.takeIf { it.isNotBlank() } ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val hasPerm =
            runCatching {
                context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            }.getOrDefault(false)
        if (!hasPerm) return null
        val label = prefs.getString(KEY_LABEL, null)?.takeIf { it.isNotBlank() } ?: "上次文件夹"
        return RememberedFolder(uri, label)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

private fun formatFileSize(bytes: Long): String =
    when {
        bytes <= 0L -> ""
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }

internal suspend fun scanMaterialFolder(
    resolver: ContentResolver,
    treeUri: Uri,
    maxFiles: Int = 200,
    maxDepth: Int = 4,
): FolderScanResult =
    withContext(Dispatchers.IO) {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val folderName =
            runCatching {
                resolver.query(rootDocUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "所选文件夹"

        val collected = mutableListOf<ScannedMaterialFile>()
        var skipped = 0
        var truncated = false
        val columns =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
            )

        suspend fun walk(parentDocId: String, prefix: String, depth: Int) {
            if (depth > maxDepth || truncated) return
            currentCoroutineContext().ensureActive()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val subDirs = mutableListOf<Pair<String, String>>()
            runCatching {
                resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(Document.COLUMN_SIZE)
                    while (cursor.moveToNext()) {
                        currentCoroutineContext().ensureActive()
                        if (idIdx < 0) continue
                        val docId = cursor.getString(idIdx) ?: continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        if (name.isBlank() || name.startsWith('.')) continue
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                        if (mime == Document.MIME_TYPE_DIR) {
                            subDirs += docId to rel
                        } else {
                            when (classifyMaterialFile(name, mime)) {
                                MaterialFileKind.Unsupported -> skipped++
                                MaterialFileKind.Image -> {
                                    if (collected.size >= maxFiles) {
                                        truncated = true
                                        return@use
                                    }
                                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                    collected += ScannedMaterialFile(docUri, name, rel, mime, size, isImage = true)
                                }
                                MaterialFileKind.Document -> {
                                    if (collected.size >= maxFiles) {
                                        truncated = true
                                        return@use
                                    }
                                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                    collected += ScannedMaterialFile(docUri, name, rel, mime, size, isImage = false)
                                }
                            }
                        }
                    }
                }
            }
            for ((dirId, dirRel) in subDirs) {
                if (truncated) break
                walk(dirId, dirRel, depth + 1)
            }
        }

        walk(treeDocId, "", 0)
        val sorted = collected.sortedWith(compareBy({ it.relativePath.lowercase() }, { it.name.lowercase() }))
        FolderScanResult(folderName, sorted, skipped, truncated)
    }

internal suspend fun inspectPickedUris(
    resolver: ContentResolver,
    uris: List<Uri>,
): FolderScanResult =
    withContext(Dispatchers.IO) {
        val files = mutableListOf<ScannedMaterialFile>()
        var skipped = 0
        for (uri in uris) {
            currentCoroutineContext().ensureActive()
            var name = ""
            var size = 0L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx).orEmpty()
                        if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
                    }
                }
            }
            if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "导入文件" } ?: "导入文件"
            val mime = runCatching { resolver.getType(uri).orEmpty() }.getOrDefault("")
            when (classifyMaterialFile(name, mime)) {
                MaterialFileKind.Unsupported -> skipped++
                MaterialFileKind.Image -> files += ScannedMaterialFile(uri, name, name, mime, size, isImage = true)
                MaterialFileKind.Document -> files += ScannedMaterialFile(uri, name, name, mime, size, isImage = false)
            }
        }
        FolderScanResult("已选文件", files, skipped, truncated = false)
    }

internal suspend fun importScannedMaterials(
    context: Context,
    files: List<ScannedMaterialFile>,
    mode: BatchDocMode,
    onProgress: (Int, Int, String) -> Unit,
): Triple<List<BatchMaterialPayload>, List<Illustration>, Pair<Int, String>> =
    withContext(Dispatchers.IO) {
        val payloads = mutableListOf<BatchMaterialPayload>()
        val images = mutableListOf<Illustration>()
        var failed = 0
        var firstError = ""
        val total = files.size
        files.forEachIndexed { index, file ->
            currentCoroutineContext().ensureActive()
            onProgress(index + 1, total, file.name)
            try {
                if (file.isImage) {
                    val encoded = loadCover(context, file.uri)
                    if (encoded.isNotBlank()) {
                        images += Illustration(file.name, encoded)
                    } else {
                        failed++
                        if (firstError.isEmpty()) firstError = "无法读取图片：${file.name}"
                    }
                } else {
                    val (book, _) = context.contentResolver.readManuscript(file.uri)
                    payloads += bookToBatchMaterial(book, mode)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                if (firstError.isEmpty()) {
                    firstError = e.message?.takeIf { it.isNotBlank() } ?: "读取失败：${file.name}"
                }
            }
        }
        Triple(payloads, images, failed to firstError)
    }

@Composable
internal fun BatchImportDialog(
    scan: FolderScanResult,
    fromGlobal: Boolean,
    bookTitle: String,
    initialMode: BatchDocMode = BatchDocMode.Auto,
    onDismiss: () -> Unit,
    onImport: suspend (List<ScannedMaterialFile>, BatchDocMode, Boolean, Boolean, (Int, Int, String) -> Unit) -> BatchImportReport,
) {
    val c = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selected by remember(scan) { mutableStateOf<Set<String>>(scan.files.mapTo(linkedSetOf()) { it.uri.toString() }) }
    var rangeMode by remember { mutableStateOf(false) }
    var rangeAnchor by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(initialMode) }
    var alsoOther by remember(fromGlobal) { mutableStateOf(!fromGlobal) }
    var running by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf("") }

    val visibleFiles =
        remember(scan.files, query) {
            val q = query.trim()
            if (q.isEmpty()) scan.files
            else scan.files.filter { it.name.contains(q, true) || it.relativePath.contains(q, true) }
        }
    val orderedIds = remember(visibleFiles) { visibleFiles.map { it.uri.toString() } }
    val hasSelectedDoc = remember(scan.files, selected) { scan.files.any { !it.isImage && it.uri.toString() in selected } }
    val allVisibleSelected =
        remember(orderedIds, selected) { orderedIds.isNotEmpty() && orderedIds.all { it in selected } }

    Dialog(
        onDismissRequest = { if (!running) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            PagePaper()
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                    PaperHeader(
                        leading = {
                            NavIcon(InkIcon.X, "关闭批量导入", enabled = !running, click = onDismiss)
                        }
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(scan.folderName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "识别到 ${scan.files.size} 项" +
                                    if (scan.skippedUnsupported > 0) " · 跳过 ${scan.skippedUnsupported} 项不支持" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSurfaceVariant,
                            )
                        }
                    }
                    FormRule()
                    if (scan.truncated) {
                        Text(
                            "文件夹内容较多，已截取前 ${scan.files.size} 项",
                            Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.tertiary,
                        )
                    }
                    if (scan.files.size > 6) {
                        Spacer(Modifier.height(8.dp))
                        InkSearch(query, { query = it }, "搜索文件名或子目录", Modifier.fillMaxWidth(), enabled = !running)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            enabled = !running && orderedIds.isNotEmpty(),
                            onClick = {
                                selected =
                                    if (allVisibleSelected) selected - orderedIds.toSet()
                                    else selected + orderedIds
                                rangeAnchor = null
                            },
                        ) { Text(if (allVisibleSelected) "取消全选" else "全选") }
                        InkChoice(
                            selected = rangeMode,
                            onClick = {
                                rangeMode = !rangeMode
                                rangeAnchor = null
                            },
                            label = { Text("连选") },
                            enabled = !running,
                        )
                        Spacer(Modifier.weight(1f))
                        Text("已选 ${selected.size} 项", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                    if (rangeMode) {
                        Text(
                            if (rangeAnchor == null) "连选模式：点击起点文件，再点击终点文件一键勾选区间"
                            else "已选起点，请点击终点文件完成区间勾选",
                            Modifier.padding(bottom = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.tertiary,
                        )
                    }
                    if (hasSelectedDoc) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BatchDocMode.entries.forEach { option ->
                                InkChoice(
                                    selected = mode == option,
                                    onClick = { mode = option },
                                    label = { Text(option.label) },
                                    enabled = !running,
                                )
                            }
                        }
                        Text(mode.hint, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !running, role = Role.Checkbox) { alsoOther = !alsoOther }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            if (alsoOther) InkIcon.CircleCheck else InkIcon.Circle,
                            null,
                            Modifier.size(20.dp),
                            if (alsoOther) c.tertiary else c.outline,
                        )
                        Text(
                            if (fromGlobal) "同时导入到《$bookTitle》" else "同时保存到总素材库",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    FormRule()
                    if (running) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            InkProgress(Modifier.fillMaxWidth(), progress = { progressFraction })
                            Text(progressText, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (errorMsg.isNotBlank()) {
                        Text(errorMsg, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = c.error)
                    }
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        if (visibleFiles.isEmpty()) {
                            item {
                                Text(
                                    if (query.isNotBlank()) "无匹配文件" else "没有可导入的素材文件（支持 TXT、MD、DOCX、EPUB、JSON 与图片）",
                                    Modifier.padding(24.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.onSurfaceVariant,
                                )
                            }
                        }
                        items(visibleFiles, key = { it.uri.toString() }) { item ->
                            val id = item.uri.toString()
                            val checked = id in selected
                            val isAnchor = rangeMode && rangeAnchor == id
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !running) {
                                        if (rangeMode) {
                                            val (next, anchor) = toggleRangeSelection(orderedIds, selected, rangeAnchor, id)
                                            selected = next
                                            rangeAnchor = anchor
                                        } else {
                                            selected = if (checked) selected - id else selected + id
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
                                    if (item.isImage) InkIcon.Image else InkIcon.FileText,
                                    null,
                                    Modifier.size(20.dp),
                                    c.primary,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                    val meta =
                                        buildList {
                                            val dir = item.relativePath.substringBeforeLast('/', "")
                                            if (dir.isNotEmpty()) add(dir)
                                            val size = formatFileSize(item.sizeBytes)
                                            if (size.isNotEmpty()) add(size)
                                            if (isAnchor) add("起点")
                                        }.joinToString(" · ")
                                    if (meta.isNotEmpty()) {
                                        Text(
                                            meta,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isAnchor) c.tertiary else c.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            FormRule()
                        }
                    }
                    FormRule()
                    val pickedFiles = remember(scan.files, selected) { scan.files.filter { it.uri.toString() in selected } }
                    val saveToGlobal = fromGlobal || alsoOther
                    val saveToBook = !fromGlobal || alsoOther
                    InkButton(
                        onClick = {
                            if (pickedFiles.isEmpty() || running) return@InkButton
                            running = true
                            errorMsg = ""
                            progressFraction = 0f
                            progressText = "准备导入 ${pickedFiles.size} 项…"
                            scope.launch {
                                try {
                                    val report =
                                        onImport(pickedFiles, mode, saveToGlobal, saveToBook) { cur, total, name ->
                                            progressFraction = if (total > 0) cur.toFloat() / total else 0f
                                            progressText = "正在导入 $cur / $total：$name"
                                        }
                                    if (report.textCount + report.referenceCount + report.imageCount == 0 && report.failed > 0) {
                                        errorMsg = report.firstError.ifBlank { "导入失败，请检查文件格式" }
                                        running = false
                                    } else {
                                        onDismiss()
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    errorMsg = e.message?.takeIf { it.isNotBlank() } ?: "导入失败"
                                    running = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        enabled = !running && pickedFiles.isNotEmpty(),
                    ) {
                        Text(if (running) "正在导入…" else "一键导入 (${pickedFiles.size} 项)")
                    }
                }
            }
        }
    }
}
