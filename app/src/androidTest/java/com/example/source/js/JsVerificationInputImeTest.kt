package com.example.source.js

import android.app.Instrumentation
import android.app.AlertDialog
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 书源验证码输入框必须自动拉起软键盘。
 *
 * 回归背景：JS 书源的 UI.showInputDialog（含图片验证码）此前只调用 EditText.requestFocus()，
 * 系统不会替程序化取得焦点的输入框自动 show IME，表现为「输入框能点、键盘不弹、验证码打不了」。
 *
 * 判定用设备级事实 `dumpsys input_method` 的 mInputShown，而不是
 * InputMethodManager.isAcceptingText —— 后者会被上一次输入会话的残留状态污染（实测撤掉修复也会通过）。
 */
@RunWith(AndroidJUnit4::class)
class JsVerificationInputImeTest {

    @Test
    fun verificationCodeDialogRaisesSoftKeyboard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        prepareActivity(instrumentation)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertFalse("前置条件：开始前软键盘应处于收起状态", inputShown(instrumentation))

            val scope = CoroutineScope(Dispatchers.Main)
            try {
                scenario.onActivity { activity ->
                    scope.launch {
                        withTimeoutOrNull(15_000) { awaitJsInputDialog(activity, "请输入验证码") }
                    }
                }
                assertTrue("验证码输入框应自动弹出软键盘", waitForIme(instrumentation))
            } finally {
                scope.cancel()
                instrumentation.waitForIdleSync()
            }
        }
    }

    @Test
    fun tappingWebsiteVerificationFieldOpensImeAndAcceptsTyping() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        prepareActivity(instrumentation)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertFalse(inputShown(instrumentation))
            val loaded = CountDownLatch(1)
            lateinit var browser: WebView
            lateinit var dialog: AlertDialog
            scenario.onActivity { activity ->
                browser = WebView(activity).apply {
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            loaded.countDown()
                        }
                    }
                }
                dialog = createWebsiteVerificationDialog(activity, browser)
                dialog.setOnDismissListener { browser.destroy() }
                dialog.show()
                browser.loadDataWithBaseURL(null, """
                    <meta name="viewport" content="width=device-width, initial-scale=1">
                    <input id="code" type="text" aria-label="Verification code"
                        style="width:90%; height:60px; font-size:20px;">
                """.trimIndent(), "text/html", "UTF-8", null)
            }
            assertTrue("Verification form must load", loaded.await(10, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            val tap = IntArray(2)
            scenario.onActivity {
                browser.getLocationOnScreen(tap)
                val density = browser.resources.displayMetrics.density
                tap[0] += (40 * density).toInt()
                tap[1] += (35 * density).toInt()
            }
            shell(instrumentation, "input tap ${tap[0]} ${tap[1]}")
            assertTrue("Tapping the HTML input must open the soft keyboard", waitForIme(instrumentation))
            shell(instrumentation, "input text 1234")
            val typed = AtomicReference<String>()
            val read = CountDownLatch(1)
            scenario.onActivity {
                browser.evaluateJavascript("document.getElementById('code').value") { value ->
                    typed.set(value)
                    read.countDown()
                }
            }
            assertTrue(read.await(5, TimeUnit.SECONDS))
            assertEquals("\"1234\"", typed.get())
            scenario.onActivity { dialog.dismiss() }
        }
    }

    @Test
    fun verificationNeedsARealCatalogueAndRejectsRecommendationLinksOnChallengePage() {
        val host = "www.bilimanga.net"
        val url = "https://$host/search/fixture_1.html"
        ActivityScenario.launch(com.example.ui.comic.ComicReaderTestActivity::class.java).use { scenario ->
            fun inspect(title: String, html: String): String {
                val reply = AtomicReference<String>()
                val loaded = CountDownLatch(1)
                lateinit var browser: WebView
                scenario.onActivity { activity ->
                    browser = WebView(activity).apply {
                        settings.javaScriptEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String) {
                                view.evaluateJavascript(websiteVerificationProbe(host)) { result ->
                                    reply.set(result)
                                    loaded.countDown()
                                }
                            }
                        }
                        loadDataWithBaseURL(url, "<html><head><title>$title</title></head><body>$html</body></html>",
                            "text/html", "UTF-8", null)
                    }
                }
                try {
                    assertTrue(loaded.await(10, TimeUnit.SECONDS))
                    return reply.get()
                } finally { scenario.onActivity { browser.destroy() } }
            }
            val publicResult = "<a class='book-layout' href='/detail/42.html'>纸船</a>"
            assertEquals("false", inspect("搜尋驗證", publicResult))
            assertEquals("false", inspect("普通页面", "$publicResult<form class='aui-ver-form'></form>"))
            assertEquals("false", inspect("普通页面", "<a href='/detail/42.html'>广告</a>"))
            assertEquals("true", inspect("搜尋結果", publicResult))
            assertEquals("true", inspect("搜尋結果", "<p class='no-result'>暂无结果</p>"))
        }
    }

    private fun prepareActivity(instrumentation: Instrumentation) {
        val context = instrumentation.targetContext
        context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("has_seen_onboarding", true)
            .putBoolean("has_seen_welcome", true)
            .commit()

        // 回到桌面把任何残留的输入会话收起来，保证「弹出前」的状态干净（HOME 会收起 IME）。
        shell(instrumentation, "input keyevent 3")
        Thread.sleep(800)
    }

    private fun waitForIme(instrumentation: Instrumentation): Boolean {
        repeat(60) {
            if (inputShown(instrumentation)) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun inputShown(instrumentation: Instrumentation): Boolean {
        val output = ByteArrayOutputStream()
        instrumentation.uiAutomation.executeShellCommand("dumpsys input_method").use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { it.copyTo(output) }
        }
        val dump = output.toString(Charsets.UTF_8.name())
        // 只用 mInputShown：mIsInputViewShown 在 Nexus/Google IME 上即使键盘收起仍为 true，不可用作判据。
        return dump.contains("mInputShown=true")
    }

    private fun shell(instrumentation: Instrumentation, command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
        }
    }
}
