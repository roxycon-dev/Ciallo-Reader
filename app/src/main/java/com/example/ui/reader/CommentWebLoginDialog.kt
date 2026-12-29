package com.example.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.comments.COMMENT_MOBILE_USER_AGENT
import com.example.comments.CommentSecretStore
import com.example.comments.NovelCommentRepository
import com.example.comments.parseCookieMap
import com.example.comments.toCookieHeader
import com.example.i18n.tr
import com.example.ui.components.AppIconButton
import com.example.ui.wenku.WenkuSymbol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

internal enum class CommentLoginTarget(
    val providerId: String,
    val title: String,
    val loginUrl: String,
    val cookieUrls: List<String>,
    val userAgent: String,
    val cookieDomain: String,
    private val success: (Map<String, String>) -> Boolean,
) {
    WEREAD("weread", "微信读书", "https://weread.qq.com/#login",
        listOf("https://weread.qq.com/", "https://i.weread.qq.com/"), DESKTOP_UA,
        "weread.qq.com", {
            it.hasCookie("wr_skey") && it.hasCookie("wr_vid")
        }),
    QIDIAN("qidian", "起点", "https://m.qidian.com/",
        listOf("https://m.qidian.com/", "https://www.qidian.com/"), COMMENT_MOBILE_USER_AGENT,
        "qidian.com", {
            it.hasCookie("ywguid") && listOf("ywkey", "qidian_token", "e1").any(it::hasCookie)
        }),
    DOUBAN("douban", "豆瓣读书", "https://accounts.douban.com/passport/login?redir=https%3A%2F%2Fm.douban.com%2Fmine%2F",
        listOf("https://m.douban.com/", "https://book.douban.com/", "https://www.douban.com/"), COMMENT_MOBILE_USER_AGENT,
        "douban.com", { it.hasCookie("dbcl2") });

    fun loginCookies(cookieForUrl: (String) -> String?): String? {
        val merged = buildMap {
            for (url in cookieUrls) putAll(parseCookieMap(cookieForUrl(url)))
        }
        return merged.takeIf(success)?.toCookieHeader()
    }

    companion object {
        fun forProvider(providerId: String) = entries.firstOrNull { it.providerId == providerId }
    }
}

private fun Map<String, String>.hasCookie(name: String): Boolean = !get(name).isNullOrBlank()

/** Expire only the selected provider's root cookies in the shared WebView cookie jar. */
internal suspend fun logoutCommentProvider(context: Context, providerId: String, repository: NovelCommentRepository) {
    val target = requireNotNull(CommentLoginTarget.forProvider(providerId))
    withContext(Dispatchers.Main.immediate + NonCancellable) {
        (repository.secretStore ?: CommentSecretStore(context)).clearCookies(providerId)
        try {
            val manager = CookieManager.getInstance()
            val urls = (target.cookieUrls + target.loginUrl).distinct()
            for (url in urls) {
                val host = Uri.parse(url).host ?: continue
                for (name in parseCookieMap(manager.getCookie(url)).keys) {
                    val expiration = "$name=; Max-Age=0; Path=/; Secure"
                    manager.expireCookie(url, expiration)
                    for (domain in setOf(host, target.cookieDomain)) {
                        if (host == domain || host.endsWith(".$domain")) {
                            manager.expireCookie(url, "$expiration; Domain=$domain")
                        }
                    }
                }
            }
            manager.flush()
        } finally {
            repository.invalidateProviderCache(providerId)
        }
    }
}

private suspend fun CookieManager.expireCookie(url: String, cookie: String) =
    suspendCancellableCoroutine<Unit> { continuation -> setCookie(url, cookie) { continuation.resume(Unit) } }

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CommentWebLoginDialog(
    providerId: String,
    repository: NovelCommentRepository,
    onOutcome: (Boolean, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val target = CommentLoginTarget.forProvider(providerId) ?: return
    val context = LocalContext.current
    val secrets = remember(repository, context) { repository.secretStore ?: CommentSecretStore(context) }
    val outcome by rememberUpdatedState(onOutcome)
    var status by remember(target) { mutableStateOf<String?>(null) }
    var webView by remember(target) { mutableStateOf<WebView?>(null) }
    val manager = remember { CookieManager.getInstance() }
    val client = remember {
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https" && request.url.scheme != "http"
        }
    }

    LaunchedEffect(target, webView) {
        if (webView == null) return@LaunchedEffect
        repeat(200) {
            delay(1_500)
            val cookies = target.loginCookies(manager::getCookie) ?: return@repeat
            try {
                manager.flush()
                withContext(NonCancellable) {
                    secrets.saveCookies(providerId, cookies)
                    repository.invalidateProviderCache(providerId)
                }
                outcome(true, "登录成功")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = "登录状态保存失败"
            }
            return@LaunchedEffect
        }
        status = "登录超时"
    }

    DisposableEffect(target) {
        onDispose {
            webView?.let { view ->
                view.stopLoading()
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        CommentDialogMotion()
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(tr(target.title), style = MaterialTheme.typography.titleLarge)
                        status?.let { Text(tr(it), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error) }
                    }
                    AppIconButton(Icons.Filled.Close, tr("关闭"), onClick = onDismiss, wenkuSymbol = WenkuSymbol.Close)
                }
                HorizontalDivider(thickness = .5.dp)
                key(target) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.loadWithOverviewMode = true
                                settings.useWideViewPort = true
                                settings.userAgentString = target.userAgent
                                manager.setAcceptCookie(true)
                                manager.setAcceptThirdPartyCookies(this, true)
                                webViewClient = client
                                webView = this
                                loadUrl(target.loginUrl)
                            }
                        },
                    )
                }
            }
        }
    }
}
