package com.findvideo.app.data.network

import android.webkit.CookieManager
import com.findvideo.app.data.model.XMediaEntry
import com.findvideo.app.data.model.XTweetBundle
import com.findvideo.app.data.model.XVideoVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.roundToLong
import org.xml.sax.InputSource

data class HlsMediaPlaylist(
    val initSegmentUrl: String?,
    val segmentUrls: List<String>,
    val encryptionMethod: String?
)

/**
 * Thread-safe passive cache of X video stream URLs observed via WebView network requests.
 */
class XObservedStreamStore(
    private val maxRecent: Int = 80
) {
    private data class ObservedStream(
        val url: String,
        val videoId: String?,
        val priority: Int,
        val observedAtMs: Long
    )

    private val byVideoId = ConcurrentHashMap<String, CopyOnWriteArrayList<ObservedStream>>()
    private val recent = ArrayDeque<ObservedStream>()
    private val recentLock = Any()

    fun observe(url: String?, nowMs: Long = System.currentTimeMillis()) {
        val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val lower = raw.lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')

        val isAllowedHost = "video.twimg.com" in lower || "amp.twimg.com" in lower || "pbs.twimg.com" in lower
        if (!isAllowedHost) return

        // Ignore individual media segments
        if (pathOnly.endsWith(".ts") || pathOnly.endsWith(".m4s") || pathOnly.endsWith(".aac") || "/seg" in pathOnly) {
            return
        }

        val priority = when {
            pathOnly.endsWith(".mp4") && ("/vid/" in pathOnly || "/tweet_video/" in pathOnly) -> 3
            XMediaResolver.isVmapUrl(raw) -> 2
            XMediaResolver.isHlsUrl(raw) -> 1
            else -> return
        }

        val videoId = XMediaResolver.extractVideoId(raw)
        val entry = ObservedStream(raw, videoId, priority, nowMs)

        if (!videoId.isNullOrBlank()) {
            val list = byVideoId.computeIfAbsent(videoId) { CopyOnWriteArrayList() }
            if (list.none { it.url == raw }) {
                list.add(entry)
            }
        }

        synchronized(recentLock) {
            if (recent.none { it.url == raw }) {
                recent.addLast(entry)
                while (recent.size > maxRecent) {
                    recent.removeFirst()
                }
            }
        }
    }

    fun findForHints(videoIds: List<String>, thumbnails: List<String>): List<String> {
        val candidates = mutableListOf<ObservedStream>()
        val ids = LinkedHashSet<String>()
        ids.addAll(videoIds.filter { it.isNotBlank() })
        for (thumb in thumbnails) {
            XMediaResolver.extractVideoId(thumb)?.let { ids.add(it) }
        }
        for (id in ids) {
            byVideoId[id]?.let { candidates.addAll(it) }
        }
        if (candidates.isEmpty()) return emptyList()
        return candidates
            .distinctBy { it.url }
            .sortedWith(
                compareByDescending<ObservedStream> { it.priority }
                    .thenByDescending { resolutionScore(it.url) }
                    .thenByDescending { it.observedAtMs }
            )
            .map { it.url }
    }

    fun findMostRecent(maxAgeMs: Long = 15_000L, nowMs: Long = System.currentTimeMillis()): String? {
        synchronized(recentLock) {
            return recent
                .asReversed()
                .filter { nowMs - it.observedAtMs <= maxAgeMs }
                .sortedWith(
                    compareByDescending<ObservedStream> { it.priority }
                        .thenByDescending { it.observedAtMs }
                )
                .firstOrNull()
                ?.url
        }
    }

    private fun resolutionScore(url: String): Int {
        val m = RESOLUTION_REGEX.find(url) ?: return 0
        val w = m.groupValues[1].toIntOrNull() ?: 0
        val h = m.groupValues[2].toIntOrNull() ?: 0
        return w * h
    }

    companion object {
        private val RESOLUTION_REGEX = Regex("""/vid/(?:avc1|hevc|mp4)?/?(\d+)x(\d+)/""", RegexOption.IGNORE_CASE)
    }
}

class XMediaResolver(
    private val httpClient: OkHttpClient
) {
    suspend fun resolveBundle(
        bundle: XTweetBundle,
        observedStreams: XObservedStreamStore
    ): XTweetBundle = withContext(Dispatchers.IO) {
        var working = bundle

        // 1. If DOM/JS didn't supply media, try passive observed streams, Syndication API, FxTwitter
        if (working.media.isEmpty()) {
            val matchedUrls = observedStreams.findForHints(working.videoIdHints, working.thumbnailHints)
            if (matchedUrls.isNotEmpty()) {
                val thumb = working.thumbnailHints.firstOrNull().orEmpty()
                val variants = matchedUrls.mapIndexed { idx, u ->
                    val label = when {
                        isHlsUrl(u) -> "HLS 高清"
                        isVmapUrl(u) -> "卡片视频"
                        else -> resolutionLabelFromUrl(u, 0, 0, idx)
                    }
                    XVideoVariant(label = label, url = u)
                }
                working = working.copy(
                    media = listOf(
                        XMediaEntry(
                            kind = "video",
                            thumbnailUrl = thumb,
                            url = variants.first().url,
                            ext = "mp4",
                            durationMillis = working.durationMillisHint,
                            variants = variants
                        )
                    )
                )
            }
        }

        if (working.media.isEmpty() && NUMERIC_TWEET_ID_REGEX.matches(working.tweetId)) {
            val fromSyndication = fetchSyndicationBundle(working.tweetId)
            if (fromSyndication != null && fromSyndication.media.isNotEmpty()) {
                working = fromSyndication.copy(
                    text = fromSyndication.text.ifBlank { working.text },
                    author = fromSyndication.author.ifBlank { working.author }
                )
            } else {
                val fromFx = fetchFxTwitterBundle(working.tweetId)
                if (fromFx != null && fromFx.media.isNotEmpty()) {
                    working = fromFx.copy(
                        text = fromFx.text.ifBlank { working.text },
                        author = fromFx.author.ifBlank { working.author }
                    )
                }
            }
        }

        if (working.media.isEmpty() && working.hasVideoElement) {
            val recentUrl = observedStreams.findMostRecent(15_000L)
            if (!recentUrl.isNullOrBlank()) {
                val label = when {
                    isHlsUrl(recentUrl) -> "HLS 高清"
                    isVmapUrl(recentUrl) -> "卡片视频"
                    else -> resolutionLabelFromUrl(recentUrl, 0, 0, 0)
                }
                working = working.copy(
                    media = listOf(
                        XMediaEntry(
                            kind = "video",
                            thumbnailUrl = working.thumbnailHints.firstOrNull().orEmpty(),
                            url = recentUrl,
                            ext = "mp4",
                            durationMillis = working.durationMillisHint,
                            variants = listOf(XVideoVariant(label = label, url = recentUrl))
                        )
                    )
                )
            }
        }

        // 2. Expand VMAP XML and HLS master playlists into playable/downloadable variants
        val resolvedMedia = working.media.map { entry ->
            if (entry.kind != "video" && entry.kind != "gif") return@map entry

            var variants = entry.variants.ifEmpty {
                listOf(XVideoVariant(label = "最佳画质", url = entry.url))
            }

            // Expand VMAP URLs
            val vmapVariant = variants.firstOrNull { isVmapUrl(it.url) }
            if (vmapVariant != null) {
                val xml = fetchText(vmapVariant.url)
                if (!xml.isNullOrBlank()) {
                    val parsed = parseVmapXml(xml)
                    if (parsed.isNotEmpty()) {
                        variants = parsed
                    }
                }
            }

            // If no direct MP4 variant exists, expand HLS master playlist
            val hasDirectMp4 = variants.any { !isHlsUrl(it.url) && !isVmapUrl(it.url) }
            if (!hasDirectMp4) {
                val hlsVariant = variants.firstOrNull { isHlsUrl(it.url) }
                if (hlsVariant != null) {
                    val playlist = fetchText(hlsVariant.url)
                    if (!playlist.isNullOrBlank()) {
                        val parsedHls = parseHlsMasterPlaylist(playlist, hlsVariant.url)
                        if (parsedHls.isNotEmpty()) {
                            variants = parsedHls
                        }
                    }
                }
            }

            entry.copy(
                url = variants.first().url,
                variants = variants
            )
        }

        working.copy(media = resolvedMedia)
    }

    private fun fetchText(url: String): String? = runCatching {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://x.com/")
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        if (!cookie.isNullOrBlank()) {
            builder.header("Cookie", cookie)
        }
        httpClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.string()
        }
    }.getOrNull()

    private fun fetchSyndicationBundle(tweetId: String): XTweetBundle? {
        val token = computeSyndicationToken(tweetId)
        val url = "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&lang=en&token=$token"
        val body = fetchText(url) ?: return null
        return parseSyndicationTweetJson(body, tweetId)
    }

    private fun fetchFxTwitterBundle(tweetId: String): XTweetBundle? {
        val url = "https://api.fxtwitter.com/i/status/$tweetId"
        val body = fetchText(url) ?: return null
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val tweet = root["tweet"]?.jsonObject ?: return@runCatching null
            val author = tweet["author"]?.jsonObject
            val screenName = author?.str("screen_name") ?: author?.str("name") ?: "x_user"
            val text = stripTco(tweet.str("text").orEmpty())
            val mediaObj = tweet["media"]?.jsonObject ?: return@runCatching null
            val items = mutableListOf<XMediaEntry>()

            val photos = mediaObj["photos"] as? JsonArray
            photos?.forEach { p ->
                val obj = p as? JsonObject ?: return@forEach
                val rawUrl = obj.str("url") ?: return@forEach
                items.add(
                    XMediaEntry(
                        kind = "image",
                        thumbnailUrl = rawUrl,
                        url = toOrigImageUrl(rawUrl),
                        ext = "jpg",
                        width = obj.int("width") ?: 0,
                        height = obj.int("height") ?: 0
                    )
                )
            }

            val videos = mediaObj["videos"] as? JsonArray
            videos?.forEach { v ->
                val obj = v as? JsonObject ?: return@forEach
                val rawVariants = obj["variants"] as? JsonArray ?: JsonArray(emptyList())
                val mp4s = mutableListOf<Pair<String, Long>>()
                val hls = mutableListOf<Pair<String, Long>>()
                for (rv in rawVariants) {
                    val vObj = rv as? JsonObject ?: continue
                    val vUrl = vObj.str("url") ?: continue
                    val ct = vObj.str("content_type").orEmpty().lowercase()
                    val br = vObj.long("bitrate") ?: 0L
                    if (isHlsUrl(vUrl) || "mpegurl" in ct) {
                        hls.add(vUrl to br)
                    } else if (ct.isEmpty() || "mp4" in ct) {
                        mp4s.add(vUrl to br)
                    }
                }
                if (mp4s.isEmpty() && hls.isEmpty()) {
                    val direct = obj.str("url")
                    if (!direct.isNullOrBlank()) {
                        if (isHlsUrl(direct)) hls.add(direct to 0L)
                        else mp4s.add(direct to (obj.long("bitrate") ?: 0L))
                    }
                }
                mp4s.sortByDescending { it.second }
                val w = obj.int("width") ?: 0
                val h = obj.int("height") ?: 0
                val durRaw = obj.double("duration") ?: 0.0
                val durMs = if (durRaw > 1000.0) durRaw.roundToLong() else (durRaw * 1000.0).roundToLong()
                val variants = if (mp4s.isNotEmpty()) {
                    mp4s.mapIndexed { idx, (u, br) ->
                        XVideoVariant(
                            label = resolutionLabelFromUrl(u, w, h, idx),
                            url = u,
                            bitrate = br
                        )
                    }
                } else {
                    hls.map { (u, br) -> XVideoVariant(label = "HLS 高清", url = u, bitrate = br) }
                }
                if (variants.isNotEmpty()) {
                    items.add(
                        XMediaEntry(
                            kind = if (obj.str("type").equals("gif", true)) "gif" else "video",
                            thumbnailUrl = obj.str("thumbnail_url").orEmpty(),
                            url = variants.first().url,
                            ext = "mp4",
                            width = w,
                            height = h,
                            durationMillis = durMs,
                            variants = variants
                        )
                    )
                }
            }

            if (items.isEmpty()) null else XTweetBundle(tweetId, screenName, text, items)
        }.getOrNull()
    }

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val NUMERIC_TWEET_ID_REGEX = Regex("""^\d{15,22}$""")
        private val TCO_REGEX = Regex("""https?://t\.co/[A-Za-z0-9]+""", RegexOption.IGNORE_CASE)
        private val RESOLUTION_URL_REGEX = Regex("""/vid/(?:avc1|hevc|mp4)?/?(\d+)x(\d+)/""", RegexOption.IGNORE_CASE)
        private val VIDEO_ID_PATTERNS = listOf(
            Regex("""amplify_video/(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""ext_tw_video/(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""amplify_video_thumb/(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""ext_tw_video_thumb/(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""tweet_video/([A-Za-z0-9_-]+)(?:\.mp4|/|\?|$)""", RegexOption.IGNORE_CASE),
            Regex("""tweet_video_thumb/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        )
        private val VMAP_VARIANT_REGEX = Regex("""videoVariant\b([^>]*)""", RegexOption.IGNORE_CASE)
        private val VMAP_MEDIAFILE_REGEX = Regex("""<MediaFile[^>]*>(?:\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*|([\s\S]*?))</MediaFile>""", RegexOption.IGNORE_CASE)
        private val ATTR_URL_REGEX = Regex("""\burl=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val ATTR_BR_REGEX = Regex("""\bbit_?rate=["']?(\d+)["']?""", RegexOption.IGNORE_CASE)
        private val ATTR_CT_REGEX = Regex("""\bcontent_type=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val HLS_URI_REGEX = Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val HLS_GROUP_ID_REGEX = Regex("""GROUP-ID="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val HLS_AUDIO_ATTR_REGEX = Regex("""AUDIO="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val HLS_RES_ATTR_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
        private val HLS_AVG_BW_REGEX = Regex("""AVERAGE-BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        private val HLS_BW_REGEX = Regex("""(?:^|,)BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        private val HLS_KEY_METHOD_REGEX = Regex("""METHOD=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)

        fun isHlsUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val clean = url.substringBefore('?').substringBefore('#').lowercase()
            return clean.contains(".m3u8")
        }

        fun isVmapUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val clean = url.substringBefore('?').substringBefore('#').lowercase()
            return clean.contains(".vmap") || clean.contains("/vmap/")
        }

        fun extractVideoId(url: String?): String? {
            if (url.isNullOrBlank()) return null
            for (pattern in VIDEO_ID_PATTERNS) {
                val m = pattern.find(url)
                if (m != null && m.groupValues[1].isNotBlank()) {
                    return m.groupValues[1]
                }
            }
            return null
        }

        fun computeSyndicationToken(tweetId: String): String {
            val idVal = tweetId.toDoubleOrNull() ?: return "0"
            val raw = (idVal / 1e15) * PI
            val intPart = floor(raw).toLong()
            var fracPart = raw - intPart
            val digits = "0123456789abcdefghijklmnopqrstuvwxyz"
            val intStr = java.lang.Long.toString(intPart, 36)
            val sb = StringBuilder(intStr)
            if (fracPart > 0.0) {
                var count = 0
                while (fracPart > 1e-12 && count < 12) {
                    fracPart *= 36.0
                    val d = floor(fracPart).toInt().coerceIn(0, 35)
                    sb.append(digits[d])
                    fracPart -= d
                    count++
                }
            }
            return sb.toString().replace(Regex("[0.]"), "").ifEmpty { "0" }
        }

        fun resolutionLabelFromUrl(url: String, origW: Int = 0, origH: Int = 0, index: Int = 0): String {
            val m = RESOLUTION_URL_REGEX.find(url)
            if (m != null) {
                val w = m.groupValues[1].toIntOrNull() ?: 0
                val h = m.groupValues[2].toIntOrNull() ?: 0
                val shortSide = minOf(w, h)
                if (shortSide > 0) return "${shortSide}P"
            }
            if (origW > 0 && origH > 0) {
                return "${minOf(origW, origH)}P"
            }
            return if (index == 0) "最高清" else "清晰度 ${index + 1}"
        }

        private fun safeDecodeUrl(raw: String): String = runCatching {
            URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
        }.getOrDefault(raw)

        private fun resolveRelativeUrl(baseUrl: String, ref: String): String = runCatching {
            URI(baseUrl).resolve(ref).toString()
        }.getOrDefault(ref)

        private fun stripTco(text: String): String =
            TCO_REGEX.replace(text, "").replace(Regex("\\s+"), " ").trim()

        private fun toOrigImageUrl(url: String): String {
            return runCatching {
                val uri = URI(url)
                if (uri.host?.contains("pbs.twimg.com", ignoreCase = true) == true) {
                    val path = uri.path.orEmpty()
                    val query = uri.query.orEmpty()
                    val fmtMatch = Regex("(?:^|&)format=([^&]+)").find(query)
                    val extMatch = Regex("\\.([a-zA-Z0-9]+)$").find(path)
                    val fmt = (fmtMatch?.groupValues?.get(1) ?: extMatch?.groupValues?.get(1) ?: "jpg")
                        .lowercase()
                        .let { if (it == "jpeg") "jpg" else it }
                    val cleanPath = path.replace(Regex("\\.[a-zA-Z0-9]+$"), "")
                    "${uri.scheme}://${uri.authority}$cleanPath?format=$fmt&name=orig"
                } else {
                    url
                }
            }.getOrDefault(url)
        }

        fun parseVmapXml(xml: String): List<XVideoVariant> {
            data class RawVar(val url: String, val bitrate: Long, val contentType: String)
            val raw = mutableListOf<RawVar>()
            val seen = HashSet<String>()

            fun push(urlStr: String?, br: Long, ct: String?) {
                val decoded = safeDecodeUrl(urlStr?.trim().orEmpty())
                if (!decoded.startsWith("http://", true) && !decoded.startsWith("https://", true)) return
                if (!seen.add(decoded)) return
                raw.add(RawVar(decoded, br, ct.orEmpty().lowercase()))
            }

            runCatching {
                val factory = DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = true
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                }
                val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
                val nodes = doc.getElementsByTagName("*")
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i)
                    val local = (node.localName ?: node.nodeName ?: "").lowercase()
                    if (local == "videovariant" || local.endsWith(":videovariant")) {
                        val attrs = node.attributes
                        val u = attrs?.getNamedItem("url")?.nodeValue
                        val br = (attrs?.getNamedItem("bit_rate") ?: attrs?.getNamedItem("bitrate"))
                            ?.nodeValue?.toLongOrNull() ?: 0L
                        val ct = attrs?.getNamedItem("content_type")?.nodeValue
                        push(u, br, ct)
                    } else if (local == "mediafile" || local.endsWith(":mediafile")) {
                        val attrs = node.attributes
                        val br = attrs?.getNamedItem("bitrate")?.nodeValue?.toLongOrNull() ?: 0L
                        val ct = attrs?.getNamedItem("type")?.nodeValue
                        push(node.textContent, br, ct)
                    }
                }
            }

            if (raw.isEmpty()) {
                for (m in VMAP_VARIANT_REGEX.findAll(xml)) {
                    val attrs = m.groupValues[1]
                    val u = ATTR_URL_REGEX.find(attrs)?.groupValues?.get(1)
                    val br = ATTR_BR_REGEX.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val ct = ATTR_CT_REGEX.find(attrs)?.groupValues?.get(1)
                    push(u, br, ct)
                }
                for (m in VMAP_MEDIAFILE_REGEX.findAll(xml)) {
                    val body = m.groupValues[1].ifBlank { m.groupValues[2] }
                    push(body, 0L, null)
                }
            }

            val mp4s = raw.filter { !isHlsUrl(it.url) && ("mpegurl" !in it.contentType) && (".mp4" in it.url.lowercase() || "mp4" in it.contentType) }
                .sortedByDescending { it.bitrate }
            if (mp4s.isNotEmpty()) {
                return mp4s.mapIndexed { idx, v ->
                    XVideoVariant(
                        label = resolutionLabelFromUrl(v.url, 0, 0, idx),
                        url = v.url,
                        bitrate = v.bitrate
                    )
                }
            }

            val hls = raw.filter { isHlsUrl(it.url) || "mpegurl" in it.contentType }
            return hls.map { v ->
                XVideoVariant(
                    label = "HLS 高清",
                    url = v.url,
                    bitrate = v.bitrate
                )
            }
        }

        fun parseHlsMasterPlaylist(playlistText: String, baseUrl: String): List<XVideoVariant> {
            val lines = playlistText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.none { it.startsWith("#EXT-X-STREAM-INF:") }) {
                return if (lines.any { it.startsWith("#EXTINF:") }) {
                    listOf(XVideoVariant(label = "HLS 高清", url = baseUrl))
                } else {
                    emptyList()
                }
            }

            val audioGroups = mutableMapOf<String, String>()
            for (line in lines) {
                if (line.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in line) {
                    val groupId = HLS_GROUP_ID_REGEX.find(line)?.groupValues?.get(1)
                    val uri = HLS_URI_REGEX.find(line)?.groupValues?.get(1)
                    if (!groupId.isNullOrBlank() && !uri.isNullOrBlank() && groupId !in audioGroups) {
                        audioGroups[groupId] = resolveRelativeUrl(baseUrl, uri)
                    }
                }
            }

            data class HlsStream(val label: String, val url: String, val audioUrl: String?, val shortSide: Int, val bandwidth: Long)
            val streams = mutableListOf<HlsStream>()
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val nextUrl = lines.subList(i + 1, lines.size).firstOrNull { !it.startsWith("#") }
                    if (!nextUrl.isNullOrBlank()) {
                        val absUrl = resolveRelativeUrl(baseUrl, nextUrl)
                        val resMatch = HLS_RES_ATTR_REGEX.find(line)
                        val shortSide = if (resMatch != null) {
                            minOf(resMatch.groupValues[1].toIntOrNull() ?: 0, resMatch.groupValues[2].toIntOrNull() ?: 0)
                        } else 0
                        val bw = HLS_AVG_BW_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull()
                            ?: HLS_BW_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull()
                            ?: 0L
                        val audioGroup = HLS_AUDIO_ATTR_REGEX.find(line)?.groupValues?.get(1)
                        val audioUrl = audioGroup?.let { audioGroups[it] }
                        val label = if (shortSide > 0) "${shortSide}P" else "HLS"
                        streams.add(HlsStream(label, absUrl, audioUrl, shortSide, bw))
                    }
                }
                i++
            }

            return streams
                .sortedWith(compareByDescending<HlsStream> { it.shortSide }.thenByDescending { it.bandwidth })
                .distinctBy { it.shortSide to it.url }
                .map { s ->
                    XVideoVariant(
                        label = s.label,
                        url = s.url,
                        bitrate = s.bandwidth,
                        audioUrl = s.audioUrl
                    )
                }
        }

        fun parseHlsMediaPlaylist(playlistText: String, baseUrl: String): HlsMediaPlaylist {
            var initUrl: String? = null
            var encryptionMethod: String? = null
            val segments = mutableListOf<String>()
            for (rawLine in playlistText.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("#EXT-X-MAP:") -> {
                        val uri = HLS_URI_REGEX.find(line)?.groupValues?.get(1)
                        if (!uri.isNullOrBlank()) {
                            initUrl = resolveRelativeUrl(baseUrl, uri)
                        }
                    }
                    line.startsWith("#EXT-X-KEY:") -> {
                        val method = HLS_KEY_METHOD_REGEX.find(line)?.groupValues?.get(1)
                        if (!method.isNullOrBlank()) {
                            encryptionMethod = method.uppercase()
                        }
                    }
                    line.startsWith("#") -> Unit
                    else -> segments.add(resolveRelativeUrl(baseUrl, line))
                }
            }
            return HlsMediaPlaylist(initUrl, segments, encryptionMethod)
        }

        fun parseSyndicationTweetJson(jsonText: String, tweetId: String): XTweetBundle? {
            return runCatching {
                val root = json.parseToJsonElement(jsonText).jsonObject
                val user = root["user"]?.jsonObject
                val author = user?.str("screen_name") ?: user?.str("name") ?: "x_user"
                var text = stripTco(root.str("text").orEmpty())
                val items = mutableListOf<XMediaEntry>()

                val mediaDetails = root["mediaDetails"] as? JsonArray
                mediaDetails?.forEach { elem ->
                    val obj = elem as? JsonObject ?: return@forEach
                    extractMediaEntityFromJson(obj)?.let { items.add(it) }
                }

                if (items.isEmpty()) {
                    val card = root["card"]?.jsonObject
                    val bvMap = normalizeBindingValues(card?.get("binding_values"))

                    // Unified card
                    val rawUnified = getBindingString(bvMap, "unified_card")
                    if (!rawUnified.isNullOrBlank()) {
                        val unified = runCatching { json.parseToJsonElement(rawUnified).jsonObject }.getOrNull()
                        val mediaEntities = unified?.get("media_entities") as? JsonObject
                        mediaEntities?.values?.forEach { ent ->
                            val obj = ent as? JsonObject ?: return@forEach
                            extractMediaEntityFromJson(obj)?.let { items.add(it) }
                        }
                        if (text.isBlank()) {
                            val destObjs = unified?.get("destination_objects") as? JsonObject
                            destObjs?.values?.firstOrNull()?.let { d ->
                                val vanity = (d as? JsonObject)?.get("data")?.jsonObject
                                    ?.get("url_data")?.jsonObject?.str("vanity")
                                if (!vanity.isNullOrBlank()) text = vanity
                            }
                        }
                    }

                    // Legacy VMAP / stream card
                    if (items.isEmpty()) {
                        val streamUrl = getBindingString(bvMap, "amplify_url_vmap")
                            ?: getBindingString(bvMap, "player_stream_url")
                            ?: getBindingString(bvMap, "vmap_url")
                        if (!streamUrl.isNullOrBlank() && streamUrl.startsWith("http", true)) {
                            val thumbObj = listOf(
                                "player_image_original",
                                "player_image_x_large",
                                "player_image_large",
                                "player_image",
                                "player_image_small",
                                "thumbnail_image_original"
                            ).firstNotNullOfOrNull { k ->
                                (bvMap[k] as? JsonObject)?.get("image_value") as? JsonObject
                            }
                            val thumbUrl = thumbObj?.str("url")
                                ?.takeIf { "/player-placeholder" !in it }
                                .orEmpty()
                            val durSec = getBindingString(bvMap, "content_duration_seconds")?.toDoubleOrNull() ?: 0.0
                            val label = when {
                                isHlsUrl(streamUrl) -> "HLS 高清"
                                isVmapUrl(streamUrl) -> "卡片视频"
                                else -> resolutionLabelFromUrl(streamUrl)
                            }
                            items.add(
                                XMediaEntry(
                                    kind = "video",
                                    thumbnailUrl = thumbUrl,
                                    url = streamUrl,
                                    ext = "mp4",
                                    width = thumbObj?.int("width") ?: 0,
                                    height = thumbObj?.int("height") ?: 0,
                                    durationMillis = (durSec * 1000.0).roundToLong(),
                                    variants = listOf(XVideoVariant(label = label, url = streamUrl))
                                )
                            )
                        }
                    }

                    if (text.isBlank()) {
                        text = getBindingString(bvMap, "title")
                            ?: getBindingString(bvMap, "vanity_url")
                            ?: ""
                    }
                }

                if (items.isEmpty()) null else XTweetBundle(tweetId, author, text, items)
            }.getOrNull()
        }

        private fun extractMediaEntityFromJson(obj: JsonObject): XMediaEntry? {
            val type = obj.str("type").orEmpty().lowercase()
            if (type == "photo") {
                val rawUrl = obj.str("media_url_https") ?: obj.str("media_url") ?: return null
                val origInfo = obj["original_info"] as? JsonObject
                return XMediaEntry(
                    kind = "image",
                    thumbnailUrl = rawUrl,
                    url = toOrigImageUrl(rawUrl),
                    ext = "jpg",
                    width = origInfo?.int("width") ?: 0,
                    height = origInfo?.int("height") ?: 0
                )
            }
            if (type == "video" || type == "animated_gif" || type == "gif") {
                val vInfo = obj["video_info"] as? JsonObject ?: return null
                val rawVariants = vInfo["variants"] as? JsonArray ?: return null
                val mp4s = mutableListOf<Pair<String, Long>>()
                val hls = mutableListOf<Pair<String, Long>>()
                for (elem in rawVariants) {
                    val v = elem as? JsonObject ?: continue
                    val u = v.str("url") ?: continue
                    val ct = v.str("content_type").orEmpty().lowercase()
                    val br = v.long("bitrate") ?: 0L
                    if (isHlsUrl(u) || "mpegurl" in ct) {
                        hls.add(u to br)
                    } else if (ct.isEmpty() || "mp4" in ct) {
                        mp4s.add(u to br)
                    }
                }
                mp4s.sortByDescending { it.second }
                val origInfo = obj["original_info"] as? JsonObject
                val w = origInfo?.int("width") ?: 0
                val h = origInfo?.int("height") ?: 0
                val isGif = type == "animated_gif" || type == "gif"
                val variants = if (mp4s.isNotEmpty()) {
                    mp4s.mapIndexed { idx, (u, br) ->
                        XVideoVariant(
                            label = if (isGif) "GIF" else resolutionLabelFromUrl(u, w, h, idx),
                            url = u,
                            bitrate = br
                        )
                    }
                } else {
                    hls.map { (u, br) -> XVideoVariant(label = "HLS 高清", url = u, bitrate = br) }
                }
                if (variants.isEmpty()) return null
                return XMediaEntry(
                    kind = if (isGif) "gif" else "video",
                    thumbnailUrl = obj.str("media_url_https") ?: obj.str("media_url") ?: "",
                    url = variants.first().url,
                    ext = "mp4",
                    width = w,
                    height = h,
                    durationMillis = vInfo.long("duration_millis") ?: 0L,
                    variants = variants
                )
            }
            return null
        }

        private fun normalizeBindingValues(elem: JsonElement?): Map<String, JsonElement> {
            val map = LinkedHashMap<String, JsonElement>()
            when (elem) {
                is JsonArray -> {
                    for (item in elem) {
                        val obj = item as? JsonObject ?: continue
                        val k = obj.str("key") ?: continue
                        val v = obj["value"] ?: continue
                        map[k] = v
                    }
                }
                is JsonObject -> {
                    elem.forEach { (k, v) -> map[k] = v }
                }
                else -> Unit
            }
            return map
        }

        private fun getBindingString(bvMap: Map<String, JsonElement>, key: String): String? {
            val elem = bvMap[key] ?: return null
            return when (elem) {
                is JsonPrimitive -> elem.contentOrNull
                is JsonObject -> elem.str("string_value") ?: elem.str("scribe_value")
                else -> null
            }
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.int(key: String): Int? =
            (this[key] as? JsonPrimitive)?.intOrNull

        private fun JsonObject.long(key: String): Long? =
            (this[key] as? JsonPrimitive)?.longOrNull

        private fun JsonObject.double(key: String): Double? =
            (this[key] as? JsonPrimitive)?.doubleOrNull
    }
}
