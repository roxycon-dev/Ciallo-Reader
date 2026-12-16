package com.example.ui.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.example.ui.wenku.CoverAtmosphereCache
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class CustomCoverEngineTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun split(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLUE)
        Canvas(this).drawRect(0f, 0f, w / 2f, h.toFloat(), Paint().apply { color = Color.RED })
    }

    @Test fun limitsRejectBombsAndMalformedStreamsBeforeDecode() = runBlocking {
        assertEquals(1, CustomCoverEngine.sample(2048, 10, 2048))
        assertEquals(2, CustomCoverEngine.sample(10, 2049, 2048))
        assertEquals(8, CustomCoverEngine.sample(16384, 50, 2048))
        assertEquals(8, CustomCoverEngine.sample(10000, 8000, 2048))
        for ((w, h) in listOf(0 to 1, 1 to -1, 16385 to 2, 10000 to 8001, Int.MAX_VALUE to 8)) {
            assertThrows(IllegalArgumentException::class.java) { CustomCoverEngine.sample(w, h, 2048) }
        }
        assertNull(CustomCoverEngine.load(context, CoverSource.stream { ByteArrayInputStream(byteArrayOf(1, 3)) }))
        assertNull(CustomCoverEngine.load(context, CoverSource.uri(android.net.Uri.parse("file:///not-a-picker"))))
    }

    @Test fun actualDownsamplingAndTransparentPaperAndJpegDimensions() = runBlocking {
        val file = File.createTempFile("cover", ".png", context.cacheDir)
        try {
            val png = Bitmap.createBitmap(4100, 1400, Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(png.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            png.recycle()
            val art = checkNotNull(CustomCoverEngine.load(context, CoverSource.file(file)))
            assertEquals(1025, art.width)
            assertEquals(350, art.height)
            val area = CropState.centered(art.width, art.height, true)
            val full = CustomCoverEngine.render(art, area, false)
            assertEquals(CustomCoverEngine.PAPER, full.getPixel(380, 400))
            val clear = CustomCoverEngine.render(art, CropState.whole, true)
            assertEquals(clear.getPixel(20, 20), clear.getPixel(360, 504))
            assertTrue(Color.red(clear.getPixel(360, 504)) in 205..220)
            val bytes = CustomCoverEngine.jpeg(art, area, false)
            assertEquals(0xff, bytes[0].toInt() and 255)
            assertEquals(0xd8, bytes[1].toInt() and 255)
            val jpeg = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertEquals(720, jpeg.width)
            assertEquals(1008, jpeg.height)
            assertTrue(Color.red(jpeg.getPixel(0, 0)) > 235)
        } finally { file.delete() }
    }

    @Test fun exifRotationsAndReflectionsUseTheDisplayedAxesAndNeverRecycleBorrowedArt() = runBlocking {
        val file = File.createTempFile("cover", ".jpg", context.cacheDir)
        val raw = split(120, 60)
        try {
            file.outputStream().use { assertTrue(raw.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
            for (direction in 1..8) {
                ExifInterface(file.path).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, direction.toString())
                    saveAttributes()
                }
                val art = checkNotNull(CustomCoverEngine.load(context, CoverSource.file(file)))
                assertEquals(if (direction > 4) 60 else 120, art.width)
                assertEquals(if (direction > 4) 120 else 60, art.height)
                val redFirst = direction in setOf(1, 4, 5, 6)
                assertEquals("EXIF $direction", redFirst, Color.red(art.getPixel(6, 6)) > 200)
                assertEquals("EXIF $direction", !redFirst, Color.red(art.getPixel(art.width - 6, art.height - 6)) > 200)
            }
            assertSame(raw, CustomCoverEngine.load(context, CoverSource.image { raw }))
            assertEquals(30, CustomCoverEngine.load(context, CoverSource.image { raw }, 30)?.width)
            assertFalse(raw.isRecycled)
        } finally { file.delete() }
    }

    @Test fun landscapeSurroundKeepsBothSidesAndFillsBackgroundWhileSpineFollowsTheActualCut() = runBlocking {
        val raw = split(240, 100)
        val surround = CustomCoverEngine.render(raw, CropState.whole, true)
        assertEquals(720, surround.width)
        assertEquals(1008, surround.height)
        assertEquals(Color.RED, surround.getPixel(95, 500))
        assertEquals(Color.BLUE, surround.getPixel(625, 500))
        val background = surround.getPixel(4, 8)
        assertEquals(255, Color.alpha(background))
        assertTrue(Color.red(background) in 180..230)
        val proof = CustomCoverEngine.render(raw, Rect(.6f, .1f, .8f, .8f), false, preview = true)
        assertEquals(Color.BLUE, CoverAtmosphereCache.spine(proof.asImageBitmap()))
        val full = CustomCoverEngine.render(raw, Rect(.1f, .1f, .3f, .8f), false)
        assertEquals(Color.RED, CoverAtmosphereCache.spine(full.asImageBitmap()))
    }

    @Test fun pinchPanAndFrameRemainBoundedOnPortraitLandscapeAndLongComics() {
        val stage = Rect(22f, 22f, 442f, 702f)
        for ((w, h) in listOf(1 to 2048, 1024 to 1024, 720 to 1008, 1280 to 720)) {
            for (locked in listOf(true, false)) {
                val state = CropState(locked, CropState.centered(w, h, locked))
                var view = CropView.create(stage, w, h, state)
                if (locked) assertEquals(5f / 7f, view.frame.width / view.frame.height, .001f)
                else view = view.resize(Offset(1f, 1f), Offset(-425f, -625f), 44f)
                for (step in 0..50) {
                    val delta = if (step % 2 == 0) -1000f else 1000f
                    view = view.transform(stage.center, Offset(delta, -delta), if (step % 3 == 0) 25f else .01f)
                    assertTrue(view.zoom in 1f..5f)
                    assertTrue(view.image.left <= view.frame.left + .001f)
                    assertTrue(view.image.top <= view.frame.top + .001f)
                    assertTrue(view.image.right >= view.frame.right - .001f)
                    assertTrue(view.image.bottom >= view.frame.bottom - .001f)
                    assertFalse(view.selection.isEmpty)
                }
            }
        }
    }

    @Test fun wideningFreeFrameWhileZoomedCannotDistortOrMoveTheCropOnWindowResize() {
        val state = CropState(false, CropState.whole)
        val stage = Rect(0f, 0f, 900f, 450f)
        val view = CropView.create(stage, 400, 1200, state)
            .transform(stage.center, Offset.Zero, 4f)
            .resize(Offset(1f, 0f), Offset(170f, 0f), 44f)
            .transform(stage.center, Offset.Zero, .05f)
        assertEquals(1f / 3f, view.image.width / view.image.height, .0001f)
        state.update(view)
        val resized = CropView.create(Rect(0f, 0f, 300f, 700f), 400, 1200, state)
        assertEquals(state.area.left, resized.selection.left, .0001f)
        assertEquals(state.area.right, resized.selection.right, .0001f)
        assertEquals(state.area.top, resized.selection.top, .0001f)
        assertEquals(state.area.bottom, resized.selection.bottom, .0001f)
    }

    @Test fun cancellationActivelyClosesAStalledRead() = runBlocking {
        val started = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val source = CoverSource.stream {
            object : InputStream() {
                override fun read(): Int {
                    started.countDown()
                    closed.await(4, TimeUnit.SECONDS)
                    return -1
                }
                override fun close() { closed.countDown() }
            }
        }
        val app = context
        val load = launch(Dispatchers.IO) { CustomCoverEngine.load(app, source) }
        assertTrue(started.await(3, TimeUnit.SECONDS))
        load.cancel()
        assertTrue(closed.await(2, TimeUnit.SECONDS))
        load.cancelAndJoin()
    }
}
