package com.findvideo.app

import com.findvideo.app.data.prefs.BrowserDataStore
import com.findvideo.app.data.prefs.HomeShortcutEntry
import com.findvideo.app.data.prefs.SavedBrowserSession
import com.findvideo.app.data.prefs.SavedBrowserTab
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDataStoreHelpersTest {

    @Test
    fun defaultHomeShortcuts_containsExpectedFiveSites() {
        val defaults = BrowserDataStore.defaultHomeShortcuts()
        assertEquals(5, defaults.size)
        assertEquals(listOf("X", "B站", "YouTube", "抖音", "小红书"), defaults.map { it.title })
    }

    @Test
    fun normalizeShortcutUrl_addsHttpsSchemeWhenMissing() {
        assertEquals("https://example.com", BrowserDataStore.normalizeShortcutUrl("  example.com  "))
        assertEquals("http://192.168.1.2:8000", BrowserDataStore.normalizeShortcutUrl("http://192.168.1.2:8000"))
        assertEquals("https://x.com/home", BrowserDataStore.normalizeShortcutUrl("https://x.com/home"))
        assertEquals("", BrowserDataStore.normalizeShortcutUrl("   "))
    }

    @Test
    fun deriveBadgeTextAndColor_handlesKnownAndCustomSites() {
        assertEquals("X", BrowserDataStore.deriveBadgeText("首页 / X", "https://x.com/home"))
        assertEquals("B", BrowserDataStore.deriveBadgeText("哔哩哔哩", "https://www.bilibili.com/"))
        assertEquals("知", BrowserDataStore.deriveBadgeText("知乎", "https://www.zhihu.com/"))
        assertEquals("G", BrowserDataStore.deriveBadgeText("", "https://github.com/"))

        val color1 = BrowserDataStore.deriveBadgeColor("https://example.com/page1")
        val color2 = BrowserDataStore.deriveBadgeColor("https://www.example.com/page2")
        assertEquals(color1, color2)
        assertEquals(0xFF000000L, BrowserDataStore.deriveBadgeColor("https://x.com/home"))
    }

    @Test
    fun savedSessionAndShortcut_serializeRoundTrip() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val session = SavedBrowserSession(
            tabs = listOf(
                SavedBrowserTab(id = "t1", title = "主页", url = "about:home"),
                SavedBrowserTab(id = "t2", title = "X", url = "https://x.com/home", desktopModeOverride = false)
            ),
            activeTabId = "t2"
        )
        val encodedSession = json.encodeToString(SavedBrowserSession.serializer(), session)
        val decodedSession = json.decodeFromString(SavedBrowserSession.serializer(), encodedSession)
        assertEquals(session, decodedSession)

        val shortcut = HomeShortcutEntry(
            id = "s1",
            title = "GitHub",
            url = "https://github.com",
            badgeText = "G",
            colorHex = 0xFF2563EBL
        )
        val encodedShortcut = json.encodeToString(HomeShortcutEntry.serializer(), shortcut)
        val decodedShortcut = json.decodeFromString(HomeShortcutEntry.serializer(), encodedShortcut)
        assertEquals(shortcut, decodedShortcut)

        assertTrue(
            BrowserDataStore.canonicalUrlKey("https://Example.com/") ==
                BrowserDataStore.canonicalUrlKey("example.com")
        )
    }
}
