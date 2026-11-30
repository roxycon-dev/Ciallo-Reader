package com.example.ui.comic

import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(Parameterized::class)
class ComicCurlFixDeviceTest(
    private val mode: ComicMode,
    private val direction: ComicDirection,
) {
    @Test
    fun curlZoomPanShrinkAndDirectionalTapsStayInReader() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, ComicVisualProbeActivity::class.java)
            .putExtra("mode", mode.name)
            .putExtra("direction", direction.name)
            .putExtra("anim", "CURL")
            .putExtra("fit", "FIT_PAGE")
        val scenario = ActivityScenario.launch<ComicVisualProbeActivity>(intent)
        val output = File(context.cacheDir, "curl-fix-validation").apply { mkdirs() }
        val prefix = "curl-${mode.name}-${direction.name}"
        lateinit var view: ComicCurlView
        var foundView = false
        try {
            await(8_000) {
                scenario.onActivity {
                    findView(it.window.decorView)?.let { found ->
                        view = found
                        foundView = true
                    }
                }
                foundView && view.pageGeometryValid
            }
            await(5_000) { hasVisibleDescription("开始自动阅读") }
            scenario.onActivity { dispatchTap(view, view.width * 0.5f, view.height * 0.5f) }
            await(3_000) { !hasVisibleDescription("开始自动阅读") }
            capture(scenario, output, "$prefix-01-static.png")
            val initial = view.currentIndex
            val initialPage = checkNotNull(pageNumber())

            dispatchDoubleTap(scenario, view, view.width * 0.42f, view.height * 0.46f)
            SystemClock.sleep(70)
            capture(scenario, output, "$prefix-02-zoom-early.png")
            SystemClock.sleep(90)
            capture(scenario, output, "$prefix-03-zoom-middle.png")
            SystemClock.sleep(180)
            capture(scenario, output, "$prefix-04-zoom-settled.png")

            dispatchDrag(scenario, view,
                view.width * 0.55f, view.height * 0.52f,
                view.width * 0.25f, view.height * 0.58f)
            SystemClock.sleep(350)
            capture(scenario, output, "$prefix-05-panned.png")
            assertEquals(initial, view.currentIndex)

            dispatchPinch(scenario, view, view.width * 0.5f, view.height * 0.5f, 520f, 70f)
            SystemClock.sleep(650)
            capture(scenario, output, "$prefix-06-shrink-settled.png")
            assertEquals(initial, view.currentIndex)
            assertTrue("Pinch must settle back to the unzoomed reader", view.isZoomed?.invoke() == false)
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
            assertVisualContent(output, "$prefix-06-shrink-settled.png")

            val nextX = if (direction == ComicDirection.RTL) 0.08f else 0.92f
            val prevX = if (direction == ComicDirection.RTL) 0.92f else 0.08f
            scenario.onActivity { dispatchTap(view, view.width * nextX, view.height * 0.5f) }
            await(6_000, "next tap: index=${view.currentIndex}, animating=${view.isAnimating}, auto=${view.autoFlipping}, zoomed=${view.isZoomed?.invoke()}") {
                view.currentIndex != initial && !view.isAnimating
            }
            await(6_000, "next tap: logical page=$initialPage -> ${pageNumber()}") {
                pageNumber()?.let { it != initialPage } == true
            }
            val nextPage = checkNotNull(pageNumber())
            assertTrue("Logical next page must advance in $direction", nextPage > initialPage)
            assertVisualContent(output, "$prefix-07-next.png")
            repeat(6) { frame ->
                SystemClock.sleep(16)
                assertVisualContent(output, "$prefix-07-next-frame-$frame.png")
            }
            assertTrue("GL meshes must retire only after the static frame is drawn", !pageMeshesVisible(view))
            scenario.onActivity { dispatchTap(view, view.width * prevX, view.height * 0.5f) }
            await(6_000) { view.currentIndex == initial && !view.isAnimating }
            await(6_000) { pageNumber() == initialPage }
            assertVisualContent(output, "$prefix-08-previous.png")
            repeat(6) { frame ->
                SystemClock.sleep(16)
                assertVisualContent(output, "$prefix-08-previous-frame-$frame.png")
            }

            scenario.onActivity { view.onQuickTap?.invoke(view.width * nextX, view.height * 0.5f) }
            SystemClock.sleep(50)
            scenario.onActivity { view.onQuickTap?.invoke(view.width * nextX, view.height * 0.5f) }
            await(8_000) { !view.autoFlipping && !view.isAnimating && pageNumber()?.let { it != initialPage } == true }
            val rapidPage = checkNotNull(pageNumber())
            assertTrue("Rapid requests must not leave the previous static page", rapidPage > initialPage)
            assertVisualContent(output, "$prefix-09-rapid-next.png")

            dispatchDoubleTap(scenario, view, view.width * 0.42f, view.height * 0.46f)
            await(5_000, "double tap: index=${view.currentIndex}, zoomed=${view.isZoomed?.invoke()}, enabled=${view.doubleTapZoomEnabled}, page=$rapidPage") {
                view.isZoomed?.invoke() == true
            }
            val physicalDelta = if (direction == ComicDirection.RTL) -4 else 4
            scenario.onActivity {
                view.onSettledIndex?.invoke((view.currentIndex + physicalDelta).coerceAtLeast(0))
            }
            await(8_000) { view.isZoomed?.invoke() == false && pageNumber()?.let { it != rapidPage } == true }
            assertVisualContent(output, "$prefix-10-external-jump.png")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun pinchDuringCurlCancelsTheFoldAndKeepsTheReaderVisible() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, ComicVisualProbeActivity::class.java)
            .putExtra("mode", mode.name)
            .putExtra("direction", direction.name)
            .putExtra("anim", "CURL")
            .putExtra("fit", "FIT_PAGE")
        val scenario = ActivityScenario.launch<ComicVisualProbeActivity>(intent)
        val output = File(context.cacheDir, "curl-fix-validation").apply { mkdirs() }
        val prefix = "pinch-during-curl-${mode.name}-${direction.name}"
        lateinit var view: ComicCurlView
        try {
            await(8_000) {
                scenario.onActivity { activity ->
                    view = findView(activity.window.decorView) ?: return@onActivity
                }
                view.pageGeometryValid
            }
            await(5_000) { hasVisibleDescription("开始自动阅读") }
            scenario.onActivity { dispatchTap(view, view.width * 0.5f, view.height * 0.5f) }
            await(3_000) { !hasVisibleDescription("开始自动阅读") }
            val down = SystemClock.uptimeMillis()
            val fromX = if (direction == ComicDirection.RTL) 0.08f else 0.92f
            val toX = if (direction == ComicDirection.RTL) 0.75f else 0.25f
            val y = view.height * 0.5f
            scenario.onActivity {
                view.dispatchTouchEvent(motion(down, down, MotionEvent.ACTION_DOWN,
                    listOf(view.width * fromX to y)))
            }
            scenario.onActivity {
                view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                    listOf(view.width * toX to y)))
            }
            SystemClock.sleep(40)
            scenario.onActivity {
                view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    listOf(view.width * 0.35f to y, view.width * 0.65f to y)))
            }
            for (step in 1..12) {
                val distance = 300f - 230f * step / 12f
                scenario.onActivity {
                    view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                        listOf(view.width * 0.5f - distance / 2f to y,
                            view.width * 0.5f + distance / 2f to y)))
                }
                SystemClock.sleep(18)
            }
            scenario.onActivity {
                view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    listOf(view.width * 0.325f to y, view.width * 0.675f to y)))
                view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                    listOf(view.width * 0.325f to y)))
            }
            SystemClock.sleep(650)
            assertTrue(view.isZoomed?.invoke() == false)
            assertVisualContent(output, "$prefix-after-cancel.png")
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun fadeRapidTurnsKeepOpaqueContentAndControls() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, ComicVisualProbeActivity::class.java)
            .putExtra("mode", mode.name)
            .putExtra("direction", direction.name)
            .putExtra("anim", "FADE")
            .putExtra("fit", "FIT_PAGE")
        val scenario = ActivityScenario.launch<ComicVisualProbeActivity>(intent)
        val output = File(context.cacheDir, "curl-fix-validation").apply { mkdirs() }
        val prefix = "fade-${mode.name}-${direction.name}"
        lateinit var target: View
        try {
            await(8_000) {
                scenario.onActivity { target = it.window.decorView }
                target.width > 0 && pageNumber() != null
            }
            SystemClock.sleep(600)
            capture(scenario, output, "$prefix-01-controls.png")
            scenario.onActivity { dispatchTap(target, target.width * 0.5f, target.height * 0.5f) }
            SystemClock.sleep(500)

            val initialPage = checkNotNull(pageNumber())
            val nextX = if (direction == ComicDirection.RTL) 0.08f else 0.92f
            val prevX = if (direction == ComicDirection.RTL) 0.92f else 0.08f
            scenario.onActivity { dispatchTap(target, target.width * nextX, target.height * 0.5f) }
            repeat(9) {
                SystemClock.sleep(45)
                capture(scenario, output, "$prefix-02-fade-${it + 1}.png")
            }
            await(6_000) { pageNumber()?.let { it != initialPage } == true }
            capture(scenario, output, "$prefix-03-after-next.png")
            scenario.onActivity { dispatchTap(target, target.width * prevX, target.height * 0.5f) }
            repeat(9) {
                SystemClock.sleep(45)
                capture(scenario, output, "$prefix-04-back-${it + 1}.png")
            }
            await(6_000) { pageNumber() == initialPage }
            capture(scenario, output, "$prefix-05-after-back.png")
            assertVisualContent(output, "$prefix-05-after-back.png")
            scenario.onActivity { dispatchTap(target, target.width * 0.5f, target.height * 0.5f) }
            await(2_000) { hasVisibleDescription("开始自动阅读") }
        } finally {
            scenario.close()
        }
    }

    @Test
    fun edgeBackExitsWithoutTurningThePage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (animation in listOf("CURL", "FADE")) {
            val intent = Intent(context, ComicVisualProbeActivity::class.java)
                .putExtra("mode", mode.name)
                .putExtra("direction", direction.name)
                .putExtra("anim", animation)
                .putExtra("fit", "FIT_PAGE")
            val scenario = ActivityScenario.launch<ComicVisualProbeActivity>(intent)
            try {
                await(8_000) {
                    scenario.onActivity { it.window.decorView.width > 0 }
                    pageNumber() != null || animation == "CURL"
                }
                await(5_000) { hasVisibleDescription("开始自动阅读") }
                scenario.onActivity { dispatchTap(it.window.decorView, it.window.decorView.width * 0.5f, it.window.decorView.height * 0.5f) }
                await(3_000) { !hasVisibleDescription("开始自动阅读") }
                scenario.onActivity { activity ->
                    val view = if (animation == "CURL") findView(activity.window.decorView)!! else activity.window.decorView
                    val down = SystemClock.uptimeMillis()
                    val fromX = if (direction == ComicDirection.RTL) 1f else view.width - 1f
                    val toX = if (direction == ComicDirection.RTL) 321f else view.width - 321f
                    view.dispatchTouchEvent(motion(down, down, MotionEvent.ACTION_DOWN, listOf(fromX to view.height * 0.5f)))
                    for (step in 1..16) {
                        val x = fromX + (toX - fromX) * step / 16f
                        view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                            listOf(x to view.height * 0.5f)))
                        SystemClock.sleep(20)
                    }
                    view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                        listOf(toX to view.height * 0.5f)))
                }
                await(10_000) { scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
            } finally {
                scenario.close()
            }
        }
    }

    private fun dispatchDoubleTap(scenario: ActivityScenario<ComicVisualProbeActivity>, view: View, x: Float, y: Float) {
        scenario.onActivity { dispatchTap(view, x, y) }
        SystemClock.sleep(70)
        scenario.onActivity { dispatchTap(view, x, y) }
    }

    private fun dispatchTap(view: View, x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(motion(down, down, MotionEvent.ACTION_DOWN, listOf(x to y)))
        SystemClock.sleep(45)
        view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(x to y)))
    }

    private fun dispatchDrag(
        scenario: ActivityScenario<ComicVisualProbeActivity>,
        view: View,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
    ) {
        val down = SystemClock.uptimeMillis()
        scenario.onActivity { view.dispatchTouchEvent(motion(down, down, MotionEvent.ACTION_DOWN, listOf(fromX to fromY))) }
        for (step in 1..12) {
            val t = step / 12f
            scenario.onActivity {
                view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                    listOf(fromX + (toX - fromX) * t to fromY + (toY - fromY) * t)))
            }
            SystemClock.sleep(16)
        }
        scenario.onActivity {
            view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(toX to toY)))
        }
    }

    private fun dispatchPinch(
        scenario: ActivityScenario<ComicVisualProbeActivity>,
        view: View,
        centerX: Float,
        centerY: Float,
        fromDistance: Float,
        toDistance: Float,
    ) {
        val down = SystemClock.uptimeMillis()
        fun points(distance: Float) = listOf(
            centerX - distance / 2f to centerY,
            centerX + distance / 2f to centerY,
        )
        scenario.onActivity {
            view.dispatchTouchEvent(motion(down, down, MotionEvent.ACTION_DOWN, points(fromDistance).take(1)))
        }
        scenario.onActivity {
            view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), points(fromDistance)))
        }
        for (step in 1..14) {
            val distance = fromDistance + (toDistance - fromDistance) * step / 14f
            scenario.onActivity {
                view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, points(distance)))
            }
            SystemClock.sleep(18)
        }
        scenario.onActivity {
            view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), points(toDistance)))
        }
        scenario.onActivity {
            view.dispatchTouchEvent(motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, points(toDistance).take(1)))
        }
    }

    private fun motion(down: Long, time: Long, action: Int, points: List<Pair<Float, Float>>): MotionEvent {
        val properties = Array(points.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(points.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = points[index].first
                y = points[index].second
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(down, time, action, points.size, properties, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    }

    private fun capture(
        scenario: ActivityScenario<ComicVisualProbeActivity>,
        output: File,
        name: String,
        requireContent: Boolean = false,
    ) {
        val image = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        var status = -1
        scenario.onActivity {
            PixelCopy.request(it.window, image, { result -> status = result; latch.countDown() }, Handler(Looper.getMainLooper()))
        }
        assertTrue(latch.await(4, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, status)
        val colors = HashSet<Int>()
        var lightPixels = 0
        for (y in 20 until image.height step 24) {
            for (x in 20 until image.width step 24) {
                val pixel = image.getPixel(x, y)
                colors.add(pixel)
                if (android.graphics.Color.red(pixel) > 150 && android.graphics.Color.green(pixel) > 150) lightPixels++
            }
        }
        File(output, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        if (requireContent) assertTrue("Reader frame is visually empty: $name", colors.size > 8 && lightPixels > 500)
    }

    private fun assertVisualContent(output: File, name: String) {
        val image = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val colors = HashSet<Int>()
        var lightPixels = 0
        for (y in 20 until image.height step 24) {
            for (x in 20 until image.width step 24) {
                val pixel = image.getPixel(x, y)
                colors.add(pixel)
                if (android.graphics.Color.red(pixel) > 150 && android.graphics.Color.green(pixel) > 150) lightPixels++
            }
        }
        File(output, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        assertTrue("Reader display is visually empty: $name", colors.size > 8 && lightPixels > 500)
    }

    private fun pageNumber(): Int? = ComicVisualProbeActivity.currentPage.get().takeIf { it >= 0 }

    private fun pageMeshesVisible(view: ComicCurlView): Boolean {
        val field = fi.harism.curl.CurlView::class.java.getDeclaredField("mRenderer").apply { isAccessible = true }
        val renderer = field.get(view)
        return renderer.javaClass.getMethod("isPageMeshesVisible").invoke(renderer) as Boolean
    }

    private fun hasVisibleDescription(text: String): Boolean {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow ?: return false
        return findNode(root) { it.contentDescription?.toString() == text && it.isVisibleToUser } != null
    }

    private fun findNode(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { child -> findNode(child, predicate)?.let { return it } }
        }
        return null
    }

    private fun findView(node: View): ComicCurlView? = when (node) {
        is ComicCurlView -> node
        is ViewGroup -> (0 until node.childCount).firstNotNullOfOrNull { findView(node.getChildAt(it)) }
        else -> null
    }

    private fun await(timeout: Long, message: String = "Timed out waiting for reader state", condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (!condition() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(25)
        assertTrue(message, condition())
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}-{1}")
        fun configurations(): List<Array<Any>> = listOf(
            arrayOf(ComicMode.SINGLE, ComicDirection.LTR),
            arrayOf(ComicMode.SINGLE, ComicDirection.RTL),
            arrayOf(ComicMode.DOUBLE, ComicDirection.LTR),
            arrayOf(ComicMode.DOUBLE, ComicDirection.RTL),
        )
    }
}
