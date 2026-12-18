package com.findvideo.app

import com.findvideo.app.data.model.PlatformDetector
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

        assertNull(PlatformDetector.extractSupportedUrl("纯文本没有链接"))
    }

    @Test
    fun isXDomain_identifiesExternalHandoffTargets() {
        assertTrue(PlatformDetector.isXDomain("https://x.com/home"))
        assertTrue(PlatformDetector.isXDomain("https://mobile.x.com/i/status/1"))
        assertFalse(PlatformDetector.isXDomain("https://www.youtube.com/watch?v=123"))
        assertFalse(PlatformDetector.isXDomain("https://www.bilibili.com/video/BV1xx"))
    }
}
