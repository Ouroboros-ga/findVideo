package com.findvideo.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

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

    companion object {
        private const val KEY_HISTORY = "browser_history_v1"
        private const val KEY_BOOKMARKS = "browser_bookmarks_v1"
        private const val MAX_HISTORY_ITEMS = 200
    }
}
