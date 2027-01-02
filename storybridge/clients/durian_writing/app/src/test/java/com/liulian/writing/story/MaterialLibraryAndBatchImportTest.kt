package com.liulian.writing

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class MaterialLibraryAndBatchImportTest {
    @Test
    fun materialLibraryRoundTripsAndValidatesInBackup() {
        val textNote = Knowledge(title = "开篇节奏模板", content = "三行立钩子，十行给冲突。", chapterId = null)
        val refChapter = Knowledge(title = "《归舟》 · 第一章", content = "日落江面。", chapterId = null, sourceTitle = "归舟")
        val image = Illustration(name = "harbor.jpg", image = "base64data", title = "雾港", description = "暮色渡口")
        val memo = LooseMemo(title = "伏笔思路", text = "每五章埋一个小反转。", ink = 1)
        val global = MaterialLibrary(
            knowledge = listOf(textNote, refChapter),
            images = listOf(image),
            memos = listOf(memo),
        )
        val library = Library(books = listOf(Book(title = "小说A")), materials = global)

        val encoded = library.encode()
        val decoded = decodeLibrary(encoded)
        assertEquals(global, decoded.materials)

        val backupBytes = LibraryBackup.encode(library)
        val restored = LibraryBackup.decode(ByteArrayInputStream(backupBytes)).library
        assertEquals(global, restored.materials)
        assertEquals(4, restored.materials.entryCount())
    }

    @Test
    fun legacyLibraryJsonWithoutMaterialsDefaultsToEmpty() {
        val legacyJson = Library(books = listOf(Book(title = "旧作品"))).encode()
        val decoded = decodeLibrary(legacyJson)
        assertTrue(decoded.materials.isEmpty)
        assertEquals(0, decoded.materials.entryCount())
    }

    @Test
    fun distributeGlobalMaterialsToMultipleBooksWithDeduplicationAndRecall() {
        val note = Knowledge(title = "冷峻对话写法", content = "对话只说半句，情绪交给动作。", chapterId = null)
        val ref = Knowledge(title = "《夜航》 · 第一章", content = "船灯在雾里晃动，没人先开口。", chapterId = null, sourceTitle = "夜航")
        val img = Illustration(name = "dock.png", image = "imgdata", title = "旧码头")
        val memo = LooseMemo(title = "高潮模板", text = "先失控再反转。")
        val global = MaterialLibrary(listOf(note, ref), listOf(img), listOf(memo))

        val bookA = Book(id = "a", title = "小说A", chapters = listOf(Chapter("a1", "第一章", body = "他看着船灯。")))
        val bookB = Book(id = "b", title = "小说B", chapters = listOf(Chapter("b1", "第一章", body = "夜里只有对话。")))
        val bookC = Book(id = "c", title = "小说C")
        val lib = Library(books = listOf(bookA, bookB, bookC), materials = global)

        val keys = setOf("text:${note.id}", "reference:夜航", "image:${img.id}", "memo:${memo.id}")
        val (distributed, firstResult) = lib.distributeGlobalMaterials(keys, setOf("a", "b"))
        assertEquals(2, firstResult.bookCount)
        assertEquals(8, firstResult.addedTotal)
        assertEquals(0, firstResult.skippedTotal)

        val updatedA = distributed.books.first { it.id == "a" }
        val updatedB = distributed.books.first { it.id == "b" }
        val untouchedC = distributed.books.first { it.id == "c" }
        assertTrue(updatedA.hasGlobalEntry("text:${note.id}", global))
        assertTrue(updatedA.hasGlobalEntry("reference:夜航", global))
        assertTrue(updatedA.hasGlobalEntry("image:${img.id}", global))
        assertTrue(updatedA.hasGlobalEntry("memo:${memo.id}", global))
        assertTrue(updatedA.story.knowledge.all { it.chapterId == null })
        assertTrue(updatedA.recall("冷峻对话").contains("情绪交给动作"))
        assertTrue(updatedA.referenceSamples("夜航").contains("船灯在雾里晃动"))
        assertEquals(note.id, updatedA.story.knowledge.first { it.sourceTitle.isBlank() }.originId)
        assertEquals(4, updatedB.story.knowledge.size + updatedB.images.size + updatedB.memos.size)
        assertTrue(untouchedC.story.knowledge.isEmpty())

        // Repeat distribution must skip duplicates
        val (again, secondResult) = distributed.distributeGlobalMaterials(keys, setOf("a", "b"))
        assertEquals(0, secondResult.addedTotal)
        assertEquals(8, secondResult.skippedTotal)
        assertEquals(updatedA.story.knowledge.size, again.books.first { it.id == "a" }.story.knowledge.size)
    }

    @Test
    fun collectAndDeleteRemainIndependentBetweenGlobalAndBooks() {
        val bookA =
            Book(
                id = "a",
                title = "小说A",
                story = Story(knowledge = listOf(Knowledge("雨夜描写", "雨丝斜打在青石板上。", chapterId = "ch1"))),
                images = listOf(Illustration("rain.jpg", "r1", title = "雨巷")),
                memos = listOf(LooseMemo(title = "反转句式", text = "直到门关上，他才发现钥匙还在手里。")),
            )
        val bookB =
            Book(
                id = "b",
                title = "小说B",
                story = Story(knowledge = listOf(Knowledge("雨夜描写", "雨丝斜打在青石板上。"))),
            )
        val lib = Library(books = listOf(bookA, bookB))
        assertEquals(3, lib.uncollectedBookMaterialCount())

        val (collected, result) = lib.collectAllBookMaterials()
        assertEquals(3, result.added)
        assertEquals(1, result.skipped)
        assertEquals(0, collected.uncollectedBookMaterialCount())
        assertTrue(collected.materials.knowledge.all { it.chapterId == null })

        // Deleting from global must not touch bookA copies
        val globalTextId = collected.materials.knowledge.single().id
        val afterGlobalDelete = collected.copy(materials = collected.materials.removeKeys(setOf("text:$globalTextId")))
        assertTrue(afterGlobalDelete.materials.knowledge.isEmpty())
        assertEquals(1, afterGlobalDelete.books.first { it.id == "a" }.story.knowledge.size)

        // Deleting from bookA must not touch remaining global items
        val bookImageKey = "image:${bookA.images.single().id}"
        val prunedA = bookA.removeMaterialKeys(setOf(bookImageKey))
        assertTrue(prunedA.images.isEmpty())
        assertEquals(1, collected.materials.images.size)
    }

    @Test
    fun classifiesSupportedAndUnsupportedMaterialFiles() {
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("写法模板.txt"))
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("节奏.MD"))
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("大纲.markdown"))
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("范文.docx"))
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("参考.epub"))
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("备份.json"))
        assertEquals(MaterialFileKind.Document, classifyMaterialFile("无后缀", "text/plain"))
        assertEquals(MaterialFileKind.Image, classifyMaterialFile("场景.JPG"))
        assertEquals(MaterialFileKind.Image, classifyMaterialFile("人设.webp"))
        assertEquals(MaterialFileKind.Image, classifyMaterialFile("无后缀", "image/png"))
        assertEquals(MaterialFileKind.Unsupported, classifyMaterialFile("旧版.doc"))
        assertEquals(MaterialFileKind.Unsupported, classifyMaterialFile("手册.pdf", "application/pdf"))
    }

    @Test
    fun convertsBooksToBatchPayloadsAndAppliesDualSave() {
        val singleDoc = Book(title = "短篇范例", chapters = listOf(Chapter(title = "正文", body = "一句开篇。")))
        val multiDoc =
            Book(
                title = "长篇参考",
                chapters = listOf(Chapter(title = "第一章", body = "起"), Chapter(title = "第二章", body = "承")),
            )

        assertTrue(bookToBatchMaterial(singleDoc, BatchDocMode.Auto) is BatchMaterialPayload.TextEntry)
        assertTrue(bookToBatchMaterial(multiDoc, BatchDocMode.Auto) is BatchMaterialPayload.ReferenceBook)
        assertTrue(bookToBatchMaterial(singleDoc, BatchDocMode.Reference) is BatchMaterialPayload.ReferenceBook)
        val merged = bookToBatchMaterial(multiDoc, BatchDocMode.TextNote) as BatchMaterialPayload.TextEntry
        assertTrue(merged.content.contains("第一章"))
        assertTrue(merged.content.contains("第二章"))

        val book = Book(id = "target", title = "作品A")
        val lib = Library(books = listOf(book))
        val payloads = listOf(bookToBatchMaterial(singleDoc, BatchDocMode.Auto), bookToBatchMaterial(multiDoc, BatchDocMode.Auto))
        val imgs = listOf(Illustration("a.png", "abc", title = "图A"))

        val (updated, report) = applyBatchPayloadsToLibrary(lib, payloads, imgs, saveToGlobal = true, targetBookId = "target")
        assertEquals(1, report.textCount)
        assertEquals(1, report.referenceCount)
        assertEquals(1, report.imageCount)
        assertEquals(0, report.skippedDuplicate)
        assertEquals(3, updated.materials.entryCount())
        assertEquals(3, updated.books.single().story.knowledge.size) // 1 text + 2 ref chapters
        assertEquals(1, updated.books.single().images.size)

        // Applying again skips all duplicates
        val (_, dupReport) = applyBatchPayloadsToLibrary(updated, payloads, imgs, saveToGlobal = true, targetBookId = "target")
        assertEquals(0, dupReport.textCount + dupReport.referenceCount + dupReport.imageCount)
        assertEquals(3, dupReport.skippedDuplicate)
    }

    @Test
    fun rangeSelectionHandlesForwardAndBackwardIntervals() {
        val ids = listOf("a", "b", "c", "d", "e")
        val (first, anchor1) = toggleRangeSelection(ids, emptySet(), null, "b")
        assertEquals(setOf("b"), first)
        assertEquals("b", anchor1)

        val (forward, anchor2) = toggleRangeSelection(ids, first, anchor1, "d")
        assertEquals(setOf("b", "c", "d"), forward)
        assertNull(anchor2)

        val (_, anchor3) = toggleRangeSelection(ids, forward, anchor2, "e")
        val (backward, anchor4) = toggleRangeSelection(ids, setOf("e"), anchor3, "c")
        assertEquals(setOf("c", "d", "e"), backward)
        assertNull(anchor4)
    }
}
