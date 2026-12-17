package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color.alpha
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.example.data.Book
import com.example.ui.components.CatalogFlights
import com.example.ui.components.LocalCatalogFlights
import com.example.ui.components.clearCoverFlights
import com.example.ui.cover.CoverPreviewShadows
import com.example.ui.cover.coverPreviewPose
import com.example.ui.feedback.LocalReduceMotion
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercises the non-zero lighting path; the original seam tests intentionally use the zero defaults. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfHardcoverHandoffTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val bridge = WenkuVolumeFlightBridge
    private val catalog = CatalogFlights()
    private val face = Rect(42f, 65f, 142f, 215f)

    @After fun reset() {
        clearCoverFlights(catalog)
        compose.mainClock.autoAdvance = true
    }

    @Test fun liveRailCapturesTheSameBookAtLiftOffAndTouchdown() {
        val books = List(7) { i ->
            Book(id = 100 + i, title = "海岸$i", filePath = "", totalChapters = 1 + i * 80)
        }
        var opens = 0
        val fold = ShelfFold(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalShelfFold provides fold, LocalCatalogFlights provides catalog,
                    LocalWenkuReduceMotion provides false, LocalReduceMotion provides false) {
                    Box(Modifier.fillMaxSize()) {
                        ArchiveShelf(books, { opens++ }, initialIndex = 3, showChrome = false, scopeKey = "light-probe")
                        WenkuVolumeFlightOverlay()
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(960)
        compose.waitUntil(8000) {
            compose.mainClock.advanceTimeBy(48)
            compose.runOnIdle { fold.sample?.invoke()?.count { it.art.cover != null } == 5 }
        }
        val row = compose.runOnIdle { checkNotNull(fold.sample).invoke() }
        assertEquals(listOf(-2f, -1f, 0f, 1f, 2f), row.map { it.distance })
        val source = row[2]
        assertEquals(1f, source.restLift, 0f)
        assertEquals(0f, source.restOcclusion, 0f)
        assertEquals(0f, row[1].restOcclusion, 0f)
        assertTrue(row[3].restLift > 0f && row[3].restOcclusion in .6f.. .99f)
        assertTrue(row[4].restDim > 0f)
        val base = source.art.body + source.art.topInset
        assertTrue(row.map { it.art.body }.distinct().size > 1)
        for (slot in row) {
            assertEquals(base, slot.art.body + slot.art.topInset, .0001f)
            for (i in 0..32) {
                val t = i / 32f
                val pose = slot.pose(t, face)
                assertEquals(slot.restLift * (1f - t), pose.lift, 0f)
                assertEquals(pose.lift, pose.shadowStrength, 0f)
                assertEquals(slot.restOcclusion * (1f - t), pose.rightOcclusion, 0f)
                assertEquals(slot.restDim * (1f - t), pose.dim, 0f)
            }
        }
        compose.onNode(hasContentDescription("《海岸3》", substring = true)).performClick()
        compose.mainClock.advanceTimeBy(80)
        val request = compose.runOnIdle { checkNotNull(bridge.request) }
        assertEquals(103, request.bookId)
        assertEquals(1f, request.restLift, 0f)
        assertSame(source.art.cover, request.art.cover)
        assertEquals(source.x, request.restOx, 0f)
        assertEquals(source.y, request.restOy, 0f)
        val rest = source.pose(0f, face)
        fun endpoint(r: WenkuVolumeFlightRequest) =
            ShelfOpenTimeline.poseAt(0f, r.art, r.restOx, r.restOy, 206f, 410f, 4f, restLift = r.restLift)
        fun render(pose: ShelfVolumePose): Bitmap {
            val image = Bitmap.createBitmap(412, 820, Bitmap.Config.ARGB_8888)
            ShelfVolumeArtist().draw(Canvas(image), source.art, pose)
            return image
        }
        val lifted = render(rest)
        assertTrue(lifted.sameAs(render(endpoint(request))))
        assertFalse(lifted.sameAs(render(rest.copy(shadowStrength = 0f))))
        compose.mainClock.advanceTimeBy(1100)
        compose.runOnIdle {
            assertEquals(1, opens)
            assertTrue(bridge.reverse("103"))
            // Publish the reverse request before advancing this manually controlled frame clock.
            Snapshot.sendApplyNotifications()
            val back = checkNotNull(bridge.request)
            assertTrue(back.returning)
            assertTrue(lifted.sameAs(render(endpoint(back))))
        }
        compose.mainClock.advanceTimeBy(920)
        compose.runOnIdle { assertNull(bridge.request) }
    }

    @Test fun renderedSpineRegistersTheSameWorkAndRejectsHiddenTargets() {
        val books = List(4) { i -> Book(id = 100 + i, title = "Synthetic Spine $i", filePath = "") }
        val fold = ShelfFold(true)
        var find: ((Offset) -> String?)? = null
        var selected: Pair<String, Rect>? = null
        val register: (((Offset) -> String?)?) -> Unit = { find = it }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalShelfFold provides fold,
                    LocalWenkuReduceMotion provides true, LocalReduceMotion provides true) {
                    ArchiveShelf(books, {}, initialIndex = 1, showChrome = false, scopeKey = "synthetic-drag-probe",
                        registerDragHit = register, dragKey = { "favorite:${it.id}" },
                        dragCover = { key, rect -> selected = key to rect })
                }
            }
        }
        compose.mainClock.advanceTimeBy(920)
        val target = compose.onNode(hasContentDescription("《Synthetic Spine 1》", substring = true))
            .fetchSemanticsNode().boundsInRoot.center
        compose.runOnIdle {
            val hit = checkNotNull(find)
            assertEquals("favorite:101", hit(target))
            val (key, rect) = checkNotNull(selected)
            assertEquals("favorite:101", key)
            assertTrue(rect.contains(target))
            assertNull(hit(Offset(-20f, -20f)))
            fold.acceptsInput = false
            assertNull(hit(target))
        }
    }

    private fun art(dark: Boolean = false): ShelfVolumeArt {
        val colors = WenkuColors(Color.White, Color.White, Color.White, Color.LightGray,
            Color.LightGray, Color.Gray, Color.Black, Color.DarkGray, isDark = dark)
        val image = ImageBitmap(72, 108).apply { asAndroidBitmap().eraseColor(0xffed3652.toInt()) }
        return ShelfVolumeArt(-5, 72f, 108f, 16f, -3f, 0xffa03832.toInt(),
            MATERIAL_CLOTH, image, "01", "FAV-00005", emptyList(), false, ShelfPalette(colors, 1f), 1f,
            drawSpineText = false)
    }

    @Test fun favoriteReusesItsExactNonDefaultFrameAndLockPurgesTheReturn() {
        val source = ShelfFoldVolume(1, .37f, art(), 19.125f, 37.9375f, .73f, .27f, .04f)
        catalog.launch("fixture", "5", face, source.art.cover, source)
        val request = checkNotNull(catalog.request)
        request.target = face
        catalog.finish(request)
        assertTrue(catalog.reverse("fixture", "5", request.token))
        val returning = checkNotNull(catalog.request?.volume)
        assertSame(source, returning)
        assertEquals(source.pose(.5f, face), returning.pose(.5f, face))
        val middle = returning.pose(.5f, face)
        assertEquals(.365f, middle.shadowStrength, 0f)
        assertEquals(.135f, middle.rightOcclusion, 0f)
        assertEquals(.02f, middle.dim, 0f)
        val flat = Bitmap.createBitmap(220, 260, Bitmap.Config.ARGB_8888)
        ShelfVolumeArtist().draw(Canvas(flat), source.art, returning.pose(1f, face))
        assertEquals(0xffed3652.toInt(), flat.getPixel(43, 137))
        assertEquals(0xffed3652.toInt(), flat.getPixel(140, 137))
        assertEquals(0, flat.getPixel(142, 137))
        assertEquals(0, flat.getPixel(42, 65))
        clearCoverFlights(catalog)
        assertNull(catalog.request)
        assertFalse(catalog.reverse("fixture", "5", request.token))
    }

    @Test fun shelfAndEditorUseTheSameRightCastAndDimItWithLift() {
        val contact = ShelfContactShadow()
        for (dark in listOf(false, true)) {
            val book = art(dark)
            val pose = coverPreviewPose(1f, 160f, 180f, book)
            val y = pose.oy + book.topInset + book.body
            fun raster(): Bitmap = Bitmap.createBitmap(160, 180, Bitmap.Config.ARGB_8888)
            fun cast(lift: Float): Bitmap = raster().apply {
                val canvas = Canvas(this)
                val before = canvas.saveCount
                contact.draw(canvas, book.palette, pose.ox, y, book.thickness, pose.skew,
                    book.coverWidth * pose.depthX, book.coverWidth * pose.depthY, lift, 1f)
                assertEquals(before, canvas.saveCount)
            }
            val preview = raster()
            CoverPreviewShadows(book, Color.White).drawBehind(Canvas(preview), pose, 1f)
            val resting = cast(0f)
            val lifted = cast(1f)
            assertTrue(resting.sameAs(preview))
            val left = pose.ox.toInt()
            val right = (pose.ox + book.thickness + book.coverWidth * pose.depthX).toInt()
            var outsideRight = 0
            var restingAlpha = 0
            var liftedAlpha = 0
            for (row in 0 until resting.height) for (x in 0 until resting.width) {
                val a = alpha(resting.getPixel(x, row))
                if (x < left - 1) assertEquals(0, a)
                if (x > right + 2) outsideRight += a
                restingAlpha += a
                liftedAlpha += alpha(lifted.getPixel(x, row))
            }
            assertTrue(outsideRight > 0)
            assertTrue(liftedAlpha > 0 && liftedAlpha < restingAlpha)
        }
    }

    @Test fun assembledRailPreservesVisibleAreaAndDoesNotSwapLayersAtTheDragMidpoint() {
        val metrics = ShelfMetrics.of(412f, 1f)
        for (i in -140..140) {
            val d = i / 10f
            if (metrics.liftAt(d) == 0f) {
                assertEquals(metrics.baseYPx, metrics.railY(d) + metrics.originY(d), 0f)
            }
        }
        val palette = art().palette
        val rail = ShelfScenePainter(metrics, palette)
        val books = List(30) { id ->
            val image = ImageBitmap(128, 206)
            image.asAndroidBitmap().eraseColor(when (id) {
                0 -> android.graphics.Color.RED
                1 -> android.graphics.Color.BLUE
                else -> android.graphics.Color.LTGRAY
            })
            ShelfVolumeArt(id, metrics.coverPx, metrics.bodyPx, 23f, 0f, 0xffcab9a8.toInt(),
                MATERIAL_MATTE, image, "", "", emptyList(), false, palette, 1f)
        }
        val ox = metrics.startXPx + metrics.originX(0f)
        val oy = metrics.originY(0f)
        fun draw(focus: Float, overlay: Boolean = false): Bitmap {
            val raster = Bitmap.createBitmap(412, 420, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(raster)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, GraphicsCanvas(canvas), Size(412f, 420f)) {
                rail.draw(this, books, focus, 1f, 0L, false, if (overlay) 0 else null, if (overlay) 1f else 0f)
            }
            if (overlay) {
                val first = ShelfOpenTimeline.poseAt(0f, books[0], ox, oy, 206f, 410f, 4f, restLift = 1f)
                ShelfVolumeArtist().draw(canvas, books[0], first)
            }
            return raster
        }
        val rest = draw(0f)
        // Whole scene, including the neighbouring slot and the translucent shadow.
        assertTrue(rest.sameAs(draw(0f, overlay = true)))
        fun area(bitmap: Bitmap, red: Boolean): Int {
            var count = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val delta = android.graphics.Color.red(pixel) - android.graphics.Color.blue(pixel)
                if ((if (red) delta else -delta) > 120) count++
            }
            return count
        }
        val projected = metrics.bodyPx * metrics.coverPx * RESTING_VOLUME_POSE.depthX
        assertTrue("Raised cover must not lose its bottom right to its neighbour",
            area(rest, true) > projected * .97f)
        val before = draw(.4999f)
        val after = draw(.5001f)
        for (red in listOf(true, false)) {
            val left = area(before, red)
            val right = area(after, red)
            assertTrue("A partially visible cover must stay present at the midpoint: $left / $right",
                left > 120 && right > 120)
            assertTrue("Abrupt reordering at midpoint: $left / $right", kotlin.math.abs(left - right) < 100)
        }
        assertEquals(0f, shelfFrontFraction(.5f), 0f)
        assertEquals(0f, shelfFrontFraction(-.5f), 0f)
        assertEquals(1f, shelfFrontFraction(0f), 0f)
    }

    @Test fun supplementaryCharactersAreNeverSplitIntoTwoSpineRuns() {
        val volume = ShelfVolume.of(0, Book(id = 151, title = "海𠮷Vol.2🌊", filePath = ""))
        assertEquals(listOf("海", "𠮷", "Vol.2", "🌊"), volume.runs.map { it.text })
        assertTrue(volume.runs[2].latin)
    }
}
