package com.example.ui

import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.i18n.tr
import java.io.ByteArrayInputStream

/** Publisher reading page, with opt-in handling for explicitly verified static assets. */
@Composable
internal fun ConstrainedOfficialReader(
    url: String, label: String, allowed: (String, Boolean) -> Boolean, onClose: () -> Unit,
    interceptStaticAsset: ((WebResourceRequest) -> WebResourceResponse?)? = null,
    // Supplied by the source from the original chapter ID, never from a redirected URL.
    browserChapterUrl: String? = null,
) {
    if (!allowed(url, true)) return
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val browserUrl = browserChapterUrl?.takeIf { it == url && allowed(it, true) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    var failure by remember(url, attempt) { mutableStateOf<OfficialReaderFailure?>(null) }
    var browserUnavailable by remember(url) { mutableStateOf(false) }
    var copied by remember(url) { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = onClose) { Text(tr("关闭")) }
                }
                browserUrl?.let { originalChapter ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(originalChapter))
                            copied = true
                        }) { Text(tr(if (copied) "已复制章节链接" else "复制章节链接")) }
                        TextButton(onClick = {
                            browserUnavailable = runCatching { uriHandler.openUri(originalChapter) }.isFailure
                        }) { Text(tr("用浏览器打开本章")) }
                    }
                }
                if (browserUnavailable) {
                    Text(tr("无法启动浏览器。"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.error)
                }
                failure?.let { blocked ->
                    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(tr(blocked.message), color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium)
                            if (blocked.canRetry) {
                                TextButton(onClick = { attempt += 1 }) { Text(tr("重新加载网页")) }
                            }
                        }
                    }
                }
                key(url, attempt) {
                    AndroidView(
                        factory = { context ->
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.setSupportMultipleWindows(false)
                                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                setDownloadListener { _, _, _, _, _ -> }
                                webViewClient = object : WebViewClient() {
                                    private var mainUrl = url

                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        val rejected = !allowed(request.url.toString(), request.isForMainFrame)
                                        if (rejected && request.isForMainFrame && failure == null) {
                                            failure = OfficialReaderFailure.NAVIGATION
                                        }
                                        return rejected
                                    }

                                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                        if (allowed(request.url.toString(), request.isForMainFrame)) return null
                                        return interceptStaticAsset?.invoke(request)
                                            ?: WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(),
                                                ByteArrayInputStream(ByteArray(0)))
                                    }

                                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                        if (!allowed(url, true)) {
                                            view.stopLoading()
                                            if (failure == null) failure = OfficialReaderFailure.NAVIGATION
                                        } else if (url != mainUrl) {
                                            mainUrl = url
                                            failure = null
                                        }
                                    }

                                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                        if (officialReaderErrorApplies(request.isForMainFrame, request.url.toString(), mainUrl)) {
                                            failure = officialReaderHttpFailure(response.statusCode)
                                        }
                                    }

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (failure == null && officialReaderErrorApplies(request.isForMainFrame, request.url.toString(), mainUrl)) {
                                            failure = if (error.errorCode == WebViewClient.ERROR_FAILED_SSL_HANDSHAKE) {
                                                OfficialReaderFailure.TLS
                                            } else OfficialReaderFailure.NETWORK
                                        }
                                    }

                                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                        handler.cancel()
                                        if (error.url == mainUrl) failure = OfficialReaderFailure.TLS
                                    }
                                }
                                loadUrl(url)
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        onRelease = { webView -> webView.stopLoading(); webView.destroy() },
                        update = {},
                    )
                }
            }
        }
    }
}
