package com.example.library

import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import coil.imageLoader
import com.example.download.DownloadState
import com.example.source.*
import com.example.ui.components.CatalogFlights
import com.example.ui.components.LocalCatalogFlights
import com.example.ui.components.clearCoverFlights
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryCardsW6EntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun resetFlights() = clearCoverFlights(null)

    private fun shot(node: SemanticsNodeInteraction, name: String): File {
        val output = File("build/reports/w6-library-cards/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        node.captureRoboImage(output.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return output
    }

    private object Fixture : BookSource {
        override val id = "fixture-seal"
        override val name = "星海画册"
        override val capabilities = SourceCapabilities(supportComic = true)
        override suspend fun search(keyword: String): Nothing = error("UI test: no network")
        override suspend fun getDetail(bookId: String): Nothing = error("UI test: no detail request")
        override suspend fun getDownloadInfo(bookId: String): Nothing = error("UI test: no download")
        override suspend fun login(credential: LoginCredential): Nothing = error("UI test: no credentials")
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = false
    }

    @Test fun sourceSheetExpandsOnlyAfterOptInAndCommitsTheChosenSourceOnce() {
        var show by mutableStateOf(true)
        var multilingual by mutableStateOf(false)
        var online by mutableStateOf(false)
        val selected = mutableListOf<String>()
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                if (show) SourcePickerSheet(
                    aggregateMode = true, aggregateKind = "comic", currentSource = null,
                    comicSources = listOf(Fixture), novelSources = emptyList(),
                    multiLanguageSearch = multilingual, onToggleMultiLanguageSearch = { multilingual = it },
                    onlineKeywordLookup = online, onToggleOnlineKeywordLookup = { online = it },
                    onSelectAggregate = { selected += it }, onSelectSource = { selected += it },
                    onManageSources = {}, onDismiss = { show = false },
                )
            }
        }
        compose.onNodeWithText("聚合漫画（全部）").assertIsSelected()
        compose.onNodeWithTag("online_keyword_option").assertDoesNotExist()
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.onNodeWithTag("online_keyword_option").performScrollTo().assertIsDisplayed()
        compose.onAllNodes(isToggleable())[1].performClick()
        compose.runOnIdle { assertTrue(multilingual && online) }
        shot(compose.onNodeWithTag("library_source_options"), "source-sheet")
        compose.onNodeWithTag("library_source_options").performScrollToNode(hasText(Fixture.name))
        compose.onNodeWithText(Fixture.name).assertIsNotSelected().performClick()
        compose.mainClock.advanceTimeBy(1100L)
        compose.runOnIdle { assertEquals(listOf(Fixture.id), selected) }
    }

    @Test fun oldGlyphIsRetainedDuringRetractionAndHasNoSettledGhost() {
        var changed by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Column {
                    LibrarySourceOption("原选项", "聚合", !changed, 0) {}
                    LibrarySourceOption("新选项", "单源", changed, 1, "fixture") { changed = true }
                }
            }
        }
        // A collection snapshots matching node IDs on first use. Re-query after every frame.
        fun checks() = compose.onAllNodesWithTag("library_source_check", useUnmergedTree = true)
        checks().assertCountEquals(1)
        compose.mainClock.autoAdvance = false
        // Invoke the actual selection action synchronously. Injecting a touch while the
        // clock is stopped also freezes selectable's press delay, before onClick runs.
        compose.onNodeWithText("新选项").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        compose.runOnIdle { assertTrue("The selection must commit before we sample its exit", changed) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithText("原选项").assertIsNotSelected()
        compose.onNodeWithText("新选项").assertIsSelected()
        checks().assertCountEquals(2)
        val frames = checks().fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
        assertTrue("Outgoing and incoming marks belong to separate rows",
            frames.first().boundsInRoot.bottom < frames.last().boundsInRoot.top)
        compose.mainClock.advanceTimeBy(680)
        checks().assertCountEquals(1)
        compose.onNodeWithText("新选项").assertIsSelected()
        val remaining = checks().fetchSemanticsNodes().single()
        assertTrue(remaining.boundsInRoot.top > frames.first().boundsInRoot.bottom)
    }

    @Test fun masksFadeOnlyTheOverflowingEdgesWithoutPunchingThroughTheBackdrop() {
        val scroll = ScrollState(0)
        compose.setContent {
            Box(Modifier.size(200.dp, 36.dp).background(Color.Blue).testTag("strip")) {
                Row(Modifier.fillMaxWidth().keywordEdgeFade(scroll).horizontalScroll(scroll)) {
                    Box(Modifier.size(400.dp, 36.dp).background(Color.Red))
                }
            }
        }
        fun checkFrame(x: Int, leftFade: Boolean, rightFade: Boolean) {
            compose.runOnIdle { runBlocking { scroll.scrollTo(x) } }
            val image = BitmapFactory.decodeFile(shot(compose.onNodeWithTag("strip"), "mask-$x").absolutePath)
            fun checkPixel(column: Int, fade: Boolean) {
                val pixel = image.getPixel(column, image.height / 2)
                assertEquals("Backdrop must not become transparent", 255, android.graphics.Color.alpha(pixel))
                assertEquals("Edge at x=$x column=$column", fade,
                    android.graphics.Color.blue(pixel) > android.graphics.Color.red(pixel))
            }
            checkPixel(1, leftFade)
            checkPixel(image.width / 2, false)
            checkPixel(image.width - 2, rightFade)
            image.recycle()
        }
        checkFrame(0, false, true)
        checkFrame(scroll.maxValue / 2, true, true)
        checkFrame(scroll.maxValue, true, false)
    }

    @Test fun resultCardDoesNotStartADownloadOnBodyTapAndChildrenNeverOpenDetails() {
        val host = CatalogFlights()
        val loader = compose.activity.imageLoader
        val book = SearchBook("card-01", "demo", "星潮手稿", "示例作者", language = "中文")
        var state by mutableStateOf<DownloadState>(DownloadState.Idle)
        var detail by mutableStateOf(false)
        val active = DownloadState.Downloading(43L, 100L, .43f)
        val taps = mutableListOf<String>()
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalCatalogFlights provides host) {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                        LibraryBookCard(book, state, loader,
                            onToggleFavorite = { taps += "favorite" },
                            onStartDownload = { taps += "start"; state = active },
                            onPauseDownload = { taps += "pause"; state = DownloadState.Paused(43, 100) },
                            onResumeDownload = { taps += "resume"; state = active },
                            onOpenDownloads = { taps += "center" },
                            onOpenDetails = { taps += "details"; detail = true })
                    }
                    if (detail) NovelDetailSheet(
                        book, "示例", loader, loading = false, error = null, state = state,
                        onDismiss = { detail = false }, onDownload = {}, onRead = {},
                        onPause = {}, onResume = {}, onCancel = {},
                    )
                }
            }
        }
        compose.waitUntil(8000) {
            compose.onAllNodesWithContentDescription(book.title, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("加入我喜欢的").performTouchInput { click() }
        compose.onNodeWithTag("download_button_idle").performTouchInput { click() }
        compose.onNodeWithContentDescription("暂停").performTouchInput { click() }
        compose.onNodeWithContentDescription("继续下载").performTouchInput { click() }
        compose.onNodeWithContentDescription("查看进度").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf("favorite", "start", "pause", "resume", "center"), taps)
            assertNull(host.request)
        }
        shot(compose.onNodeWithTag("library_book_card"), "card-running")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("library_book_card").performTouchInput { click(percentOffset(.7f, .13f)) }
        compose.mainClock.advanceTimeBy(144)
        compose.runOnIdle {
            val flight = requireNotNull(host.request)
            assertTrue(flight.matches(book.sourceId, book.id))
            assertTrue(flight.dialog)
            assertNotNull(flight.target)
            assertEquals(6, taps.size)
            assertEquals("details", taps.last())
        }
    }

    @Test fun welcomeRevealsTheWallpaperAndKeepsAllThreeActions() {
        val actions = mutableListOf<String>()
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Box(Modifier.fillMaxSize().background(Color(0xFFFFE8C7)).testTag("wallpaper")) {
                    LibraryWelcomeScreen({ actions += "file" }, { actions += "search" },
                        { actions += "manage" }, hasOnlineSource = true)
                }
            }
        }
        val image = BitmapFactory.decodeFile(shot(compose.onNodeWithTag("wallpaper"), "welcome").absolutePath)
        assertEquals(0xFFFFE8C7.toInt(), image.getPixel(3, image.height / 2))
        image.recycle()
        listOf("import_local", "online_search", "source_manage").forEach { action ->
            compose.onNodeWithTag("welcome_${action}_card").performScrollTo().performClick()
        }
        compose.runOnIdle { assertEquals(listOf("file", "search", "manage"), actions) }
    }

    @Test fun reducedMotionShowsLiveProgressAndRemovesTheLastCompletedBanner() {
        var summary by mutableStateOf<LibraryTransferSummary?>(null)
        var opens = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Column {
                        LibraryDownloadBanner(summary) { opens++ }
                        KeywordSearchPreview(listOf("星河", "Milky Way", "Galaxie", "銀河系", "银河"),
                            "已使用本地名称", emptyMap(), emptyMap())
                    }
                }
            }
        }
        compose.onNodeWithTag("download_progress_banner").assertDoesNotExist()
        compose.runOnIdle { summary = LibraryTransferSummary(1, DownloadState.Downloading(41L, 100L, .41f), .41f) }
        compose.onNodeWithText("下载中 · 41%").assertIsDisplayed()
        compose.onNodeWithTag("download_progress_banner").performClick()
        compose.onNodeWithText("搜索用词").performClick()
        compose.onNodeWithText("已提交表示交给书源处理，结果由书源返回。长按名称可复制。").assertIsDisplayed()
        shot(compose.onRoot(), "banner-words")
        compose.onNodeWithText("搜索用词").performClick()
        compose.runOnIdle { assertEquals(1, opens); summary = null }
        compose.onNodeWithTag("download_progress_banner").assertDoesNotExist()
        compose.onNodeWithTag("keyword_chips").assertIsDisplayed()
    }
}
