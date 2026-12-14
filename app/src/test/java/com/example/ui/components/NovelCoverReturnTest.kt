package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.RenderNode
import android.graphics.Color
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.example.discover.*
import com.example.download.DownloadState
import com.example.library.NovelDetailSheet
import com.example.library.NovelSearchCard
import com.example.source.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Real discovery ranking and search cards, a local PNG and the production detail window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NovelCoverReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var host: CatalogFlights? = null
    private var selected by mutableStateOf<SearchBook?>(null)
    private var shift by mutableIntStateOf(0)
    private var showOrigin by mutableStateOf(true)
    private var dismissed = 0
    private var catalogs = 0
    private val dialog get() = ShadowDialog.getLatestDialog() as ComponentDialog
    private fun frame() = compose.runOnIdle { host?.dialog?.frame() }

    private fun mount(ranking: Boolean = false, reduced: Boolean = false, early: Boolean = false) {
        val image = android.net.Uri.parse("content://synthetic-catalog/face.png")
        val pixels = Bitmap.createBitmap(136, 192, Bitmap.Config.ARGB_8888)
        pixels.eraseColor(Color.rgb(245, 11, 212))
        val bytes = java.io.ByteArrayOutputStream().apply {
            assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, this))
        }.toByteArray()
        org.robolectric.Shadows.shadowOf(compose.activity.contentResolver)
            .registerInputStreamSupplier(image) { bytes.inputStream() }
        pixels.recycle()
        val loader = ImageLoader.Builder(compose.activity).allowHardware(false).build()
        val books = (1..10).map { index ->
            SearchBook("id-$index", "demo-shelf", "归航 $index", "离线试读", image.toString().takeIf { index == 1 },
                novelInfo = NovelInfo(synopsis = "远帆。".repeat(280), tags = listOf("冒险")))
        }
        val source = object : BookSource {
            override val id = books[0].sourceId
            override val name = "离线"
            override val capabilities = SourceCapabilities(supportEbook = true)
            override suspend fun discover(query: DiscoverQuery) =
                SourceResult.Success(DiscoverPage(books.mapIndexed { index, book ->
                    DiscoverEntry(book, rank = index + 1, updatedAt = System.currentTimeMillis() - index * 1_000)
                }))
            override suspend fun search(keyword: String) = SourceResult.Success(books)
            override suspend fun getDetail(bookId: String) = SourceResult.Success(books.first { it.id == bookId })
            override suspend fun getDownloadInfo(bookId: String) = error("No downloads in this test")
            override suspend fun login(credential: LoginCredential) = error("No login in this test")
            override suspend fun logout() = Unit
            override suspend fun isLoggedIn() = true
        }
        val manager = SourceManager()
        runBlocking { manager.registerSource(source) }
        DiscoverStore(compose.activity, DiscoverPartition.NOVEL).prefs.edit()
            .clear().putBoolean("cache", false).putString("last_dimension", "RANKING")
            .putString("feed_aggregate", "").apply()
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalReduceMotion provides reduced,
                    LocalRenderQuality provides RenderQuality.MID) {
                    CatalogCoverHost {
                        host = LocalCatalogFlights.current
                        Surface(Modifier.fillMaxSize()) {
                            if (ranking) {
                                DiscoverScreen(manager, emptyList(), emptySet(), { _, _ -> }, {
                                    check(source.discoverUsesNovelDetails)
                                    selected = it
                                }, {}, {})
                            } else if (showOrigin) {
                                Box(Modifier.padding(start = 24.dp, top = 300.dp).offset(y = shift.dp)) {
                                    NovelSearchCard(books.first(), source.name, loader,
                                        onClick = { selected = books.first() },
                                        modifier = Modifier.testTag("search-card"))
                                }
                            }
                        }
                        selected?.let { book ->
                            NovelDetailSheet(book, source.name, loader, false, null, DownloadState.Idle,
                                onDismiss = { selected = null; dismissed++ }, onDownload = {}, onRead = {},
                                onPause = {}, onResume = {}, onCancel = {}, onOpenCatalog = { catalogs++ })
                        }
                    }
                }
            }
        }
        if (ranking) compose.onNodeWithText("小说").performClick()
        val tag = if (ranking) "discover_podium_1" else "search-card"
        compose.waitUntil(12_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() &&
                compose.runOnIdle { readFrame(compose.activity.window.decorView).first != null }
        }
        compose.waitForIdle()
        if (early) compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
        if (early) {
            compose.waitUntil(5_000) {
                compose.mainClock.advanceTimeByFrame()
                (frame()?.phase ?: 0f) >= .35f
            }
            return
        }
        compose.waitForIdle()
        compose.waitUntil(12_000) {
            compose.runOnIdle {
                (reduced || host?.dialog?.phase?.value == 1f) &&
                    readFrame(checkNotNull(dialog.window).decorView).first != null
            }
        }
        compose.onNodeWithContentDescription("关闭小说详情").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
    }

    /** Detect the rendered marker independently of the motion model and inspect empty panel alpha. */
    private fun readFrame(view: android.view.View): Pair<Rect?, Int> {
        val w = view.width
        val h = view.height
        if (w == 0 || h == 0) return null to 0
        // Software Canvas cannot replay the recorded Compose face.
        val node = RenderNode("novel-window").apply { setPosition(0, 0, w, h) }
        val canvas = node.beginRecording(w, h)
        try { view.draw(canvas) } finally { node.endRecording() }
        val hardware = HardwareRenderer::class.java.getDeclaredMethod("createHardwareBitmap",
            RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(null, node, w, h) as Bitmap
        val image = checkNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
        hardware.recycle()
        val colors = IntArray(w * h)
        image.getPixels(colors, 0, w, 0, 0, w, h)
        image.recycle()
        var left = w
        var right = 0
        var top = h
        var bottom = 0
        for (y in 0 until h) for (x in 0 until w) {
            val c = colors[y * w + x]
            if (Color.red(c) > 185 && Color.green(c) < 65 && Color.blue(c) > 145 && Color.alpha(c) > 48) {
                left = minOf(left, x)
                right = maxOf(right, x + 1)
                top = minOf(top, y)
                bottom = maxOf(bottom, y + 1)
            }
        }
        return (if (left < right && top < bottom) Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
            else null) to Color.alpha(colors[(h / 2) * w + w * 4 / 5])
    }

    private fun verifyClose() {
        val first = checkNotNull(frame())
        val window = compose.runOnIdle { checkNotNull(dialog.window).decorView }
        assertEquals(1f, first.phase, .001f)
        val home = compose.runOnIdle { compose.activity.window.decorView }
        compose.runOnIdle {
            assertTrue((first.detail.center - checkNotNull(readFrame(window).first).center).getDistance() < 2f)
            assertTrue((first.source.center - checkNotNull(readFrame(home).first).center).getDistance() < 2f)
        }
        compose.onNodeWithContentDescription("关闭小说详情").performClick()
        var previous = first.phase
        var previousAlpha = 255
        var count = 0
        repeat(27) {
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle {
                val f = host?.dialog?.frame()
                assertTrue("Return must never restart on the activity", host?.request == null)
                if (f == null) {
                    assertTrue("Window disappeared before landing: $previous", previous < .02f)
                    return@runOnIdle
                }
                assertEquals(0, dismissed)
                assertTrue("Non-monotonic: $previous -> $f", f.phase <= previous + .0001f)
                assertTrue("Jump: $previous -> $f", previous - f.phase <= .077f)
                assertEquals(lerp(first.source, first.detail, f.phase), f.bounds)
                previous = f.phase
                if (f.phase > 0f && f.phase < 1f) {
                    val (actual, alpha) = readFrame(window)
                    if (f.phase in .4f.. .6f) assertNull("Duplicate stationary card", readFrame(home).first)
                    assertNotNull("Missing cover at $f", actual)
                    assertTrue("Missing/duplicate at $f vs $actual",
                        (f.bounds.topLeft - checkNotNull(actual).topLeft).getDistance() < 2.5f &&
                            (f.bounds.bottomRight - actual.bottomRight).getDistance() < 2.5f)
                    assertTrue("Alpha jumped $previousAlpha -> $alpha", alpha <= previousAlpha + 1)
                    previousAlpha = alpha
                    count++
                }
            }
        }
        assertTrue("Only $count moving frames", count >= 18)
        assertTrue("Panel did not fade: $previousAlpha", previousAlpha < 12)
        compose.runOnIdle {
            assertEquals(1, dismissed)
            assertNull(host?.dialog)
            assertNull(host?.request)
            assertTrue("Wrong landing slot",
                (first.source.center - checkNotNull(readFrame(home).first).center).getDistance() < 2f)
        }
    }

    @Test fun discoveryNovelPodiumReturnsInTheSameWindowEveryFrame() {
        mount(ranking = true)
        assertEquals("id-1", selected?.id)
        verifyClose()
    }

    @Test fun librarySearchLandsOnTheRepositionedFaceNotTheTappedOffset() {
        mount()
        val old = checkNotNull(frame())
        compose.runOnIdle { shift = 68; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(64)
        compose.waitForIdle()
        compose.onNodeWithTag("search-card").assertIsDisplayed()
        assertEquals(old.source.top + 68f, checkNotNull(frame()).source.top, .5f)
        verifyClose()
    }

    @Test fun predictiveBackCancelsThenCommitsOnlyOnce() {
        mount()
        val start = checkNotNull(frame())
        fun seek() {
            compose.runOnIdle {
                dialog.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 54f, 0f, BackEventCompat.EDGE_LEFT))
                dialog.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(120f, 54f, .68f, BackEventCompat.EDGE_LEFT))
            }
            compose.mainClock.advanceTimeBy(64)
        }
        seek()
        val preview = checkNotNull(frame())
        assertTrue(preview.phase in .3f.. .98f)
        assertTrue(preview.detail.top > start.detail.top)
        compose.runOnIdle { dialog.onBackPressedDispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(900)
        assertEquals(start, frame())
        assertEquals(0, dismissed)
        seek()
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(64)
        assertTrue(checkNotNull(frame()).phase < preview.phase)
        compose.mainClock.advanceTimeBy(600)
        assertEquals(1, dismissed)
        assertNull(host?.request)
        assertNull(host?.dialog)
    }

    @Test fun detachedOriginFallsBackToFadeAndForwardNavigationDoesNotReverse() {
        mount()
        assertNotNull(frame())
        compose.runOnIdle { showOrigin = false; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(64)
        compose.waitForIdle()
        compose.onNodeWithTag("search-card").assertDoesNotExist()
        assertNull(frame())
        compose.onNodeWithText("查看在线目录").performClick()
        compose.mainClock.advanceTimeBy(96)
        assertNull(host?.dialog)
        assertNull(host?.request)
        assertEquals(0, catalogs)
        compose.mainClock.advanceTimeBy(480)
        assertEquals(1, catalogs)
        assertEquals(1, dismissed)
        assertNull(host?.request)
    }

    @Test fun backDuringEntryReversesWithoutTeleportingToTheDetail() {
        mount(early = true)
        var last = checkNotNull(frame()).phase
        assertTrue(last < .5f)
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        repeat(18) {
            compose.mainClock.advanceTimeByFrame()
            val next = frame()?.phase ?: 0f
            assertTrue("Restarted entry: $last -> $next", next < .6f && kotlin.math.abs(next - last) < .09f)
            last = next
        }
        assertEquals(1, dismissed)
        assertNull(host?.request)
        assertNull(host?.dialog)
    }

    @Test fun offscreenOriginFadesInPlaceRatherThanFlyingToTheOldPosition() {
        mount()
        val detail = checkNotNull(frame()).detail
        compose.runOnIdle { shift = 940; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithTag("search-card").assertIsNotDisplayed()
        assertNull(frame())
        compose.onNodeWithContentDescription("关闭小说详情").performClick()
        compose.mainClock.advanceTimeBy(176)
        compose.runOnIdle {
            val (where, alpha) = readFrame(checkNotNull(dialog.window).decorView)
            assertTrue(alpha in 70..205)
            assertTrue((detail.center - checkNotNull(where).center).getDistance() < 2f)
        }
        compose.mainClock.advanceTimeBy(320)
        assertEquals(1, dismissed)
        assertNull(host?.dialog)
    }

    @Test fun sameBookIdFromAnotherSourceCannotAdoptTheTappedCard() {
        val flights = CatalogFlights()
        val pixels = androidx.compose.ui.graphics.ImageBitmap(32, 48)
        val card = CatalogAnchor().apply {
            sourceId = "original"
            bookId = "same-id"
            image = pixels
        }
        val face = Rect(12f, 180f, 76f, 276f)
        // Selecting a different edition from an aggregate picker can reuse the
        // exact numeric ID, and even the original tapped anchor. It may fade only.
        flights.launch("another", card.bookId, face, pixels, origin = card)
        val mismatched = CatalogDialogMotion(checkNotNull(flights.request).token)
        flights.claimDialog(mismatched)
        assertNull(card.motion)
        assertNull(mismatched.frame())
        flights.releaseDialog(mismatched.token)
        flights.launch(card.sourceId, card.bookId, face, pixels, origin = card)
        val current = CatalogDialogMotion(checkNotNull(flights.request).token)
        flights.claimDialog(current)
        assertSame(current, card.motion)
        flights.releaseDialog(mismatched.token)
        assertSame(current, flights.dialog)
        assertSame(current, card.motion)
        flights.reset()
        assertNull(card.motion)
        assertNull(current.request)
    }

    @Test fun reducedMotionHasNoCoverAndBackIsImmediate() {
        mount(reduced = true)
        assertNull(host)
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(64)
        assertEquals(1, dismissed)
    }

    @Test fun shortDragReboundsAndLongDragKeepsTheCoverWhenItsSlotCrossesTheWindowEdge() {
        mount()
        val start = checkNotNull(frame())
        val panel = compose.onNode(isDialog())
        val bar = compose.onNodeWithText("ARCHIVE / DETAIL").fetchSemanticsNode().boundsInRoot.center
        panel.performTouchInput {
            down(bar)
            moveTo(bar.copy(y = bar.y + 46f), delayMillis = 150)
        }
        compose.mainClock.advanceTimeBy(48)
        assertNotEquals(start, frame())
        panel.performTouchInput { advanceEventTime(200); up() }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(start, frame())
        assertEquals(0, dismissed)

        val window = compose.runOnIdle { checkNotNull(dialog.window).decorView }
        val edge = window.height - start.detail.bottom
        panel.performTouchInput { down(bar) }
        var previous: Rect? = null
        for (offset in listOf(40f, 180f, 360f, edge - 14f, edge - 2f, edge + 18f, edge + 58f)) {
            panel.performTouchInput { moveTo(bar.copy(y = bar.y + offset), delayMillis = 72) }
            compose.mainClock.advanceTimeBy(48)
            val position = checkNotNull(frame())
            val actual = compose.runOnIdle { checkNotNull(readFrame(window).first) }
            assertTrue("Drag $offset: $actual vs $position",
                (position.bounds.center - actual.center).getDistance() < 2.5f)
            if (offset == edge + 18f) {
                assertTrue(position.detail.bottom > window.height)
                assertTrue((actual.center - checkNotNull(previous).center).getDistance() < 24f)
            }
            previous = actual
        }
        panel.performTouchInput { up() }
        compose.runOnIdle { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(1, dismissed)
        assertNull(host?.request)
        assertNull(host?.dialog)
    }
}
