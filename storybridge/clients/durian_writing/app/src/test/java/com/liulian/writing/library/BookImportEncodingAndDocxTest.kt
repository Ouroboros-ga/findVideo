package com.liulian.writing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class BookImportEncodingAndDocxTest {
    private val sampleNovel =
        """
        第一章 山雨欲来
        陈默推开木门，檐角的水珠落进青石盏里，院外的老槐树在夜风里沙沙作响。

        第二章 灯下故人
        灯花轻轻一爆，桌上的旧信纸边角泛黄，落款是十年前的霜降。
        """.trimIndent()

    @Test
    fun decodesGbkAndGb18030ChineseTextWithoutMojibake() {
        val gbkBytes = sampleNovel.toByteArray(Charset.forName("GBK"))
        val decoded = decodeTextBytes(gbkBytes, 100_000) { error("unexpected overflow") }
        assertEquals(sampleNovel, decoded)
        assertFalse('\uFFFD' in decoded)

        val book = importBook(decoded, "雨夜旧事.txt")
        assertEquals("雨夜旧事", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals("第一章 山雨欲来", book.chapters[0].title)
        assertTrue(book.chapters[0].body.contains("陈默推开木门"))
        assertEquals("第二章 灯下故人", book.chapters[1].title)
        assertTrue(book.chapters[1].body.contains("旧信纸边角泛黄"))
    }

    @Test
    fun fallsBackToGb18030WhenSingleCorruptByteExists() {
        val gbkBytes = sampleNovel.toByteArray(Charset.forName("GBK"))
        val withCorruptTail = gbkBytes + byteArrayOf(0xFF.toByte())
        val decoded = decodeTextBytes(withCorruptTail, 100_000) { error("unexpected overflow") }
        assertTrue(decoded.contains("第一章 山雨欲来"))
        assertTrue(decoded.contains("陈默推开木门"))
        assertTrue(decoded.contains("第二章 灯下故人"))
        assertTrue(decoded.count { it == '\uFFFD' } <= 1)
    }

    @Test
    fun decodesUtf8WithAndWithoutBom() {
        val utf8Bytes = sampleNovel.toByteArray(Charsets.UTF_8)
        assertEquals(sampleNovel, decodeTextBytes(utf8Bytes, 100_000) { error("unexpected overflow") })

        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val withBom = decodeTextBytes(bom + utf8Bytes, 100_000) { error("unexpected overflow") }
        assertEquals(sampleNovel, withBom)
        assertFalse(withBom.startsWith("\uFEFF"))
    }

    @Test
    fun decodesUtf16LeAndBeWithBomAndBomlessUtf16Le() {
        val leBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val beBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        val leBytes = sampleNovel.toByteArray(Charsets.UTF_16LE)
        val beBytes = sampleNovel.toByteArray(Charsets.UTF_16BE)

        assertEquals(sampleNovel, decodeTextBytes(leBom + leBytes, 100_000) { error("unexpected overflow") })
        assertEquals(sampleNovel, decodeTextBytes(beBom + beBytes, 100_000) { error("unexpected overflow") })

        val asciiRich = "Chapter 1 Rain\nA long quiet road before dawn.\nChapter 2 Lamp\nOld letters."
        val bomlessLe = asciiRich.toByteArray(Charsets.UTF_16LE)
        assertEquals(asciiRich, decodeTextBytes(bomlessLe, 100_000) { error("unexpected overflow") })
    }

    @Test
    fun rejectsLegacyDocBinaryWithClearMessage() {
        val oleHeader =
            byteArrayOf(
                0xD0.toByte(),
                0xCF.toByte(),
                0x11,
                0xE0.toByte(),
                0xA1.toByte(),
                0xB1.toByte(),
                0x1A,
                0xE1.toByte(),
                0x00,
                0x00,
            )
        val ex =
            assertThrows(ImportFormatException::class.java) {
                decodeTextBytes(oleHeader, 100_000) { error("unexpected overflow") }
            }
        assertTrue(ex.message.orEmpty().contains(".docx"))
    }

    @Test
    fun parsesDocxHeadingStylesAndSkipsDeletedTextAndFieldCodes() {
        val documentXml =
            """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>序幕 风起</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t>她抬头看向远山。</w:t></w:r>
                  <w:del><w:r><w:delText>已删除草稿</w:delText><w:t>不要包含这段</w:t></w:r></w:del>
                  <w:r><w:instrText> PAGE </w:instrText></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:outlineLvl w:val="0"/></w:pPr>
                  <w:r><w:t>正章 入城</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t>城门刚刚开启，石板上还有露水。</w:t></w:r>
                </w:p>
              </w:body>
            </w:document>
            """.trimIndent()
        val zipBytes = createDocxBytes(documentXml)
        val book = docx(ByteArrayInputStream(zipBytes), "长风纪.docx")
        assertEquals("长风纪", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals("序幕 风起", book.chapters[0].title)
        assertTrue(book.chapters[0].body.contains("她抬头看向远山。"))
        assertFalse(book.chapters[0].body.contains("不要包含这段"))
        assertFalse(book.chapters[0].body.contains("PAGE"))
        assertEquals("正章 入城", book.chapters[1].title)
        assertTrue(book.chapters[1].body.contains("城门刚刚开启"))
    }

    @Test
    fun parsesDocxWithoutHeadingStylesUsingChineseChapterRegex() {
        val documentXml =
            """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>第一章 初遇</w:t></w:r></w:p>
                <w:p><w:r><w:t>街角的书铺亮着一盏暖黄的灯。</w:t></w:r></w:p>
                <w:p><w:r><w:t>第二章 重逢</w:t></w:r></w:p>
                <w:p><w:r><w:t>窗外的雪已经停了。</w:t></w:r></w:p>
              </w:body>
            </w:document>
            """.trimIndent()
        val zipBytes = createDocxBytes(documentXml)
        val book = docx(ByteArrayInputStream(zipBytes), "雪夜书铺.docx")
        assertEquals("雪夜书铺", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals("第一章 初遇", book.chapters[0].title)
        assertTrue(book.chapters[0].body.contains("街角的书铺"))
        assertEquals("第二章 重逢", book.chapters[1].title)
        assertTrue(book.chapters[1].body.contains("窗外的雪已经停了"))
    }

    @Test
    fun parsesStoryBridgeModelSpecsWithSchemeBDefaultsAndCloudOverrides() {
        val arr =
            org.json.JSONArray()
                .put(org.json.JSONObject().put("id", "default-model"))
                .put(
                    org.json.JSONObject()
                        .put("id", "long-model")
                        .put("context_window", 1_000_000)
                        .put("max_tokens", 0)
                        .put("temperature", 0.9)
                        .put("top_p", 0.92)
                )
        val specs = parseStoryBridgeModelSpecs(arr)
        assertEquals(2, specs.size)
        assertEquals(262_144, specs[0].contextWindow)
        assertEquals(32_768, specs[0].maxTokens)
        assertEquals(1_000_000, specs[1].contextWindow)
        assertEquals(0, specs[1].maxTokens)
        assertEquals(0.9, specs[1].temperature!!, 0.001)
        assertEquals(0.92, specs[1].topP!!, 0.001)

        val options = buildStoryBridgeModelOptions(specs)
        assertEquals(262_144, options[0].contextLimit)
        assertEquals(32_768, options[0].maxOutput)
        assertEquals(1_000_000, options[1].contextLimit)
        assertEquals(0, options[1].maxOutput)
    }

    @Test
    fun splitsCharacterCardBodyAndParsesSbWorldbookIds() {
        val full = splitCharacterCardBody("古籍修复师。\n\n细节补充。\n\n性格：冷静、敏锐\n\n背景：暴雨夜库房")
        assertEquals("古籍修复师。\n\n细节补充。", full.description)
        assertEquals("冷静、敏锐", full.personality)
        assertEquals("暴雨夜库房", full.scenario)

        val plain = splitCharacterCardBody("只有简介内容")
        assertEquals("只有简介内容", plain.description)
        assertEquals(null, plain.personality)
        assertEquals(null, plain.scenario)

        assertEquals(null, parseSbWorldbookItemId("local_123"))
        assertEquals(ParsedSbWorldbookId("wb-1", null), parseSbWorldbookItemId("sb_wb_wb-1"))
        assertEquals(ParsedSbWorldbookId("wb-1", "entry_2"), parseSbWorldbookItemId("sb_wb_wb-1_entry_2"))
    }

    private fun createDocxBytes(documentXml: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}
