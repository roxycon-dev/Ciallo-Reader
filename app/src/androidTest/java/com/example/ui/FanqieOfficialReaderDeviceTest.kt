package com.example.ui

import android.webkit.WebView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.library.OnlineNovelChapterState
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The source result is a fixture; the actual chapter failure and WebView are production code. */
class FanqieOfficialReaderDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun actualFailureOpensCanonicalPageOnlyAfterTapAndKeepsNativeRetry() {
        val prefs = PreferencesManager(compose.activity)
        val tts = TtsManager(compose.activity)
        val officialUrl = "https://fanqienovel.com/reader/7405908406688547353"
        val chapter = ComicChapter(officialUrl, "第一章")
        var retries = 0
        try {
            compose.setContent {
                MyApplicationTheme {
                    OnlineBookReader(
                        work = SearchBook("fixture", "fanqie", "公开测试", ""),
                        catalog = listOf(chapter),
                        state = OnlineNovelChapterState(requested = chapter, error = "测试：正文不可用"),
                        pages = emptyMap(), marked = emptySet(), prefs = prefs, tts = tts,
                        load = { retries++ }, openExternal = { error("Expected the in-app reader") },
                        position = { _, _, _, _, _ -> }, continuation = null,
                        onRecord = {}, onSession = {}, onBack = {},
                    )
                }
            }
            compose.onNodeWithText("章节加载失败：测试：正文不可用").assertExists()
            compose.onNodeWithText("番茄小说原站").assertDoesNotExist()
            compose.onNodeWithText("重试加载").performClick()
            compose.runOnIdle { assertEquals(1, retries) }
            compose.onNodeWithText("在番茄官网打开").performClick()
            compose.onNodeWithText("番茄小说原站").assertExists()
            onView(isAssignableFrom(WebView::class.java)).check { view, error ->
                if (error != null) throw error
                val webView = view as WebView
                assertEquals(officialUrl, webView.originalUrl ?: webView.url)
                assertTrue(webView.settings.javaScriptEnabled)
            }
            // Opt-in review of only the authorized official page. Never tap any page controls.
            if (InstrumentationRegistry.getArguments().getString("fanqieLiveVisual") == "true") {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                Thread.sleep(9000)
                val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                instrumentation.targetContext.openFileOutput("fanqie-official-visual.png", 0).use {
                    check(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                screenshot.recycle()
            }
            compose.onNodeWithText("关闭").performClick()
            compose.onNodeWithText("番茄小说原站").assertDoesNotExist()
        } finally { tts.release() }
    }
}
