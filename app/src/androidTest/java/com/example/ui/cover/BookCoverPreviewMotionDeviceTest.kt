package com.example.ui.cover

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.i18n.tr
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BookCoverPreviewMotionDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun mount(initialSpine: Boolean, reduce: Boolean = false, fontScale: Float = 1f) {
        val bitmap = Bitmap.createBitmap(128, 200, Bitmap.Config.ARGB_8888)
            .apply { eraseColor(android.graphics.Color.MAGENTA) }
        val image = bitmap.asImageBitmap()
        val info = CoverInfo(
            target = CoverTarget.Shelf(Book(id = 518, title = "封面连续形变测试：很长的书名", filePath = "preview.epub")),
            chapters = emptyList(),
        )
        val preview = CoverPreview(CoverSource.image { bitmap }, image, image,
            android.graphics.Color.MAGENTA, printed = false, custom = false)
        ui.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                    LocalReduceMotion provides false,
                    LocalWenkuReduceMotion provides reduce,
                    LocalHapticsEnabled provides false,
                ) {
                    Box(Modifier.width(300.dp)) {
                        BookCoverPreview(info, preview, initialSpine)
                    }
                }
            }
        }
        ui.waitForIdle()
        ui.mainClock.autoAdvance = false
    }

    private fun stage() = ui.onNode(SemanticsMatcher.keyIsDefined(CoverPreviewMorphFraction))
    private fun thumb() = ui.onNodeWithTag("cover-preview-thumb", useUnmergedTree = true)
    private fun segment(spine: Boolean) = ui.onNodeWithText(tr(if (spine) "3D 书脊" else "2D 书卡"))
    private fun fraction() = stage().fetchSemanticsNode().config[CoverPreviewMorphFraction]
    private fun thumbPosition() = thumb().fetchSemanticsNode().boundsInRoot.left

    @Test fun initial3dReducedMotionAndLargeTextPreserveBothLabels() {
        mount(initialSpine = true, reduce = true, fontScale = 1.55f)
        ui.onNodeWithTag("cover-preview-3d").assertIsDisplayed()
        segment(true).assertIsDisplayed().assertIsSelected()
        segment(false).assertIsDisplayed()
        ui.onNodeWithText("EPUB · " + tr("原书自带")).assertExists()
        val right = thumbPosition()
        val slot = thumb().fetchSemanticsNode().boundsInRoot.width
        ui.onNodeWithTag("cover-preview-switch").performClick()
        ui.mainClock.advanceTimeBy(32)
        ui.onNodeWithTag("cover-preview-2d").assertIsDisplayed()
        segment(false).assertIsSelected()
        assertEquals(0f, fraction(), 0f)
        assertEquals(slot, right - thumbPosition(), 1.01f)

        stage().performClick()
        ui.mainClock.advanceTimeBy(32)
        assertEquals(1f, fraction(), 0f)
        assertEquals(right, thumbPosition(), 1.01f)
    }

    @Test fun reverseDuringSpringWithoutReplacingTheStageOrDesyncingTheThumb() {
        mount(initialSpine = false)
        val stageBounds = stage().fetchSemanticsNode().boundsInRoot
        val left = thumbPosition()
        val slot = thumb().fetchSemanticsNode().boundsInRoot.width
        ui.onNodeWithTag("cover-preview-switch").performClick()
        ui.mainClock.advanceTimeBy(80)
        val moving = fraction()
        assertTrue("not an if/else frame swap: $moving", moving in .04f.. .95f)
        assertEquals(left + moving * slot, thumbPosition(), 1.5f)
        assertEquals(stageBounds, stage().fetchSemanticsNode().boundsInRoot)

        ui.onNodeWithTag("cover-preview-switch").performClick()
        ui.mainClock.advanceTimeBy(16)
        val reversing = fraction()
        assertTrue("reversal must begin at the live frame: $moving -> $reversing", reversing in .02f.. .98f)
        assertEquals(left + reversing * slot, thumbPosition(), 1.5f)
        ui.mainClock.advanceTimeBy(900)
        assertEquals(0f, fraction(), .002f)
        assertEquals(left, thumbPosition(), 1.5f)
        assertEquals(stageBounds, stage().fetchSemanticsNode().boundsInRoot)
    }

    @Test fun liveDragMovesThumbAndReleaseOrCancellationSettlePredictably() {
        mount(initialSpine = false)
        val left = thumbPosition()
        val slot = thumb().fetchSemanticsNode().boundsInRoot.width
        stage().performTouchInput {
            down(Offset(width * .14f, center.y))
            moveBy(Offset(width * .27f, 0f), 85)
        }
        ui.mainClock.advanceTimeByFrame()
        val held = fraction()
        assertTrue("the stage should follow the finger: $held", held in .22f.. .44f)
        assertEquals(left + held * slot, thumbPosition(), 1.5f)

        stage().performTouchInput { moveBy(Offset(width * .34f, 0f), 85) }
        ui.mainClock.advanceTimeByFrame()
        val across = fraction()
        assertTrue("this gesture crosses the midpoint before release: $across", across in .65f.. .88f)
        assertEquals(left + across * slot, thumbPosition(), 1.5f)
        stage().performTouchInput { advanceEventTime(150); up() }
        ui.mainClock.advanceTimeBy(900)
        segment(true).assertIsSelected()
        assertEquals(1f, fraction(), .002f)

        stage().performTouchInput {
            down(Offset(width * .86f, center.y))
            moveBy(Offset(-width * .52f, 0f), 90)
            cancel()
        }
        ui.mainClock.advanceTimeBy(900)
        segment(true).assertIsSelected()
        assertEquals(1f, fraction(), .002f)
        assertEquals(left + slot, thumbPosition(), 1.5f)
    }
}
