package com.example.ui

import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
) {
    if (!allowed(url, true)) return
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = onClose) { Text(tr("关闭")) }
                }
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
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    !allowed(request.url.toString(), request.isForMainFrame)

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    if (allowed(request.url.toString(), request.isForMainFrame)) return null
                                    return interceptStaticAsset?.invoke(request)
                                        ?: WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(),
                                            ByteArrayInputStream(ByteArray(0)))
                                }

                                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                    if (!allowed(url, true)) view.stopLoading()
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
