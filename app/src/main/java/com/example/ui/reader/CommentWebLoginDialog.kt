package com.example.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.example.comments.COMMENT_MOBILE_USER_AGENT
import com.example.comments.CommentLoginTarget
import com.example.comments.CommentSecretStore
import com.example.comments.LoginEntry
import com.example.comments.LoginUa
import com.example.comments.NovelCommentRepository
import com.example.comments.parseCookieMap
import com.example.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

internal suspend fun logoutCommentProvider(context: Context, providerId: String, repository: NovelCommentRepository) {
    val target = requireNotNull(CommentLoginTarget.forProvider(providerId)).spec
    withContext(Dispatchers.Main.immediate + NonCancellable) {
        (repository.secretStore ?: CommentSecretStore(context)).clearCookies(providerId)
        try {
            val manager = CookieManager.getInstance()
            withContext(Dispatchers.IO) { manager.flush() }
            val urls = (target.cookieUrls + target.entries.map { it.url }).flatMap { url ->
                val uri = Uri.parse(url)
                listOf(url, "${uri.scheme}://${uri.host}/")
            }.distinct()
            for (url in urls) {
                val uri = Uri.parse(url)
                val host = uri.host ?: continue
                val sourceDomains = listOf(target.cookieDomain, "yuewen.com").filter {
                    host == it || host.endsWith(".$it")
                }
                val path = uri.path.orEmpty().trimEnd('/')
                val paths = setOf("/", path, path.substringBeforeLast('/', ""), "$path/").filter { it.startsWith('/') }
                for (name in parseCookieMap(manager.getCookie(url)).keys) {
                    for (cookiePath in paths) {
                        val expiration = "$name=; Max-Age=0; Path=$cookiePath; Secure"
                        manager.expireCookie(url, expiration)
                        for (domain in (sourceDomains + host).distinct()) {
                            manager.expireCookie(url, "$expiration; Domain=$domain")
                        }
                    }
                }
            }
            withContext(Dispatchers.IO) { manager.flush() }
        } finally {
            repository.invalidateProviderCache(providerId)
        }
    }
}

private suspend fun CookieManager.expireCookie(url: String, cookie: String) =
    suspendCancellableCoroutine<Unit> { continuation -> setCookie(url, cookie) { continuation.resume(Unit) } }

private fun Uri.isWebUrl() = scheme.equals("https", true) || scheme.equals("http", true)

private fun WebView.openLoginEntry(entry: LoginEntry) {
    stopLoading()
    val desktop = entry.ua == LoginUa.DESKTOP
    settings.userAgentString = if (desktop) DESKTOP_UA else COMMENT_MOBILE_USER_AGENT
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = desktop
    loadUrl(entry.url)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CommentWebLoginDialog(
    providerId: String,
    repository: NovelCommentRepository,
    onOutcome: (Boolean, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val target = CommentLoginTarget.forProvider(providerId)?.spec ?: return
    val context = LocalContext.current
    val haptics = LocalView.current
    val secrets = remember(repository, context) { repository.secretStore ?: CommentSecretStore(context) }
    val outcome by rememberUpdatedState(onOutcome)
    val dismiss by rememberUpdatedState(onDismiss)
    var webView by remember(target) { mutableStateOf<WebView?>(null) }
    var entryIndex by remember(target) { mutableIntStateOf(0) }
    var failed by remember(target) { mutableStateOf(false) }
    var confirmed by remember(target) { mutableStateOf(false) }
    var desktop by remember(target) { mutableStateOf(target.entries.first().ua == LoginUa.DESKTOP) }
    var host by remember(target) { mutableStateOf(Uri.parse(target.entries.first().url).host.orEmpty()) }
    var canGoBack by remember(target) { mutableStateOf(false) }
    var progress by remember(target) { mutableFloatStateOf(0f) }
    var navigation by remember(target) { mutableIntStateOf(0) }
    var rejection by remember(target) { mutableIntStateOf(0) }
    val shake = remember(target) { Animatable(0f) }
    val pageFinished = remember(target) { Channel<Unit>(Channel.CONFLATED) }
    val manager = remember { CookieManager.getInstance() }

    fun reject() {
        rejection++
        haptics.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT
            else HapticFeedbackConstants.CONTEXT_CLICK)
    }

    fun loadEntry(view: WebView, index: Int) {
        entryIndex = index
        failed = false
        progress = 0f
        navigation++
        val entry = target.entries[index]
        desktop = entry.ua == LoginUa.DESKTOP
        host = Uri.parse(entry.url).host.orEmpty()
        view.openLoginEntry(entry)
    }

    LaunchedEffect(rejection) {
        if (rejection == 0) return@LaunchedEffect
        for (offset in listOf(-7f, 6f, -3f, 0f)) shake.animateTo(offset, tween(45))
    }

    LaunchedEffect(webView, target) {
        val view = webView ?: return@LaunchedEffect
        while (true) {
            withTimeoutOrNull(500L) { pageFinished.receive() }
            val url = view.url ?: continue
            if (failed || !target.canSettle(Uri.parse(url).host)) continue
            val generation = navigation
            val cookies = withContext(Dispatchers.IO) {
                manager.flush()
                target.loginCookies(manager::getCookie)
            } ?: continue
            if (failed || generation != navigation || !target.canSettle(view.url?.let { Uri.parse(it).host })) continue
            try {
                withContext(NonCancellable) {
                    secrets.saveCookies(providerId, cookies)
                    repository.invalidateProviderCache(providerId)
                }
                confirmed = true
                haptics.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
                    else HapticFeedbackConstants.CONTEXT_CLICK)
                delay(600)
                outcome(true, "")
                dismiss()
                return@LaunchedEffect
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
                reject()
            }
        }
    }

    val animatedProgress by animateFloatAsState(progress, tween(180), label = "login progress")
    val progressAlpha by animateFloatAsState(if (progress >= 1f || failed || confirmed) 0f else 1f,
        tween(180), label = "login progress visibility")

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false,
            decorFitsSystemWindows = false),
    ) {
        CommentDialogMotion()
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                val colors = MaterialTheme.colorScheme
                Surface(
                    color = colors.surface, contentColor = colors.onSurface, tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth().zIndex(2f),
                ) {
                    Column {
                        Row(Modifier.fillMaxWidth().graphicsLayer { translationX = shake.value.dp.toPx() },
                            verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, tr("关闭"), tint = colors.onSurface)
                            }
                            val backEnabled = canGoBack && !confirmed
                            IconButton(onClick = { webView?.goBack() }, enabled = backEnabled) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回"),
                                    Modifier.alpha(if (backEnabled) 1f else .38f), tint = colors.onSurface)
                            }
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(if (confirmed) Icons.Filled.Check else Icons.Filled.Lock,
                                    if (confirmed) tr("登录成功") else null, Modifier.size(16.dp),
                                    tint = if (confirmed) colors.primary else colors.onSurface)
                                Text(host, color = colors.onSurface, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = {
                                webView?.let { if (failed) loadEntry(it, 0) else it.reload() }
                            }, enabled = !confirmed) {
                                Icon(Icons.Filled.Refresh, tr("刷新"),
                                    Modifier.alpha(if (confirmed) .38f else 1f), tint = colors.onSurface)
                            }
                            IconButton(onClick = {
                                webView?.let { view ->
                                    if (target.entries.size > 1) loadEntry(view, (entryIndex + 1) % target.entries.size)
                                    else {
                                        desktop = !desktop
                                        failed = false
                                        val entry = target.entries.single()
                                        view.openLoginEntry(LoginEntry(view.url ?: entry.url,
                                            if (desktop) LoginUa.DESKTOP else LoginUa.MOBILE))
                                    }
                                }
                            }, enabled = !confirmed) {
                                Icon(if (desktop) Icons.Filled.Computer else Icons.Filled.PhoneAndroid, tr("切换浏览模式"),
                                    Modifier.alpha(if (confirmed) .38f else 1f), tint = colors.onSurface)
                            }
                        }
                        LinearProgressIndicator(progress = { animatedProgress },
                            modifier = Modifier.fillMaxWidth().height(2.dp).alpha(progressAlpha))
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                    key(target) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.textZoom = 100
                                    settings.setSupportZoom(true)
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    manager.setAcceptCookie(true)
                                    manager.setAcceptThirdPartyCookies(this, true)
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                                            progress = newProgress / 100f
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                                            navigation++
                                            host = Uri.parse(url).host.orEmpty()
                                            canGoBack = view.canGoBack()
                                        }

                                        override fun onPageFinished(view: WebView, url: String) {
                                            canGoBack = view.canGoBack()
                                            if (target.canSettle(Uri.parse(url).host)) pageFinished.trySend(Unit)
                                        }

                                        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                            host = Uri.parse(url).host.orEmpty()
                                            canGoBack = view.canGoBack()
                                        }

                                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                            if (request.isForMainFrame && !failed && !confirmed) {
                                                if (entryIndex + 1 < target.entries.size) loadEntry(view, entryIndex + 1)
                                                else failed = true
                                            }
                                        }

                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                            if (request.url.isWebUrl()) return false
                                            if (!request.isForMainFrame) return true
                                            val intent = runCatching {
                                                Intent.parseUri(request.url.toString(), Intent.URI_INTENT_SCHEME)
                                            }.getOrNull()
                                            val fallback = intent?.getStringExtra("browser_fallback_url")?.let(Uri::parse)
                                            val opened = intent?.let {
                                                it.action = Intent.ACTION_VIEW
                                                it.addCategory(Intent.CATEGORY_BROWSABLE)
                                                it.component = null
                                                it.selector = null
                                                it.removeExtra("browser_fallback_url")
                                                runCatching {
                                                    if (it.resolveActivity(ctx.packageManager) == null) false
                                                    else { ctx.startActivity(it); true }
                                                }.getOrDefault(false)
                                            } == true
                                            if (!opened) {
                                                if (fallback?.isWebUrl() == true) view.loadUrl(fallback.toString())
                                                else reject()
                                            }
                                            return true
                                        }
                                    }
                                    webView = this
                                    openLoginEntry(target.entries.first())
                                }
                            },
                            update = { it.visibility = if (failed) android.view.View.INVISIBLE else android.view.View.VISIBLE },
                            onRelease = { it.stopLoading(); it.destroy() },
                        )
                    }
                    if (failed) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Box(contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Filled.CloudOff, null, Modifier.size(48.dp), tint = colors.onSurface)
                                    IconButton(onClick = { webView?.let { loadEntry(it, 0) } }) {
                                        Icon(Icons.Filled.Refresh, tr("重试"), tint = colors.onSurface)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
