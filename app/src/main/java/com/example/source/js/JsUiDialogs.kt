package com.example.source.js

import com.example.i18n.tr

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.text.InputType
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private fun AlertDialog.dismissAfterCancellation() {
    // Activity teardown may already have removed the dialog's window.
    Handler(Looper.getMainLooper()).post { runCatching { dismiss() } }
}

/** JS dialogs use platform EditText/WebView input connections. Keep the native
 * widgets, but size them against the host window (which survives rotation) instead
 * of the physical display. Never replace the caller's OnDismissListener. */
private fun AlertDialog.fitSourceWindow(activity: Activity, browser: Boolean) {
    val dialogWindow = window ?: return
    val owner = activity.window.decorView
    val decor = dialogWindow.decorView
    fun resize() {
        val metrics = activity.resources.displayMetrics
        val width = owner.width.takeIf { it > 0 } ?: metrics.widthPixels
        val height = owner.height.takeIf { it > 0 } ?: metrics.heightPixels
        val cap = ((if (browser) 720 else 520) * metrics.density).toInt()
        val w = minOf(cap, (width * if (browser) .96f else .86f).toInt()).coerceAtLeast(1)
        val h = if (browser) (height * .85f).toInt() else LayoutParams.WRAP_CONTENT
        if (dialogWindow.attributes.width != w || dialogWindow.attributes.height != h) dialogWindow.setLayout(w, h)
    }
    val listener = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resize() }
    owner.addOnLayoutChangeListener(listener)
    decor.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: android.view.View) = resize()
        override fun onViewDetachedFromWindow(view: android.view.View) {
            owner.removeOnLayoutChangeListener(listener)
            view.removeOnAttachStateChangeListener(this)
        }
    })
    resize()
}

/**
 * 追踪当前前台 Activity，供 JS 源的 UI 对话框使用。
 * 通过 applicationContext 注册生命周期回调，无需修改 Manifest。
 */
object JsActivityTracker {
    @Volatile
    private var current = java.lang.ref.WeakReference<Activity>(null)
    private val registered = java.util.concurrent.atomic.AtomicBoolean(false)

    fun register(context: Context) {
        val app = context.applicationContext as? android.app.Application ?: return
        if (!registered.compareAndSet(false, true)) return
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { current = java.lang.ref.WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) { if (current.get() === activity) current.clear() }
            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: Activity) { if (current.get() === activity) current.clear() }
        })
    }

    fun currentActivity(): Activity? = current.get()
}

/**
 * 挂起式输入对话框：实现 Venera 契约的 UI.showInputDialog。
 * 支持展示图片（验证码），返回用户输入文本；取消返回空串。
 */
suspend fun awaitJsInputDialog(
    context: Context,
    title: String,
    imageBase64: String? = null
): String = withContext(Dispatchers.Main) {
    val activity = JsActivityTracker.currentActivity()
        ?: throw IllegalStateException(tr("无可用界面（请回到 App 后重试）"))
    suspendCancellableCoroutine { cont ->
        val density = activity.resources.displayMetrics.density
        val pad = (24 * density).toInt()
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        if (!imageBase64.isNullOrBlank()) {
            runCatching {
                val bytes = android.util.Base64.decode(
                    imageBase64.substringAfter("base64,"), android.util.Base64.DEFAULT
                )
                val iv = ImageView(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (180 * density).toInt()
                    )
                    adjustViewBounds = true
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { setImageBitmap(it) }
                }
                container.addView(iv)
            }
        }
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(input)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(android.widget.ScrollView(activity).apply { addView(container) })
            .setPositiveButton("确定") { _, _ -> cont.resume(input.text.toString()) }
            .setNegativeButton("取消") { _, _ -> cont.resume("") }
            .setOnCancelListener { cont.resume("") }
            .create()
        cont.invokeOnCancellation { dialog.dismissAfterCancellation() }
        dialog.show()
        dialog.fitSourceWindow(activity, browser = false)
        // 书源验证码键盘弹不出来的根因：AlertDialog 里只调 requestFocus() 并不会拉起软键盘，
        // 系统不会替程序化取得焦点的 EditText 自动 show IME，于是用户看得到输入框却打不了字。
        // 这里把窗口 IME 模式显式设为「弹出 + 随键盘调整高度」，并在控件挂载后主动 showSoftInput。
        dialog.window?.setSoftInputMode(
            LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        input.requestFocus()
        input.post {
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }
}

internal fun createWebsiteVerificationDialog(activity: Activity, browser: WebView): AlertDialog {
    browser.isFocusableInTouchMode = true
    return AlertDialog.Builder(activity)
        .setTitle(tr("站点验证"))
        .setView(browser)
        .setNegativeButton(tr("取消"), null)
        .create().apply {
            setOnShowListener {
                window?.apply {
                    // AlertDialog checks for a text editor before the WebView has a focused HTML field.
                    clearFlags(LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                    setSoftInputMode(LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                }
                fitSourceWindow(activity, browser = true)
                browser.layoutParams = browser.layoutParams.apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    height = ViewGroup.LayoutParams.MATCH_PARENT
                }
            }
        }
}

/** A user-operated site verification, with cookies kept in the app's browser jar. */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
suspend fun awaitWebsiteVerification(url: String, userAgent: String): Boolean = withContext(Dispatchers.Main) {
    require(android.net.Uri.parse(url).host in setOf("mycomic.com", "nhentai.net", "www.bilimanga.net", "xbookcn.app"))
    val activity = JsActivityTracker.currentActivity()
        ?: throw IllegalStateException(tr("请回到应用后打开站点验证"))
    suspendCancellableCoroutine { continuation ->
        val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
        val browser = WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = userAgent
        }
        var mainPageOk = false
        val dialog = createWebsiteVerificationDialog(activity, browser)
        fun complete(success: Boolean) {
            if (!continuation.isActive) return
            if (success) {
                cookies.flush()
                CfWebViewSolver.syncToJsCookieJar(activity, url)
            }
            continuation.resume(success)
            dialog.dismiss()
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val destination = request.url
                if (!request.isForMainFrame) {
                    return destination.scheme != "https" && destination.toString() != "about:blank"
                }
                return destination.scheme != "https" || destination.host != android.net.Uri.parse(url).host
            }
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                mainPageOk = true
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) mainPageOk = false
            }
            override fun onPageFinished(view: WebView, currentUrl: String?) {
                if (!mainPageOk || android.net.Uri.parse(currentUrl.orEmpty()).host != android.net.Uri.parse(url).host) return
                val selector = when (android.net.Uri.parse(url).host) {
                    "www.bilimanga.net" -> "a[href*=\"/detail/\"]"
                    "xbookcn.app" -> "a[href*=\"/book/\"],article.reading-text,#search-books"
                    else -> "a[href*=\"/cn/comics/\"],a[href^=\"/g/\"],div.gallery"
                }
                view.evaluateJavascript("Boolean(document.querySelector('$selector'))") { value ->
                    if (value == "true") complete(true)
                }
            }
        }
        dialog.setOnDismissListener {
            browser.stopLoading()
            browser.destroy()
            if (continuation.isActive) continuation.resume(false)
        }
        continuation.invokeOnCancellation { dialog.dismissAfterCancellation() }
        dialog.show()
        browser.loadUrl(url)
    }
}
