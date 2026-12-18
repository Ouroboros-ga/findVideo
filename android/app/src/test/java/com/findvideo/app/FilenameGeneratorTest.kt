package com.findvideo.app

import com.findvideo.app.data.model.PlatformType
import com.findvideo.app.data.storage.FilenameGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FilenameGeneratorTest {

    @Test
    fun cleanTitleStem_stripsTcoAndIllegalChars() {
        val raw = "春日摄影/测试:标题* https://t.co/AbCdEf123"
        val stem = FilenameGenerator.cleanTitleStem(
            rawText = raw,
            platform = PlatformType.X,
            author = "alice",
            shortId = "18999999"
        )
        assertFalse(stem.contains("t.co"))
        assertFalse(stem.contains("/"))
        assertFalse(stem.contains(":"))
        assertFalse(stem.contains("*"))
    }

    @Test
    fun cleanTitleStem_fallsBackWhenEmpty() {
        val stem = FilenameGenerator.cleanTitleStem(
            rawText = "https://t.co/OnlyLink",
            platform = PlatformType.X,
            author = "alice",
            shortId = "123456789"
        )
        assertEquals("X_alice_456789", stem)
    }

    @Test
    fun buildFilename_andDeduplicate() {
        assertEquals("测试_01.jpg", FilenameGenerator.buildFilename("测试", "jpg", index = 1))
        assertEquals("测试_BGM.mp3", FilenameGenerator.buildFilename("测试", "mp3", isBgm = true))

        val existing = setOf("测试.jpg", "测试 (2).jpg")
        val next = FilenameGenerator.deduplicate("测试.jpg") { it in existing }
        assertEquals("测试 (3).jpg", next)
    }
}
