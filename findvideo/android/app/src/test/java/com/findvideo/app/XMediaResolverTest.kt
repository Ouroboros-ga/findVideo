package com.findvideo.app

import com.findvideo.app.data.network.XMediaResolver
import com.findvideo.app.data.network.XObservedStreamStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XMediaResolverTest {

    @Test
    fun parseVmapXml_decodesUrlsAndSortsByBitrate() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <vmap:VMAP xmlns:vmap="http://www.iab.net/videosuite/vmap" xmlns:tw="http://twitter.com/schema/videoVMapV2.xsd">
              <tw:videoVariants>
                <tw:videoVariant url="https%3A%2F%2Fvideo.twimg.com%2Famplify_video%2F123%2Fvid%2Favc1%2F640x360%2Flow.mp4" content_type="video/mp4" bit_rate="832000" />
                <tw:videoVariant url="https%3A%2F%2Fvideo.twimg.com%2Famplify_video%2F123%2Fvid%2Favc1%2F1280x720%2Fhigh.mp4" content_type="video/mp4" bit_rate="2176000" />
                <tw:videoVariant url="https%3A%2F%2Fvideo.twimg.com%2Famplify_video%2F123%2Fpl%2Fmaster.m3u8" content_type="application/x-mpegURL" />
              </tw:videoVariants>
            </vmap:VMAP>
        """.trimIndent()

        val variants = XMediaResolver.parseVmapXml(xml)
        assertEquals(2, variants.size)
        assertEquals("720P", variants[0].label)
        assertEquals("https://video.twimg.com/amplify_video/123/vid/avc1/1280x720/high.mp4", variants[0].url)
        assertEquals("360P", variants[1].label)
    }

    @Test
    fun parseHlsMasterPlaylist_resolvesAudioAndRelativeUrls() {
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio-128",URI="audio/128.m3u8"
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=800000,BANDWIDTH=950000,RESOLUTION=640x360,AUDIO="audio-128"
            360p/index.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2100000,BANDWIDTH=2500000,RESOLUTION=1280x720,AUDIO="audio-128"
            720p/index.m3u8
        """.trimIndent()

        val variants = XMediaResolver.parseHlsMasterPlaylist(
            playlist,
            "https://video.twimg.com/amplify_video/999/pl/master.m3u8"
        )
        assertEquals(2, variants.size)
        assertEquals("720P", variants[0].label)
        assertEquals("https://video.twimg.com/amplify_video/999/pl/720p/index.m3u8", variants[0].url)
        assertEquals("https://video.twimg.com/amplify_video/999/pl/audio/128.m3u8", variants[0].audioUrl)
    }

    @Test
    fun parseHlsMediaPlaylist_extractsInitMapSegmentsAndKey() {
        val media = """
            #EXTM3U
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:3.0,
            seg_000.m4s
            #EXTINF:3.0,
            seg_001.m4s
        """.trimIndent()

        val parsed = XMediaResolver.parseHlsMediaPlaylist(
            media,
            "https://video.twimg.com/amplify_video/999/pl/720p/index.m3u8"
        )
        assertEquals("https://video.twimg.com/amplify_video/999/pl/720p/init.mp4", parsed.initSegmentUrl)
        assertEquals(2, parsed.segmentUrls.size)
        assertEquals("https://video.twimg.com/amplify_video/999/pl/720p/seg_000.m4s", parsed.segmentUrls[0])
        assertEquals("NONE", parsed.encryptionMethod)
    }

    @Test
    fun parseSyndicationTweetJson_extractsUnifiedCardAndLegacyVmap() {
        val unifiedJson = """
            {
              "text": "https://t.co/abc",
              "user": { "screen_name": "brand", "name": "Brand" },
              "card": {
                "name": "unified_card",
                "binding_values": {
                  "unified_card": {
                    "string_value": "{\"media_entities\":{\"3_1\":{\"type\":\"video\",\"media_url_https\":\"https://pbs.twimg.com/amplify_video_thumb/111/img/a.jpg\",\"original_info\":{\"width\":1280,\"height\":720},\"video_info\":{\"duration_millis\":129000,\"variants\":[{\"content_type\":\"video/mp4\",\"bitrate\":2176000,\"url\":\"https://video.twimg.com/amplify_video/111/vid/avc1/1280x720/hi.mp4\"}]}}},\"destination_objects\":{\"d1\":{\"data\":{\"url_data\":{\"vanity\":\"example.com\"}}}}}"
                  }
                }
              }
            }
        """.trimIndent()

        val bundle1 = XMediaResolver.parseSyndicationTweetJson(unifiedJson, "1901234567890123456")
        assertNotNull(bundle1)
        assertEquals("example.com", bundle1?.text)
        assertEquals(1, bundle1?.media?.size)
        assertEquals(129000L, bundle1?.media?.first()?.durationMillis)

        val vmapJson = """
            {
              "text": "Ad",
              "user": { "screen_name": "ads" },
              "card": {
                "name": "promo_video_website",
                "binding_values": [
                  { "key": "amplify_url_vmap", "value": { "string_value": "https://amp.twimg.com/vmap/222.vmap" } },
                  { "key": "content_duration_seconds", "value": { "string_value": "187" } }
                ]
              }
            }
        """.trimIndent()

        val bundle2 = XMediaResolver.parseSyndicationTweetJson(vmapJson, "1902223334445556667")
        assertNotNull(bundle2)
        assertEquals("https://amp.twimg.com/vmap/222.vmap", bundle2?.media?.first()?.url)
        assertEquals(187000L, bundle2?.media?.first()?.durationMillis)
    }

    @Test
    fun observedStreamStore_matchesVideoIdAndIgnoresSegments() {
        val store = XObservedStreamStore()
        store.observe("https://video.twimg.com/amplify_video/555111/pl/master.m3u8", nowMs = 1000L)
        store.observe("https://video.twimg.com/amplify_video/555111/vid/avc1/1280x720/full.mp4?tag=12", nowMs = 1100L)
        store.observe("https://video.twimg.com/amplify_video/555111/vid/avc1/seg_001.m4s", nowMs = 1200L)
        store.observe("https://video.twimg.com/amplify_video/555111/vid/avc1/chunk.ts", nowMs = 1300L)

        val matched = store.findForHints(
            videoIds = emptyList(),
            thumbnails = listOf("https://pbs.twimg.com/amplify_video_thumb/555111/img/abc?format=jpg&name=small")
        )
        assertEquals(2, matched.size)
        assertTrue(matched[0].endsWith("full.mp4?tag=12"))
        assertTrue(matched[1].endsWith("master.m3u8"))

        assertNull(store.findMostRecent(maxAgeMs = 1000L, nowMs = 5000L))
        assertNotNull(store.findMostRecent(maxAgeMs = 5000L, nowMs = 2000L))
    }
}
