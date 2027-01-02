package com.liulian.writing

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

enum class ExportFormat {
    TXT,
    MARKDOWN,
    CHAPTERS,
    JSON,
}

internal class ImportFormatException(message: String) : IllegalArgumentException(message)

private const val LEGACY_DOC_ERROR = "暂不支持旧版 .doc 二进制格式，请在 Word 或 WPS 中另存为 .docx 后再导入"

private val OLE2_MAGIC =
    byteArrayOf(
        0xD0.toByte(),
        0xCF.toByte(),
        0x11,
        0xE0.toByte(),
        0xA1.toByte(),
        0xB1.toByte(),
        0x1A,
        0xE1.toByte(),
    )

private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

private val WORD_HEADING_STYLE = Regex("^(?:heading|标题)[\\s_-]*[1-3]$", RegexOption.IGNORE_CASE)

private val IGNORED_DOCX_ELEMENTS = setOf("del", "instrText", "Fallback", "moveFrom")

private data class DocxParagraph(val text: String, val isHeading: Boolean)

private fun ByteArray.startsWithBytes(prefix: ByteArray): Boolean {
    if (size < prefix.size) return false
    for (i in prefix.indices) {
        if (this[i] != prefix[i]) return false
    }
    return true
}

internal fun isLegacyDocBytes(bytes: ByteArray): Boolean = bytes.startsWithBytes(OLE2_MAGIC)

internal fun isZipBytes(bytes: ByteArray): Boolean = bytes.startsWithBytes(ZIP_MAGIC)

internal fun readBoundedBytes(input: InputStream, maxBytes: Int, onOverflow: () -> Nothing): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        total += n
        if (total > maxBytes) onOverflow()
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

private fun decodeStrict(bytes: ByteArray, offset: Int, charset: Charset): String? =
    try {
        charset
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

private fun decodeReplace(bytes: ByteArray, offset: Int, charset: Charset): String =
    charset
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
        .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
        .toString()

private fun countCjk(text: String): Int {
    var count = 0
    for (ch in text) {
        if (ch in '\u4E00'..'\u9FFF') count++
    }
    return count
}

private fun countReplacement(text: String): Int {
    var count = 0
    for (ch in text) {
        if (ch == '\uFFFD') count++
    }
    return count
}

private fun detectBom(bytes: ByteArray): Pair<Charset, Int>? =
    when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
            Charsets.UTF_8 to 3
        bytes.size >= 4 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte() &&
            bytes[2] == 0x00.toByte() &&
            bytes[3] == 0x00.toByte() -> Charset.forName("UTF-32LE") to 4
        bytes.size >= 4 &&
            bytes[0] == 0x00.toByte() &&
            bytes[1] == 0x00.toByte() &&
            bytes[2] == 0xFE.toByte() &&
            bytes[3] == 0xFF.toByte() -> Charset.forName("UTF-32BE") to 4
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
        else -> null
    }

private fun detectBomlessUtf16(bytes: ByteArray): Charset? {
    val sampleLen = minOf(bytes.size, 4096)
    if (sampleLen < 4) return null
    var evenNulls = 0
    var oddNulls = 0
    for (i in 0 until sampleLen) {
        if (bytes[i] == 0x00.toByte()) {
            if (i % 2 == 0) evenNulls++ else oddNulls++
        }
    }
    if ((evenNulls + oddNulls) * 10 > sampleLen) {
        if (oddNulls > evenNulls * 2) return Charsets.UTF_16LE
        if (evenNulls > oddNulls * 2) return Charsets.UTF_16BE
    }
    return null
}

internal fun decodeTextBytes(bytes: ByteArray, maxChars: Int, onOverflow: () -> Nothing): String {
    if (isLegacyDocBytes(bytes)) throw ImportFormatException(LEGACY_DOC_ERROR)

    val decoded =
        detectBom(bytes)?.let { (charset, offset) -> decodeReplace(bytes, offset, charset) }
            ?: detectBomlessUtf16(bytes)?.let { charset -> decodeReplace(bytes, 0, charset) }
            ?: run {
                val gb18030 = runCatching { Charset.forName("GB18030") }.getOrNull()
                val big5 = runCatching { Charset.forName("Big5") }.getOrNull()
                val strictOrder = listOfNotNull(Charsets.UTF_8, gb18030, big5)
                var strictResult: String? = null
                for (cs in strictOrder) {
                    strictResult = decodeStrict(bytes, 0, cs)
                    if (strictResult != null) break
                }
                strictResult ?: run {
                    // Lenient fallback for files with a few stray corrupted bytes
                    val candidates =
                        listOfNotNull(
                                gb18030?.let { it to 2 },
                                Charsets.UTF_8 to 1,
                                big5?.let { it to 0 },
                            )
                            .map { (cs, priority) ->
                                val text = decodeReplace(bytes, 0, cs)
                                Triple(text, countReplacement(text), countCjk(text) to priority)
                            }
                    candidates
                        .minWith(
                            compareBy<Triple<String, Int, Pair<Int, Int>>> { it.second }
                                .thenByDescending { it.third.first }
                                .thenByDescending { it.third.second }
                        )
                        .first
                }
            }

    val cleaned = decoded.removePrefix("\uFEFF")
    if (cleaned.length > maxChars) onOverflow()
    return cleaned
}

internal fun readSmartText(input: InputStream, maxChars: Int, onOverflow: () -> Nothing): String {
    val bytes = readBoundedBytes(input, maxChars * 4, onOverflow)
    return decodeTextBytes(bytes, maxChars, onOverflow)
}

private fun isWordHeadingStyle(style: String): Boolean {
    val trimmed = style.trim()
    return trimmed in setOf("1", "2", "3") || WORD_HEADING_STYLE.matches(trimmed)
}

private fun findValAttribute(attributes: Attributes): String? {
    for (i in 0 until attributes.length) {
        val local = attributes.getLocalName(i)
        val qName = attributes.getQName(i)
        if (local == "val" || qName == "val" || qName.endsWith(":val")) {
            return attributes.getValue(i)
        }
    }
    return null
}

private fun sniffZipFormat(bytes: ByteArray): String? {
    var count = 0
    ZipInputStream(ByteArrayInputStream(bytes).buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (++count > 6000) break
            val entryName = entry.name
            if (entryName == "word/document.xml") return "docx"
            if (entryName == "META-INF/container.xml") return "epub"
        }
    }
    return null
}

internal fun docx(input: InputStream, name: String): Book {
    var documentBytes: ByteArray? = null
    var coreBytes: ByteArray? = null
    var entryCount = 0
    var remaining = 24 * 1024 * 1024
    val buffer = ByteArray(8192)

    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val path = entry.name
            require(++entryCount <= 6000 && path.length <= 512) { "Word 文档结构过大或异常" }
            val keep = path == "word/document.xml" || path == "docProps/core.xml"
            val part = if (keep) ByteArrayOutputStream() else null
            while (true) {
                val n = zip.read(buffer)
                if (n < 0) break
                remaining -= n
                if (remaining < 0) throw ImportFormatException("Word 文档解压后体积过大，请分卷导入")
                part?.write(buffer, 0, n)
            }
            if (part != null) {
                when (path) {
                    "word/document.xml" -> documentBytes = part.toByteArray()
                    "docProps/core.xml" -> coreBytes = part.toByteArray()
                }
            }
        }
    }

    val rawDoc = documentBytes ?: throw ImportFormatException("无效的 Word (.docx) 文件：缺少正文内容")
    val docXml = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(rawDoc)).toString()
    require('\u0000' !in docXml && !docXml.contains("<!DOCTYPE", true) && !docXml.contains("<!ENTITY", true))

    val saxFactory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
    var coreTitle = ""
    coreBytes?.let { rawCore ->
        runCatching {
            val coreXml = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(rawCore)).toString()
            if ('\u0000' !in coreXml && !coreXml.contains("<!DOCTYPE", true) && !coreXml.contains("<!ENTITY", true)) {
                val titleBuf = StringBuilder()
                var inTitle = false
                saxFactory.newSAXParser().parse(
                    InputSource(coreXml.reader()),
                    object : DefaultHandler() {
                        override fun resolveEntity(publicId: String?, systemId: String?) =
                            throw SAXException("不加载外部资源")

                        override fun startElement(
                            uri: String?,
                            localName: String?,
                            qName: String?,
                            attributes: Attributes?,
                        ) {
                            val tag = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':').orEmpty()
                            if (tag == "title") inTitle = true
                        }

                        override fun characters(ch: CharArray, start: Int, length: Int) {
                            if (inTitle && titleBuf.length < 180) {
                                titleBuf.append(ch, start, minOf(length, 180 - titleBuf.length))
                            }
                        }

                        override fun endElement(uri: String?, localName: String?, qName: String?) {
                            val tag = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':').orEmpty()
                            if (tag == "title") inTitle = false
                        }
                    },
                )
                coreTitle = titleBuf.toString().trim()
            }
        }
    }

    val paragraphs = mutableListOf<DocxParagraph>()
    val paraText = StringBuilder()
    var paraStyle = ""
    var outlineLvl: Int? = null
    var ignoredDepth = 0
    var inText = false
    var totalChars = 0L

    saxFactory.newSAXParser().parse(
        InputSource(docXml.reader()),
        object : DefaultHandler() {
            override fun resolveEntity(publicId: String?, systemId: String?) =
                throw SAXException("不加载外部资源")

            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: Attributes,
            ) {
                val tag = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':').orEmpty()
                if (ignoredDepth > 0 || tag in IGNORED_DOCX_ELEMENTS) {
                    ignoredDepth++
                    return
                }
                when (tag) {
                    "p" -> {
                        paraText.setLength(0)
                        paraStyle = ""
                        outlineLvl = null
                    }
                    "pStyle" -> findValAttribute(attributes)?.let { paraStyle = it }
                    "outlineLvl" -> findValAttribute(attributes)?.let { outlineLvl = it.toIntOrNull() }
                    "t" -> inText = true
                    "tab" -> paraText.append('\t')
                    "br", "cr" -> paraText.append('\n')
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (ignoredDepth == 0 && inText) {
                    totalChars += length
                    if (totalChars > 4_000_000) {
                        throw ImportFormatException("Word 文档超过 400 万字符，请分卷导入")
                    }
                    paraText.append(ch, start, length)
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val tag = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':').orEmpty()
                if (ignoredDepth > 0) {
                    ignoredDepth--
                    return
                }
                when (tag) {
                    "t" -> inText = false
                    "p" -> {
                        val isHeading = (outlineLvl != null && outlineLvl in 0..2) || isWordHeadingStyle(paraStyle)
                        paragraphs += DocxParagraph(paraText.toString(), isHeading)
                        paraText.setLength(0)
                        paraStyle = ""
                        outlineLvl = null
                    }
                }
            }
        },
    )

    val baseTitle =
        name
            .substringBeforeLast('.')
            .trim()
            .takeIf { it.isNotBlank() && it != "导入作品" && it != "本地作品" }
            ?: coreTitle.ifBlank { "导入作品" }

    val headingCount = paragraphs.count { it.isHeading && it.text.trim().length in 1..150 }
    val book =
        if (headingCount >= 2) {
            val mdText =
                paragraphs.joinToString("\n") { p ->
                    val t = p.text.trim()
                    if (p.isHeading && t.length in 1..150) "## $t" else p.text
                }
            importBook(mdText, "$baseTitle.md")
        } else {
            val plainText = paragraphs.joinToString("\n") { it.text }
            importBook(plainText, "$baseTitle.txt")
        }

    if (book.chapters.none { it.body.isNotBlank() }) {
        throw ImportFormatException("Word 文档中未找到正文内容")
    }
    return book
}

// 同时告诉预览页这份书稿是不是完整备份
internal fun ContentResolver.readManuscript(uri: Uri): Pair<Book, Boolean> {
    val name = documentName(uri) ?: "导入作品.txt"
    val mime = getType(uri).orEmpty()
    if (name.endsWith(".epub", true) || mime.equals("application/epub+zip", true)) {
        return epub(checkNotNull(openInputStream(uri)), name) to false
    }
    if (name.endsWith(".docx", true) ||
        mime.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", true)
    ) {
        return docx(checkNotNull(openInputStream(uri)), name) to false
    }
    if (name.endsWith(".doc", true) || mime.equals("application/msword", true)) {
        throw ImportFormatException(LEGACY_DOC_ERROR)
    }

    val json = name.endsWith(".json", true)
    val limit = if (json) 16_000_000 else 4_000_000
    val maxBytes = maxOf(limit * 4, 24 * 1024 * 1024)
    val bytes =
        checkNotNull(openInputStream(uri)).use { stream ->
            readBoundedBytes(stream, maxBytes) { throw ImportFormatException("文件过大，请分卷导入") }
        }
    if (isLegacyDocBytes(bytes)) throw ImportFormatException(LEGACY_DOC_ERROR)
    if (isZipBytes(bytes)) {
        return when (sniffZipFormat(bytes)) {
            "docx" -> docx(ByteArrayInputStream(bytes), name) to false
            "epub" -> epub(ByteArrayInputStream(bytes), name) to false
            else -> throw ImportFormatException("暂不支持该压缩包格式，请导入 TXT、Word (.docx)、Markdown、EPUB 或作品 JSON")
        }
    }
    val content = decodeTextBytes(bytes, limit) { throw ImportFormatException("文件过大，请分卷导入") }
    return importBook(content, name) to json
}

internal fun ContentResolver.writeManuscript(uri: Uri, target: Book, format: ExportFormat) {
    val stream = checkNotNull(openOutputStream(uri, "wt"))
    if (format == ExportFormat.CHAPTERS) target.exportChapters(stream)
    else
        stream.bufferedWriter().use {
            it.write(
                when (format) {
                    ExportFormat.CHAPTERS -> error("需要 ZIP 输出流")
                    ExportFormat.JSON -> target.json().toString()
                    ExportFormat.MARKDOWN -> target.markdown()
                    ExportFormat.TXT -> target.txt()
                }
            )
        }
}
