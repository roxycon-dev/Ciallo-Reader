package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.example.ui.reader.LocalSelectionLoupeFactory
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.R
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.Chapter
import com.example.data.PublicationIndex
import com.example.ui.ComicReaderScreen
import com.example.i18n.readerStringResource
import com.example.i18n.tr
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Isolated, offline debug host. Never opens the user's shelf or screenshots the desktop. */
@RunWith(AndroidJUnit4::class)
class W5ComicDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun capture(name: String) {
        val dir = File(context.cacheDir, "w5").apply { mkdirs() }
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            assertTrue(image.width > 0 && image.height > 0)
            File(dir, "comic-$name.png").outputStream().use {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }

    // Original geometric night seascapes; no image permissions, imported books or network.
    private fun page(key: String, number: Int): ComicPageRef.Local {
        val file = File(context.cacheDir, "$key-$number.png")
        val bitmap = Bitmap.createBitmap(600, 1000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(0xfff1e9d7.toInt())
        for (i in 0..2) {
            val top = 26f + i * 317f
            ink.color = intArrayOf(0xff173753.toInt(), 0xff31556b.toInt(), 0xff1e404a.toInt())[i]
            canvas.drawRect(20f, top, 580f, top + 300f, ink)
            ink.color = 0xfff3d099.toInt()
            canvas.drawCircle(140f + i * 134f + number * 23f, top + 108f, 54f - i * 7f, ink)
            for (j in 1..17) {
                canvas.drawCircle(44f + ((j * 79 + i * 61) % 510), top + 17f + ((j * 31) % 142), 2f, ink)
            }
            ink.color = 0xff377777.toInt()
            canvas.drawRect(20f, top + 190f, 580f, top + 300f, ink)
            ink.color = 0xffa5c7b4.toInt()
            for (j in 1..7) {
                val x = 35f + (j * 113 + 39 * i) % 426
                canvas.drawRect(x, top + 191f + j * 13f, x + 86f, top + 194f + j * 13f, ink)
            }
        }
        try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { bitmap.recycle() }
        return ComicPageRef.Local("$key-$number", file.absolutePath)
    }

    @Test fun readerSettingsFollowsItsHandleAndChapterChoiceDismissesTheHud() {
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(true)
        val key = "w5-comic-synthetic-${SystemClock.elapsedRealtimeNanos()}"
        val store = ComicSettingsStore(context)
        val scans = List(2) { page(key, it) }
        try {
            store.saveBookConfig(key, ComicReaderConfig(direction = ComicDirection.LTR,
                pageAnim = ComicPageAnim.NONE, fit = ComicFit.FIT_PAGE,
                hideSystemBars = false, translationEnabled = false))
            val toc = listOf(ComicTocEntry("a", "启航"), ComicTocEntry("b", "灯塔与潮声"))
            var selected by mutableIntStateOf(0)
            var jumps = 0
            var exited = false
            var settings = ""
            var contents = ""
            compose.setContent {
                MyApplicationTheme {
                    val settingsLabel = readerStringResource(R.string.reader_settings)
                    val contentsLabel = readerStringResource(R.string.reader_contents)
                    SideEffect { settings = settingsLabel; contents = contentsLabel }
                    ComicReaderCore(scans, "夜航 · 合成样张", toc[selected].title, key, 0,
                        toc = toc, currentChapterIndex = selected,
                        onJumpToChapter = { selected = it; jumps++ }, onExit = { exited = true })
                }
            }
            compose.waitUntil(20_000) {
                settings.isNotEmpty() && compose.onAllNodesWithContentDescription(settings)
                    .fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription(com.example.i18n.pageOf("1"))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(settings).assertIsDisplayed().performClick()
            val header = compose.onNodeWithText(tr("阅读设置")).assertIsDisplayed()
            capture("01-settings")
            val start = header.fetchSemanticsNode().boundsInRoot.center
            val root = compose.onRoot()
            val h = root.fetchSemanticsNode().boundsInRoot.height
            root.performTouchInput {
                down(start)
                repeat(5) { moveBy(Offset(0f, h * .022f), 32) }
            }
            assertTrue("handle did not follow the pointer",
                header.fetchSemanticsNode().boundsInRoot.center.y > start.y + h * .04f)
            capture("02-pull")
            root.performTouchInput {
                repeat(8) { moveBy(Offset(0f, h * .027f), 32) }
                up()
            }
            compose.waitForIdle()
            header.assertDoesNotExist()
            compose.onNodeWithContentDescription(contents).assertIsDisplayed().performClick()
            compose.onNodeWithText(toc[1].title).assertIsDisplayed()
            capture("03-toc")
            compose.onNodeWithText(toc[1].title).performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription(settings).assertDoesNotExist()
            compose.onNodeWithContentDescription(contents).assertDoesNotExist()
            compose.onNodeWithText(toc[1].title).assertDoesNotExist()
            compose.runOnIdle { assertEquals(1, selected); assertEquals(1, jumps); assertFalse(exited) }
            capture("04-reader")
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
            store.clearBookConfig(key)
            scans.forEach { File(it.path).delete() }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    fun rotatedCornerCreatesAndReleasesThePlatformMagnifier() {
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(true)
        val key = "w5-comic-crop-${SystemClock.elapsedRealtimeNanos()}"
        val store = ComicSettingsStore(context)
        val scan = page(key, 0)
        try {
            store.saveBookConfig(key, ComicReaderConfig(pageAnim = ComicPageAnim.NONE,
                fit = ComicFit.FIT_PAGE, hideSystemBars = false, bookRotation = 90,
                translationEnabled = false))
            var settings = ""
            var lens: android.widget.Magnifier? = null
            compose.setContent {
                MyApplicationTheme {
                    val label = readerStringResource(R.string.reader_settings)
                    SideEffect { settings = label }
                    val platform = LocalSelectionLoupeFactory.current
                    // Observe, do not replace, the production factory or its returned object.
                    // Only inspect the app-owned wrapper in this unminified debug host.
                    // The actual window and source positions below are public API 29 calls.
                    val observe = remember(platform) {
                        { view: android.view.View ->
                            platform(view)?.also { wrapper ->
                                val field = wrapper.javaClass.declaredFields.single {
                                    it.type == android.widget.Magnifier::class.java
                                }
                                field.isAccessible = true
                                lens = field.get(wrapper) as android.widget.Magnifier
                            }
                        }
                    }
                    CompositionLocalProvider(LocalSelectionLoupeFactory provides observe) {
                        ComicReaderCore(listOf(scan), "横向月光 · 合成样张", null, key, 0, onExit = {})
                    }
                }
            }
            compose.waitUntil(20_000) {
                settings.isNotEmpty() && compose.onAllNodesWithContentDescription(settings)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(settings).performClick()
            compose.onNodeWithText(tr("图像")).performClick()
            compose.onNodeWithText(tr("手动裁边")).performScrollTo().performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription(tr("裁剪选区")).fetchSemanticsNodes().isNotEmpty()
            }
            val crop = compose.onNodeWithContentDescription(tr("裁剪选区"))
            val frame = crop.fetchSemanticsNode().boundsInRoot
            assertEquals(1000f / 600f, frame.width / frame.height, .04f)
            crop.performTouchInput {
                down(Offset(3.dp.toPx(), 3.dp.toPx()))
                repeat(7) { moveBy(Offset(width * .025f, height * .032f), 28) }
            }
            compose.waitUntil(5_000) {
                compose.runOnIdle { lens?.position != null && lens?.sourcePosition != null }
            }
            compose.runOnIdle { assertEquals(1.65f, requireNotNull(lens).zoom, .01f) }
            capture("05-crop-held")
            crop.performTouchInput { up() }
            compose.waitForIdle()
            compose.runOnIdle { assertNull(requireNotNull(lens).position) }
            capture("06-crop-up")
            compose.onNodeWithText(tr("保存")).performClick()
            compose.onNodeWithText(tr("手动裁边 · 已设置")).performScrollTo().assertIsDisplayed()
            crop.assertDoesNotExist()
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
            store.clearBookConfig(key)
            File(scan.path).delete()
        }
    }

    /** The route may already have a cached Book before the first Room projection.
     * Watch every mounted and drawn reader subtree, not just the eventual idle screen. */
    @Test
    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    fun coldComicGateNeverMountsAnUnauthorizedFrameAndRelockRemovesTheRealPage() {
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(true)
        val group = CategoryEntity(577, "synthetic-vault", true)
        val file = File(context.cacheDir, "gate-${SystemClock.elapsedRealtimeNanos()}.png")
        val book = Book(id = 1_946_531_713, title = "密色海湾 · 合成", category = group.name,
            filePath = file.absolutePath, contentType = "COMIC")
        val stale = book.copy(id = book.id - 1, title = "旧时残照 · 合成")
        val rows = listOf(Chapter(1, book.id, 0, "synthetic", file.absolutePath))
        val index = requireNotNull(PublicationIndex.build(listOf(book, stale), listOf(group), emptyList()))
        val locked = ComicPermission(true, index)
        val granted = ComicPermission(true, index, setOf(group.id))
        val grants = listOf(ComicPermission(true), locked, granted, granted, locked)
        val key = "local_${book.id}"
        val store = ComicSettingsStore(context)
        try {
            val ink = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888)
            try {
                ink.eraseColor(0xfffc06b5.toInt())
                file.outputStream().use { assertTrue(ink.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { ink.recycle() }
            store.saveBookConfig(key, ComicReaderConfig(pageAnim = ComicPageAnim.NONE,
                fit = ComicFit.FIT_PAGE, hideSystemBars = false, translationEnabled = false))
            var phase by mutableIntStateOf(0)
            var restores = 0
            var exits = 0
            var mounted = false
            val draws = IntArray(grants.size)
            val attached = IntArray(grants.size)
            val readerDraws = IntArray(grants.size)
            val leaks = mutableListOf<String>()
            var settings = ""
            compose.setContent {
                MyApplicationTheme {
                    val label = readerStringResource(R.string.reader_settings)
                    SideEffect { settings = label }
                    val grant = grants[phase]
                    val access = remember(grant) { ComicReaderAccess(grant) { grants[phase] } }
                    Box(Modifier.fillMaxSize().drawWithContent {
                        val step = phase
                        draws[step]++
                        // The previous composition can still be attached on lock.
                        // Its child must not be drawn, and it must dispose by idle.
                        if (mounted) attached[step]++
                        if (mounted && step < 3) leaks.add("attached at $step")
                        drawContent()
                    }) {
                        ComicReaderGate(book.id, if (phase == 2) stale else book, access,
                            restore = { restores++; true }, onExit = { exits++ }) { current ->
                            DisposableEffect(current.id) {
                                mounted = true
                                if (phase != 3 || current.id != book.id) leaks.add("mounted at $phase")
                                onDispose { mounted = false }
                            }
                            Box(Modifier.fillMaxSize().drawWithContent {
                                readerDraws[phase]++
                                if (phase != 3) leaks.add("reader drawn at $phase")
                                drawContent()
                            }) {
                                ComicReaderScreen(current, rows, onBack = { exits++ },
                                    onUpdateProgress = { _, _, _, _ -> }, onRecordTime = {})
                            }
                        }
                    }
                }
            }
            val page = com.example.i18n.pageOf("1")
            for (step in grants.indices) {
                if (step > 0) compose.runOnIdle { phase = step }
                if (step == 3) {
                    compose.waitUntil(20_000) {
                        compose.onAllNodesWithContentDescription(page).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithText(book.title).assertIsDisplayed()
                    compose.onNodeWithContentDescription(settings).assertIsDisplayed()
                } else {
                    for (candidate in listOf(book, stale)) {
                        compose.onNodeWithText(candidate.title, useUnmergedTree = true).assertDoesNotExist()
                    }
                    compose.onNodeWithContentDescription(page, useUnmergedTree = true).assertDoesNotExist()
                    compose.onNodeWithContentDescription(settings, useUnmergedTree = true).assertDoesNotExist()
                }
                val shot = compose.onRoot().captureToImage().asAndroidBitmap()
                try {
                    var magenta = 0
                    for (y in shot.height / 3 until 2 * shot.height / 3 step 9) {
                        for (x in shot.width / 3 until 2 * shot.width / 3 step 9) {
                            val pixel = shot.getPixel(x, y)
                            if (Color.red(pixel) > 210 && Color.green(pixel) < 48 &&
                                Color.blue(pixel) > 135) magenta++
                        }
                    }
                    if (step == 3) assertTrue("missing synthetic page", magenta > 32)
                    else assertEquals("private pixels at $step", 0, magenta)
                } finally { shot.recycle() }
                compose.runOnIdle {
                    assertTrue("missing first draw at $step", draws[step] > 0)
                    assertTrue("unexpected reader frames: $leaks", leaks.isEmpty())
                    if (step == 3) assertTrue(readerDraws[step] > 0)
                    else assertEquals("reader draw at $step; attached=${attached[step]}", 0, readerDraws[step])
                    assertEquals(step == 3, mounted)
                    assertEquals(if (step < 2) 0 else 1, restores)
                    assertEquals(0, exits)
                }
            }
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
            store.clearBookConfig(key)
            file.delete()
        }
    }
}
