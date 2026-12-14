@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import com.example.data.PreferencesManager
import com.example.discover.*
import com.example.library.*
import com.example.source.*
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.CardTweaks
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise actual Android rendering and pointer dispatch, with no external books, accounts or probes. */
@RunWith(AndroidJUnit4::class)
class W6OpticalFlowsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private val fixture: Context by lazy {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        object : ContextWrapper(compose.activity) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("w6_fixture_$name", mode)
            override fun getCacheDir() = File(app.cacheDir, "w6").apply { mkdirs() }
        }
    }

    private fun screen(content: @Composable () -> Unit) {
        val context = fixture
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalContext provides context, LocalHapticsEnabled provides false,
                    LocalRenderQuality provides RenderQuality.MAX,
                ) {
                    Surface(Modifier.fillMaxSize().testTag("w6_frame")) { content() }
                }
            }
        }
    }

    private fun frame(name: String): Int {
        val source = compose.onNodeWithTag("w6_frame").captureToImage().asAndroidBitmap()
        val image = checkNotNull(source.copy(Bitmap.Config.ARGB_8888, false))
        try {
            File(fixture.cacheDir, "$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            assertTrue("Empty screen: $name", pixels.any { it != pixels.first() })
            return pixels.contentHashCode()
        } finally {
            image.recycle()
        }
    }

    @Test fun settingsGridCommitsTheSteppedReminder() {
        val prefs = PreferencesManager(fixture).apply { restReminderMinutes = 17 }
        screen {
            SettingsTabScreen(prefs, emptyList(), onOpenThemePalette = {}, onOpenCardTweaks = {})
        }
        frame("settings")
        compose.onNodeWithTag("settings_content").performScrollToKey("settings-护眼与提醒")
        compose.onNodeWithTag("rest_minutes_open").performScrollTo().performClick()
        compose.onNodeWithTag("minutes_plus").performTouchInput { click() }
        val input = compose.onNodeWithTag("minutes_input")
        assertEquals("18", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithTag("minutes_confirm").performClick()
        compose.waitUntil(5_000) { prefs.restReminderMinutes == 18 }
        input.assertDoesNotExist()
        frame("reminder")
    }

    @Test fun physicalSliderHoldKeepsDrivingTheActualCardUntilRelease() {
        var tweaks by mutableStateOf(CardTweaks())
        screen { CardAppearanceScreen(tweaks, { change -> tweaks = change(tweaks) }, {}) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        val slider = compose.onNodeWithContentDescription("3D 倾斜最大角度").performScrollTo()
        compose.waitForIdle()
        val id = compose.onNodeWithTag("card_live_preview", useUnmergedTree = true).fetchSemanticsNode().id
        compose.mainClock.autoAdvance = false
        try {
            slider.performTouchInput { down(center); moveBy(Offset(width * .18f, 0f), 65) }
            compose.mainClock.advanceTimeBy(355)
            val held = frame("tuning-held")
            compose.mainClock.advanceTimeBy(780)
            assertNotEquals(held, frame("tuning-moved"))
            slider.performTouchInput { up() }
            compose.mainClock.advanceTimeBy(1500)
            frame("tuning-settled")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        assertEquals(id, compose.onNodeWithTag("card_live_preview", useUnmergedTree = true).fetchSemanticsNode().id)
        assertNotEquals(CardTweaks(), tweaks)
    }

    @Test fun toolboxShowsOnlyTheInjectedResultAfterManualTap() {
        var settings by mutableStateOf(NetworkSettings(
            proxyMode = ProxyMode.HTTP, proxyHost = "fixture.invalid", proxyPort = 8080
        ))
        var calls = 0
        screen {
            NetworkToolboxPage(settings, { update -> settings = update(settings); true }, {
                calls++
                LinkReadback(42, 204)
            }, {})
        }
        compose.runOnIdle { assertEquals(0, calls) }
        compose.onNodeWithTag("network_test").performScrollTo().performTouchInput { click() }
        compose.onNodeWithText("42 ms").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, calls) }
        frame("link")
    }

    @Test fun searchSubmissionScrollsToTheTappedSealWithoutOpeningTheWrongCard() {
        val loader = ImageLoader.Builder(fixture).build()
        var query by mutableStateOf("行旅")
        var searched by mutableStateOf(false)
        var opened: SearchBook? = null
        val state = LazyStaggeredGridState()
        val expanded = mutableStateMapOf<String, Boolean>()
        val groups = listOf("飞鸟", "青山", "春水").mapIndexed { index, name ->
            val id = "offline-$index"
            val books = (1..9).map { SearchBook("book-$it", id, "$name · 行旅 $it", "书房") }
            LibraryUiState.AggregateGroup(id, name, books, null)
        }
        try {
            screen {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    UnifiedSearchField(query, { query = it }, { searched = true }, {}, {}, "聚合漫画", false,
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp), searching = false)
                    if (searched) AggregateResultsPane(
                        LibraryUiState.AggregateResults(groups, false), state, expanded, query, 0,
                        split = false, novels = false, extraBottomPadding = 0.dp,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        preview = {}, fullSpan = { false },
                        card = { group, book, _ ->
                            StaggeredComicCard(book, loader, emptyMap(), group.sourceName) { opened = book }
                        },
                        emptyContent = {},
                    )
                }
            }
            compose.onNodeWithTag("library_submit").performTouchInput { click() }
            compose.onNodeWithTag("aggregate_source_offline-1").performTouchInput { click() }
            compose.onNodeWithTag("aggregate_source_offline-1").assertIsSelected()
            compose.onNodeWithTag("aggregate_header_offline-1").assertIsDisplayed()
            frame("library")
            compose.onNodeWithText("青山 · 行旅 1", useUnmergedTree = true).assertIsDisplayed().performTouchInput { click() }
            compose.runOnIdle { assertEquals(groups[1].books[0], opened) }
        } finally {
            loader.shutdown()
        }
    }

    @Test fun discoverPodiumKeepsIndependentCoverTargets() {
        val source = object : ComicSource {
            override val id = "offline-gallery"
            override val name = "画报"
            override val capabilities = SourceCapabilities(supportComic = true)
            override suspend fun discover(query: DiscoverQuery) = SourceResult.Success(DiscoverPage(
                (1..12).map { i ->
                    DiscoverEntry(SearchBook("work-$i", id, "纸鸢集 $i", "图书馆",
                        comicInfo = ComicInfo(status = "ongoing")), rank = i,
                        updatedAt = System.currentTimeMillis() - i * 60_000)
                }
            ))
            override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
            override suspend fun getDetail(bookId: String) = error("No remote lookup")
            override suspend fun getDownloadInfo(bookId: String) = error("No downloads")
            override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
            override suspend fun logout() = Unit
            override suspend fun isLoggedIn() = false
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
            override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        }
        DiscoverStore(fixture).prefs.edit().clear().putBoolean("cache", false)
            .putString("feed_aggregate", "").putString("layout", "LIST")
            .putString("last_dimension", "RANKING").apply()
        val manager = SourceManager()
        runBlocking { manager.registerSource(source) }
        val opened = mutableListOf<String>()
        screen {
            DiscoverScreen(manager, emptyList(), emptySet(), { _, _ -> fail("Unexpected follow") },
                { opened += it.id }, {}, {}, downloadEntry = {
                    DownloadCenterButton(DownloadIndicatorState()) {}
                })
        }
        compose.waitUntil(12_000) { compose.onAllNodesWithTag("discover_podium_1").fetchSemanticsNodes().isNotEmpty() }
        frame("discover")
        for (rank in 1..3) {
            compose.onNodeWithTag("discover_podium_$rank").assertIsDisplayed().performTouchInput { click() }
        }
        compose.runOnIdle { assertEquals(listOf("work-1", "work-2", "work-3"), opened) }
    }
}
