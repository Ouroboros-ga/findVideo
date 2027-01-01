package com.storybridge.app.ui.workbench

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Thin WebView host seam so Seam 2 tests can verify cookie/storage purge order,
 * immediate logout cleanup, SSO URL loading, 401/login-redirect auto-renewal,
 * and file chooser wiring without depending on real Chromium inside JVM tests.
 */
interface WorkbenchWebViewHost {
    fun clearSessionOnly()
    fun clearSessionAndLoadSso(ssoUrl: String)
    fun reloadCurrent()
    fun requestFileChooser(mimeTypes: Array<String>, allowMultiple: Boolean, onResult: (Array<Uri>?) -> Unit)
}

class AndroidWorkbenchWebViewHost(
    private val launchSystemFilePicker: (Array<String>, Boolean, (Array<Uri>?) -> Unit) -> Unit,
) : WorkbenchWebViewHost {
    var webView: WebView? = null
    private var lastLoadedSsoUrl: String? = null

    override fun clearSessionOnly() {
        lastLoadedSsoUrl = null
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            cm.flush()
            WebStorage.getInstance().deleteAllData()
            webView?.apply {
                clearCache(true)
                clearFormData()
                clearHistory()
                loadUrl("about:blank")
            }
        }
    }

    override fun clearSessionAndLoadSso(ssoUrl: String) {
        lastLoadedSsoUrl = ssoUrl
        val wv = webView ?: return
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            cm.flush()
            WebStorage.getInstance().deleteAllData()
            wv.clearCache(true)
            wv.clearFormData()
            wv.clearHistory()
            wv.loadUrl(ssoUrl)
        }
    }

    override fun reloadCurrent() {
        val wv = webView ?: return
        if (wv.url.isNullOrBlank() && lastLoadedSsoUrl != null) {
            wv.loadUrl(lastLoadedSsoUrl!!)
        } else {
            wv.reload()
        }
    }

    override fun requestFileChooser(
        mimeTypes: Array<String>,
        allowMultiple: Boolean,
        onResult: (Array<Uri>?) -> Unit,
    ) {
        launchSystemFilePicker(mimeTypes, allowMultiple, onResult)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WorkbenchScreen(
    appTitle: String,
    accountName: String,
    slot: Int,
    ssoUrl: String?,
    ssoGeneration: Int,
    isOffline: Boolean,
    webViewHost: WorkbenchWebViewHost,
    onRequestSsoRenew: () -> Unit,
    onOpenQuickWorkflow: () -> Unit,
    onOpenOfflineReader: () -> Unit,
) {
    var loadProgress by remember { mutableIntStateOf(100) }
    var renewTimestamps by remember { mutableStateOf(emptyList<Long>()) }
    var renewThrottled by remember { mutableStateOf(false) }

    fun triggerGuardedAutoRenew() {
        val now = System.currentTimeMillis()
        val recent = renewTimestamps.filter { now - it < 15_000L }
        if (recent.size >= 2) {
            renewThrottled = true
            return
        }
        renewTimestamps = recent + now
        renewThrottled = false
        onRequestSsoRenew()
    }

    LaunchedEffect(ssoUrl, ssoGeneration) {
        if (!ssoUrl.isNullOrBlank()) {
            renewThrottled = false
            webViewHost.clearSessionAndLoadSso(ssoUrl)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(tonalElevation = 3.dp) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = appTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$accountName · 槽位 #$slot",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onOpenOfflineReader) {
                        Icon(Icons.Default.MenuBook, contentDescription = "离线阅读器")
                    }
                    FilledTonalButton(
                        onClick = onOpenQuickWorkflow,
                        enabled = !isOffline,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("跨端联动", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(
                        onClick = {
                            renewTimestamps = emptyList()
                            renewThrottled = false
                            onRequestSsoRenew()
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新工作台会话")
                    }
                }
                if (!isOffline && loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (renewThrottled) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "工作台会话续签失败，请检查上游服务或手动重试",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    renewTimestamps = emptyList()
                                    renewThrottled = false
                                    onRequestSsoRenew()
                                }
                            ) { Text("重试") }
                        }
                    }
                }
            }
        }

        if (isOffline) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp)
                    .testTag("workbench_offline_placeholder"),
                contentAlignment = Alignment.Center,
            ) {
                Card(shape = RoundedCornerShape(20.dp)) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.CloudOff,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text("当前处于离线状态", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "云端工作台暂不可访问。你仍可在「共享资产库」查阅已缓存设定，或在「离线阅读器」中继续追更小说章节。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = onOpenOfflineReader) {
                                Text("打开离线阅读器")
                            }
                            OutlinedButton(onClick = onRequestSsoRenew) {
                                Text("重新连接")
                            }
                        }
                    }
                }
            }
        } else if (webViewHost is AndroidWorkbenchWebViewHost) {
            val fileCallbackHolder = remember { mutableListOf<ValueCallback<Array<Uri>>>() }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.allowFileAccess = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webViewClient = object : WebViewClient() {
                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?,
                            ) {
                                if (request?.isForMainFrame == true && errorResponse?.statusCode == 401) {
                                    triggerGuardedAutoRenew()
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loadProgress = 100
                                val u = url.orEmpty().lowercase()
                                if (u.endsWith("/login") || u.contains("/api/users/login")) {
                                    triggerGuardedAutoRenew()
                                }
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }

                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: FileChooserParams?,
                            ): Boolean {
                                fileCallbackHolder.forEach { it.onReceiveValue(null) }
                                fileCallbackHolder.clear()
                                if (filePathCallback == null) return false
                                fileCallbackHolder.add(filePathCallback)
                                val types = fileChooserParams?.acceptTypes?.filter { it.isNotBlank() }?.toTypedArray()
                                    ?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*")
                                val multi = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                                webViewHost.requestFileChooser(types, multi) { uris ->
                                    fileCallbackHolder.remove(filePathCallback)
                                    filePathCallback.onReceiveValue(uris)
                                }
                                return true
                            }
                        }
                        webViewHost.webView = this
                        if (!ssoUrl.isNullOrBlank()) {
                            webViewHost.clearSessionAndLoadSso(ssoUrl)
                        }
                    }
                },
            )
        } else {
            // Test host placeholder for Seam 2 Compose UI testing
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .testTag("workbench_test_host"),
                contentAlignment = Alignment.Center,
            ) {
                Text("Workbench Ready: ${ssoUrl ?: "idle"}")
            }
        }
    }
}
