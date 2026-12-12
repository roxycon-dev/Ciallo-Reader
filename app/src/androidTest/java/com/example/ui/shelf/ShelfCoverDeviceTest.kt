package com.example.ui.shelf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoader
import coil.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ShelfCoverDeviceTest {
    @Test fun aDistantSpineCannotSupplyItsSmallBitmapWhenTheCoverMovesToTheFront() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = ImageLoader.Builder(context).build()
        val cover = File.createTempFile("cover-resolution", ".img", context.cacheDir)
        val original = Bitmap.createBitmap(960, 1440, Bitmap.Config.ARGB_8888)
        try {
            val lines = Canvas(original)
            val ink = Paint()
            for (column in 0 until 320) {
                ink.color = if (column % 2 == 0) Color.BLACK else Color.WHITE
                lines.drawRect(3f * column, 0f, 3f * (column + 1), 1440f, ink)
            }
            cover.outputStream().use { original.compress(Bitmap.CompressFormat.PNG, 100, it) }
            suspend fun read(pixels: ShelfCoverPixels): Bitmap {
                val result = loader.execute(pixels.request(context, cover)) as SuccessResult
                return (result.drawable as BitmapDrawable).bitmap
            }
            val distant = read(ShelfCoverPixels.forDisplay(360f, 540f, distant = true))
            val near = read(ShelfCoverPixels.forDisplay(360f, 540f))
            assertTrue(distant.width <= 210)
            assertTrue("The focused book must be freshly decoded", near.width >= 480 && near.height >= 720)
            assertEquals(Bitmap.Config.ARGB_8888, near.config)
            // A magnified 208px thumbnail cannot resolve 320 alternating lines.
            val row = IntArray(near.width)
            near.getPixels(row, 0, near.width, 0, near.height / 2, near.width, 1)
            val transitions = (1 until row.size).count { (Color.red(row[it]) >= 128) != (Color.red(row[it - 1]) >= 128) }
            assertTrue("Only $transitions edges remain", transitions >= 310)
        } finally {
            loader.shutdown()
            original.recycle()
            cover.delete()
        }
    }
}
