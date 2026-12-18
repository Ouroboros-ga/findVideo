package com.findvideo.app.data.storage

import com.findvideo.app.data.model.PlatformType

object FilenameGenerator {
    private val tcoRegex = Regex("""https?://t\.co/[A-Za-z0-9]+""", RegexOption.IGNORE_CASE)
    private val illegalCharsRegex = Regex("""[\\/:*?"<>|\r\n\t]+""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun cleanTitleStem(
        rawText: String?,
        platform: PlatformType,
        author: String = "",
        shortId: String = "",
        maxLength: Int = 30
    ): String {
        val withoutTco = tcoRegex.replace(rawText.orEmpty(), "")
        val cleaned = multiSpaceRegex.replace(
            illegalCharsRegex.replace(withoutTco, " "),
            " "
        ).trim(' ', '.')

        if (cleaned.isNotEmpty()) {
            val truncated = if (cleaned.length > maxLength) {
                cleaned.take(maxLength).trimEnd(' ', '.')
            } else {
                cleaned
            }
            if (truncated.isNotEmpty()) return truncated
        }

        val safeAuthor = multiSpaceRegex.replace(
            illegalCharsRegex.replace(author, " "),
            "_"
        ).trim('_', ' ', '.').ifEmpty { "user" }.take(14)

        val safeId = shortId.filter { it.isLetterOrDigit() }.takeLast(6).ifEmpty { "item" }
        return "${platform.folderName}_${safeAuthor}_${safeId}"
    }

    fun buildFilename(
        stem: String,
        ext: String,
        index: Int? = null,
        isBgm: Boolean = false
    ): String {
        val safeStem = illegalCharsRegex.replace(stem, " ").trim(' ', '.').ifEmpty { "media" }
        val cleanExt = ext.trimStart('.').lowercase().ifEmpty { "bin" }
        return when {
            isBgm -> "${safeStem}_BGM.$cleanExt"
            index != null -> "${safeStem}_${index.toString().padStart(2, '0')}.$cleanExt"
            else -> "${safeStem}.$cleanExt"
        }
    }

    fun deduplicate(desiredName: String, exists: (String) -> Boolean): String {
        if (!exists(desiredName)) return desiredName
        val dotIdx = desiredName.lastIndexOf('.')
        val stem = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var counter = 2
        while (true) {
            val candidate = "$stem ($counter)$ext"
            if (!exists(candidate)) return candidate
            counter++
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes < kb -> "$bytes B"
            bytes < mb -> String.format("%.2f KB", bytes / kb)
            bytes < gb -> String.format("%.2f MB", bytes / mb)
            else -> String.format("%.2f GB", bytes / gb)
        }
    }
}
