package com.findvideo.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class PlatformType(val id: String, val displayName: String, val folderName: String) {
    X("x", "X (Twitter)", "X"),
    YOUTUBE("youtube", "YouTube", "YouTube"),
    BILIBILI("bilibili", "哔哩哔哩", "Bilibili"),
    DOUYIN("douyin", "抖音", "抖音"),
    XIAOHONGSHU("xiaohongshu", "小红书", "小红书");

    companion object {
        fun fromId(id: String): PlatformType =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: X
    }
}

@Serializable
data class LoginRequestDto(
    val password: String
)

@Serializable
data class AuthStatusDto(
    val authenticated: Boolean = false
)

@Serializable
data class ParseRequestDto(
    val text: String
)

@Serializable
data class MediaItemDto(
    val token: String,
    val type: String,
    val label: String,
    @SerialName("preview_url") val previewUrl: String,
    @SerialName("download_url") val downloadUrl: String,
    val filename: String,
    val ext: String,
    val width: Int? = null,
    val height: Int? = null,
    val duration: Double? = null,
    @SerialName("size_hint") val sizeHint: String? = null,
    @SerialName("live_video_token") val liveVideoToken: String? = null,
    @SerialName("live_video_download_url") val liveVideoDownloadUrl: String? = null
)

@Serializable
data class ParseResultDto(
    val platform: String,
    @SerialName("platform_label") val platformLabel: String,
    @SerialName("source_url") val sourceUrl: String,
    @SerialName("content_kind") val contentKind: String,
    @SerialName("content_kind_label") val contentKindLabel: String,
    val title: String,
    val author: String = "",
    @SerialName("author_avatar") val authorAvatar: String? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    val images: List<MediaItemDto> = emptyList(),
    val videos: List<MediaItemDto> = emptyList(),
    val audios: List<MediaItemDto> = emptyList(),
    val notice: String? = null
)

@Serializable
data class XVideoVariant(
    val label: String,
    val url: String,
    val bitrate: Long = 0L,
    val sizeBytes: Long? = null,
    val audioUrl: String? = null
)

@Serializable
data class SettingsUpdateRequestDto(
    @SerialName("bilibili_cookie") val bilibiliCookie: String? = null
)

@Serializable
data class XMediaEntry(
    val kind: String,
    val thumbnailUrl: String = "",
    val url: String,
    val ext: String = "jpg",
    val width: Int = 0,
    val height: Int = 0,
    val durationMillis: Long = 0L,
    val variants: List<XVideoVariant> = emptyList()
)

@Serializable
data class XTweetBundle(
    val tweetId: String = "",
    val author: String = "x_user",
    val text: String = "",
    val media: List<XMediaEntry> = emptyList(),
    val videoIdHints: List<String> = emptyList(),
    val thumbnailHints: List<String> = emptyList(),
    val durationMillisHint: Long = 0L,
    val hasVideoElement: Boolean = false
)

object PlatformDetector {
    private val supportedPattern = Regex(
        """https?://[^\s"'<>]*(?:x\.com|twitter\.com|t\.co|youtube\.com|youtu\.be|bilibili\.com|b23\.tv|bili2233\.cn|douyin\.com|iesdouyin\.com|xiaohongshu\.com|xhslink\.com|xhslink\.cn)[^\s"'<>]*""",
        RegexOption.IGNORE_CASE
    )

    fun extractSupportedUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = supportedPattern.find(text) ?: return null
        return match.value.trimEnd('.', ',', ';', '!', '?', '，', '。', '！', '？', '）', '】', '》')
    }

    fun detectBackendPlatformLabel(url: String): String? {
        val lower = url.lowercase()
        return when {
            "youtube.com" in lower || "youtu.be" in lower -> "YouTube"
            "bilibili.com" in lower || "b23.tv" in lower || "bili2233.cn" in lower -> "哔哩哔哩"
            "douyin.com" in lower || "iesdouyin.com" in lower -> "抖音"
            "xiaohongshu.com" in lower || "xhslink.com" in lower || "xhslink.cn" in lower -> "小红书"
            "x.com" in lower || "twitter.com" in lower || "t.co" in lower -> "X (Twitter)"
            else -> null
        }
    }

    fun isXDomain(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val lower = url.lowercase()
        return lower.startsWith("about:") ||
            "x.com" in lower ||
            "twitter.com" in lower ||
            "t.co" in lower ||
            "twimg.com" in lower ||
            "accounts.google.com" in lower ||
            "appleid.apple.com" in lower
    }

    fun isBilibiliDomain(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        return "bilibili.com" in lower ||
            "b23.tv" in lower ||
            "bili2233.cn" in lower ||
            "hdslb.com" in lower ||
            "biligame.com" in lower ||
            "passport.bilibili.com" in lower
    }

    fun isInAppBrowserDomain(url: String?): Boolean = isXDomain(url) || isBilibiliDomain(url)
}
