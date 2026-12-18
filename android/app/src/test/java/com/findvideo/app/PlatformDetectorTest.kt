package com.findvideo.app

import com.findvideo.app.data.local.DownloadEntity
import com.findvideo.app.data.local.DownloadStatus
import com.findvideo.app.data.model.DownloadRecordMatcher
import com.findvideo.app.data.model.MediaItemDto
import com.findvideo.app.data.model.PlatformDetector
import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.model.XMediaEntry
import com.findvideo.app.data.model.XVideoVariant
import com.findvideo.app.data.prefs.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformDetectorTest {

    @Test
    fun extractSupportedUrl_findsMessyShareUrls() {
        val douyin = "8.92 复制打开抖音 https://v.douyin.com/iRNBxyz/ 看看"
        assertEquals("https://v.douyin.com/iRNBxyz/", PlatformDetector.extractSupportedUrl(douyin))

        val xhs = "小红书笔记 https://xhslink.com/a/demo123。"
        assertEquals("https://xhslink.com/a/demo123", PlatformDetector.extractSupportedUrl(xhs))

        val xhsCn = "小红书短链 http://xhslink.cn/o/abc999 分享"
        assertEquals("http://xhslink.cn/o/abc999", PlatformDetector.extractSupportedUrl(xhsCn))

        assertNull(PlatformDetector.extractSupportedUrl("纯文本没有链接"))
    }

    @Test
    fun isXDomainAndBilibiliDomain_identifyInAppTargets() {
        assertTrue(PlatformDetector.isXDomain("https://x.com/home"))
        assertTrue(PlatformDetector.isXDomain("https://mobile.x.com/i/status/1"))
        assertFalse(PlatformDetector.isXDomain("https://www.youtube.com/watch?v=123"))
        assertFalse(PlatformDetector.isXDomain("https://www.bilibili.com/video/BV1xx"))

        assertTrue(PlatformDetector.isBilibiliDomain("https://m.bilibili.com/video/BV1xx"))
        assertTrue(PlatformDetector.isBilibiliDomain("https://t.bilibili.com/123456"))
        assertFalse(PlatformDetector.isBilibiliDomain("https://www.youtube.com/watch?v=123"))

        assertTrue(PlatformDetector.isInAppBrowserDomain("https://m.bilibili.com/"))
        assertTrue(PlatformDetector.isBilibiliDomain("https://space.bilibili.com/1"))
        assertTrue(PlatformDetector.isInAppBrowserDomain("https://x.com/home"))
        assertFalse(PlatformDetector.isInAppBrowserDomain("https://www.douyin.com/video/1"))
    }

    @Test
    fun normalizeServerUrl_defaultsToHttpsForPublicDomains() {
        assertEquals("https://ai.zsitai.xyz", SettingsStore.normalizeServerUrl("ai.zsitai.xyz/"))
        assertEquals("http://192.168.1.50:8000", SettingsStore.normalizeServerUrl("192.168.1.50:8000/"))
        assertEquals("https://ai.zsitai.xyz", SettingsStore.DEFAULT_PUBLIC_URL)
    }

    @Test
    fun downloadRecordMatcher_tracksPerQualityAndLegacyUrls() {
        val bvUrl = "https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333.1007"
        assertEquals("bv1xx411c7md", DownloadRecordMatcher.canonicalBiliPageId(bvUrl))
        assertEquals("bv1xx411c7md:p3", DownloadRecordMatcher.canonicalBiliPageId("https://www.bilibili.com/video/BV1xx411c7mD?p=3"))

        val hdVariant = XVideoVariant(label = "1080P 高清", url = "https://upos-sz-mirror.bilivideo.com/hd.m4s?token=abc")
        val sdVariant = XVideoVariant(label = "480P", url = "https://upos-sz-mirror.bilivideo.com/sd.m4s?token=abc")
        val hdKey = DownloadRecordMatcher.videoVariantKey(PlatformType.BILIBILI, bvUrl, hdVariant)
        val sdKey = DownloadRecordMatcher.videoVariantKey(PlatformType.BILIBILI, bvUrl, sdVariant)

        // Fresh signed CDN URL on same Bilibili video + quality must still match by sourceKey
        val refreshedHdVariant = hdVariant.copy(url = "https://upos-sz-mirror.bilivideo.com/hd.m4s?token=xyz_new")
        val refreshedHdKey = DownloadRecordMatcher.videoVariantKey(PlatformType.BILIBILI, "https://www.bilibili.com/video/BV1xx411c7mD/", refreshedHdVariant)
        assertEquals(hdKey, refreshedHdKey)

        val completed = listOf(
            DownloadEntity(
                id = 1L,
                url = hdVariant.url,
                platform = "bilibili",
                mediaType = "video",
                mimeType = "video/mp4",
                filename = "demo_1080p.mp4",
                status = DownloadStatus.COMPLETED,
                sourceKey = hdKey
            ),
            DownloadEntity(
                id = 2L,
                url = "https://pbs.twimg.com/media/AbCdEf.jpg?format=jpg&name=orig",
                platform = "x",
                mediaType = "image",
                mimeType = "image/jpeg",
                filename = "x_photo.jpg",
                status = DownloadStatus.COMPLETED,
                sourceKey = null
            )
        )

        assertTrue(DownloadRecordMatcher.isDownloaded(completed, refreshedHdVariant.url, refreshedHdKey))
        assertFalse(DownloadRecordMatcher.isDownloaded(completed, sdVariant.url, sdKey))

        // Legacy record without sourceKey still matches via normalized URL
        val xEntry = XMediaEntry(kind = "image", url = "https://pbs.twimg.com/media/AbCdEf.jpg?format=jpg&name=large")
        val xKey = DownloadRecordMatcher.mediaEntryKey(PlatformType.X, xEntry)
        assertTrue(DownloadRecordMatcher.isDownloaded(completed, xEntry.url, xKey))

        // Parser item keys differentiate items by type/label/filename
        val item1 = MediaItemDto(token = "t1", type = "image", label = "原图 1", previewUrl = "/p1", downloadUrl = "/d1", filename = "a_01.jpg", ext = "jpg")
        val item2 = MediaItemDto(token = "t2", type = "image", label = "原图 2", previewUrl = "/p2", downloadUrl = "/d2", filename = "a_02.jpg", ext = "jpg")
        assertFalse(
            DownloadRecordMatcher.parserItemKey(PlatformType.XIAOHONGSHU, "https://www.xiaohongshu.com/explore/123?xsec=1", item1) ==
                DownloadRecordMatcher.parserItemKey(PlatformType.XIAOHONGSHU, "https://www.xiaohongshu.com/explore/123?xsec=2", item2)
        )
    }
}
