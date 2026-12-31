package com.findvideo.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.UUID
import kotlin.math.abs

@Serializable
data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis()
)

@Serializable
data class BrowserBookmarkEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class SavedBrowserTab(
    val id: String,
    val title: String,
    val url: String,
    val desktopModeOverride: Boolean? = null
)

@Serializable
data class SavedBrowserSession(
    val tabs: List<SavedBrowserTab> = emptyList(),
    val activeTabId: String = ""
)

@Serializable
data class HomeShortcutEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val badgeText: String = "",
    val colorHex: Long = 0xFF2563EBL
)

class BrowserDataStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("findvideo_browser_data", Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<BrowserHistoryEntry>> = _history.asStateFlow()

    private val _bookmarks = MutableStateFlow(loadBookmarks())
    val bookmarks: StateFlow<List<BrowserBookmarkEntry>> = _bookmarks.asStateFlow()

    private val _homeShortcuts = MutableStateFlow(loadHomeShortcuts())
    val homeShortcuts: StateFlow<List<HomeShortcutEntry>> = _homeShortcuts.asStateFlow()

    private fun loadHistory(): List<BrowserHistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(BrowserHistoryEntry.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun loadBookmarks(): List<BrowserBookmarkEntry> {
        val raw = prefs.getString(KEY_BOOKMARKS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(BrowserBookmarkEntry.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun loadHomeShortcuts(): List<HomeShortcutEntry> {
        if (!prefs.getBoolean(KEY_SHORTCUTS_INIT, false)) {
            val defaults = defaultHomeShortcuts()
            val encoded = json.encodeToString(ListSerializer(HomeShortcutEntry.serializer()), defaults)
            prefs.edit()
                .putString(KEY_HOME_SHORTCUTS, encoded)
                .putBoolean(KEY_SHORTCUTS_INIT, true)
                .apply()
            return defaults
        }
        val raw = prefs.getString(KEY_HOME_SHORTCUTS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(HomeShortcutEntry.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun saveHistory(list: List<BrowserHistoryEntry>) {
        val encoded = json.encodeToString(ListSerializer(BrowserHistoryEntry.serializer()), list)
        prefs.edit().putString(KEY_HISTORY, encoded).apply()
        _history.value = list
    }

    private fun saveBookmarks(list: List<BrowserBookmarkEntry>) {
        val encoded = json.encodeToString(ListSerializer(BrowserBookmarkEntry.serializer()), list)
        prefs.edit().putString(KEY_BOOKMARKS, encoded).apply()
        _bookmarks.value = list
    }

    private fun saveHomeShortcuts(list: List<HomeShortcutEntry>) {
        val encoded = json.encodeToString(ListSerializer(HomeShortcutEntry.serializer()), list)
        prefs.edit()
            .putString(KEY_HOME_SHORTCUTS, encoded)
            .putBoolean(KEY_SHORTCUTS_INIT, true)
            .apply()
        _homeShortcuts.value = list
    }

    fun recordVisit(url: String, title: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty() || cleanUrl.startsWith("about:", ignoreCase = true)) return
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) return

        val cleanTitle = title.trim().ifEmpty { cleanUrl }
        val updated = buildList {
            add(BrowserHistoryEntry(url = cleanUrl, title = cleanTitle, visitedAt = System.currentTimeMillis()))
            _history.value.forEach { entry ->
                if (!entry.url.equals(cleanUrl, ignoreCase = false)) {
                    add(entry)
                }
            }
        }.take(MAX_HISTORY_ITEMS)
        saveHistory(updated)
    }

    fun deleteHistory(url: String) {
        saveHistory(_history.value.filterNot { it.url == url })
    }

    fun clearHistory() {
        saveHistory(emptyList())
    }

    fun addBookmark(title: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty() || cleanUrl.startsWith("about:", ignoreCase = true)) return
        val cleanTitle = title.trim().ifEmpty { cleanUrl }
        val existing = _bookmarks.value.firstOrNull { it.url == cleanUrl }
        val updated = buildList {
            add(
                BrowserBookmarkEntry(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    title = cleanTitle,
                    url = cleanUrl,
                    createdAt = System.currentTimeMillis()
                )
            )
            _bookmarks.value.forEach { bm ->
                if (bm.url != cleanUrl) add(bm)
            }
        }
        saveBookmarks(updated)
    }

    fun removeBookmark(id: String) {
        saveBookmarks(_bookmarks.value.filterNot { it.id == id })
    }

    fun removeBookmarkByUrl(url: String) {
        saveBookmarks(_bookmarks.value.filterNot { it.url == url })
    }

    fun isBookmarked(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return _bookmarks.value.any { it.url == url }
    }

    fun addOrUpdateShortcut(
        title: String,
        url: String,
        existingId: String? = null
    ): HomeShortcutEntry {
        val normalizedUrl = normalizeShortcutUrl(url)
        val cleanTitle = title.trim().ifEmpty {
            runCatching { URI(normalizedUrl).host?.removePrefix("www.") }.getOrNull().orEmpty()
                .ifBlank { normalizedUrl }
        }
        val entry = HomeShortcutEntry(
            id = existingId ?: UUID.randomUUID().toString(),
            title = cleanTitle,
            url = normalizedUrl,
            badgeText = deriveBadgeText(cleanTitle, normalizedUrl),
            colorHex = deriveBadgeColor(normalizedUrl)
        )
        val current = _homeShortcuts.value.toMutableList()
        val matchIdx = when {
            existingId != null -> current.indexOfFirst { it.id == existingId }
            else -> current.indexOfFirst { canonicalUrlKey(it.url) == canonicalUrlKey(normalizedUrl) }
        }
        if (matchIdx >= 0) {
            val prevId = current[matchIdx].id
            current[matchIdx] = entry.copy(id = prevId)
        } else {
            current.add(entry)
        }
        saveHomeShortcuts(current)
        return if (matchIdx >= 0) current[matchIdx] else entry
    }

    fun removeShortcut(id: String): Pair<Int, HomeShortcutEntry>? {
        val current = _homeShortcuts.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val removed = current.removeAt(idx)
        saveHomeShortcuts(current)
        return idx to removed
    }

    fun removeShortcutByUrl(url: String): Pair<Int, HomeShortcutEntry>? {
        val targetKey = canonicalUrlKey(url)
        val current = _homeShortcuts.value.toMutableList()
        val idx = current.indexOfFirst { canonicalUrlKey(it.url) == targetKey }
        if (idx < 0) return null
        val removed = current.removeAt(idx)
        saveHomeShortcuts(current)
        return idx to removed
    }

    fun restoreShortcut(entry: HomeShortcutEntry, index: Int) {
        val current = _homeShortcuts.value.toMutableList()
        if (current.any { it.id == entry.id }) return
        val insertAt = index.coerceIn(0, current.size)
        current.add(insertAt, entry)
        saveHomeShortcuts(current)
    }

    fun resetDefaultShortcuts() {
        saveHomeShortcuts(defaultHomeShortcuts())
    }

    fun hasShortcutForUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val key = canonicalUrlKey(url)
        return _homeShortcuts.value.any { canonicalUrlKey(it.url) == key }
    }

    fun loadSession(): SavedBrowserSession? {
        val raw = prefs.getString(KEY_SESSION, null).orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            json.decodeFromString(SavedBrowserSession.serializer(), raw)
        }.getOrNull()
    }

    fun saveSession(
        tabs: List<SavedBrowserTab>,
        activeTabId: String,
        synchronous: Boolean = false
    ) {
        val session = SavedBrowserSession(tabs = tabs, activeTabId = activeTabId)
        val encoded = json.encodeToString(SavedBrowserSession.serializer(), session)
        val editor = prefs.edit().putString(KEY_SESSION, encoded)
        if (synchronous) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    companion object {
        private const val KEY_HISTORY = "browser_history_v1"
        private const val KEY_BOOKMARKS = "browser_bookmarks_v1"
        private const val KEY_HOME_SHORTCUTS = "browser_home_shortcuts_v1"
        private const val KEY_SHORTCUTS_INIT = "browser_home_shortcuts_init_v1"
        private const val KEY_SESSION = "browser_session_v1"
        private const val MAX_HISTORY_ITEMS = 200

        private val FALLBACK_PALETTE = listOf(
            0xFF2563EBL,
            0xFF0D9488L,
            0xFF7C3AEDL,
            0xFFEA580CL,
            0xFFDB2777L,
            0xFF4F46E5L,
            0xFF0284C7L,
            0xFF16A34AL
        )

        fun defaultHomeShortcuts(): List<HomeShortcutEntry> = listOf(
            HomeShortcutEntry(
                id = "default_x",
                title = "X",
                url = "https://x.com/home",
                badgeText = "X",
                colorHex = 0xFF000000L
            ),
            HomeShortcutEntry(
                id = "default_bilibili",
                title = "B站",
                url = "https://www.bilibili.com/",
                badgeText = "B",
                colorHex = 0xFFFB7299L
            ),
            HomeShortcutEntry(
                id = "default_youtube",
                title = "YouTube",
                url = "https://m.youtube.com/",
                badgeText = "Y",
                colorHex = 0xFFE11D48L
            ),
            HomeShortcutEntry(
                id = "default_douyin",
                title = "抖音",
                url = "https://www.douyin.com/",
                badgeText = "抖",
                colorHex = 0xFF1E293BL
            ),
            HomeShortcutEntry(
                id = "default_xiaohongshu",
                title = "小红书",
                url = "https://www.xiaohongshu.com/",
                badgeText = "红",
                colorHex = 0xFFD32F2FL
            )
        )

        fun normalizeShortcutUrl(raw: String): String {
            val clean = raw.trim()
            if (clean.isEmpty()) return ""
            return if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
                clean
            } else {
                "https://$clean"
            }
        }

        fun canonicalUrlKey(url: String): String =
            normalizeShortcutUrl(url).trimEnd('/').lowercase()

        fun deriveBadgeText(title: String, url: String): String {
            val lowerUrl = url.lowercase()
            when {
                "x.com" in lowerUrl || "twitter.com" in lowerUrl -> return "X"
                "bilibili.com" in lowerUrl || "b23.tv" in lowerUrl -> return "B"
                "youtube.com" in lowerUrl || "youtu.be" in lowerUrl -> return "Y"
                "douyin.com" in lowerUrl -> return "抖"
                "xiaohongshu.com" in lowerUrl || "xhslink." in lowerUrl -> return "红"
            }
            val firstTitleChar = title.trim().firstOrNull { !it.isWhitespace() }
            if (firstTitleChar != null) {
                return firstTitleChar.uppercaseChar().toString()
            }
            val host = runCatching { URI(normalizeShortcutUrl(url)).host }.getOrNull().orEmpty()
                .removePrefix("www.")
                .removePrefix("m.")
            val firstHostChar = host.firstOrNull { it.isLetterOrDigit() }
            return firstHostChar?.uppercaseChar()?.toString() ?: "网"
        }

        fun deriveBadgeColor(url: String): Long {
            val lowerUrl = url.lowercase()
            return when {
                "x.com" in lowerUrl || "twitter.com" in lowerUrl -> 0xFF000000L
                "bilibili.com" in lowerUrl || "b23.tv" in lowerUrl -> 0xFFFB7299L
                "youtube.com" in lowerUrl || "youtu.be" in lowerUrl -> 0xFFE11D48L
                "douyin.com" in lowerUrl -> 0xFF1E293BL
                "xiaohongshu.com" in lowerUrl || "xhslink." in lowerUrl -> 0xFFD32F2FL
                else -> {
                    val host = runCatching { URI(normalizeShortcutUrl(url)).host }.getOrNull().orEmpty()
                        .removePrefix("www.")
                        .lowercase()
                    val idx = abs(host.hashCode()) % FALLBACK_PALETTE.size
                    FALLBACK_PALETTE[idx]
                }
            }
        }
    }
}
