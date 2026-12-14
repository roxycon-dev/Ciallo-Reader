package com.example.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTextInput
import com.example.data.favorite.ComicProgressEntity
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h1200dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicChapterLabelsTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun detailKeepsFractionalEpisodesAndDoesNotNumberExtrasOrNotices() {
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("book", "source", "测试漫画", "测试作者"),
                    chapters = listOf(ComicChapter("decimal", "180.5话 鹰身女妖", order = 0f),
                        ComicChapter("extra", "番外2", order = 1f),
                        ComicChapter("notice", "2026-10-18 停更公告", order = 2f)),
                    loading = false, error = null, downloadingChapters = emptySet(),
                    downloadProgress = emptyMap(), pausedChapters = emptySet(),
                    onBack = {}, onRetry = {}, onChapterClick = {}, onDownloadChapter = {},
                    onDownloadAll = {}, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }
        compose.onNodeWithText("第 180.5 话 · 未读").assertIsDisplayed()
        compose.onNodeWithText("番外2").assertIsDisplayed()
        compose.onNodeWithText("2026-10-18 停更公告").assertIsDisplayed()
        for (wrong in listOf("第 180 话", "第 2 话", "第 3 话", "第 2026 话")) {
            compose.onNodeWithText(wrong, substring = true).assertDoesNotExist()
        }
        compose.onNodeWithText("第 180.5 话 · P1", substring = true).assertIsDisplayed()
    }

    @Test fun progressRefreshKeepsTheInitialDetailViewport() {
        val progress = mutableStateOf<ComicProgressEntity?>(null)
        val loading = mutableStateOf(true)
        val chapters = (1..25).map { ComicChapter("c$it", "第 $it 话", order = it.toFloat()) }
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("book", "source", "测试漫画", "测试作者"),
                    chapters = if (loading.value) emptyList() else chapters,
                    loading = loading.value, error = null, downloadingChapters = emptySet(),
                    downloadProgress = emptyMap(), pausedChapters = emptySet(),
                    onBack = {}, onRetry = {}, onChapterClick = {}, onDownloadChapter = {},
                    onDownloadAll = {}, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                    progress = progress.value,
                )
            }
        }

        compose.onNodeWithText("测试作者").assertIsDisplayed()
        compose.runOnIdle { loading.value = false }
        compose.onNodeWithText("目录").assertIsDisplayed()
        compose.runOnIdle {
            progress.value = ComicProgressEntity(
                sourceId = "source", comicId = "book", lastChapterId = "c25",
                lastChapterIndex = 24, lastPageIndex = 3, lastPageCount = 20,
            )
        }
        compose.onNodeWithText("第 25 话 · P4", substring = true).assertIsDisplayed()
        compose.onNodeWithText("目录").assertIsDisplayed()
    }

    @Test fun jmNumberFromOldLinkAndWholeDownloadKeepSourceOrderWhileViewingDescending() {
        val batches = mutableListOf<List<String>>()
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("https://example.test/album/123456", "js_jm", "示例", "测试作者"),
                    chapters = listOf(
                        ComicChapter("a", "完结篇", order = 12f),
                        ComicChapter("z", "序章", order = 1f),
                        ComicChapter("external", "链接", order = 4f, external = true),
                        ComicChapter("paused", "已暂停", order = 5f),
                        ComicChapter("busy", "下载中", order = 7f),
                        ComicChapter("saved", "已保存", order = 8f),
                    ),
                    loading = false, error = null, downloadingChapters = setOf("busy"),
                    downloadProgress = emptyMap(), pausedChapters = setOf("paused"),
                    downloadedChapterIds = setOf("saved"),
                    onBack = {}, onRetry = {}, onChapterClick = {}, onDownloadChapter = {},
                    onDownloadAll = { batch -> batches.add(batch.map { it.id }) },
                    onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }
        compose.onNodeWithText("JM123456").assertIsDisplayed()
        compose.onNodeWithText("正序").performClick()
        compose.onNodeWithText("整本下载").performClick()
        compose.runOnIdle { assertEquals(0, batches.size) }
        compose.onNodeWithText("下载 2 话 · 约 4.0 MB").performClick()
        compose.waitUntil(5000) { batches.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(listOf("z", "a")), batches) }
    }

    @Test fun publicNumberFromCustomDetailLinkIsOnlyShownForComics() {
        val textMode = mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("https://example.test/gallery/00173/", "json_custom", "示例", "作者"),
                    chapters = listOf(ComicChapter("1", "序章")), textMode = textMode.value,
                    loading = false, error = null, downloadingChapters = emptySet(),
                    downloadProgress = emptyMap(), pausedChapters = emptySet(),
                    onBack = {}, onRetry = {}, onChapterClick = {}, onDownloadChapter = {},
                    onDownloadAll = {}, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }
        compose.onNodeWithText("编号：00173").assertIsDisplayed()
        compose.runOnIdle { textMode.value = true }
        compose.onNodeWithText("小说").assertIsDisplayed()
        compose.onNodeWithText("编号：00173").assertDoesNotExist()
    }

    @Test fun selectAllDownloadsOnlyEligibleChapters() {
        val requested = mutableListOf<String>()
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("book", "source", "测试漫画", "测试作者"),
                    chapters = listOf(
                        ComicChapter("eligible", "第 1 话", order = 1f),
                        ComicChapter("cached", "第 2 话", order = 2f),
                        ComicChapter("external", "第 3 话", order = 3f, external = true),
                        ComicChapter("paused", "第 4 话", order = 4f),
                    ),
                    loading = false, error = null, downloadingChapters = emptySet(),
                    downloadProgress = emptyMap(), pausedChapters = setOf("paused"),
                    downloadedChapterIds = setOf("cached"),
                    onBack = {}, onRetry = {}, onChapterClick = {},
                    onDownloadChapter = { error("Multi-select must submit one batch") },
                    onDownloadAll = { batch -> requested.addAll(batch.map { it.id }) }, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }

        compose.onNodeWithText("多选").performClick()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("已选 1 话").assertIsDisplayed()
        compose.onNodeWithText("下载 1 话 · 约 2.0 MB").performClick()
        compose.runOnIdle { assertEquals(listOf("eligible"), requested) }
    }
    @Test fun novelCatalogCanFilterBookmarksAndSearchByVolume() {
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("novel", "alicesw", "小说测试", "作者", novelInfo =
                        com.example.source.NovelInfo(status = "连载中", synopsis = "在线目录的简介")),
                    chapters = listOf(ComicChapter("a", "曙光", volume = "第一卷"), ComicChapter("b", "归途", volume = "第二卷")),
                    loading = false, error = null, downloadingChapters = emptySet(), textMode = true,
                    downloadProgress = emptyMap(), pausedChapters = emptySet(),
                    bookmarkedChapterIds = setOf("b"),
                    onBack = {}, onRetry = {}, onChapterClick = {}, onDownloadChapter = {},
                    onDownloadAll = {}, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }
        compose.onNodeWithText("在线目录的简介").assertIsDisplayed()
        // The compact catalog intentionally keeps its search and filter controls behind this toggle.
        compose.onNodeWithText("书签").assertDoesNotExist()
        compose.onNodeWithText("目录工具").assertIsDisplayed().performClick()
        compose.onNodeWithText("书签").assertIsDisplayed().performClick()
        compose.onNodeWithText("曙光").assertDoesNotExist()
        compose.onNodeWithText("归途").assertIsDisplayed()
        compose.onNodeWithText("全部").performClick()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("第一卷")
        compose.onNodeWithText("曙光").assertIsDisplayed()
        compose.onNodeWithText("归途").assertDoesNotExist()
    }

    @Test fun novelUsesTheSameRowDownloadLongPressAndBatchSelectionAsComics() {
        val requested = mutableListOf<List<String>>()
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = SearchBook("book", "alicesw", "在线小说", "作者"),
                    chapters = listOf(ComicChapter("a", "晨光"), ComicChapter("b", "午后"), ComicChapter("c", "黄昏")),
                    loading = false, error = null, downloadingChapters = emptySet(), textMode = true,
                    downloadProgress = emptyMap(), pausedChapters = emptySet(), downloadedChapterIds = setOf("b"),
                    onBack = {}, onRetry = {}, onChapterClick = {},
                    onDownloadChapter = { requested += listOf(it.id) },
                    onDownloadAll = { batch -> requested += batch.map { it.id } },
                    onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }
        compose.onNodeWithText("未下载").assertDoesNotExist()
        compose.onNodeWithText("目录工具").assertIsDisplayed().performClick()
        compose.onNodeWithText("未下载").assertIsDisplayed().performClick()
        compose.onNodeWithText("午后").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("下载")[0].performClick()
        compose.runOnIdle { assertEquals(listOf(listOf("a")), requested) }
        compose.onNodeWithText("晨光").performTouchInput { longClick() }
        compose.onNodeWithText("已选 1 章").assertIsDisplayed()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("下载 2 章").performClick()
        compose.runOnIdle { assertEquals(listOf("a", "c"), requested.last()) }
        compose.onNodeWithText("整本下载").performClick()
        compose.onNodeWithText("整本下载到书架").assertIsDisplayed()
        compose.onNodeWithText("下载 2 章").performClick()
        compose.runOnIdle { assertEquals(3, requested.size) }
    }
}
