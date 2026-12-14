package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.R
import com.example.i18n.readerStringResource
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real reader + local synthetic PNG fixtures only. Run on an isolated debug tablet AVD. */
@RunWith(AndroidJUnit4::class)
class TabletComicDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private data class Surface(val width: Int, val height: Int, val posture: WindowPosture, val settings: String) {
        val landscape get() = width > height
        val screenshotWidth get() = if (landscape) 1280 else 800
    }

    // Chroma signatures identify individual decoded leaves in a compositor screenshot.
    private val leafColors = intArrayOf(
        0xff18517b.toInt(), 0xff19633b.toInt(), 0xffa43154.toInt(),
        0xff5e3790.toInt(), 0xffa45119.toInt(), 0xff185664.toInt(),
    )

    private fun fixture(key: String, index: Int): ComicPageRef.Local {
        val file = File(context.cacheDir, "$key-$index.png")
        val bitmap = Bitmap.createBitmap(600, 1000, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawColor(0xfff1e9d7.toInt())
            repeat(3) { panel ->
                val top = 24f + panel * 320f
                brush.color = leafColors[index]
                canvas.drawRect(20f, top, 580f, top + 300f, brush)
                brush.color = 0xfff3d099.toInt()
                canvas.drawCircle(145f + index * 28f, top + 118f, 56f - panel * 6f, brush)
            }
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return ComicPageRef.Local("$key-$index", file.absolutePath)
    }

    private fun withReader(config: ComicReaderConfig, initialPage: Int, verify: (Surface, AtomicInteger) -> Unit) {
        val key = "tablet-comic-fixture-${SystemClock.elapsedRealtimeNanos()}"
        val previousDrawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(true)
        val store = ComicSettingsStore(context)
        val scans = List(6) { fixture(key, it) }
        val surface = AtomicReference<Surface?>()
        val raw = AtomicInteger(-1)
        try {
            store.saveBookConfig(key, config)
            compose.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        val viewport = LocalConfiguration.current
                        val posture = rememberWindowPosture()
                        val label = readerStringResource(R.string.reader_settings)
                        SideEffect { surface.set(Surface(viewport.screenWidthDp, viewport.screenHeightDp, posture, label)) }
                        ComicReaderCore(
                            scans, "Tablet synthetic comic", null, key, initialPage,
                            modifier = Modifier.fillMaxSize(),
                            onPageChanged = { page, _ -> raw.set(page) },
                            onExit = { error("A reader gesture must not exit the fixture") },
                        )
                    }
                }
            }
            compose.waitUntil(20_000) { raw.get() >= 0 && surface.get() != null }
            val actual = checkNotNull(surface.get())
            assertTrue("Set the isolated AVD to 800x1280dp or 1280x800dp; actual=$actual",
                minOf(actual.width, actual.height) in 690..850 && maxOf(actual.width, actual.height) in 1140..1300)
            assertEquals(if (actual.landscape) WindowPosture.TABLET_LANDSCAPE else WindowPosture.TABLET_PORTRAIT, actual.posture)
            android.util.Log.i("TabletComicDeviceTest", "Reader viewport ${actual.width}x${actual.height}dp (${actual.posture})")
            verify(actual, raw)
        } finally {
            store.clearBookConfig(key)
            scans.forEach { File(it.path).delete() }
            HardwareRendererCompat.setDrawingEnabled(previousDrawing)
        }
    }

    private fun captureAfterArtwork(surface: Surface) {
        val expected = if (surface.landscape) intArrayOf(1, 2) else intArrayOf(1)
        val until = SystemClock.elapsedRealtime() + 15_000L
        var lastCounts = IntArray(expected.size)
        do {
            compose.waitForIdle()
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            if (screenshot != null) {
                val image = if (screenshot.config == Bitmap.Config.HARDWARE) {
                    try {
                        checkNotNull(screenshot.copy(Bitmap.Config.ARGB_8888, false))
                    } finally {
                        screenshot.recycle()
                    }
                } else screenshot
                try {
                    val counts = IntArray(expected.size)
                    val stride = (minOf(image.width, image.height) / 140).coerceAtLeast(2)
                    for (y in (image.height / 5) until (image.height * 4 / 5) step stride) {
                        for (x in (image.width / 10) until (image.width * 9 / 10) step stride) {
                            val side = if (surface.landscape && x >= image.width / 2) 1 else 0
                            val color = image.getPixel(x, y)
                            val ink = leafColors[expected[side]]
                            fun delta(shift: Int) = kotlin.math.abs(((color shr shift) and 255) - ((ink shr shift) and 255))
                            if (delta(16) <= 9 && delta(8) <= 9 && delta(0) <= 9) counts[side]++
                        }
                    }
                    lastCounts = counts
                    // Require significant image coverage, and in a spread also physical left/right order.
                    if (counts.all { it >= 140 }) {
                        val output = File(context.cacheDir, "tablet-comic-${surface.screenshotWidth}.png")
                        output.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        assertTrue(output.length() > 0)
                        return
                    }
                } finally {
                    image.recycle()
                }
            }
            SystemClock.sleep(120)
        } while (SystemClock.elapsedRealtime() < until)
        fail("Decoded fixture artwork never reached the expected viewport leaves: ${lastCounts.contentToString()} ($surface)")
    }

    @Test fun smartSpreadAndSettingsUseRealTabletPosture() {
        withReader(ComicReaderConfig(
            mode = ComicMode.SMART, automaticFit = true, doubleFirstAlone = true, doubleGapDp = 0f,
            direction = ComicDirection.LTR, pageAnim = ComicPageAnim.NONE,
            hideSystemBars = false, translationEnabled = false,
        ), 1) { surface, _ ->
            // The same saved raw page is single in portrait, then the first leaf of a pair in landscape.
            val label = if (surface.landscape) "2–3 / 6" else "2 / 6"
            compose.onNodeWithText(label).assertIsDisplayed()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription(com.example.i18n.pageOf("2"))
                    .fetchSemanticsNodes().any { it.boundsInRoot.width > 0f }
            }
            captureAfterArtwork(surface)

            compose.onNodeWithContentDescription(surface.settings).performClick()
            val inspector = compose.onNodeWithTag("comic_settings_inspector", useUnmergedTree = true).assertIsDisplayed()
            val panel = inspector.fetchSemanticsNode().boundsInRoot
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val dp = compose.density.density
            assertTrue("Inspector crossed the intended width cap: $panel", panel.width / dp <= if (surface.landscape) 462 else 582)
            if (surface.landscape) {
                assertTrue("Inspector must sit on the trailing edge", root.right - panel.right < dp * 60)
                inspector.performTouchInput {
                    swipe(Offset(width * .32f, 24f * dp), Offset(width - 5f * dp, 24f * dp), 250)
                }
                compose.waitUntil(8_000) { compose.onAllNodesWithTag("comic_settings_inspector", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
            } else {
                assertTrue("Portrait sheet should keep the upper artwork visible", panel.top > root.top + root.height * .22f)
                assertTrue("Portrait sheet must be centred", kotlin.math.abs(panel.center.x - root.center.x) < dp * 20)
            }
        }
    }

    @Test fun blankSideGuttersReallyScrollAndCornerTapRestoresHud() {
        withReader(ComicReaderConfig(
            mode = ComicMode.CONTINUOUS, direction = ComicDirection.LTR, pageAnim = ComicPageAnim.NONE,
            webtoonLandscapeWidth = 75, hideSystemBars = false, translationEnabled = false,
        ), 0) { surface, raw ->
            val canvas = compose.onNodeWithTag("comic_vertical_canvas", useUnmergedTree = true)
            val firstArt = compose.onNodeWithTag("comic_vertical_art_0", useUnmergedTree = true)
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription(com.example.i18n.pageOf("1")).fetchSemanticsNodes().isNotEmpty()
            }
            val full = canvas.fetchSemanticsNode().boundsInRoot
            val art = firstArt.fetchSemanticsNode().boundsInRoot
            val dp = compose.density.density
            // The proportional portrait column may fill an 800dp viewport; its 22% edge still scrolls.
            if (surface.landscape) assertTrue("Fixture has no local side gutter", art.left - full.left > 140f * dp)
            val hud = compose.onNodeWithContentDescription(surface.settings)
            hud.assertIsDisplayed()
            canvas.performTouchInput { click(Offset(22f * dp, height * .79f)) }
            compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription(surface.settings).fetchSemanticsNodes().isEmpty() }
            repeat(3) {
                canvas.performTouchInput { swipe(Offset(22f * dp, height * .78f), Offset(22f * dp, height * .18f), 350) }
            }
            compose.waitUntil(8_000) { raw.get() > 0 }
            canvas.performTouchInput { advanceEventTime(400); click(Offset(width - 22f * dp, height * .79f)) }
            compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription(surface.settings).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
