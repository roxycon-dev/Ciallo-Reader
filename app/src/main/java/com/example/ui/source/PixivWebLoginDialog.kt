package com.example.ui.source

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.i18n.tr
import com.example.source.impl.PixivAuth
import com.example.ui.components.AppIconButton
import com.example.ui.wenku.WenkuSymbol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLDecoder

/**
 * In-app Pixiv OAuth (PKCE) login. The official login page is shown untouched so the user can
 * finish email verification or a human check; the custom-scheme callback is intercepted and the
 * authorization code is exchanged for tokens inside the app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PixivWebLoginDialog(
    onOutcome: (ok: Boolean, message: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pkce = remember { PixivAuth.newPkce() }
    var status by remember { mutableStateOf(tr("正在打开 Pixiv 登录页…")) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val finished = remember { booleanArrayOf(false) }
    val handling = remember { booleanArrayOf(false) }

    fun finish(ok: Boolean, message: String?) {
        if (finished[0]) return
        finished[0] = true
        onOutcome(ok, message)
    }

    fun handleCode(raw: String?) {
        val code = raw?.trim().orEmpty()
        if (code.isEmpty() || handling[0] || finished[0]) return
        handling[0] = true
        status = tr("已获得授权，正在完成 Pixiv 登录…")
        scope.launch {
            try {
                PixivAuth.exchangeCode(code, pkce.verifier)
                status = tr("Pixiv 登录成功")
                finish(true, tr("Pixiv 登录成功"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: tr("Pixiv 登录失败，请关闭后重试")
                status = message
                finish(false, message)
            }
        }
    }

    fun handleRedirect(raw: String?): Boolean {
        val url = raw ?: return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "pixiv") {
            val code = queryParam(uri.rawQuery, "code")
            if (!code.isNullOrBlank()) handleCode(code)
            return true
        }
        if (scheme == "https" || scheme == "http") {
            if (uri.host.equals("app-api.pixiv.net", true) &&
                uri.path.orEmpty().startsWith("/web/v1/users/auth/pixiv/callback")) {
                val code = queryParam(uri.rawQuery, "code")
                if (!code.isNullOrBlank()) handleCode(code)
                return true
            }
            return false
        }
        // Block intent:// and other non-web schemes.
        return true
    }

    val client = remember {
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean =
                handleRedirect(request?.url?.toString())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = handleRedirect(url)

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                handleRedirect(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!finished[0] && !handling[0]) {
                    status = tr("请在页面中完成 Pixiv 登录；登录成功会自动返回")
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.let { wv ->
                runCatching { wv.stopLoading() }
                runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
                runCatching { wv.destroy() }
            }
            webView = null
        }
    }

    Dialog(
        onDismissRequest = { finish(false, null); onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("登录 Pixiv"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            tr("登录成功会自动返回；可完成邮箱验证或人机验证"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AppIconButton(
                        Icons.Filled.Close,
                        tr("关闭"),
                        onClick = { finish(false, null); onDismiss() },
                        wenkuSymbol = WenkuSymbol.Close,
                    )
                }
                Text(
                    status,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
                Column(Modifier.fillMaxWidth().weight(1f)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.loadWithOverviewMode = true
                                settings.useWideViewPort = true
                                settings.userAgentString = PIXIV_MOBILE_UA
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                isVerticalScrollBarEnabled = true
                                webViewClient = client
                                webView = this
                                loadUrl(pkce.authorizeUrl)
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun queryParam(rawQuery: String?, key: String): String? {
    val query = rawQuery ?: return null
    return query.split('&').firstNotNullOfOrNull { part ->
        val index = part.indexOf('=')
        if (index <= 0) null else if (part.substring(0, index) == key) {
            runCatching { URLDecoder.decode(part.substring(index + 1), "UTF-8") }.getOrNull()
        } else null
    }
}

private const val PIXIV_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
