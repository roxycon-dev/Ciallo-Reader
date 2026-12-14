package com.example.ui.reader

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.Lifecycle
import androidx.window.layout.DisplayFeature
import com.example.ui.wenku.FoldReportSource
import kotlinx.coroutines.flow.MutableStateFlow
import android.graphics.Rect as AndroidRect
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.window.layout.FoldingFeature
import com.example.ui.wenku.FoldPose
import com.example.ui.wenku.FoldPosture
import com.example.ui.wenku.rememberFoldPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FoldPostureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun report(
        rect: AndroidRect, vertical: Boolean, half: Boolean
    ): DisplayFeature = object : FoldingFeature {
        override val bounds = rect
        override val state = if (half) FoldingFeature.State.HALF_OPENED else FoldingFeature.State.FLAT
        override val orientation = if (vertical) FoldingFeature.Orientation.VERTICAL else FoldingFeature.Orientation.HORIZONTAL
        override val isSeparating = half
        override val occlusionType = FoldingFeature.OcclusionType.NONE
    }

    private fun posture(rect: AndroidRect, vertical: Boolean, half: Boolean) =
        FoldPosture.from(listOf(report(rect, vertical, half)))

    @Test fun vendorFailuresFallBackAndNewWindowOrResumeSubscribesAgain() {
        val reports = MutableStateFlow(listOf(report(AndroidRect(400, 0, 410, 720), true, true)))
        var attempts = 0
        val source = FoldReportSource {
            when (++attempts) {
                1 -> throw UnsupportedOperationException("no window extensions")
                2 -> throw NoClassDefFoundError("stale vendor library")
                else -> reports
            }
        }
        val landscape = mutableStateOf(false)
        var current: FoldPosture? = null
        compose.setContent {
            val config = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = if (landscape.value) 840 else 720
                screenHeightDp = if (landscape.value) 720 else 840
            }
            CompositionLocalProvider(LocalConfiguration provides config) {
                val value = rememberFoldPosture(compose.activity, source)
                SideEffect { current = value }
            }
        }
        compose.runOnIdle {
            assertEquals(1, attempts)
            assertEquals(FoldPosture.None, current)
            landscape.value = true
        }
        compose.runOnIdle { assertEquals(2, attempts); assertEquals(FoldPosture.None, current) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle {
            assertEquals(3, attempts)
            assertEquals(FoldPose.Book, current?.pose)
            reports.value = emptyList()
        }
        compose.runOnIdle {
            assertEquals(FoldPosture.None, current)
            reports.value = listOf(report(AndroidRect(0, 340, 840, 341), false, true))
        }
        compose.runOnIdle { assertEquals(FoldPose.Tabletop, current?.pose) }
    }

    @Test @Config(sdk = [28, 35], qualifiers = "w960dp-h720dp-mdpi")
    fun ordinaryWideActivityDoesNotAcquireAnImaginaryCrease() {
        var observed: FoldPosture? = null
        compose.setContent { observed = rememberFoldPosture(compose.activity) }
        compose.waitForIdle()
        assertEquals(FoldPosture.None, observed)
        assertEquals(FoldPosture.None, FoldPosture.from(emptyList()))
    }

    @Test fun flatVerticalAndHalfOpenReturnLocalGuttersIncludingZeroWidth() {
        val view = Rect(50f, 64f, 910f, 680f)
        val unfolded = posture(AndroidRect(410, 0, 410, 780), vertical = true, half = false)
        assertEquals(FoldPose.Expanded, unfolded.pose)
        assertTrue(unfolded.isBook)
        assertEquals(Rect(360f, 0f, 360f, 616f), unfolded.bookGutter(view))
        val book = posture(AndroidRect(405, 0, 421, 780), vertical = true, half = true)
        assertEquals(FoldPose.Book, book.pose)
        assertEquals(Rect(355f, 0f, 371f, 616f), book.bookGutter(view))
        assertNull(book.bookGutter(Rect(430f, 0f, 900f, 780f)))
        assertNull(book.bookGutter(Rect(0f, 0f, 960f, 960f)))
        assertNull(book.bookGutter(Rect.Zero))
        assertNull(book.tabletopGutter(view))
        assertFalse(book.isTabletop)
    }

    @Test fun deskRequiresAHorizontalHalfFoldAndEnoughSpaceForReadingAndControls() {
        val raw = AndroidRect(0, 344, 960, 356)
        val view = Rect(50f, 44f, 910f, 680f)
        assertEquals(FoldPosture.None, posture(raw, vertical = false, half = false))
        val desk = posture(raw, vertical = false, half = true)
        assertTrue(desk.isTabletop)
        assertNull(desk.bookGutter(view))
        assertEquals(Rect(0f, 300f, 860f, 312f), desk.tabletopGutter(view))
        assertEquals(
            ReaderDesk(295, 319),
            readerFoldLayout(desk, view, false, 0, 0, 5, 180, 150, 110).desk
        )
        assertEquals(ReaderFoldLayout.Single,
            readerFoldLayout(desk, view, false, 0, 0, 5, 180, 150, 320))
    }

    @Test fun offsetCreaseAndSideCutoutsUseEqualLeafMeasuresWithoutCrossingTheHinge() {
        val book = posture(AndroidRect(465, 0, 482, 760), true, true)
        val view = Rect(20f, 0f, 890f, 760f)
        val leaves = readerFoldLayout(book, view, true, 31, 23, 5, 180, 150, 110)
        assertEquals(ReaderSpread(409, 436, 380), leaves.spread)
        assertEquals(ReaderFoldLayout.Single, readerFoldLayout(book, view, false, 31, 23, 5, 180, 150, 110))
        assertEquals(ReaderFoldLayout.Single, readerFoldLayout(book, view, true, 31, 23, 5, 400, 150, 110))
    }

    @Test fun allLogicalLeavesAreOwnedExactlyOnceEvenWhenAnchorIsOnTheRight() {
        for (count in 1..101) for (paired in listOf(false, true)) {
            var window = readerLeaves(0, count, paired)
            val visited = mutableListOf<Int>()
            while (true) {
                for (leaf in window.first..window.last) {
                    assertEquals(window, readerLeaves(leaf, count, paired))
                    visited += leaf
                }
                if (window.next >= count) break
                val previous = window
                window = readerLeaves(window.next, count, paired)
                assertEquals(previous.first, window.previous)
            }
            assertEquals((0 until count).toList(), visited)
            assertEquals(window, readerLeaves(Int.MAX_VALUE, count, paired))
        }
    }
}
