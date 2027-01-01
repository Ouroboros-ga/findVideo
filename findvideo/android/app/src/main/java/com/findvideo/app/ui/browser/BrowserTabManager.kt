package com.findvideo.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.findvideo.app.data.model.PlatformDetector
import com.findvideo.app.data.model.XTweetBundle
import com.findvideo.app.data.network.XObservedStreamStore
import com.findvideo.app.data.prefs.BrowserDataStore
import com.findvideo.app.data.prefs.SavedBrowserTab
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.util.UUID

class ObservableWebView(
    context: Context,
    private val onScrollDelta: (scrollY: Int, oldScrollY: Int) -> Unit
) : WebView(context) {
    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollDelta(t, oldt)
    }
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "主页",
    val url: String = URL_HOME,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val desktopModeOverride: Boolean? = null
) {
    val isHomePage: Boolean
        get() = url == URL_HOME

    val isX: Boolean
        get() = !isHomePage && PlatformDetector.isXDomain(url)

    val isBilibili: Boolean
        get() = !isHomePage && PlatformDetector.isBilibiliDomain(url)

    val isDesktopMode: Boolean
        get() = desktopModeOverride ?: isBilibili

    companion object {
        const val URL_HOME = "about:home"
        const val URL_X_HOME = "https://x.com/home"
        const val URL_BILI_HOME = "https://www.bilibili.com/"
    }
}

class BrowserTabManager(
    private val context: Context,
    private val browserDataStore: BrowserDataStore,
    private val onTweetClicked: (XTweetBundle) -> Unit,
    private val onBiliDownloadClicked: (String) -> Unit,
    private val onPageVisited: (url: String, title: String) -> Unit = { _, _ -> }
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val desktopUaShimScript: String by lazy {
        context.assets.open("desktop_ua_shim.js").bufferedReader().use { it.readText() }
    }
    private val xInterceptorScript: String by lazy {
        context.assets.open("x_interceptor.js").bufferedReader().use { it.readText() }
    }
    private val biliInterceptorScript: String by lazy {
        context.assets.open("bili_interceptor.js").bufferedReader().use { it.readText() }
    }

    val tabs = mutableStateListOf<BrowserTab>()
    val activeTabId = mutableStateOf("")
    val externalUrlBanner = mutableStateOf<String?>(null)
    val showAddressBar = mutableStateOf(true)
    val observedXStreams = XObservedStreamStore()

    private val webViews = mutableMapOf<String, WebView>()
    private val mobileUserAgents = mutableMapOf<String, String>()

    init {
        restoreSavedSession()
    }

    private fun restoreSavedSession() {
        val saved = browserDataStore.loadSession()
        if (saved != null && saved.tabs.isNotEmpty()) {
            tabs.clear()
            saved.tabs.forEach { st ->
                val safeUrl = st.url.ifBlank { BrowserTab.URL_HOME }
                tabs.add(
                    BrowserTab(
                        id = st.id.ifBlank { UUID.randomUUID().toString() },
                        title = st.title.ifBlank { if (safeUrl == BrowserTab.URL_HOME) "主页" else safeUrl },
                        url = safeUrl,
                        desktopModeOverride = st.desktopModeOverride
                    )
                )
            }
            val active = tabs.firstOrNull { it.id == saved.activeTabId } ?: tabs.first()
            activeTabId.value = active.id
            showAddressBar.value = true
            externalUrlBanner.value = if (active.isHomePage || PlatformDetector.isInAppBrowserDomain(active.url)) {
                null
            } else {
                active.url
            }
        } else {
            createNewTab(BrowserTab.URL_HOME)
        }
    }

    private fun persistSession(synchronous: Boolean = false) {
        val snapshot = tabs.map { tab ->
            SavedBrowserTab(
                id = tab.id,
                title = tab.title,
                url = tab.url,
                desktopModeOverride = tab.desktopModeOverride
            )
        }
        browserDataStore.saveSession(snapshot, activeTabId.value, synchronous = synchronous)
    }

    fun persistSessionNow() {
        persistSession(synchronous = true)
        runCatching { CookieManager.getInstance().flush() }
    }

    fun activeTab(): BrowserTab? = tabs.firstOrNull { it.id == activeTabId.value }

    fun activeWebView(): WebView? = webViews[activeTabId.value]

    fun getOrCreateWebView(tabId: String): WebView {
        return webViews.getOrPut(tabId) {
            val tab = tabs.firstOrNull { it.id == tabId }
            val startUrl = tab?.url?.takeIf { it != BrowserTab.URL_HOME } ?: "about:blank"
            createConfiguredWebView(tabId, startUrl)
        }
    }

    fun createNewTab(initialUrl: String = BrowserTab.URL_HOME) {
        val desktopDefault = PlatformDetector.isBilibiliDomain(initialUrl)
        val normalized = rewriteUrlForDesktopMode(initialUrl, desktopDefault)
        val defaultTitle = when {
            normalized == BrowserTab.URL_HOME -> "主页"
            PlatformDetector.isBilibiliDomain(normalized) -> "哔哩哔哩"
            PlatformDetector.isXDomain(normalized) -> "主页 / X"
            else -> Uri.parse(normalized).host ?: "新标签页"
        }
        val tab = BrowserTab(title = defaultTitle, url = normalized)
        tabs.add(tab)
        activeTabId.value = tab.id
        showAddressBar.value = true
        externalUrlBanner.value = if (normalized == BrowserTab.URL_HOME || PlatformDetector.isInAppBrowserDomain(normalized)) {
            null
        } else {
            normalized
        }
        persistSession()
    }

    fun navigateActiveTab(rawInput: String) {
        val targetUrl = normalizeNavigationInput(rawInput) ?: return
        val tab = activeTab() ?: return
        val desktopEnabled = tab.desktopModeOverride ?: PlatformDetector.isBilibiliDomain(targetUrl)
        val finalUrl = rewriteUrlForDesktopMode(targetUrl, desktopEnabled)

        showAddressBar.value = true
        updateTabMeta(tab.id, title = Uri.parse(finalUrl).host ?: finalUrl, url = finalUrl, wv = webViews[tab.id])

        val existingWv = webViews[tab.id]
        if (existingWv != null) {
            applyUserAgentForUrl(tab.id, existingWv, finalUrl)
            existingWv.loadUrl(finalUrl)
        }
    }

    fun navigateActiveTabToHome() {
        val tab = activeTab() ?: return
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx == -1) return
        webViews.remove(tab.id)?.destroy()
        mobileUserAgents.remove(tab.id)
        tabs[idx] = tab.copy(
            title = "主页",
            url = BrowserTab.URL_HOME,
            canGoBack = false,
            canGoForward = false
        )
        showAddressBar.value = true
        externalUrlBanner.value = null
        persistSession()
    }

    fun toggleDesktopMode(): Boolean {
        val tab = activeTab() ?: return false
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx == -1) return false

        val newDesktop = !tab.isDesktopMode
        val updated = tab.copy(desktopModeOverride = newDesktop)
        tabs[idx] = updated

        val wv = webViews[tab.id]
        if (!updated.isHomePage && wv != null) {
            applyUserAgentForUrl(tab.id, wv, updated.url)
            val targetUrl = rewriteUrlForDesktopMode(wv.url ?: updated.url, newDesktop)
            showAddressBar.value = true
            wv.loadUrl(targetUrl)
        }
        persistSession()
        return newDesktop
    }

    fun selectTab(tabId: String) {
        if (tabs.any { it.id == tabId }) {
            activeTabId.value = tabId
            showAddressBar.value = true
            val currentUrl = tabs.first { it.id == tabId }.url
            externalUrlBanner.value = if (currentUrl == BrowserTab.URL_HOME || PlatformDetector.isInAppBrowserDomain(currentUrl)) {
                null
            } else {
                currentUrl
            }
            persistSession()
        }
    }

    fun closeTab(tabId: String) {
        if (tabs.size <= 1) {
            val only = tabs.first()
            webViews.remove(only.id)?.destroy()
            mobileUserAgents.remove(only.id)
            tabs[0] = BrowserTab(id = only.id, title = "主页", url = BrowserTab.URL_HOME)
            showAddressBar.value = true
            externalUrlBanner.value = null
            persistSession()
            return
        }
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        tabs.removeAt(idx)
        webViews.remove(tabId)?.destroy()
        mobileUserAgents.remove(tabId)
        if (activeTabId.value == tabId) {
            val next = tabs[idx.coerceAtMost(tabs.lastIndex)]
            activeTabId.value = next.id
            showAddressBar.value = true
            externalUrlBanner.value = if (next.isHomePage || PlatformDetector.isInAppBrowserDomain(next.url)) {
                null
            } else {
                next.url
            }
        }
        persistSession()
    }

    fun closeOtherTabs() {
        val keepId = activeTabId.value
        val toRemove = tabs.filter { it.id != keepId }.map { it.id }
        toRemove.forEach { id ->
            tabs.removeAll { it.id == id }
            webViews.remove(id)?.destroy()
            mobileUserAgents.remove(id)
        }
        persistSession()
    }

    fun goBack(): Boolean {
        val wv = activeWebView() ?: return false
        if (wv.canGoBack()) {
            showAddressBar.value = true
            wv.goBack()
            return true
        }
        return false
    }

    fun goForward() {
        val wv = activeWebView() ?: return
        if (wv.canGoForward()) {
            showAddressBar.value = true
            wv.goForward()
        }
    }

    fun reload() {
        showAddressBar.value = true
        activeWebView()?.reload()
    }

    fun destroyAll() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        mobileUserAgents.clear()
    }

    private fun updateTabMeta(tabId: String, title: String? = null, url: String? = null, wv: WebView? = null) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        val old = tabs[idx]
        if (old.isHomePage && url.isNullOrBlank()) return
        val nextUrl = if (url == "about:blank" && old.isHomePage) BrowserTab.URL_HOME else (url ?: old.url)
        val nextTitle = title?.takeIf { it.isNotBlank() && it != "about:blank" } ?: old.title
        val changed = nextUrl != old.url || nextTitle != old.title
        tabs[idx] = old.copy(
            title = nextTitle,
            url = nextUrl,
            canGoBack = wv?.canGoBack() ?: old.canGoBack,
            canGoForward = wv?.canGoForward() ?: old.canGoForward
        )
        if (tabId == activeTabId.value) {
            externalUrlBanner.value = if (nextUrl == BrowserTab.URL_HOME || PlatformDetector.isInAppBrowserDomain(nextUrl)) {
                null
            } else {
                nextUrl
            }
        }
        if (changed) {
            persistSession()
        }
    }

    private fun applyUserAgentForUrl(tabId: String, wv: WebView, url: String?) {
        val settings = wv.settings
        val mobileUa = mobileUserAgents.getOrPut(tabId) {
            settings.userAgentString.replace("; wv)", ")")
        }
        val tab = tabs.firstOrNull { it.id == tabId }
        val desktop = tab?.desktopModeOverride ?: PlatformDetector.isBilibiliDomain(url)
        val targetUa = if (desktop) DESKTOP_PC_UA else mobileUa
        if (settings.userAgentString != targetUa) {
            settings.userAgentString = targetUa
        }
    }

    private fun rewriteUrlForDesktopMode(url: String, desktopEnabled: Boolean): String {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase().orEmpty()
        return when {
            desktopEnabled && host == "m.bilibili.com" ->
                uri.buildUpon().authority("www.bilibili.com").build().toString()
            desktopEnabled && host == "m.youtube.com" ->
                uri.buildUpon().authority("www.youtube.com").build().toString()
            desktopEnabled && host == "mobile.x.com" ->
                uri.buildUpon().authority("x.com").build().toString()
            else -> url
        }
    }

    private fun normalizeNavigationInput(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
            return clean
        }
        if (' ' !in clean && '.' in clean) {
            return "https://$clean"
        }
        val encoded = URLEncoder.encode(clean, "UTF-8")
        return "https://www.bing.com/search?q=$encoded"
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(tabId: String, initialUrl: String): WebView {
        val wv = ObservableWebView(context) { scrollY, oldScrollY ->
            if (tabId == activeTabId.value) {
                val delta = scrollY - oldScrollY
                if (delta > 12 && scrollY > 48) {
                    showAddressBar.value = false
                } else if (delta < -12 || scrollY <= 16) {
                    showAddressBar.value = true
                }
            }
        }
        val settings = wv.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false

        mobileUserAgents[tabId] = settings.userAgentString.replace("; wv)", ")")
        applyUserAgentForUrl(tabId, wv, initialUrl)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

        wv.addJavascriptInterface(
            object {
                @JavascriptInterface
                fun onTweetDownloadClick(payload: String) {
                    runCatching {
                        json.decodeFromString(XTweetBundle.serializer(), payload)
                    }.onSuccess { bundle ->
                        onTweetClicked(bundle)
                    }
                }

                @JavascriptInterface
                fun onBiliDownloadClick(pageUrl: String) {
                    if (pageUrl.isNotBlank()) {
                        onBiliDownloadClicked(pageUrl)
                    }
                }
            },
            "AndroidBridge"
        )

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                desktopUaShimScript,
                setOf("*")
            )
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                xInterceptorScript,
                setOf(
                    "https://x.com",
                    "https://m.x.com",
                    "https://mobile.x.com",
                    "https://twitter.com",
                    "https://mobile.twitter.com"
                )
            )
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                biliInterceptorScript,
                setOf(
                    "https://www.bilibili.com",
                    "https://m.bilibili.com",
                    "https://t.bilibili.com",
                    "https://space.bilibili.com",
                    "https://search.bilibili.com"
                )
            )
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                observedXStreams.observe(request.url?.toString())
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase().orEmpty()
                if (scheme !in setOf("http", "https", "about")) {
                    return true
                }
                val rawUrl = uri.toString()
                val tab = tabs.firstOrNull { it.id == tabId }
                val desktop = tab?.desktopModeOverride ?: PlatformDetector.isBilibiliDomain(rawUrl)
                val rewritten = rewriteUrlForDesktopMode(rawUrl, desktop)
                if (rewritten != rawUrl) {
                    applyUserAgentForUrl(tabId, view, rewritten)
                    view.loadUrl(rewritten)
                    return true
                }
                applyUserAgentForUrl(tabId, view, rawUrl)
                if (!PlatformDetector.isInAppBrowserDomain(rawUrl) && tabId == activeTabId.value) {
                    if (PlatformDetector.detectBackendPlatformLabel(rawUrl) != null) {
                        externalUrlBanner.value = rawUrl
                    }
                }
                return false
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                updateTabMeta(tabId, title = view.title, url = url, wv = view)
                if (!url.isNullOrBlank() && (url.startsWith("http://", true) || url.startsWith("https://", true))) {
                    onPageVisited(url, view.title.orEmpty())
                }
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(desktopUaShimScript, null)
                    if (PlatformDetector.isBilibiliDomain(url)) {
                        view.evaluateJavascript(biliInterceptorScript, null)
                    } else if (PlatformDetector.isXDomain(url)) {
                        view.evaluateJavascript(xInterceptorScript, null)
                    }
                }
                CookieManager.getInstance().flush()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                updateTabMeta(tabId, title = view.title, url = url, wv = view)
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String?) {
                super.onReceivedTitle(view, title)
                updateTabMeta(tabId, title = title, url = view.url, wv = view)
            }
        }

        if (initialUrl != "about:blank") {
            wv.loadUrl(initialUrl)
        }
        return wv
    }

    companion object {
        const val DESKTOP_PC_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    }
}
