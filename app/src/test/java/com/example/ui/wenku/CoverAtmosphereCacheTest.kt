package com.example.ui.wenku

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverAtmosphereCacheTest {
    @Test fun transparentRecycledAndMutatedImagesCannotReuseAStaleBookColor() {
        val bitmap = Bitmap.createBitmap(64, 86, Bitmap.Config.ARGB_8888)
        assertNull(CoverAtmosphereCache.sample("A", bitmap))
        bitmap.eraseColor(0xFF945528.toInt())
        assertEquals(0xFF945528.toInt(), CoverAtmosphereCache.sample("A", bitmap))
        bitmap.eraseColor(0xFF226680.toInt())
        assertEquals(0xFF226680.toInt(), CoverAtmosphereCache.sample("A", bitmap))
        val replacement = Bitmap.createBitmap(64, 86, Bitmap.Config.ARGB_8888)
        replacement.eraseColor(0xFF90373D.toInt())
        assertEquals(0xFF90373D.toInt(), CoverAtmosphereCache.sample("A", replacement))
        for (i in 0..140) CoverAtmosphereCache.sample("entry-$i", replacement)
        assertTrue(CoverAtmosphereCache.size in 1..96)
        ListeningCoverLink.publish("online:a:42", bitmap)
        assertSame(bitmap, ListeningCoverLink.get("online:a:42"))
        assertNull(ListeningCoverLink.get("online:b:42"))
        bitmap.recycle()
        assertNull(CoverAtmosphereCache.sample("A", bitmap))
        assertNull(ListeningCoverLink.get("online:a:42"))
        replacement.recycle()
    }

    @Test fun spineSamplesTheLeftStripButTheHeroSamplesTheWholeCover() {
        val image = Bitmap.createBitmap(100, 144, Bitmap.Config.ARGB_8888)
        val spine = 0xFF25728D.toInt()
        image.eraseColor(0xFFCC6622.toInt())
        for (x in 0..15) for (y in 0..143) image.setPixel(x, y, spine)
        assertEquals(spine, dominantEdgeColor(image.asImageBitmap()))
        assertNotEquals(spine, CoverAtmosphereCache.sample("front", image))
        image.recycle()
    }

    @Test fun physicalSpineAndTenPercentShadowAreIndependentOfLocale() {
        val color = Color(0xFF526DCE)
        assertEquals(lerp(PaperCrystal.WarmShadow, color, .1f), PaperCrystal.coverShadow(color))
        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            val outline = PaperCrystal.BookShape.createOutline(Size(160f, 224f), direction, Density(2f))
                as Outline.Rounded
            assertEquals(4f, outline.roundRect.topLeftCornerRadius.x, 0f)
            assertEquals(12f, outline.roundRect.bottomRightCornerRadius.x, 0f)
        }
        for (i in 0..4) for (step in 0..120) {
            val height = listeningBarHeight(i, step / 120f)
            assertTrue(height in .20f.. .90f)
        }
    }
}
