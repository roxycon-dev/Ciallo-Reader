package com.example.ui

import androidx.compose.runtime.mutableStateOf
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeLeft
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.library.OnlineNovelChapterState
import com.example.library.OnlineNovelPage
import com.example.source.ComicChapter
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnlineNovelReaderDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun keepsReadingDuringFailedChapterSwitchAndRevealsRetriedText() {
        val first = ComicChapter("first", "第一章")
        val second = ComicChapter("second", "第二章")
        val initial = OnlineNovelPage(first, body("旧"), 1)
        val loaded = OnlineNovelPage(second, body("新"), 1)
        val state = mutableStateOf(OnlineNovelChapterState(requested = first, loading = true))
        var requests = 0
        var retries = 0
        val ttsManager = TtsManager(compose.activity)
        val prefs = PreferencesManager(compose.activity)
        compose.setContent {
            MyApplicationTheme {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "reader") {
                    composable("reader") {
                        NovelReaderScreen(
                            bookTitle = "在线小说验证",
                            listeningBookKey = "online:device-fixture",
                            ttsManager = ttsManager,
                            prefs = prefs,
                            state = state.value,
                            hasNextChapter = state.value.page?.chapter == first,
                            hasPrevChapter = state.value.page?.chapter == second,
                            onBack = {},
                            onRetry = {
                                retries++
                                state.value = state.value.copy(loading = true, error = null)
                            },
                            onLoadPrev = {},
                            onLoadNext = {
                                requests++
                                state.value = state.value.copy(requested = second, loading = true)
                            }
                        )
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("正在加载正文").assertIsDisplayed()
        compose.runOnIdle { state.value = OnlineNovelChapterState(initial, first) }
        compose.onNodeWithText("旧段落 0").assertIsDisplayed()
        compose.onNodeWithContentDescription("听书模式").performClick()
        compose.onNodeWithTag("reader_listening_mini_bar").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("从当前页听起").assertIsDisplayed()
        compose.onNodeWithText("停止听书").performClick()
        compose.onNodeWithTag("reader_listening_mini_bar").assertDoesNotExist()
        compose.onNodeWithContentDescription("词典查词").performClick()
        compose.onNodeWithText("从正文选词").performClick()
        compose.onNodeWithText("查询选中文字").assertIsNotEnabled()
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.onNodeWithText("查询选中文字").assertDoesNotExist()
        compose.onNodeWithContentDescription("下一章").performClick()
        compose.onNodeWithContentDescription("下一章").assertIsNotEnabled()
        compose.onNodeWithText("旧段落 0").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, requests)
            state.value = state.value.copy(loading = false, error = "夹具章节失败")
        }
        compose.onNodeWithText("夹具章节失败").assertIsDisplayed()
        compose.onNodeWithText("旧段落 0").assertIsDisplayed()
        compose.onNodeWithContentDescription("重试").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            assertEquals(second, state.value.requested)
            state.value = OnlineNovelChapterState(loaded, second)
        }
        compose.onNodeWithText("新段落 0").assertIsDisplayed()
        compose.onNodeWithText("旧段落 0").assertDoesNotExist()
        compose.onNodeWithContentDescription("本章进度").performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(.60f))
        }
        compose.onNodeWithText("新段落 0").assertDoesNotExist()
        compose.onRoot().performTouchInput { click(center) }
        compose.onNodeWithContentDescription("本章进度").assertDoesNotExist()
        compose.onRoot().performTouchInput { click(center) }
        compose.onNodeWithContentDescription("本章进度").assertIsDisplayed()
        compose.runOnIdle { ttsManager.release() }
    }

    @Test fun failedFanqieChapterOffersExplicitPublisherNavigationAlongsideRetry() {
        val context = compose.activity.applicationContext
        val tts = TtsManager(context)
        val prefs = PreferencesManager(context)
        val chapter = ComicChapter("https://fanqienovel.com/reader/7600000000000000002", "纸灯第一章")
        var retryCount = 0
        val opened = mutableListOf<String?>()
        try {
            compose.setContent {
                MyApplicationTheme {
                    OnlineBookReader(
                        work = com.example.source.SearchBook("7610000000000000001", "fanqie", "纸灯", "测试作者"),
                        catalog = listOf(chapter), state = OnlineNovelChapterState(requested = chapter, error = "夹具暂不可用"),
                        pages = emptyMap(), marked = emptySet(), prefs = prefs, tts = tts, load = { retryCount++ },
                        openExternal = { opened += it.externalUrl }, position = { _, _, _, _, _ -> },
                        continuation = null, onRecord = {}, onSession = {}, onBack = {},
                    )
                }
            }
            compose.onNodeWithText("夹具暂不可用", substring = true).assertIsDisplayed()
            compose.runOnIdle { assertTrue(opened.isEmpty()) }
            compose.onNodeWithText("在番茄官网打开").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(listOf(chapter.id), opened); assertEquals(0, retryCount) }
            compose.onNodeWithText("重试加载").performClick()
            compose.runOnIdle { assertEquals(1, retryCount) }
        } finally {
            compose.runOnIdle { tts.release() }
        }
    }

    @Test fun fullReaderSharesMenusAndLoadsAndRetriesTheSelectedChapter() {
        val first = ComicChapter("100", "第一章")
        val second = ComicChapter("300", "第二章")
        val initial = OnlineNovelPage(first, body("旧"), 1)
        val state = mutableStateOf(OnlineNovelChapterState(initial, first))
        val pages = mutableStateOf(mapOf(first.id to initial))
        val context = compose.activity.applicationContext
        val prefs = PreferencesManager(context)
        val mode = prefs.pageTurnMode
        val tts = TtsManager(context)
        var attempts = 0
        val visited = mutableListOf<String>()
        val marked = mutableStateOf(emptySet<String>())
        try {
            prefs.pageTurnMode = 4
            compose.setContent {
                MyApplicationTheme {
                    OnlineBookReader(
                        work = com.example.source.SearchBook("session", "test", "在线阅读", "作者"),
                        catalog = listOf(first, second), state = state.value, pages = pages.value,
                        marked = marked.value, prefs = prefs, tts = tts,
                        load = { chapter ->
                            if (chapter == second) {
                                attempts++
                                if (attempts <= 2) state.value = state.value.copy(requested = second, error = "测试断线")
                                else {
                                    val page = OnlineNovelPage(second, body("新"), 1)
                                    pages.value = pages.value + (second.id to page)
                                    state.value = OnlineNovelChapterState(page, second)
                                }
                            } else state.value = OnlineNovelChapterState(initial, first)
                        },
                        openExternal = {}, bookmark = { c, _, enabled ->
                            marked.value = if (enabled) setOf(c.id) else emptySet()
                        },
                        position = { c, _, _, _, _ -> visited.add(c.id) }, continuation = null,
                        onRecord = {}, onSession = {}, onBack = {}
                    )
                }
            }
            compose.onNodeWithText("旧段落 0", substring = true).assertIsDisplayed()
            compose.onRoot().performTouchInput { click(center) }
            compose.onNodeWithContentDescription("目录").assertIsDisplayed()
            compose.onNodeWithContentDescription("书签").performClick()
            compose.runOnIdle { assertEquals(setOf(first.id), marked.value) }
            compose.onNodeWithContentDescription("下一章").performClick()
            compose.onNodeWithText("测试断线", substring = true).assertIsDisplayed()
            compose.runOnIdle { assertEquals(1, attempts); assertTrue(second.id !in visited) }
            compose.onNodeWithText("返回阅读").performClick()
            compose.onNodeWithText("旧段落 0", substring = true).assertIsDisplayed()
            compose.onRoot().performTouchInput { click(center) }
            compose.onNodeWithContentDescription("下一章").performClick()
            compose.onNodeWithText("重试加载").performClick()
            compose.onNodeWithText("新段落 0", substring = true).assertIsDisplayed()
            compose.runOnIdle { assertEquals(3, attempts); assertTrue(second.id in visited) }
        } finally {
            compose.runOnIdle { tts.release() }
            prefs.pageTurnMode = mode
        }
    }

    @Test fun pagedOnlineReaderSwipesToNextChapterWithoutLoadingTheWholeBook() {
        val catalog = listOf(ComicChapter("1", "第一章"), ComicChapter("2", "第二章"), ComicChapter("3", "第三章"))
        val initial = OnlineNovelPage(catalog.first(), "第一页正文。", 1)
        val state = mutableStateOf(OnlineNovelChapterState(initial, catalog.first()))
        val pages = mutableStateOf(mapOf("1" to initial))
        val context = compose.activity.applicationContext
        val prefs = PreferencesManager(context)
        val mode = prefs.pageTurnMode
        val tts = TtsManager(context)
        val requests = mutableListOf<String>()
        val visited = mutableListOf<String>()
        try {
            prefs.pageTurnMode = 2
            compose.setContent {
                MyApplicationTheme {
                    OnlineBookReader(
                        work = com.example.source.SearchBook("swipe", "test", "滑动翻页", "作者"),
                        catalog = catalog, state = state.value, pages = pages.value,
                        marked = emptySet(), prefs = prefs, tts = tts,
                        load = { chapter ->
                            requests += chapter.id
                            val page = OnlineNovelPage(chapter, "第二页正文。", 1)
                            pages.value = pages.value + (chapter.id to page)
                            state.value = OnlineNovelChapterState(page, chapter)
                        },
                        openExternal = {}, bookmark = { _, _, _ -> },
                        position = { c, _, _, _, _ -> visited.add(c.id) }, continuation = null,
                        onRecord = {}, onSession = {}, onBack = {}
                    )
                }
            }
            compose.waitUntil(8000) { "1" in visited }
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitUntil(8000) { "2" in visited }
            compose.runOnIdle { assertEquals(listOf("2"), requests) }
        } finally {
            compose.runOnIdle { tts.release() }
            prefs.pageTurnMode = mode
        }
    }

    private fun body(prefix: String): String = List(60) { "${prefix}段落 $it" }.joinToString("\n\n")
}
