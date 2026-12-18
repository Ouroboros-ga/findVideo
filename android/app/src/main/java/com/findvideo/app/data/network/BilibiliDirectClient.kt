package com.findvideo.app.data.network

import android.webkit.CookieManager
import com.findvideo.app.data.model.XMediaEntry
import com.findvideo.app.data.model.XVideoVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.TreeMap
import kotlin.math.roundToLong

sealed class BiliExtractResult {
    data class Video(
        val title: String,
        val author: String,
        val thumbnailUrl: String,
        val durationMillis: Long,
        val referer: String,
        val variants: List<XVideoVariant>,
        val isLoggedIn: Boolean
    ) : BiliExtractResult()

    data class Images(
        val title: String,
        val author: String,
        val referer: String,
        val entries: List<XMediaEntry>
    ) : BiliExtractResult()
}

class BilibiliDirectClient(
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile
    private var cachedKeys: Pair<String, String>? = null
    @Volatile
    private var keysFetchedAt: Long = 0L

    fun getMergedBilibiliCookie(): String {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return ""
        val merged = linkedMapOf<String, String>()
        listOf(
            "https://www.bilibili.com",
            "https://m.bilibili.com",
            "https://api.bilibili.com"
        ).forEach { domain ->
            val raw = runCatching { cm.getCookie(domain) }.getOrNull().orEmpty()
            raw.split(";").forEach { part ->
                val piece = part.trim()
                val eq = piece.indexOf('=')
                if (eq > 0) {
                    val name = piece.substring(0, eq).trim()
                    val value = piece.substring(eq + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        merged[name] = value
                    }
                }
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun hasLoggedInSession(): Boolean {
        val cookie = getMergedBilibiliCookie()
        return cookie.split(";").any { it.trim().startsWith("SESSDATA=") && it.trim().length > "SESSDATA=".length }
    }

    suspend fun extractFromPageUrl(pageUrl: String): Result<BiliExtractResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cookie = getMergedBilibiliCookie()
            val isLoggedIn = hasLoggedInSession()
            val resolvedUrl = resolveIfShortUrl(pageUrl, cookie)

            val dynMatch = DYNAMIC_RE.find(resolvedUrl)
            if (dynMatch != null) {
                return@runCatching extractDynamicImages(dynMatch.groupValues[1], cookie)
            }

            val bangumiMatch = BANGUMI_RE.find(resolvedUrl)
            if (bangumiMatch != null) {
                val prefix = bangumiMatch.groupValues[1].lowercase()
                val numId = bangumiMatch.groupValues[2]
                return@runCatching extractBangumi(prefix, numId, resolvedUrl, cookie, isLoggedIn)
            }

            val videoMatch = VIDEO_RE.find(resolvedUrl)
                ?: throw IllegalStateException("请先进入具体的 B站视频、番剧或图文动态页面后再点击下载")

            val bvidOrAv = videoMatch.groupValues[1]
            val pageNum = PAGE_PARAM_RE.find(resolvedUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            extractStandardVideo(bvidOrAv, pageNum, cookie, isLoggedIn)
        }
    }

    private fun resolveIfShortUrl(url: String, cookie: String): String {
        val lower = url.lowercase()
        if ("b23.tv" !in lower && "bili2233.cn" !in lower) return url
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .build()
        httpClient.newCall(req).execute().use { resp ->
            return resp.request.url.toString()
        }
    }

    private fun getJson(url: String, referer: String, cookie: String): JsonObject {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", referer)
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || raw.isBlank()) {
                throw IllegalStateException("B站接口返回 HTTP ${resp.code}")
            }
            return json.parseToJsonElement(raw).jsonObject
        }
    }

    private fun extractDynamicImages(dynamicId: String, cookie: String): BiliExtractResult.Images {
        val referer = "https://t.bilibili.com/$dynamicId"
        val root = getJson(
            "https://api.bilibili.com/x/polymer/web-dynamic/v1/detail?id=$dynamicId",
            referer = "https://t.bilibili.com/",
            cookie = cookie
        )
        val item = root["data"]?.asObjOrNull()?.get("item")?.asObjOrNull()
            ?: throw IllegalStateException("未读取到 B站动态详情（可能需要登录或动态不存在）")
        val modules = item["modules"]?.asObjOrNull()
        val author = modules?.get("module_author")?.asObjOrNull()?.str("name").orEmpty().ifBlank { "bilibili" }
        val modDyn = modules?.get("module_dynamic")?.asObjOrNull()
        val major = modDyn?.get("major")?.asObjOrNull()
        val opus = major?.get("opus")?.asObjOrNull()
        val title = opus?.str("title")?.ifBlank { null }
            ?: opus?.get("summary")?.asObjOrNull()?.str("text")?.ifBlank { null }
            ?: modDyn?.get("desc")?.asObjOrNull()?.str("text")?.ifBlank { null }
            ?: "B站图文动态"

        val urls = linkedSetOf<String>()
        fun collectFromMajor(m: JsonObject?) {
            if (m == null) return
            when (m.str("type")) {
                "MAJOR_TYPE_DRAW" -> {
                    m["draw"]?.asObjOrNull()?.get("items")?.asArrOrNull()?.forEach { el ->
                        val src = el.asObjOrNull()?.str("src")
                        if (!src.isNullOrBlank()) urls.add(stripResizeSuffix(src))
                    }
                }
                "MAJOR_TYPE_OPUS" -> {
                    m["opus"]?.asObjOrNull()?.get("pics")?.asArrOrNull()?.forEach { el ->
                        val u = el.asObjOrNull()?.str("url")
                        if (!u.isNullOrBlank()) urls.add(stripResizeSuffix(u))
                    }
                }
            }
        }
        collectFromMajor(major)
        if (urls.isEmpty()) {
            val origMajor = item["orig"]?.asObjOrNull()?.get("modules")?.asObjOrNull()
                ?.get("module_dynamic")?.asObjOrNull()?.get("major")?.asObjOrNull()
            collectFromMajor(origMajor)
        }
        require(urls.isNotEmpty()) { "当前动态未包含可下载的图文原图" }

        val entries = urls.map { origUrl ->
            val cleanExt = origUrl.substringAfterLast('/', "").substringBefore('?').substringAfterLast('.', "jpg")
                .lowercase().let { if (it == "jpeg") "jpg" else if (it in setOf("jpg", "png", "webp", "gif")) it else "jpg" }
            XMediaEntry(
                kind = "image",
                thumbnailUrl = origUrl,
                url = origUrl,
                ext = cleanExt
            )
        }
        return BiliExtractResult.Images(title = title, author = author, referer = referer, entries = entries)
    }

    private fun extractStandardVideo(
        bvidOrAv: String,
        pageNum: Int,
        cookie: String,
        isLoggedIn: Boolean
    ): BiliExtractResult.Video {
        val query = if (bvidOrAv.startsWith("BV", ignoreCase = true)) {
            "bvid=$bvidOrAv"
        } else {
            "aid=${bvidOrAv.drop(2)}"
        }
        val referer = "https://www.bilibili.com/video/$bvidOrAv"
        val viewRoot = getJson("https://api.bilibili.com/x/web-interface/view?$query", referer, cookie)
        val code = viewRoot["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            throw IllegalStateException(viewRoot.str("message") ?: "获取视频详情失败（code=$code）")
        }
        val data = viewRoot["data"]?.asObjOrNull() ?: throw IllegalStateException("视频详情数据为空")
        val realBvid = data.str("bvid").ifBlank { bvidOrAv }
        val baseTitle = data.str("title").ifBlank { "Bilibili_$realBvid" }
        val author = data["owner"]?.asObjOrNull()?.str("name").orEmpty().ifBlank { "bilibili" }
        val pic = stripResizeSuffix(data.str("pic"))
        val pages = data["pages"]?.asArrOrNull()
        val chosenPage = pages?.getOrNull(pageNum - 1)?.asObjOrNull() ?: pages?.firstOrNull()?.asObjOrNull()
        val cid = chosenPage?.get("cid")?.jsonPrimitive?.longOrNull ?: data["cid"]?.jsonPrimitive?.longOrNull
            ?: throw IllegalStateException("未能获取视频 CID")
        val partName = chosenPage?.str("part").orEmpty()
        val fullTitle = if ((pages?.size ?: 0) > 1 && partName.isNotBlank()) "${baseTitle}_P${pageNum}_$partName" else baseTitle
        val durationSec = chosenPage?.get("duration")?.jsonPrimitive?.doubleOrNull
            ?: data["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0

        val params = TreeMap<String, String>().apply {
            put("bvid", realBvid)
            put("cid", cid.toString())
            put("qn", "120")
            put("fnval", "4048")
            put("fnver", "0")
            put("fourk", "1")
            if (!isLoggedIn) {
                put("try_look", "1")
            }
        }
        val signedQuery = signWbi(params, cookie)
        val playRoot = getJson(
            "https://api.bilibili.com/x/player/wbi/playurl?$signedQuery",
            referer = "https://www.bilibili.com/video/$realBvid",
            cookie = cookie
        )
        val playCode = playRoot["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (playCode != 0) {
            throw IllegalStateException(playRoot.str("message") ?: "获取视频播放流失败（code=$playCode）")
        }
        val playData = playRoot["data"]?.asObjOrNull() ?: throw IllegalStateException("播放流数据为空")
        val variants = buildVariantsFromPlayData(playData, durationSec)
        if (variants.isEmpty()) {
            throw IllegalStateException(
                if (isLoggedIn) "当前账号无权播放该视频或仅限移动端客户端"
                else "未登录或无大会员权限，请先在浏览页登录 B站账号后再试"
            )
        }
        return BiliExtractResult.Video(
            title = fullTitle,
            author = author,
            thumbnailUrl = pic,
            durationMillis = (durationSec * 1000.0).roundToLong(),
            referer = "https://www.bilibili.com/video/$realBvid",
            variants = variants,
            isLoggedIn = isLoggedIn
        )
    }

    private fun extractBangumi(
        prefix: String,
        numId: String,
        pageUrl: String,
        cookie: String,
        isLoggedIn: Boolean
    ): BiliExtractResult.Video {
        val seasonQuery = if (prefix == "ep") "ep_id=$numId" else "season_id=$numId"
        val seasonRoot = getJson(
            "https://api.bilibili.com/pgc/view/web/season?$seasonQuery",
            referer = "https://www.bilibili.com/",
            cookie = cookie
        )
        if ((seasonRoot["code"]?.jsonPrimitive?.intOrNull ?: -1) != 0) {
            throw IllegalStateException(seasonRoot.str("message") ?: "获取番剧信息失败")
        }
        val result = seasonRoot["result"]?.asObjOrNull() ?: throw IllegalStateException("番剧信息为空")
        val episodes = result["episodes"]?.asArrOrNull().orEmpty()
        val targetEp = if (prefix == "ep") {
            episodes.firstOrNull { it.asObjOrNull()?.get("id")?.jsonPrimitive?.longOrNull?.toString() == numId }
                ?.asObjOrNull()
        } else {
            episodes.firstOrNull()?.asObjOrNull()
        } ?: throw IllegalStateException("未找到对应剧集信息")

        val epId = targetEp["id"]?.jsonPrimitive?.longOrNull ?: numId.toLong()
        val cid = targetEp["cid"]?.jsonPrimitive?.longOrNull ?: throw IllegalStateException("未找到剧集 CID")
        val title = listOf(result.str("season_title"), targetEp.str("show_title").ifBlank { targetEp.str("long_title") })
            .filter { it.isNotBlank() }
            .joinToString("_")
            .ifBlank { "Bilibili_Bangumi_$epId" }
        val pic = stripResizeSuffix(targetEp.str("cover").ifBlank { result.str("cover") })
        val durationSec = (targetEp["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0) / 1000.0

        val playUrl = "https://api.bilibili.com/pgc/player/web/v2/playurl?ep_id=$epId&cid=$cid&qn=120&fnval=4048&fnver=0&fourk=1"
        val playRoot = getJson(playUrl, referer = pageUrl, cookie = cookie)
        val playData = playRoot["result"]?.asObjOrNull()?.get("video_info")?.asObjOrNull()
            ?: playRoot["result"]?.asObjOrNull()
            ?: playRoot["data"]?.asObjOrNull()
            ?: throw IllegalStateException(playRoot.str("message") ?: "获取番剧播放流失败（可能需要大会员）")

        val variants = buildVariantsFromPlayData(playData, durationSec)
        if (variants.isEmpty()) {
            throw IllegalStateException("未能提取番剧视频流，请确认已在浏览页登录有权限的 B站账号")
        }
        return BiliExtractResult.Video(
            title = title,
            author = "bilibili_pgc",
            thumbnailUrl = pic,
            durationMillis = (durationSec * 1000.0).roundToLong(),
            referer = "https://www.bilibili.com/",
            variants = variants,
            isLoggedIn = isLoggedIn
        )
    }

    private fun buildVariantsFromPlayData(playData: JsonObject, durationSec: Double): List<XVideoVariant> {
        val dash = playData["dash"]?.asObjOrNull()
        val variants = mutableListOf<XVideoVariant>()

        if (dash != null) {
            // Pick highest-bitrate AAC audio track (codec id mp4a) so Android MediaMuxer merges reliably
            val audios = dash["audio"]?.asArrOrNull().orEmpty().mapNotNull { it.asObjOrNull() }
            val bestAudio = audios.sortedByDescending { it["bandwidth"]?.jsonPrimitive?.longOrNull ?: 0L }.firstOrNull()
            val audioUrl = bestAudio?.let { pickStreamUrl(it) }
            val audioBw = bestAudio?.get("bandwidth")?.jsonPrimitive?.longOrNull ?: 0L

            val videos = dash["video"]?.asArrOrNull().orEmpty().mapNotNull { it.asObjOrNull() }
            val grouped = videos.groupBy { it["id"]?.jsonPrimitive?.intOrNull ?: 0 }
            grouped.entries
                .filter { it.key > 0 }
                .sortedByDescending { it.key }
                .forEach { (qn, list) ->
                    // Prefer AVC (7) > HEVC (12) > AV1 (13) for maximum mobile player compatibility
                    val chosen = list.sortedBy { stream ->
                        when (stream["codecid"]?.jsonPrimitive?.intOrNull) {
                            7 -> 0
                            12 -> 1
                            13 -> 2
                            else -> 3
                        }
                    }.firstOrNull() ?: return@forEach
                    val videoUrl = pickStreamUrl(chosen) ?: return@forEach
                    val videoBw = chosen["bandwidth"]?.jsonPrimitive?.longOrNull ?: 0L
                    val estSize = if (durationSec > 0.0 && (videoBw + audioBw) > 0L) {
                        (((videoBw + audioBw) / 8.0) * durationSec).roundToLong()
                    } else null
                    val label = QUALITY_LABELS[qn] ?: "${chosen["height"]?.jsonPrimitive?.intOrNull ?: qn}P"
                    variants.add(
                        XVideoVariant(
                            label = label,
                            url = videoUrl,
                            bitrate = videoBw,
                            sizeBytes = estSize,
                            audioUrl = audioUrl
                        )
                    )
                }
        }

        if (variants.isEmpty()) {
            val durls = playData["durl"]?.asArrOrNull().orEmpty()
            val firstDurl = durls.firstOrNull()?.asObjOrNull()
            val directUrl = firstDurl?.str("url")
            if (!directUrl.isNullOrBlank()) {
                variants.add(
                    XVideoVariant(
                        label = QUALITY_LABELS[playData["quality"]?.jsonPrimitive?.intOrNull ?: 32] ?: "MP4",
                        url = directUrl,
                        bitrate = 0L,
                        sizeBytes = firstDurl["size"]?.jsonPrimitive?.longOrNull,
                        audioUrl = null
                    )
                )
            }
        }
        return variants
    }

    private fun pickStreamUrl(obj: JsonObject): String? {
        val primary = obj.str("baseUrl").ifBlank { obj.str("base_url") }.ifBlank { obj.str("url") }
        if (primary.isNotBlank()) return primary
        val backups = obj["backupUrl"]?.asArrOrNull() ?: obj["backup_url"]?.asArrOrNull()
        return backups?.firstOrNull()?.jsonPrimitive?.content
    }

    private fun signWbi(params: TreeMap<String, String>, cookie: String): String {
        val (imgKey, subKey) = getWbiKeys(cookie)
        val rawKey = imgKey + subKey
        val mixinKey = buildString {
            MIXIN_KEY_ENC_TAB.forEach { idx ->
                if (idx < rawKey.length) append(rawKey[idx])
            }
        }.take(32)

        params["wts"] = (System.currentTimeMillis() / 1000L).toString()
        val encoded = params.entries.joinToString("&") { (k, v) ->
            val cleanV = v.filter { it !in "!'()*" }
            "${urlEncode(k)}=${urlEncode(cleanV)}"
        }
        val md5 = MessageDigest.getInstance("MD5")
            .digest((encoded + mixinKey).toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$encoded&w_rid=$md5"
    }

    private fun getWbiKeys(cookie: String): Pair<String, String> {
        val now = System.currentTimeMillis()
        val existing = cachedKeys
        if (existing != null && now - keysFetchedAt < 10 * 60 * 1000L) {
            return existing
        }
        val root = getJson("https://api.bilibili.com/x/web-interface/nav", "https://www.bilibili.com/", cookie)
        val wbiImg = root["data"]?.asObjOrNull()?.get("wbi_img")?.asObjOrNull()
            ?: throw IllegalStateException("获取 B站 WBI 密钥失败")
        val imgUrl = wbiImg.str("img_url")
        val subUrl = wbiImg.str("sub_url")
        val imgKey = imgUrl.substringAfterLast('/').substringBefore('.')
        val subKey = subUrl.substringAfterLast('/').substringBefore('.')
        val pair = imgKey to subKey
        cachedKeys = pair
        keysFetchedAt = now
        return pair
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun stripResizeSuffix(url: String): String {
        val clean = url.trim().let {
            when {
                it.startsWith("//") -> "https:$it"
                it.startsWith("http://") -> "https://${it.removePrefix("http://")}"
                else -> it
            }
        }
        return AT_SUFFIX_RE.replace(clean, "")
    }

    private fun JsonElement.asObjOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement.asArrOrNull(): JsonArray? = this as? JsonArray
    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

        private val VIDEO_RE = Regex("""/video/(BV[0-9A-Za-z]+|av\d+)""", RegexOption.IGNORE_CASE)
        private val BANGUMI_RE = Regex("""/bangumi/play/(ep|ss)(\d+)""", RegexOption.IGNORE_CASE)
        private val DYNAMIC_RE = Regex("""(?:t\.bilibili\.com/|bilibili\.com/(?:opus|dynamic)/)(\d+)""", RegexOption.IGNORE_CASE)
        private val PAGE_PARAM_RE = Regex("""[?&]p=(\d+)""", RegexOption.IGNORE_CASE)
        private val AT_SUFFIX_RE = Regex("""@[^/?#]+$""")

        private val MIXIN_KEY_ENC_TAB = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
        )

        private val QUALITY_LABELS = mapOf(
            127 to "8K 超高清",
            126 to "杜比视界",
            125 to "HDR 真彩",
            120 to "4K 超清",
            116 to "1080P60",
            112 to "1080P+",
            80 to "1080P",
            64 to "720P",
            32 to "480P",
            16 to "360P"
        )
    }
}
