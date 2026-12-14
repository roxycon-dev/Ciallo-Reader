package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.GestureTravel
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.TouchZone
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrystalEdgeGestureTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private var zoomed = false
    private var exits = 0
    private var reduced by mutableStateOf(false)
    private var zones by mutableStateOf<List<TouchZone>?>(null)

    private fun mount() {
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH, LocalReduceMotion provides reduced,
                LocalHapticsEnabled provides false, LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().background(Color.DarkGray).testTag("stage")) {
                        Box(Modifier.fillMaxSize().comicEdgeSwipe(true, { zoomed }, zones) { exits++ }
                            .background(Color.Red))
                    }
                }
            }
        }
    }

    /** Capture the actual painted page, not the target modifier's pre-transform bounds. */
    private fun frame(name: String): IntRange = compose.runOnIdle {
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(image))
            val folder = File("build/reports/crystal-gestures").apply { mkdirs() }
            File(folder, "comic-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val red = (0 until image.width).filter { image.getPixel(it, image.height / 2) == Color.Red.toArgb() }
            red.first()..red.last()
        } finally { image.recycle() }
    }

    @Test fun physicalEdgesInRtlShrinkContinuouslyAndOnlyCommitOnRelease() {
        mount()
        val node = compose.onNodeWithTag("stage")
        val flat = frame("flat")
        node.performTouchInput { down(Offset(4f, center.y)); moveBy(Offset(32f, 0f)) }
        val half = frame("half")
        assertTrue(half.count() in (flat.count() * .91f).toInt()..(flat.count() * .95f).toInt())
        assertTrue(half.first > flat.last - half.last)
        node.performTouchInput { moveBy(Offset(36f, 0f)) }
        val full = frame("armed")
        assertTrue(full.count() < half.count() - 12)
        assertEquals(0, exits)
        node.performTouchInput { moveBy(Offset(-10f, 0f)); up() }
        compose.runOnIdle { assertEquals(1, exits) }
        assertEquals(flat, frame("returned"))

        node.performTouchInput { down(Offset(width - 4f, center.y)); moveBy(Offset(-70f, 0f)) }
        val right = frame("right")
        assertTrue(right.first < flat.last - right.last)
        node.performTouchInput { moveBy(Offset(23f, 0f)); up() }
        compose.runOnIdle { assertEquals(1, exits) }
        node.performTouchInput { down(Offset(width - 4f, center.y)); moveBy(Offset(-70f, 0f)); up() }
        compose.runOnIdle { assertEquals(2, exits) }
    }

    @Test fun cancelPinchZoomVerticalAndCustomSwipeDoNotPopOrLeakIntoTheNextStream() {
        mount()
        val node = compose.onNodeWithTag("stage")
        val flat = frame("before")
        fun drag() = node.performTouchInput { down(Offset(5f, center.y)); moveBy(Offset(75f, 0f)) }
        drag().performTouchInput { cancel() }
        assertEquals(flat, frame("cancelled"))
        drag().performTouchInput { down(1, center); up(1); up(0) }
        drag()
        compose.runOnIdle { zoomed = true }
        node.performTouchInput { up() }
        drag().performTouchInput { up() }
        compose.runOnIdle { zoomed = false }
        node.performTouchInput { down(Offset(5f, center.y)); moveBy(Offset(6f, 35f)); moveBy(Offset(90f, 0f)); up() }
        node.performTouchInput { down(center); moveBy(Offset(90f, 0f)); up() }
        compose.runOnIdle { zones = listOf(TouchZone(left = 0f, top = 0f, right = 1f, bottom = 1f, distanceDp = 72f)) }
        drag().performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(0, exits)
            zones = null
            reduced = true
        }
        drag()
        assertEquals(flat, frame("reduced"))
        node.performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun nativeCurlUsesTheSameProgressHysteresisAndOneShotPulse() {
        var pulses = 0
        val feedback = ComicEdgeFeedback(GestureTravel(CoroutineScope(Dispatchers.Unconfined)) { true }) { pulses++ }
        val curl = ComicCurlView(compose.activity).apply {
            layout(0, 0, 411, 891)
            doubleTapZoomEnabled = false
            edgeSwipeEnabled = true
            edgeFeedback = feedback
            onEdgeBack = { exits++ }
        }
        var now = SystemClock.uptimeMillis()
        var start = now
        fun event(action: Int, x: Float) {
            now += 32
            if (action == MotionEvent.ACTION_DOWN) start = now
            val e = MotionEvent.obtain(start, now, action, x, 400f, 0)
            try { assertTrue(curl.onTouch(curl, e)) } finally { e.recycle() }
        }
        event(MotionEvent.ACTION_DOWN, 4f)
        event(MotionEvent.ACTION_MOVE, 36f)
        assertEquals(.5f, feedback.progress, .01f)
        event(MotionEvent.ACTION_MOVE, 70f)
        event(MotionEvent.ACTION_MOVE, 40f)
        event(MotionEvent.ACTION_MOVE, 70f)
        assertEquals(1, pulses)
        assertEquals(0, exits)
        event(MotionEvent.ACTION_UP, 60f)
        assertEquals(1, exits)
        assertEquals(0f, feedback.progress, 0f)
        event(MotionEvent.ACTION_DOWN, 407f)
        event(MotionEvent.ACTION_MOVE, 330f)
        assertEquals(-1f, feedback.direction, 0f)
        event(MotionEvent.ACTION_CANCEL, 330f)
        assertEquals(2, pulses)
        assertEquals(0f, feedback.progress, 0f)
        assertEquals(1, exits)
    }
}
