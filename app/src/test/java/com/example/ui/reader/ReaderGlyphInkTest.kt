package com.example.ui.reader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h600dp-320dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderGlyphInkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun softWrapUsesActualGlyphBoundsAndOverlappingInkDoesNotDoubleOpacity() {
        val text = "夜里的船停在岸边长堤上的行人听见了远处传来的钟声"
        lateinit var layout: TextLayoutResult
        lateinit var view: android.view.View
        var marks by mutableStateOf(emptyList<ReaderMark>())
        compose.setContent {
            view = LocalView.current
            Box(Modifier.fillMaxSize().background(Color.White)) {
                // Transparent ink lets the native pixel assertion inspect only the marker fill.
                BasicText(text, style = TextStyle(fontSize = 20.sp, lineHeight = 36.sp, color = Color.Transparent),
                    onTextLayout = { layout = it },
                    modifier = Modifier.width(212.dp).testTag("paragraph").readerMarkLines(marks, 0, text.length) { layout })
            }
        }
        val origin = compose.onNodeWithTag("paragraph").fetchSemanticsNode().boundsInRoot.topLeft
        assertTrue(layout.lineCount >= 3)
        val from = layout.getLineEnd(0) - 4
        val to = layout.getLineStart(1) + 3
        val mark = ReaderMark(from, to, false, Color(0xff8360db))
        val bands = readerGlyphLines(layout, from, to).map { it.bounds }
        assertEquals(2, bands.size)
        assertEquals(layout.getBoundingBox(from).left, bands.first().left, .01f)
        assertEquals(layout.getBoundingBox(layout.getLineEnd(0) - 1).right, bands.first().right, .01f)
        assertEquals(layout.getBoundingBox(layout.getLineStart(1)).left, bands.last().left, .01f)
        assertEquals(layout.getBoundingBox(to - 1).right, bands.last().right, .01f)
        assertTrue(bands.first().bottom < bands.last().top)
        assertTrue(bands.first().right > bands.last().right * 2)
        assertEquals(1, readerGlyphLines(layout, from, layout.getLineEnd(0)).size)
        val clip = Rect(0f, bands.last().top, bands.last().right - 2f, bands.last().bottom)
        assertEquals(clip, readerGlyphLines(layout, from, to, clip).single().bounds)

        fun snapshot(entries: List<ReaderMark>): Bitmap {
            compose.runOnIdle { marks = entries }
            return compose.runOnIdle {
                Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            }
        }
        val one = snapshot(listOf(mark))
        val twice = snapshot(listOf(mark, mark))
        assertTrue("A duplicate highlight must not leave darker areas", one.sameAs(twice))
        val firstY = (origin.y + bands.first().center.y).toInt()
        val lastY = (origin.y + bands.last().center.y).toInt()
        val left = (origin.x + bands.last().center.x).toInt()
        val right = (origin.x + bands.first().center.x).toInt()
        assertEquals(android.graphics.Color.WHITE, one.getPixel(left, firstY))
        assertEquals(android.graphics.Color.WHITE, one.getPixel(right, lastY))
        val ink = one.getPixel(right, firstY)
        assertNotEquals(android.graphics.Color.WHITE, ink)
        assertEquals(ink, one.getPixel(left, lastY))
        one.recycle()
        twice.recycle()
    }

    @Test fun exactLeafBoundaryAndLegacyProjectionDoNotCancelAnotherAnchorAfterReflow() {
        val source = "起点\r\n旧段落\r\n第二页\r\n另一个目标"
        val first = com.example.data.Bookmark(1, 3, 0, 0, "旧", "旧段落")
        val second = first.copy(id = 2, rawOffset = source.indexOf("第二页"))
        val target = first.copy(id = 3, rawOffset = source.indexOf("目标"))
        for (indent in listOf(false, true)) {
            val coords = ReaderTextCoordinates(source, indent)
            val split = coords.display(second.rawOffset!!)
            val old = first.copy(scrollOffset = coords.legacyOffset(coords.display(source.indexOf("旧段落"))))
            assertNull(visiblePageBookmark(listOf(second), coords, 0, split, 0))
            assertNull(visiblePageBookmark(listOf(first.copy(rawOffset = -1)), coords, 0, split, 0))
            assertEquals(old, visiblePageBookmark(listOf(old, second), coords, 0, split, 0))
            assertEquals(second, visiblePageBookmark(listOf(old, second), coords, split, coords.formatted.length, split))
            assertEquals(target, visiblePageBookmark(listOf(old, second, target), coords, 0,
                coords.formatted.length, coords.display(target.rawOffset!!)))
        }
    }
}
