package com.example.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil.size.Precision
import coil.size.Scale
import com.example.ui.shelf.ShelfCoverPixels
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class DownloadedCoverTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun image(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        return try {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    @Test fun preserveEmbeddedImageUnlessRemotePortraitCropAddsDetail() {
        val local = File.createTempFile("local-cover", ".png", context.cacheDir)
        try {
            local.writeBytes(image(600, 900))
            assertNull(DownloadedCover.inspect(byteArrayOf(1, 2, 3)))
            assertNull(DownloadedCover.inspect(image(2000, 180))!!.betterThan(local))
            assertNull(DownloadedCover.inspect(image(120, 190))!!.betterThan(local))
            val full = image(1240, 1860)
            val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(full) } }.toByteArray()
            val encoded = DownloadedCover.inspect(ImageBytes.normalizeImage(gzip, "gzip"))!!
            assertEquals(1240, encoded.usableWidth)
            assertArrayEquals(full, encoded.betterThan(local))
        } finally { local.delete() }
    }

    @Test fun requestFollowsPhysicalSizeAndKeepsSpineMemoryBounded() {
        val large = ShelfCoverPixels.forDisplay(384f, 630f)
        val spine = ShelfCoverPixels.forDisplay(384f, 630f, distant = true)
        assertTrue(large.width >= 384 && large.height >= 630)
        assertTrue(spine.width <= 208 && spine.height <= 360)
        val maximum = ShelfCoverPixels.forDisplay(2000f, 3800f)
        assertTrue(maximum.width <= 640 && maximum.height <= 1000)
        val request = large.request(context, "file:///book.png")
        assertEquals(Scale.FILL, request.scale)
        assertEquals(Precision.EXACT, request.precision)
        assertFalse(request.allowHardware)
        assertFalse(request.allowRgb565)
    }

    @Test fun onlyRecognizedThumbnailPathsAreRewritten() {
        val original = "https://uploads.mangadex.org/covers/series/cover.jpg"
        assertEquals(original, DownloadedCover.originalUrl("$original.512.jpg"))
        val signed = "https://other.test/covers/file.512.jpg?signature=foo&h=300"
        assertEquals(signed, DownloadedCover.originalUrl(signed))
    }
}
