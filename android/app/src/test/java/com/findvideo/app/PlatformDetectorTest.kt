package com.findvideo.app

import com.findvideo.app.data.model.PlatformDetector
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
}
