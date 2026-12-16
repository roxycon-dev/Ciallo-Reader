package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfHardcoverRenderTest {
    private val red = 0xffed3652.toInt()
    private val rest = RESTING_VOLUME_POSE.copy(ox = 36f, oy = 64f)

    private fun art(
        material: Int = MATERIAL_CLOTH,
        dark: Boolean = false,
        color: Int = red,
        code: String = "WK-00027",
        number: String = "27",
        drawTitle: Boolean = true,
        showNumber: Boolean = false,
        unit: Float = 1f,
    ): ShelfVolumeArt {
        val palette = ShelfPalette(WenkuColors(
            paper = Color.White, panel = Color.White, milk = Color.White, raised = Color.LightGray,
            raisedHigh = Color.LightGray, outline = Color.Gray, ink = Color.Black,
            inkSecondary = Color.DarkGray, isDark = dark
        ), unit)
        val face = ImageBitmap(120, 180).also { it.asAndroidBitmap().eraseColor(color) }
        return ShelfVolumeArt(
            id = 27, coverWidth = 120f, body = 180f, thickness = 20f, topInset = -3f,
            tint = 0xff597c7a.toInt(), material = material, cover = face, number = number,
            fileCode = code, runs = listOf(SpineRun("海", false), SpineRun("Vol. 2", true)),
            truncated = false, palette = palette, unit = unit,
            drawSpineText = drawTitle, showSpineNumber = showNumber
        )
    }

    private fun render(
        book: ShelfVolumeArt, pose: ShelfVolumePose = rest, artist: ShelfVolumeArtist = ShelfVolumeArtist()
    ): Bitmap {
        val output = Bitmap.createBitmap(240, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val saves = canvas.saveCount
        artist.draw(canvas, book, pose)
        assertEquals(saves, canvas.saveCount)
        return output
    }

    @Test fun liftedFlightIncludesItsExactRestingShadowOnBothHandoffs() {
        val standing = rest.copy(ox = 36.371f, oy = 64.485f, lift = 1f, shadowStrength = 1f)
        for (material in MATERIAL_CLOTH..MATERIAL_GLOSS) {
            val book = art(material)
            val expected = render(book, standing)
            for (override in listOf(null, 1f)) {
                val handoff = ShelfOpenTimeline.poseAt(
                    0f, book, standing.ox, standing.oy, 120f, 150f, 2f, alphaOverride = override, restLift = 1f
                )
                assertEquals(standing, handoff)
                assertTrue(expected.sameAs(render(book, handoff)))
            }
            var last = 1f
            for (frame in 0..60) {
                val pose = ShelfOpenTimeline.poseAt(
                    frame / 60f, book, standing.ox, standing.oy, 120f, 150f, 2f, restLift = 1f
                )
                assertTrue(pose.shadowStrength in 0f..last)
                if (frame >= 39) assertEquals(0f, pose.shadowStrength, 0f)
                last = pose.shadowStrength
            }
        }
    }

    @Test fun castFallsBelowAndRightButNeighborOcclusionStaysOnTheFace() {
        val book = art()
        val plain = render(book)
        val cast = render(book, rest.copy(lift = 1f, shadowStrength = 1f))
        val adjacent = render(book, rest.copy(rightOcclusion = 1f))
        var darkened = 0
        var projected = 0
        for (y in 0 until plain.height) for (x in 0 until plain.width) {
            val pixel = plain.getPixel(x, y)
            if (pixel != adjacent.getPixel(x, y)) {
                assertTrue("occlusion leaked at $x,$y", pixel != 0 && x >= 74)
                darkened++
            }
            if (pixel == 0 && cast.getPixel(x, y) != 0) {
                assertTrue("shadow on the lit side at $x,$y", x >= 36 && y >= 43)
                projected++
            }
        }
        assertTrue(darkened > 1000)
        assertTrue(projected > 500)
    }

    @Test fun noCoverStampOrStretchedSpineAndPreviewCanOwnItsLettering() {
        val labeled = render(art())
        assertTrue(labeled.sameAs(render(art(code = "FAV-12345", number = "42"))))
        val blue = render(art(color = 0xff035adc.toInt()))
        val preview = art(drawTitle = false)
        val replacement = preview.withCover(requireNotNull(art().cover))
        assertFalse(replacement.drawSpineText)
        val unlabeled = render(replacement)
        val numbered = render(art(showNumber = true))
        assertFalse(labeled.sameAs(numbered))
        var changed = 0
        for (y in 90..215) for (x in 37..54) {
            assertEquals("cover leaked onto spine", labeled.getPixel(x, y), blue.getPixel(x, y))
            if (labeled.getPixel(x, y) != unlabeled.getPixel(x, y)) changed++
        }
        assertTrue(changed > 15)
        for (y in 80..200) for (x in 58..130) {
            assertEquals(labeled.getPixel(x, y), unlabeled.getPixel(x, y))
        }
    }

    @Test fun narrowingSpineFitsTheWholeInscriptionEvenBeforeClipping() {
        val book = art(unit = 2.625f)
        val artist = ShelfVolumeArtist()
        for (width in listOf(20f, 14f, 11.4f, 8f)) {
            val label = Bitmap.createBitmap(60, 180, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(label)
            canvas.translate(20f, 0f)
            artist.drawLettering(canvas, book, book.tint, width, 1f)
            var visible = 0
            for (y in 35..140) for (x in 0 until label.width) {
                if (label.getPixel(x, y) == 0) continue
                assertTrue("clipped glyph at x=$x for width=$width", x >= 19 && x < 21 + width)
                visible++
            }
            assertTrue(visible > 10)
        }
    }

    @Test fun switchingStockAndPaletteCannotLeaveAnyFinishOnTheFlatFace() {
        val artist = ShelfVolumeArtist()
        val flat = rest.copy(
            depthX = 1f, depthY = 0f, skew = 0f, thicknessScale = 0f, detail = 0f,
            lift = 1f, shadowStrength = 1f, rightOcclusion = 1f, dim = .08f
        )
        val standing = render(art(), artist = artist)
        for (dark in listOf(false, true)) for (stock in MATERIAL_CLOTH..MATERIAL_GLOSS) {
            val book = art(stock, dark)
            val pose = rest.copy(depthX = .84f, rightOcclusion = .9f, dim = .06f)
            assertTrue(render(book, pose).sameAs(render(book, pose, artist)))
            val grid = render(book, flat, artist)
            assertEquals(red, grid.getPixel(36, 61))
            assertEquals(red, grid.getPixel(155, 240))
            assertEquals(0, grid.getPixel(35, 100))
            assertEquals(0, grid.getPixel(156, 100))
            assertEquals(0, grid.getPixel(55, 241))
        }
        assertTrue(standing.sameAs(render(art(), artist = artist)))
        val translucent = art(color = 0x80804020.toInt())
        assertEquals(requireNotNull(translucent.cover).asAndroidBitmap().getPixel(0, 0),
            render(translucent, flat, artist).getPixel(60, 130))
    }

    @Test fun extremesAreSoftenedWithoutChangingTheHueOfNeutralStock() {
        for (night in listOf(false, true)) {
            assertTrue(luminance(harmonizeSpineColor(0xff000000.toInt(), night)) > 0f)
            assertTrue(luminance(harmonizeSpineColor(0xffffffff.toInt(), night)) < 1f)
            assertEquals(0xff888888.toInt(), harmonizeSpineColor(0xff888888.toInt(), night))
            val redStock = harmonizeSpineColor(0xffff0000.toInt(), night)
            assertTrue((redStock ushr 16 and 255) in 180..239)
            assertTrue((redStock and 255) in 1..40)
        }
    }
}
