@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run only on a clean, isolated AVD; repeat with 800x1280 and 1280x800 at 160 dpi. */
@RunWith(AndroidJUnit4::class)
class TabletNovelDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun ordinaryTabletTurnsFromPhysicalEdgesAndRestoresTheSameAnchor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                super.getSharedPreferences("tablet_novel_device_fixture", android.content.Context.MODE_PRIVATE)
        }
        val prefs = PreferencesManager(fixture).apply {
            pageTurnMode = PageTurnType.COVER.id
            readerTheme = 1
            fontSize = 18f
            lineHeight = 28f
            marginHorizontal = 16
            showOverlayHeaderFooter = true
            incognitoBrowsingEnabled = false
        }
        val columns = ReaderColumnSettings(context)
        val previousColumns = columns.columns
        val hardware = HardwareRendererCompat.isDrawingEnabled()
        val book = Book(id = 754510, title = "渡口拾光", filePath = "memory", totalChapters = 1)
        val chapter = Chapter(
            bookId = book.id,
            chapterOrder = 0,
            title = "天亮以前",
            content = (1..480).joinToString("\n") {
                "渡口记事第${it}段，桥洞下的潮水漫过一级石阶，船尾那盏纸灯在雾里远去。"
            },
        )
        var widthDp = 0
        var heightDp = 0
        var posture: WindowPosture? = null
        var exits = 0
        val opening = hasText("渡口记事", substring = true)
        fun leaves() = compose.onAllNodes(opening, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }
            .sortedBy { it.boundsInRoot.left }
        fun visibleText() = leaves().joinToString("") { node ->
            node.config[SemanticsProperties.Text].joinToString("") { it.text }
        }
        fun clickEdge(x: Float, y: Float = .52f) {
            compose.onRoot().performTouchInput { click(Offset(width * x, height * y)) }
        }
        fun capture(name: String) {
            compose.waitForIdle()
            instrumentation.waitForIdleSync()
            val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot()) {
                "Isolated AVD did not return a screenshot"
            }
            try {
                File(context.cacheDir, "$name-${widthDp}.png").outputStream().use {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                screenshot.recycle()
            }
        }
        columns.columns = ReaderColumns.Auto
        HardwareRendererCompat.setDrawingEnabled(true)
        try {
            compose.setContent {
                val config = LocalConfiguration.current
                val currentPosture = rememberWindowPosture()
                SideEffect {
                    widthDp = config.screenWidthDp
                    heightDp = config.screenHeightDp
                    posture = currentPosture
                }
                val tts = remember { TtsManager(context) }
                DisposableEffect(tts) { onDispose { tts.release() } }
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(
                        LocalRenderQuality provides RenderQuality.HIGH,
                        LocalReduceMotion provides true,
                    ) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = listOf(chapter),
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = { exits++ },
                            onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                            highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
            compose.waitForIdle()
            assertTrue("Wrong AVD configuration: ${widthDp}×${heightDp} dp", widthDp in 780..820 || widthDp in 1260..1300)
            val landscape = widthDp > heightDp
            assertEquals(if (landscape) WindowPosture.TABLET_LANDSCAPE else WindowPosture.TABLET_PORTRAIT, posture)
            assertTrue("Wrong safe view height: ${widthDp}×${heightDp} dp",
                if (landscape) heightDp in 700..820 else heightDp in 1150..1300)
            val expectedLeaves = if (landscape) 2 else 1
            compose.waitUntil(25_000) { leaves().size == expectedLeaves }
            val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val initial = leaves()
            if (landscape) {
                assertTrue(initial.first().boundsInRoot.right < viewport.center.x)
                assertTrue(initial.last().boundsInRoot.left > viewport.center.x)
            } else {
                assertTrue(initial.single().boundsInRoot.left > viewport.left + viewport.width * .04f)
            }
            val first = visibleText()
            clickEdge(.97f)
            compose.waitUntil(15_000) { leaves().size == expectedLeaves && visibleText().let { it.isNotEmpty() && it != first } }
            clickEdge(.03f)
            compose.waitUntil(15_000) { visibleText() == first }

            // Capture the restored reading surface before any HUD or dialog can occlude it.
            compose.onNodeWithTag("reader-progress-track").assertDoesNotExist()
            capture("tablet-novel")

            if (landscape) {
                clickEdge(.97f, .88f)
                compose.onNodeWithTag("reader-progress-track").assertIsDisplayed()
                compose.onNode(hasContentDescription("排版设置") or hasContentDescription("Typography")).performClick()
                val panel = compose.onNodeWithTag("reading-settings-panel").assertIsDisplayed()
                val bounds = panel.fetchSemanticsNode().boundsInRoot
                assertTrue("Settings panel blocks the left page: $bounds", bounds.left > viewport.center.x)
                // Compose can be idle while WindowManager still fades the Dialog window in.
                instrumentation.uiAutomation.waitForIdle(350, 5_000)
                capture("tablet-novelPanel")
                panel.performTouchInput {
                    swipe(start = Offset(width * .22f, height * .14f), end = Offset(width * .90f, height * .14f), durationMillis = 280L)
                }
                compose.waitUntil(8_000) { compose.onAllNodesWithTag("reading-settings-panel").fetchSemanticsNodes().isEmpty() }
                compose.waitUntil(8_000) { visibleText() == first }
            }
            assertEquals(0, exits)

        } finally {
            columns.columns = previousColumns
            HardwareRendererCompat.setDrawingEnabled(hardware)
        }
    }
}
