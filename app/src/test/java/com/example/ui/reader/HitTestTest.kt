package com.example.ui.reader

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-160dpi", application = Application::class)
class HitTestTest {
    @get:Rule val compose = createComposeRule()

    @Test fun transformPrioritySlopClipAndPageGenerationApplyAtTapTime() {
        val hits = ReaderCommentBadgeHits()
        val generation = Any()
        val next = Any()
        val moved = mutableIntStateOf(25)
        lateinit var coordinates: LayoutCoordinates
        val clip = Rect(0f, 0f, 100f, 80f)
        val paragraph = CommentHitTarget.Paragraph(2, 0, "Excerpt")
        val wide = CommentHitTarget.Quote(2, 0, "Excerpt", "all", "Excerpt")
        val narrow = wide.copy(key = "short", quoteText = "Short")
        val pill = Rect(64f, 31f, 80f, 47f).minimumTouchSize(44f)
        compose.setContent {
            Box(Modifier.absoluteOffset { androidx.compose.ui.unit.IntOffset(moved.intValue, 36) }
                .size(100.dp, 80.dp).onGloballyPositioned { coordinates = it })
        }
        compose.runOnIdle {
            hits.register("current", generation, { coordinates }, clip, listOf(
                HitBox(Rect(0f, 16f, 100f, 62f), wide, 1),
                HitBox(Rect(0f, 20f, 48f, 46f), narrow, 1),
                HitBox(pill, paragraph, 2),
            ))
            hits.register("preview", next, { coordinates }, clip, listOf(HitBox(clip, paragraph.copy(chapter = 3), 2)))
            hits.activate(generation)
            assertEquals(narrow, hits.hitTest(coordinates.localToWindow(Offset(8f, 30f))))
            assertEquals(paragraph, hits.hitTest(coordinates.localToWindow(Offset(53f, 38f))))
            assertNull(hits.hitTest(coordinates.localToWindow(Offset(91f, 81f))))
            val previous = coordinates.localToWindow(Offset(8f, 30f))
            moved.intValue = 150
            assertTrue(previous.x < 80f)
        }
        compose.runOnIdle {
            assertNull(hits.hitTest(Offset(28f, 60f)))
            val at = coordinates.localToWindow(Offset(8f, 30f))
            assertEquals(narrow, hits.hitTest(at))
            hits.watchSettledPage { false }
            assertNull(hits.hitTest(at))
            hits.watchSettledPage { true }
            hits.activate(next)
            hits.deactivate(generation)
            assertEquals(paragraph.copy(chapter = 3), hits.hitTest(at))
            hits.unregister("preview")
            assertNull(hits.hitTest(at))
        }
    }
}
