package com.example.ui.reader

import android.app.Application
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.sp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-160dpi", application = Application::class)
class SpanSegmentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun multilineCjkUsesVisibleEndAndPageLocalBaselines() {
        val text = "段落划线   \n下一行摘录    \n第三行"
        compose.setContent {
            val layout = rememberTextMeasurer().measure(text, TextStyle(fontSize = 20.sp, lineHeight = 36.sp))
            SideEffect {
                val full = spanSegments(layout, 0, text.length, 0f, layout.size.height.toFloat(), 20f, 1f)
                assertEquals(3, full.size)
                for ((i, segment) in full.withIndex()) {
                    val lastGlyph = layout.getLineEnd(i, visibleEnd = true) - 1
                    assertEquals(layout.getBoundingBox(lastGlyph).right, segment.right, .01f)
                    assertEquals(minOf(layout.getLineBaseline(i) + 4.4f, layout.getLineBottom(i) - 1f), segment.y, .01f)
                    assertTrue(segment.y > layout.getLineBaseline(i))
                }
                val top = layout.getLineTop(1)
                val cropped = spanSegments(layout, 0, text.length, top, layout.getLineBottom(1), 20f, 1f)
                assertEquals(1, cropped.size)
                assertEquals(full[1].left, cropped.single().left, .01f)
                assertEquals(full[1].y - top, cropped.single().y, .01f)
                assertEquals(0f, cropped.single().lineTop, .01f)
                assertTrue(full[0].hitRect(20f, 4f).bottom >= full[1].hitRect(20f, 4f).top)
            }
        }
        compose.waitForIdle()
    }

    @Test fun rtlAndEmptyRangesRemainWellFormed() {
        compose.setContent {
            val text = "مرحبا بكم"
            val layout = rememberTextMeasurer().measure(text, TextStyle(fontSize = 18.sp))
            SideEffect {
                val end = layout.size.height.toFloat()
                val segment = spanSegments(layout, 0, text.length, 0f, end, 18f, 1f).single()
                assertTrue(segment.left < segment.right)
                assertTrue(spanSegments(layout, 2, 2, 0f, end, 18f, 1f).isEmpty())
            }
        }
        compose.waitForIdle()
    }
}
