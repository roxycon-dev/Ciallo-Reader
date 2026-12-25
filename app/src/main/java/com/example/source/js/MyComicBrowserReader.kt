package com.example.source.js

import com.example.i18n.tr

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Public HTML in the same app WebView profile used for manual verification. No cookie export. */
internal object MyComicBrowserReader {
    private const val MAX_HTML_CHARS = 2_000_000

    private val hosts = mapOf("mycomic" to "mycomic.com", "bilimanga" to "www.bilimanga.net")
    fun sessionIsBrowserOnly(source: String): Boolean = source in hosts

    internal fun matchesOrigin(url: String, host: String): Boolean =
        runCatching { Uri.parse(url).let { it.scheme == "https" && it.host == host &&
            it.userInfo == null && (it.port == -1 || it.port == 443) } }.getOrDefault(false)

    fun accepts(source: String, method: String, url: String, bytes: Boolean): Boolean {
        val host = hosts[source] ?: return false
        if (method != "GET" || bytes || !matchesOrigin(url, host)) return false
        if (source == "mycomic") return true
        val path = Uri.parse(url).encodedPath.orEmpty()
        return listOf("/search/", "/filter/", "/top/", "/detail/", "/read/").any(path::startsWith)
    }

    internal fun isSearchUrl(source: String, url: String): Boolean {
        if (source != "bilimanga" || !matchesOrigin(url, "www.bilimanga.net")) return false
        return Uri.parse(url).encodedPath.orEmpty().startsWith("/search/")
    }

    fun response(url: String, title: String, html: String, httpStatus: Int, source: String = "mycomic"): String {
        require(accepts(source, "GET", url, false)) { tr("漫画源返回了无效地址") }
        require(html.length <= MAX_HTML_CHARS) { tr("漫画源页面超过读取上限") }
        val siteChallenge = title.contains("Just a moment", true) || title.contains("Attention Required", true) ||
            html.contains("__cf_chl_") || html.contains("cf-browser-verification") ||
            html.contains("/cdn-cgi/challenge-platform/")
        val myComicDenied = source == "mycomic" && isMyComicDenialTitle(title)
        val biliChallenge = source == "bilimanga" && (title.contains("搜尋驗證") || title.contains("搜索验证") ||
            html.contains("aui-ver-form") || html.contains("search_challenge"))
        val status = when {
            httpStatus >= 400 -> httpStatus
            siteChallenge || biliChallenge || myComicDenied -> 403
            html.isBlank() || source == "mycomic" && !html.contains("MYCOMIC", true) -> 502
            else -> 200
        }
        // Error pages may contain transient verification tokens. Never expose them to JS adapters.
        val headers = JSONObject().put("Content-Type", "text/html; charset=utf-8")
        if (siteChallenge) headers.put("cf-mitigated", "challenge")
        val publicUrl = Uri.parse(url).buildUpon().clearQuery().fragment(null).build().toString()
        return JSONObject().put("status", status).put("url", publicUrl).put("headers", headers)
            .put("body", if (status == 200) html else "").toString()
    }

    private val myComicDenialTitle = Regex(
        """^(?:(?:MYCOMIC)\s*[|:\-]\s*)?(?:HTTP\s+)?(?:403\s*[-:\u2013]?\s*)?(?:Access Denied|Forbidden)(?:\s*[|:\-]\s*MYCOMIC)?$""",
        RegexOption.IGNORE_CASE,
    )

    private fun isMyComicDenialTitle(title: String): Boolean = myComicDenialTitle.matches(title.trim())

    @SuppressLint("SetJavaScriptEnabled")
    fun read(context: Context, url: String, userAgent: String, job: Job?, source: String = "mycomic"): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "浏览器读取不能阻塞主线程" }
        require(accepts(source, "GET", url, false))
        job?.ensureActive()
        val main = Handler(Looper.getMainLooper())
        val done = AtomicBoolean(false)
        val result = AtomicReference<String?>()
        val latch = CountDownLatch(1)
        var browser: WebView? = null
        fun finish(value: String) {
            if (done.compareAndSet(false, true)) { result.set(value); latch.countDown() }
        }
        fun fail(message: String) = finish(JSONObject().put("error", message).toString())
        main.post {
            if (done.get()) return@post
            try {
                val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
                val view = WebView(context.applicationContext)
                browser = view
                view.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    userAgentString = userAgent
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                cookies.setAcceptThirdPartyCookies(view, false)
                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return request.url.scheme !in setOf("https", "about")
                        val allowed = accepts(source, request.method, request.url.toString(), false)
                        if (!allowed) fail("漫画源跳转到了其他页面，请在书源管理中重新验证")
                        return !allowed
                    }
                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (!request.isForMainFrame || done.get()) return
                        val status = response.statusCode
                        finish(response(url, "", "", status, source))
                        view.stopLoading()
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                        if (request.isForMainFrame) fail("漫画源浏览器读取失败：${error.description}")
                    }
                    override fun onPageFinished(view: WebView, current: String?) {
                        if (done.get()) return
                        if (!accepts(source, "GET", current.orEmpty(), false)) { fail("漫画源页面地址无效"); return }
                        view.evaluateJavascript("""
                            (() => { const html=document.documentElement.outerHTML;
                            return JSON.stringify({url:location.href,title:document.title,
                                html:html.length<=$MAX_HTML_CHARS?html:null}); })()
                        """.trimIndent()) { value ->
                            if (done.get()) return@evaluateJavascript
                            try {
                                val payload = JSONObject(JSONArray("[$value]").getString(0))
                                check(!payload.isNull("html")) { "漫画源页面超过读取上限" }
                                val answer = response(payload.getString("url"), payload.optString("title"), payload.getString("html"), 200, source)
                                cookies.flush()
                                finish(answer)
                            } catch (e: Exception) { fail(e.message ?: "漫画源页面读取失败") }
                        }
                    }
                }
                // Keep the site session in CookieManager; no import from the independent JS cookie jar.
                if (source == "bilimanga") {
                    cookies.setCookie("https://www.bilimanga.net", "night=1; Path=/")
                }
                view.loadUrl(url)
            } catch (e: Exception) { fail(e.message ?: "漫画源浏览器不可用") }
        }
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (!latch.await(100, TimeUnit.MILLISECONDS)) {
                job?.ensureActive()
                if (System.nanoTime() >= deadline) { fail("漫画源读取超时，请在书源管理中完成站点验证"); break }
            }
            job?.ensureActive()
            return result.get() ?: JSONObject().put("error", "漫画源浏览器未返回页面").toString()
        } finally {
            done.set(true)
            main.post { browser?.let { it.stopLoading(); it.destroy() }; browser = null }
        }
    }
}
