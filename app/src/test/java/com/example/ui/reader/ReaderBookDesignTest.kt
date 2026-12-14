package com.example.ui.reader

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderPageAnchors
import com.example.ui.ReaderScreen
import com.example.ui.comic.ComicReaderBackgrounds
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.pageturn.PageTurnType
import com.example.ui.rememberChapterPages
import com.example.ui.theme.AppFonts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
class ReaderBookDesignTest {
    @get:Rule val compose = createComposeRule()

    @Test fun headingReserveMatchesTheRenderedBlockAndEveryPageFits() {
        data class Spec(val width: Int, val height: Int, val density: Float, val fontScale: Float, val font: Int, val line: Int)
        val sizes = listOf(Spec(304, 525, 1f, 1f, 18, 28), Spec(608, 1050, 2f, 1f, 18, 28),
            Spec(510, 610, 2.5f, 1.35f, 30, 32), Spec(490, 220, 2.5f, 1.5f, 26, 32))
        val content = (1..25).joinToString("\n") { "第 $it 行：朝霞映过渡口。𠮷野🙂 gypq" }
        var chosen by mutableIntStateOf(0)
        var published = -1
        var pages = emptyList<String>()
        var opening: ReaderChapterOpening? = null
        var renderedHeight = -1
        lateinit var measurer: TextMeasurer
        lateinit var body: TextStyle
        compose.setContent {
            val index = chosen
            val spec = sizes[index]
            val density = Density(spec.density, spec.fontScale)
            key(index) {
                CompositionLocalProvider(LocalDensity provides density) {
                    body = TextStyle(fontSize = spec.font.sp, lineHeight = spec.line.sp, fontFamily = AppFonts.Serif,
                        platformStyle = PlatformTextStyle(includeFontPadding = false))
                    val book = rememberChapterOpening("第四章  风从海上来，沿着渡口与石堤向更远的地方去", 4,
                        spec.width, spec.height, body, Color.Black, false)
                    val result = rememberChapterPages(content, spec.width, spec.height, body, book?.reservePx ?: 0, false)
                    measurer = rememberTextMeasurer()
                    if (book != null) Box(Modifier.width(with(density) { spec.width.toDp() })
                        .onSizeChanged { renderedHeight = it.height }) { ChapterOpeningHeader(book) }
                    SideEffect {
                        if (result.isNotEmpty()) { pages = result; opening = book; published = index }
                    }
                }
            }
        }
        val reserves = mutableListOf<Int>()
        for ((index, spec) in sizes.withIndex()) {
            compose.runOnIdle { chosen = index }
            compose.waitUntil(15_000) { compose.waitForIdle(); published == index }
            compose.waitForIdle()
            val reserve = opening?.reservePx ?: 0
            reserves += reserve
            assertTrue("heading budget: $reserve for $spec", reserve <= spec.height * .4f)
            if (index < 2) {
                assertTrue(reserve > 0)
                assertEquals("CHAPTER 04", opening?.eyebrow)
                assertEquals(reserve, renderedHeight)
            }
            assertEquals("No lost or repeated text for $spec", content, pages.joinToString(""))
            val anchors = ReaderPageAnchors(pages)
            compose.runOnIdle {
                pages.forEachIndexed { n, text ->
                    assertEquals(n, anchors.pageAt(anchors.startOf(n)))
                    assertEquals(text, content.substring(anchors.startOf(n), anchors.startOf(n + 1)))
                    val measured = measurer.measure(text, style = body, constraints = Constraints(maxWidth = spec.width))
                    val room = spec.height - if (n == 0) reserve else 0
                    assertTrue("Page $n, $spec: height ${measured.size.height}, room $room", measured.size.height <= room)
                }
            }
        }
        assertTrue("Scaling must not apply density twice: $reserves", kotlin.math.abs(reserves[1] - 2 * reserves[0]) <= 6)
        assertEquals("Prefer the body to a clipped title on a tiny window", 0, reserves.last())
    }

    @Test fun minuteBroadcastUpdatesOnlyWhileMounted() {
        lateinit var context: Context
        var mounted by mutableStateOf(true)
        var stamp = 1_700_000_000_000L
        var reads = 0
        fun shown() = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(stamp))
        compose.setContent {
            context = LocalContext.current
            if (mounted) ReaderMinuteClock(Color.Black) { reads++; stamp }
        }
        compose.onNodeWithText(shown()).assertExists()
        compose.runOnIdle {
            stamp += 60_000L
            context.sendBroadcast(Intent(Intent.ACTION_TIME_TICK))
        }
        compose.waitForIdle()
        compose.onNodeWithText(shown()).assertExists()
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        val closed = reads
        compose.runOnIdle { context.sendBroadcast(Intent(Intent.ACTION_TIME_TICK)) }
        compose.waitForIdle()
        assertEquals(closed, reads)
    }

    @Test fun explicitPaperStaysUntintedWhenThemeOrQualityChanges() {
        val custom = Color(0xFF91B0C2)
        var input by mutableStateOf(1 to NovelWarmWhite)
        var quality by mutableStateOf(RenderQuality.MAX)
        lateinit var surface: NovelPaper
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides quality) {
                val result = rememberNovelPaper(input.first, input.second)
                SideEffect { surface = result }
            }
        }
        compose.runOnIdle {
            assertEquals(NovelWarmWhite, surface.base)
            assertNotNull(surface.grain)
        }
        // The same mounted surface must forget both the texture and the spine shader.
        for ((theme, color) in listOf(0 to Color.White, 5 to Color.Black, 99 to custom)) {
            compose.runOnIdle { input = theme to color }
            compose.runOnIdle {
                assertEquals(color, surface.base)
                assertEquals(0f, surface.grainOpacity, 0f)
                assertNull(surface.grain)
                assertNull(surface.fallback)
                assertNull(surface.optical)
            }
        }
        compose.runOnIdle {
            input = 2 to custom
            quality = RenderQuality.MINIMAL
        }
        compose.runOnIdle {
            assertEquals(custom, surface.base)
            assertNull(surface.grain)
            assertNull(surface.optical)
            assertNull(surface.fallback)
        }
    }

    @Test fun surfaceCachePreservesComicAndPureBlackContracts() {
        assertSame(ComicReaderBackgrounds.paperTextureRaw(81), ComicReaderBackgrounds.paperTexture(84).asAndroidBitmap())
        assertSame(PaperTextures.novel, PaperTextures.novel)
        assertEquals(0f, novelGrainOpacity(0), 0f)
        assertEquals(0f, novelGrainOpacity(5), 0f)
        assertTrue(novelGrainOpacity(1) in .03f.. .06f)
        assertEquals(.02f, novelGrainOpacity(3), 0f)
        assertEquals(.05f, bookReadFraction(0, 10, .5f), .0001f)
        assertEquals(.5f, bookReadFraction(1, 2, 0f), .0001f)
        assertEquals(1f, bookReadFraction(9, 10, 1f), .0001f)
        assertEquals(0f, bookReadFraction(0, 0, Float.NaN), 0f)
        assertEquals(0f, bookReadFraction(0, 1, Float.NaN), 0f)
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun actualReaderShowsOpeningAndFirstBodyLine() {
        lateinit var root: android.view.View
        val book = Book(id = 21, title = "试读", filePath = "sample", totalChapters = 5, currentChapterIndex = 3)
        val chapters = List(5) { n -> Chapter(bookId = 21, chapterOrder = n, title = "风从海上来",
            content = "天还未亮，渡船已从江心开过来。\n" +
                (1..70).joinToString("\n") { "木桨擦过水面，岸边的声音便一点点远了。第 $it 行。" }) }
        compose.setContent {
            val context = LocalContext.current
            root = androidx.compose.ui.platform.LocalView.current.rootView
            val prefs = remember { PreferencesManager(context).apply {
                readerTheme = 1; pageTurnMode = PageTurnType.COVER.id; showOverlayHeaderFooter = true
            } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.LOW) {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = chapters,
                        readerLoading = false, loadedChapterIndices = chapters.indices.toSet(), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("CHAPTER 04").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onAllNodesWithText("CHAPTER 04").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("天还未亮", substring = true).onFirst().assertIsDisplayed()
        System.getProperty("ciallo.reader.probes")?.let { path ->
            val bmp = compose.runOnIdle {
                android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                    .also { root.draw(android.graphics.Canvas(it)) }
            }
            java.io.File(path, "opening-portrait.png").outputStream().use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
