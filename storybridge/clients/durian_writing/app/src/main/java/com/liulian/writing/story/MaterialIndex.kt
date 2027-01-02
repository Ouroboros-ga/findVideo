package com.liulian.writing

private val cameraName = Regex("(?i)(?:(?:img|dsc|pxl|screenshot|wx_camera|mmexport)[_-]?)?[0-9_-]{6,}.*|[a-f0-9-]{20,}")

// 原文件名保留供搜索、核对；不要让相机编号或散列串占满题签。
internal val Illustration.displayTitle: String
    get() = title.ifBlank {
        val stem = name.substringBeforeLast('.').trim()
        stem.takeIf { it.length in 1..32 && !cameraName.matches(it) } ?: "图片素材"
    }

internal fun Illustration.matchesMaterial(query: String) =
    displayTitle.contains(query, true) || description.contains(query, true) || name.contains(query, true)

internal val Knowledge.chapterLabel: String
    get() = title.removePrefix("《$sourceTitle》 · ").ifBlank { "未命名章节" }

internal fun Knowledge.matchesMaterial(query: String) = title.contains(query, true) || content.contains(query, true)

internal data class ReferenceVolume(val title: String, val chapters: List<Knowledge>) {
    fun matches(query: String) = title.contains(query, true) || chapters.any { it.matchesMaterial(query) }
}

// 与参考抽样一样按 sourceTitle 归集，不能从带书名号的普通资料推断来源。
internal fun List<Knowledge>.referenceVolumes() =
    filter { it.sourceTitle.isNotBlank() }.groupBy { it.sourceTitle }.map { ReferenceVolume(it.key, it.value) }

/** 没有换行的长篇导入也要分批排版；只切阅读视图，不改原稿或拆开代理对。 */
internal fun materialParagraphs(text: String): List<String> = buildList {
    for (line in text.lineSequence()) {
        val paragraph = line.trim()
        var start = 0
        while (paragraph.length - start > 512) {
            var end = start + 512
            for (i in end - 1 downTo start + 256) if (paragraph[i] in "。！？”；") {
                end = i + 1
                break
            }
            if (paragraph[end - 1].isHighSurrogate()) end--
            add(paragraph.substring(start, end))
            start = end
        }
        if (start < paragraph.length) add(paragraph.substring(start))
    }
}

/** 编辑不能改变章节顺序，避免同时改变参考抽样首尾和最近导入的作品。 */
internal fun Book.updateMaterial(entry: Knowledge): Book {
    val rows = story.knowledge
    val index = rows.indexOfFirst { it.id == entry.id }
    val updated = if (index < 0) listOf(entry) + rows else rows.toMutableList().apply { set(index, entry) }
    return copy(story = story.copy(knowledge = updated))
}

/** 书库级全量总素材库，独立于单部作品保存，可多选分发到任意作品。 */
data class MaterialLibrary(
    val knowledge: List<Knowledge> = emptyList(),
    val images: List<Illustration> = emptyList(),
    val memos: List<LooseMemo> = emptyList(),
) {
    val isEmpty: Boolean
        get() = knowledge.isEmpty() && images.isEmpty() && memos.isEmpty()
}

internal data class MaterialTransferResult(val added: Int, val skipped: Int)

internal data class MaterialDistributeResult(val bookCount: Int, val addedTotal: Int, val skippedTotal: Int)

internal fun MaterialLibrary.entryCount(): Int =
    knowledge.count { it.sourceTitle.isBlank() } +
        knowledge.referenceVolumes().size +
        images.size +
        memos.size

internal fun MaterialLibrary.updateMaterial(entry: Knowledge): MaterialLibrary {
    val normalized = entry.copy(chapterId = null)
    val index = knowledge.indexOfFirst { it.id == normalized.id }
    val updated =
        if (index < 0) listOf(normalized) + knowledge
        else knowledge.toMutableList().apply { set(index, normalized) }
    return copy(knowledge = updated)
}

internal fun MaterialLibrary.updateMemo(
    id: String,
    title: String? = null,
    text: String? = null,
    ink: Int? = null,
    inks: List<MemoInk>? = null,
): MaterialLibrary =
    copy(
        memos =
            memos.map { note ->
                if (note.id != id) return@map note
                val next = if (title == null) note else note.copy(title = title)
                when {
                    inks != null -> next.copy(text = text ?: note.text, ink = ink ?: note.ink, inks = inks)
                    text == null && ink == null -> next
                    else -> next.updateMemo(text ?: note.text, ink ?: note.ink)
                }
            }
    )

internal fun MaterialLibrary.addTextMaterialIfAbsent(title: String, content: String): Pair<MaterialLibrary, Boolean> {
    val cleanTitle = title.trim().ifBlank { "未命名素材" }
    if (knowledge.any { it.sourceTitle.isBlank() && it.title == cleanTitle && it.content == content }) {
        return this to false
    }
    val entry = Knowledge(title = cleanTitle, content = content, chapterId = null)
    return copy(knowledge = listOf(entry) + knowledge) to true
}

internal fun MaterialLibrary.addReferenceIfAbsent(source: Book): Pair<MaterialLibrary, Boolean> {
    val items =
        source.chapters
            .filter { it.body.isNotBlank() }
            .map { Knowledge("《${source.title}》 · ${it.title}", it.body, chapterId = null, sourceTitle = source.title) }
    if (items.isEmpty()) return this to false
    if (knowledge.any { it.sourceTitle == source.title }) return this to false
    return copy(knowledge = knowledge + items) to true
}

internal fun MaterialLibrary.addImageIfAbsent(image: Illustration): Pair<MaterialLibrary, Boolean> {
    if (images.any { it.image == image.image && it.displayTitle == image.displayTitle }) {
        return this to false
    }
    val clean = image.copy(id = image.id.ifBlank { uid() }, originId = "")
    return copy(images = listOf(clean) + images) to true
}

internal fun MaterialLibrary.addMemoIfAbsent(memo: LooseMemo): Pair<MaterialLibrary, Boolean> {
    if (memos.any { it.title == memo.title && it.text == memo.text }) {
        return this to false
    }
    val clean = memo.copy(id = memo.id.ifBlank { uid() }, originId = "")
    return copy(memos = listOf(clean) + memos) to true
}

internal fun MaterialLibrary.removeKeys(keys: Set<String>): MaterialLibrary =
    copy(
        knowledge =
            knowledge.filterNot {
                if (it.sourceTitle.isNotBlank()) "reference:${it.sourceTitle}" in keys
                else "text:${it.id}" in keys
            },
        images = images.filterNot { "image:${it.id}" in keys },
        memos = memos.filterNot { "memo:${it.id}" in keys },
    )

internal fun MaterialLibrary.findMemo(id: String): MaterialMemo? =
    memos.firstOrNull { it.id == id }?.let {
        MaterialMemo(it.id, it.title, it.text, it.ink, null, it.inks, global = true)
    }

internal fun MaterialLibrary.toReaderBook(): Book =
    Book(
        id = "global-materials",
        title = "总素材库",
        chapters = listOf(Chapter(id = "global-root", title = "全书")),
        story = Story(knowledge = knowledge),
        images = images,
        memos = memos,
    )

internal fun Book.toMaterialLibrary(): MaterialLibrary =
    MaterialLibrary(
        knowledge = story.knowledge.map { it.copy(chapterId = null) },
        images = images,
        memos = memos,
    )

internal fun Book.hasGlobalEntry(key: String, global: MaterialLibrary): Boolean =
    when {
        key.startsWith("text:") -> {
            val id = key.removePrefix("text:")
            val note = global.knowledge.firstOrNull { it.sourceTitle.isBlank() && it.id == id } ?: return false
            story.knowledge.any {
                it.sourceTitle.isBlank() &&
                    ((it.originId.isNotBlank() && it.originId == note.id) ||
                        (it.title == note.title && it.content == note.content))
            }
        }
        key.startsWith("reference:") -> {
            val title = key.removePrefix("reference:")
            story.knowledge.any { it.sourceTitle == title }
        }
        key.startsWith("image:") -> {
            val id = key.removePrefix("image:")
            val img = global.images.firstOrNull { it.id == id } ?: return false
            images.any {
                (it.originId.isNotBlank() && it.originId == img.id) ||
                    (it.image == img.image && it.displayTitle == img.displayTitle)
            }
        }
        key.startsWith("memo:") -> {
            val id = key.removePrefix("memo:")
            val memo = global.memos.firstOrNull { it.id == id } ?: return false
            memos.any {
                (it.originId.isNotBlank() && it.originId == memo.id) ||
                    (it.title == memo.title && it.text == memo.text)
            }
        }
        else -> false
    }

internal fun Book.importFromGlobal(global: MaterialLibrary, keys: Set<String>): Pair<Book, MaterialTransferResult> {
    if (keys.isEmpty()) return this to MaterialTransferResult(0, 0)
    var added = 0
    var skipped = 0
    val newNotes = mutableListOf<Knowledge>()
    val newRefChapters = mutableListOf<Knowledge>()
    val newImages = mutableListOf<Illustration>()
    val newMemos = mutableListOf<LooseMemo>()

    for (key in keys) {
        when {
            key.startsWith("text:") -> {
                val id = key.removePrefix("text:")
                val note = global.knowledge.firstOrNull { it.sourceTitle.isBlank() && it.id == id } ?: continue
                if (hasGlobalEntry(key, global)) {
                    skipped++
                } else {
                    newNotes += note.copy(id = uid(), chapterId = null, originId = note.id)
                    added++
                }
            }
            key.startsWith("reference:") -> {
                val title = key.removePrefix("reference:")
                val chapters = global.knowledge.filter { it.sourceTitle == title }
                if (chapters.isEmpty()) continue
                if (hasGlobalEntry(key, global)) {
                    skipped++
                } else {
                    chapters.forEach { ch ->
                        newRefChapters += ch.copy(id = uid(), chapterId = null, originId = ch.id)
                    }
                    added++
                }
            }
            key.startsWith("image:") -> {
                val id = key.removePrefix("image:")
                val img = global.images.firstOrNull { it.id == id } ?: continue
                if (hasGlobalEntry(key, global)) {
                    skipped++
                } else {
                    newImages += img.copy(id = uid(), originId = img.id)
                    added++
                }
            }
            key.startsWith("memo:") -> {
                val id = key.removePrefix("memo:")
                val memo = global.memos.firstOrNull { it.id == id } ?: continue
                if (hasGlobalEntry(key, global)) {
                    skipped++
                } else {
                    newMemos += memo.copy(id = uid(), originId = memo.id)
                    added++
                }
            }
        }
    }

    if (added == 0) return this to MaterialTransferResult(0, skipped)
    val updated =
        copy(
            story = story.copy(knowledge = newNotes + story.knowledge + newRefChapters),
            images = newImages + images,
            memos = newMemos + memos,
        )
    return updated to MaterialTransferResult(added, skipped)
}

internal fun Library.distributeGlobalMaterials(
    keys: Set<String>,
    targetBookIds: Set<String>,
): Pair<Library, MaterialDistributeResult> {
    if (keys.isEmpty() || targetBookIds.isEmpty()) return this to MaterialDistributeResult(0, 0, 0)
    var bookCount = 0
    var addedTotal = 0
    var skippedTotal = 0
    val updatedBooks =
        books.map { b ->
            if (b.trash || b.id !in targetBookIds) b
            else {
                val (next, result) = b.importFromGlobal(materials, keys)
                bookCount++
                addedTotal += result.added
                skippedTotal += result.skipped
                next
            }
        }
    return copy(books = updatedBooks) to MaterialDistributeResult(bookCount, addedTotal, skippedTotal)
}

internal fun MaterialLibrary.collectFromBook(
    book: Book,
    keys: Set<String>? = null,
): Pair<MaterialLibrary, MaterialTransferResult> {
    var current = this
    var added = 0
    var skipped = 0

    val textNotes =
        book.story.knowledge.filter {
            it.sourceTitle.isBlank() && (keys == null || "text:${it.id}" in keys)
        }
    for (note in textNotes.asReversed()) {
        val exists =
            current.knowledge.any {
                it.sourceTitle.isBlank() &&
                    ((note.originId.isNotBlank() && it.id == note.originId) ||
                        (it.title == note.title && it.content == note.content))
            }
        if (exists) {
            skipped++
        } else {
            val clean = note.copy(id = uid(), chapterId = null, originId = "")
            current = current.copy(knowledge = listOf(clean) + current.knowledge)
            added++
        }
    }

    val volumes =
        book.story.knowledge.referenceVolumes().filter {
            keys == null || "reference:${it.title}" in keys
        }
    for (volume in volumes) {
        val exists = current.knowledge.any { it.sourceTitle == volume.title }
        if (exists) {
            skipped++
        } else {
            val cleanChapters = volume.chapters.map { it.copy(id = uid(), chapterId = null, originId = "") }
            current = current.copy(knowledge = current.knowledge + cleanChapters)
            added++
        }
    }

    val bookImages = book.images.filter { keys == null || "image:${it.id}" in keys }
    for (img in bookImages.asReversed()) {
        val exists =
            current.images.any {
                (img.originId.isNotBlank() && it.id == img.originId) ||
                    (it.image == img.image && it.displayTitle == img.displayTitle)
            }
        if (exists) {
            skipped++
        } else {
            val clean = img.copy(id = uid(), originId = "")
            current = current.copy(images = listOf(clean) + current.images)
            added++
        }
    }

    val bookMemos = book.memos.filter { keys == null || "memo:${it.id}" in keys }
    for (memo in bookMemos.asReversed()) {
        val exists =
            current.memos.any {
                (memo.originId.isNotBlank() && it.id == memo.originId) ||
                    (it.title == memo.title && it.text == memo.text)
            }
        if (exists) {
            skipped++
        } else {
            val clean = memo.copy(id = uid(), originId = "")
            current = current.copy(memos = listOf(clean) + current.memos)
            added++
        }
    }

    return current to MaterialTransferResult(added, skipped)
}

internal fun Library.collectAllBookMaterials(): Pair<Library, MaterialTransferResult> {
    var current = materials
    var added = 0
    var skipped = 0
    for (b in books) {
        if (b.trash) continue
        val (next, result) = current.collectFromBook(b, null)
        current = next
        added += result.added
        skipped += result.skipped
    }
    return copy(materials = current) to MaterialTransferResult(added, skipped)
}

internal fun Library.uncollectedBookMaterialCount(): Int = collectAllBookMaterials().second.added

internal fun Book.removeMaterialKeys(keys: Set<String>): Book =
    copy(
        story =
            story.copy(
                knowledge =
                    story.knowledge.filterNot {
                        if (it.sourceTitle.isNotBlank()) "reference:${it.sourceTitle}" in keys
                        else "text:${it.id}" in keys
                    }
            ),
        images = images.filterNot { "image:${it.id}" in keys },
        memos = memos.filterNot { "memo:${it.id}" in keys },
    )
