package com.example.ui.components

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Window
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import java.io.File
import kotlin.math.roundToInt
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compare the replacement control with and without an identity layer, not against the old artwork. */
@RunWith(AndroidJUnit4::class)
class SliderLayerParityDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun identityLayerPreservesNativeSliderPixelsThroughRealTouchFrames() {
        // Keep the public instrumentation selector used by tools/fold-motion. Freeze decorative
        // motion, not input: each captured position follows a complete real touch transaction.
        var isolated by mutableStateOf(false)
        var ranged by mutableStateOf(false)
        var night by mutableStateOf(false)
        var start by mutableFloatStateOf(.25f)
        var end by mutableFloatStateOf(.8f)
        var changes = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true, LocalHapticsEnabled provides false,
                    LocalContentColor provides if (night) Color.White else Color.Black
                ) {
                    Box(
                        Modifier.width(320.dp).statusBarsPadding().testTag("slider-layer-proof")
                            .background(if (night) Color(0xff151412) else Color(0xfff8f7f3))
                    ) {
                        CialloCrystalSlider(
                            start, { start = it; changes++ },
                            modifier = if (isolated) Modifier.graphicsLayer {} else Modifier,
                            variant = if (ranged) CrystalSliderVariant.Range else CrystalSliderVariant.Standard,
                            rangeEnd = if (ranged) end else null, minGap = .08f,
                            onRangeChange = { a, b -> start = a; end = b; changes++ },
                            tint = Color(0xff2c7656)
                        )
                    }
                }
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val out = File(instrumentation.targetContext.getExternalFilesDir(null), "motion-resource").apply { mkdirs() }
        val node = compose.onNodeWithTag("slider-layer-proof")
        // UiAutomation also captures HWUI on Android 7, where Compose captureToImage is unavailable.
        // Compose idle does not mean SurfaceFlinger has presented the last gesture.
        // A single callback can still describe the frame already in flight. Fence a
        // second, explicitly invalidated frame before reading the screen. On 24-28
        // use the window's completed-frame event (frame commit was added in API 29).
        fun awaitPresentedFrame() {
            repeat(2) {
                val submitted = CountDownLatch(1)
                val metrics = Window.OnFrameMetricsAvailableListener { _, _, _ -> submitted.countDown() }
                compose.runOnUiThread {
                    val window = compose.activity.window
                    val decor = window.decorView
                    check(decor.isHardwareAccelerated) { "Layer parity requires a HWUI window" }
                    if (Build.VERSION.SDK_INT >= 29) {
                        decor.viewTreeObserver.registerFrameCommitCallback { submitted.countDown() }
                    } else {
                        window.addOnFrameMetricsAvailableListener(metrics, Handler(Looper.getMainLooper()))
                    }
                    decor.postInvalidateOnAnimation()
                }
                try {
                    assertTrue("No committed HWUI frame before screenshot",
                        submitted.await(5, TimeUnit.SECONDS))
                } finally {
                    if (Build.VERSION.SDK_INT < 29) compose.runOnUiThread {
                        compose.activity.window.removeOnFrameMetricsAvailableListener(metrics)
                    }
                }
            }
        }
        fun capture(): Bitmap {
            compose.waitForIdle()
            val bounds = node.fetchSemanticsNode().boundsInWindow
            val origin = IntArray(2)
            compose.runOnUiThread { compose.activity.window.decorView.getLocationOnScreen(origin) }
            instrumentation.waitForIdleSync()
            awaitPresentedFrame()
            val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            val bitmap = Bitmap.createBitmap(
                screen, origin[0] + bounds.left.roundToInt(), origin[1] + bounds.top.roundToInt(),
                bounds.width.roundToInt(), bounds.height.roundToInt()
            )
            if (bitmap !== screen) screen.recycle()
            return bitmap
        }
        var frames = 0
        for (two in listOf(false, true)) for (dark in listOf(false, true)) {
            compose.runOnIdle {
                ranged = two; night = dark; start = .25f; end = .8f; isolated = false
            }
            var last: IntArray? = null
            for (frame in 0 until 16) {
                compose.runOnIdle { isolated = false }
                val originalChanges = changes
                node.performTouchInput {
                    val from = if (frame % 2 == 0) .25f else .55f
                    val to = if (frame % 2 == 0) .55f else .25f
                    swipe(percentOffset(from, .5f), percentOffset(to, .5f), 120)
                }
                compose.runOnIdle {
                    assertTrue("Input was lost", changes > originalChanges)
                    if (two) assertTrue(end - start >= .0799f)
                }
                val before = capture()
                compose.runOnIdle { isolated = true }
                val after = capture()
                try {
                    val a = IntArray(before.width * before.height)
                    val b = IntArray(after.width * after.height)
                    before.getPixels(a, 0, before.width, 0, 0, before.width, before.height)
                    after.getPixels(b, 0, after.width, 0, 0, after.width, after.height)
                    if (!a.contentEquals(b)) {
                        File(out, "layer-$two-$dark-$frame-original.png").outputStream().use { before.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        File(out, "layer-$two-$dark-$frame-isolated.png").outputStream().use { after.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                    assertArrayEquals("range=$two dark=$dark frame=$frame", a, b)
                    last?.let { assertFalse("The visible thumb must move", it.contentEquals(a)) }
                    last = a
                    frames++
                } finally {
                    before.recycle()
                    after.recycle()
                }
            }
        }
        File(out, "slider-layer-parity.json").writeText(
            JSONObject().put("engine", "crystal").put("frames", frames).put("changedPixels", 0).toString()
        )
    }
}
