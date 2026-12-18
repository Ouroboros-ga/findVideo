package com.findvideo.app.data.model

import com.findvideo.app.data.local.DownloadEntity

object DownloadRecordMatcher {
    private val biliBvRegex = Regex("""(BV[0-9A-Za-z]+)""", RegexOption.IGNORE_CASE)
    private val biliAvRegex = Regex("""/(av\d+)""", RegexOption.IGNORE_CASE)
    private val biliEpSsRegex = Regex("""/(?:bangumi/play/)((?:ep|ss)\d+)""", RegexOption.IGNORE_CASE)
    private val biliPageRegex = Regex("""[?&]p=(\d+)""", RegexOption.IGNORE_CASE)
    private val biliResizeRegex = Regex("""@\d+w.*$""", RegexOption.IGNORE_CASE)

    fun normalizeMediaUrl(url: String?): String {
        val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return ""
        val withoutFragment = raw.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?')
        val cleaned = if ("hdslb.com" in withoutQuery.lowercase()) {
            withoutQuery.replace(biliResizeRegex, "")
        } else {
            withoutQuery
        }
        return cleaned.trimEnd('/').lowercase()
    }

    fun canonicalBiliPageId(pageUrl: String?): String {
        val raw = pageUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return ""
        val pagePart = biliPageRegex.find(raw)?.groupValues?.getOrNull(1)
            ?.takeIf { it != "1" }
            ?.let { ":p$it" }
            .orEmpty()

        biliBvRegex.find(raw)?.groupValues?.getOrNull(1)?.let { bv ->
            return "${bv.lowercase()}$pagePart"
        }
        biliAvRegex.find(raw)?.groupValues?.getOrNull(1)?.let { av ->
            return "${av.lowercase()}$pagePart"
        }
        biliEpSsRegex.find(raw)?.groupValues?.getOrNull(1)?.let { ep ->
            return ep.lowercase()
        }
        return normalizeMediaUrl(raw)
    }

    fun videoVariantKey(platform: PlatformType, referer: String?, variant: XVideoVariant): String {
        return if (platform == PlatformType.BILIBILI) {
            "bili:vid:${canonicalBiliPageId(referer)}|${variant.label.trim()}"
        } else {
            "${platform.id}:vid:${normalizeMediaUrl(variant.url)}"
        }
    }

    fun mediaEntryKey(platform: PlatformType, entry: XMediaEntry): String {
        val target = entry.variants.firstOrNull()?.url ?: entry.url
        return "${platform.id}:${entry.kind}:${normalizeMediaUrl(target)}"
    }

    fun parserItemKey(platform: PlatformType, sourceUrl: String, item: MediaItemDto): String {
        return "parser:${platform.id}:${normalizeMediaUrl(sourceUrl)}|${item.type}|${item.label}|${item.filename}"
    }

    fun isDownloaded(
        completed: List<DownloadEntity>,
        url: String,
        sourceKey: String?
    ): Boolean {
        if (completed.isEmpty()) return false
        val normalizedTarget = normalizeMediaUrl(url)
        return completed.any { entity ->
            (!sourceKey.isNullOrBlank() && entity.sourceKey == sourceKey) ||
                (normalizedTarget.isNotEmpty() && normalizeMediaUrl(entity.url) == normalizedTarget)
        }
    }
}
