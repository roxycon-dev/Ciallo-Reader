package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.i18n.AppLanguage
import com.example.i18n.StringTable
import com.example.ui.shelf.downloadedComicShelfEntries
import com.example.ui.shelfGridChapterLabel
import com.example.ui.components.CatalogFlights
import com.example.ui.components.GalleryFlight
import com.example.ui.components.clearCoverFlights
import com.example.ui.reader.galleryImageBounds
import com.example.ui.reader.galleryShouldClose
import com.example.ui.shelf.ShelfSelectionState
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfTopologyTest {
    @After fun reset() = clearCoverFlights(null)

    private val shelf = Rect(50f, 90f, 150f, 232f)
    private val detail = Rect(182f, 22f, 300f, 187f)

    private fun art(): ShelfVolumeArt {
        val palette = ShelfPalette(WenkuColors(
            paper = Color.White, panel = Color.White, milk = Color.White, raised = Color.LightGray,
            raisedHigh = Color.LightGray, outline = Color.Gray, ink = Color.Black,
            inkSecondary = Color.DarkGray, isDark = false,
        ), 1f)
        val face = ImageBitmap(64, 100)
        face.asAndroidBitmap().eraseColor(0xffed3652.toInt())
        return ShelfVolumeArt(
            id = 5, coverWidth = 64f, body = 100f, thickness = 8f, topInset = 3f,
            tint = 0xffefe9dc.toInt(), material = MATERIAL_MATTE, cover = face,
            number = "05", fileCode = "WK-00005", runs = emptyList(), truncated = false,
            palette = palette, unit = 1f
        )
    }

    @Test fun gridLabelsUseCurrentChapterButDownloadedComicsKeepTheirCounts() {
        val zh = StringTable(AppLanguage.ZH)
        val en = StringTable(AppLanguage.EN)
        val book = Book(id = 1, title = "短篇", filePath = "", totalChapters = 12)
        assertEquals("第 1 / 12 章", book.shelfGridChapterLabel(zh, false))
        assertEquals("第 4 / 12 章", book.copy(currentChapterIndex = 3).shelfGridChapterLabel(zh, false))
        assertEquals("Ch. 12 / 12", book.copy(currentChapterIndex = 11).shelfGridChapterLabel(en, false))
        assertEquals("Ch. 12 / 12", book.copy(currentChapterIndex = Int.MAX_VALUE).shelfGridChapterLabel(en, false))
        assertNull(book.copy(totalChapters = 0).shelfGridChapterLabel(zh, false))
        assertNull(book.copy(isFinished = true).shelfGridChapterLabel(zh, false))
        val comic = book.copy(contentType = "COMIC", currentChapterIndex = 3)
        assertEquals("第 4 / 12 章", comic.shelfGridChapterLabel(zh, false))
        val one = comic.copy(sourceId = "fixture", comicId = "series", isFinished = true)
        val single = downloadedComicShelfEntries(listOf(one)).single().card
        assertEquals("1 chapter downloaded", single.shelfGridChapterLabel(en, true))
        val series = downloadedComicShelfEntries(listOf(one, one.copy(id = 2, isFinished = false))).single().card
        assertEquals("已下载 2 章", series.shelfGridChapterLabel(zh, true))
        assertEquals("2 chapters downloaded", series.shelfGridChapterLabel(en, true))
        assertEquals(1, series.currentChapterIndex)
    }

    @Test fun projectedCenterAndRadiusFollowTheSameClockBothWays() {
        val art = art()
        val volume = ShelfFoldVolume(2, 0f, art, 21f, 36f)
        assertEquals(RESTING_VOLUME_POSE.copy(ox = 21f, oy = 36f), volume.pose(0f, shelf))
        val originX = volume.x + art.thickness + art.coverWidth * .33f
        val originY = volume.y + art.topInset - art.coverWidth * .08f + art.body * .5f
        for (frame in 0..120) {
            val t = frame / 120f
            val pose = volume.pose(t, shelf)
            val centerX = pose.ox + art.thickness * pose.thicknessScale + art.coverWidth * pose.depthX / 2
            val centerY = pose.oy + art.topInset + art.coverWidth * pose.depthY / 2 + art.body / 2
            assertEquals(originX + t * (shelf.center.x - originX), centerX, .0001f)
            assertEquals(originY + t * (shelf.center.y - originY), centerY, .0001f)
            assertEquals(.66f + .34f * t, pose.depthX, .00001f)
            assertEquals(-.16f * (1 - t), pose.depthY, .00001f)
            assertEquals(.10f * (1 - t), pose.skew, .00001f)
            assertEquals(1 - t, pose.thicknessScale, .00001f)
            assertEquals(WenkuFlightPose.cornerRadius(17f, 4f, t, true),
                WenkuFlightPose.cornerRadius(17f, 4f, 1f - t, false), .0001f)
        }
        val flat = volume.pose(1f, shelf)
        assertEquals(shelf.width, art.coverWidth * flat.scale, .001f)
        assertEquals(shelf.height, art.body * flat.scaleY, .001f)
        assertEquals(4f, WenkuFlightPose.cornerRadius(17f, 4f, 1f, true), 0f)
        assertEquals(17f, WenkuFlightPose.cornerRadius(17f, 4f, 1f, false), 0f)
    }

    @Test fun flatCanvasHasNoResidualSpineOrCornerBleed() {
        val book = ShelfFoldVolume(2, 0f, art(), 21f, 36f)
        val output = Bitmap.createBitmap(220, 300, Bitmap.Config.ARGB_8888)
        ShelfVolumeArtist().draw(Canvas(output), book.art, book.pose(1f, shelf))
        assertEquals(0xffed3652.toInt(), output.getPixel(51, 141))
        assertEquals(0xffed3652.toInt(), output.getPixel(148, 141))
        assertEquals(0, output.getPixel(48, 141))
        assertEquals(0, output.getPixel(151, 141))
        assertEquals(0, output.getPixel(50, 90))
    }

    @Config(sdk = [24])
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    @Test fun lowApiForwardAndReverseUseCanvasWithoutShadersOrUnsafeNativeReads() {
        val book = ShelfFoldVolume(0, 0f, art(), 10f, 25f)
        val artist = ShelfVolumeArtist()
        val canvas = Canvas(Bitmap.createBitmap(240, 300, Bitmap.Config.ARGB_8888))
        val before = canvas.saveCount
        for (step in 0..32) {
            artist.draw(canvas, book.art, book.pose(1f - kotlin.math.abs(16 - step) / 16f, shelf))
            assertEquals(before, canvas.saveCount)
        }
    }

    @Test fun catalogBackIsSingleUseAndCannotAdoptAnotherSourceOrStaleTarget() {
        val host = CatalogFlights()
        host.resize(IntSize(400, 800))
        val volume = ShelfFoldVolume(0, 0f, art(), 10f, 25f)
        host.launch("a", "1", shelf, volume.art.cover, volume)
        val original = checkNotNull(host.request)
        original.target = detail
        host.finish(original)
        host.launch("b", "1", shelf, volume.art.cover)
        val nested = checkNotNull(host.request)
        nested.target = detail
        host.finish(nested)
        assertFalse(host.reverse("b", "1", original.token))
        assertTrue(host.reverse("b", "1", nested.token))
        host.finish(checkNotNull(host.request))
        assertFalse(host.reverse("b", "1", nested.token))
        assertTrue(host.reverse("a", "1", original.token))
        host.releaseDialog(original.token)
        assertSame(volume, host.request?.volume)
        assertFalse(host.reverse("a", "1", original.token))
        host.resize(IntSize(800, 400))
        assertNull(host.request)
        assertFalse(host.reverse("a", "1", original.token))
        host.launch("orion", "2", shelf, volume.art.cover)
        val sheet = checkNotNull(host.request)
        sheet.dialog = true
        sheet.target = detail
        host.releaseDialog(sheet.token)
        assertNull(host.request)
        assertFalse(host.reverse("orion", "2", sheet.token))
    }

    @Test fun coverFlightNeverReusesAnotherVersionOfTheSameCard() {
        val image = requireNotNull(art().cover)
        WenkuCoverSnapshots.put("5", image, "original.jpg")
        assertEquals(image, WenkuCoverSnapshots.get("5", "original.jpg"))
        assertNull(WenkuCoverSnapshots.get("5", "custom.jpg"))
        WenkuCoverSnapshots.put("5", image, "custom.jpg")
        assertNull(WenkuCoverSnapshots.get("5", "original.jpg"))
        assertNull(WenkuCoverSnapshots.get("5", null))
        assertEquals(image, WenkuCoverSnapshots.get("5", "custom.jpg"))
    }

    @Test fun privacyLockPurgesInFlightHistoryDelayedSnapshotAndReturnKeys() {
        val host = CatalogFlights()
        val source = art()
        val epoch = WenkuCoverSnapshots.generation
        WenkuCoverSnapshots.put("5", source.cover)
        WenkuFlightSources.put("5", shelf)
        host.launch("a", "5", shelf, source.cover)
        val old = checkNotNull(host.request)
        old.target = detail
        host.finish(old)
        host.launch("b", "5", shelf, source.cover)
        val pending = checkNotNull(host.request)
        assertTrue(WenkuVolumeFlightBridge.begin("5", 5, source, 10f, 60f))
        clearCoverFlights(host)
        host.finish(pending)
        WenkuCoverSnapshots.putIfCurrent(epoch, "5", source.cover)
        assertNull(WenkuCoverSnapshots.get("5"))
        assertNull(WenkuFlightSources.get("5"))
        assertNull(host.request)
        assertFalse(host.reverse("a", "5", old.token))
        assertFalse(WenkuVolumeFlightBridge.canReturn("5"))
        assertFalse(WenkuVolumeFlightBridge.suppressRouteMotion)
    }

    @Test fun localComicChapterKeepsSeriesArtworkAndReturnsToSeriesSlot() {
        val bridge = WenkuVolumeFlightBridge
        assertTrue(bridge.begin("5", 5, art(), 17f, 81f))
        val from = checkNotNull(bridge.request)
        bridge.finished(from)
        bridge.routeToChapter("5", "91")
        assertFalse(bridge.reverse("5"))
        assertTrue(bridge.reverse("91"))
        assertEquals(5, bridge.request?.bookId)
        assertSame(from.art, bridge.request?.art)
        assertEquals(81f, checkNotNull(bridge.request).restOy, 0f)
    }

    @Test fun galleryFitsLetterboxingAndReversesAnInterruptedOpening() {
        val viewport = Rect(10f, 80f, 410f, 880f)
        val target = galleryImageBounds(viewport, Size(200f, 300f), .9f, Offset.Zero, 0f)
        assertEquals(Rect(30f, 210f, 390f, 750f), target)
        val moved = galleryImageBounds(viewport, Size(200f, 300f), .9f, Offset.Zero, 160f)
        assertEquals(640f, moved.center.y, .001f)
        assertTrue(moved.height < target.height)
        val flight = GalleryFlight("fixture", "a", "5", WenkuCoverSource(shelf, art().cover, 6.dp))
        flight.target = target
        flight.progress = .5f
        assertTrue(flight.beginReturn())
        assertEquals(androidx.compose.ui.geometry.lerp(shelf, target, .5f), flight.target)
        assertEquals(3.dp, flight.targetRadius)
        assertFalse(flight.beginReturn())
    }

    @Test fun galleryFlickAndLandingPulseAreScopedAndDensityIndependent() {
        for (d in listOf(1f, 2.625f, 4f)) {
            assertTrue(galleryShouldClose(140 * d, 0f, 720 * d, d))
            assertTrue(galleryShouldClose(26 * d, 1000 * d, 720 * d, d))
            assertFalse(galleryShouldClose(12 * d, 1300 * d, 720 * d, d))
            assertFalse(galleryShouldClose(140 * d, -1100 * d, 720 * d, d))
            assertFalse(galleryShouldClose(36 * d, 0f, 720 * d, d))
        }
        val state = ShelfSelectionState()
        state.pulseTarget = "book/9" to 6L
        assertEquals(0L, state.pulseFor("favorite/9"))
        assertEquals(6L, state.pulseFor("book/9"))
        state.pulseTarget = "book/9" to 7L
        assertEquals(7L, state.pulseFor("book/9"))
    }
}
