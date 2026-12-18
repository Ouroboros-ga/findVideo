package com.findvideo.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.findvideo.app.data.model.PlatformDetector
import com.findvideo.app.data.model.XTweetBundle
import kotlinx.serialization.json.Json
import java.util.UUID

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "主页 / X",
    val url: String = "https://x.com/home",
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false
)

class BrowserTabManager(
    private val context: Context,
    private val onTweetClicked: (XTweetBundle) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val interceptorScript: String by lazy {
        context.assets.open("x_interceptor.js").bufferedReader().use { it.readText() }
    }

    val tabs = mutableStateListOf<BrowserTab>()
    val activeTabId = mutableStateOf("")
    val externalUrlBanner = mutableStateOf<String?>(null)

    private val webViews = mutableMapOf<String, WebView>()

    init {
        createNewTab("https://x.com/home")
    }

    fun activeTab(): BrowserTab? = tabs.firstOrNull { it.id == activeTabId.value }

    fun activeWebView(): WebView? = webViews[activeTabId.value]

    fun getOrCreateWebView(tabId: String): WebView {
        return webViews.getOrPut(tabId) {
            val tab = tabs.firstOrNull { it.id == tabId }
            createConfiguredWebView(tabId, tab?.url ?: "https://x.com/home")
        }
    }

    fun createNewTab(initialUrl: String = "https://x.com/home") {
        val tab = BrowserTab(url = initialUrl)
        tabs.add(tab)
        activeTabId.value = tab.id
        externalUrlBanner.value = if (PlatformDetector.isXDomain(initialUrl)) null else initialUrl
    }

    fun selectTab(tabId: String) {
        if (tabs.any { it.id == tabId }) {
            activeTabId.value = tabId
            val currentUrl = tabs.first { it.id == tabId }.url
            externalUrlBanner.value = if (PlatformDetector.isXDomain(currentUrl)) null else currentUrl
        }
    }

    fun closeTab(tabId: String) {
        if (tabs.size <= 1) {
            // Keep at least one tab and reset to home
            val only = tabs.first()
            webViews[only.id]?.loadUrl("https://x.com/home")
            return
        }
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        tabs.removeAt(idx)
        webViews.remove(tabId)?.destroy()
        if (activeTabId.value == tabId) {
            val next = tabs[idx.coerceAtMost(tabs.lastIndex)]
            activeTabId.value = next.id
            externalUrlBanner.value = if (PlatformDetector.isXDomain(next.url)) null else next.url
        }
    }

    fun closeOtherTabs() {
        val keepId = activeTabId.value
        val toRemove = tabs.filter { it.id != keepId }.map { it.id }
        toRemove.forEach { id ->
            tabs.removeAll { it.id == id }
            webViews.remove(id)?.destroy()
        }
    }

    fun goBack(): Boolean {
        val wv = activeWebView() ?: return false
        if (wv.canGoBack()) {
            wv.goBack()
            return true
        }
        return false
    }

    fun goForward() {
        val wv = activeWebView() ?: return
        if (wv.canGoForward()) wv.goForward()
    }

    fun reload() {
        activeWebView()?.reload()
    }

    fun onPause() {
        webViews.values.forEach { it.onPause() }
    }

    fun onResume() {
        webViews.values.forEach { it.onResume() }
    }

    fun destroyAll() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
    }

    private fun updateTabMeta(tabId: String, title: String? = null, url: String? = null, wv: WebView? = null) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        val old = tabs[idx]
        val nextUrl = url ?: old.url
        tabs[idx] = old.copy(
            title = title?.takeIf { it.isNotBlank() } ?: old.title,
            url = nextUrl,
            canGoBack = wv?.canGoBack() ?: old.canGoBack,
            canGoForward = wv?.canGoForward() ?: old.canGoForward
        )
        if (tabId == activeTabId.value) {
            externalUrlBanner.value = if (PlatformDetector.isXDomain(nextUrl)) null else nextUrl
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(tabId: String, initialUrl: String): WebView {
        val wv = WebView(context)
        val settings = wv.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        // Strip "; wv)" marker so X serves standard mobile Chrome experience
        settings.userAgentString = settings.userAgentString.replace("; wv)", ")")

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
            },
            "AndroidBridge"
        )

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                interceptorScript,
                setOf("https://x.com", "https://mobile.x.com", "https://twitter.com")
            )
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val targetUrl = request.url.toString()
                if (!PlatformDetector.isXDomain(targetUrl) && tabId == activeTabId.value) {
                    if (PlatformDetector.detectBackendPlatformLabel(targetUrl) != null) {
                        externalUrlBanner.value = targetUrl
                    }
                }
                return false
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                updateTabMeta(tabId, title = view.title, url = url, wv = view)
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(interceptorScript, null)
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

        wv.loadUrl(initialUrl)
        return wv
    }
}
