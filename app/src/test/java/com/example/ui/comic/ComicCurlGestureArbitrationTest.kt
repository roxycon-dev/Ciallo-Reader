package com.example.ui.comic

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 第 17 条：仿真翻页 View 层手势仲裁（第三轮补充）。
 *
 * 模拟器 /dev/input 设备是"单工具触笔"语义，注入无法产生格式合法的
 * ACTION_POINTER_DOWN（系统只派发单指 DOWN + 双指 MOVE，第三轮 CURLDBG
 * 实证）——该分支在真机之外无法端到端触发，故用 Robolectric 合成
 * MotionEvent 流直接驱动 onTouch 验证应用层行为：
 * 双指落下 → 打开缩放覆盖层并吞掉余下事件，抬净后恢复卷页。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ComicCurlGestureArbitrationTest {

    @Test fun firstPinchStreamIsForwardedThroughTheNativeHandoff() {
        val t = SystemClock.uptimeMillis()
        var frames = 0
        var ended = 0
        var kind = ""
        v.onZoomStart = { reason, _, _ -> kind = reason }
        v.onZoomMotion = { frames++ }
        v.onZoomEnd = { ended++ }
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 400f, 1200f, 0))
        v.onTouch(v, twoFingerEvent(MotionEvent.ACTION_POINTER_DOWN + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), t + 40))
        v.onTouch(v, twoFingerEvent(MotionEvent.ACTION_MOVE, t + 90))
        v.onTouch(v, MotionEvent.obtain(t, t + 140, MotionEvent.ACTION_UP, 400f, 1200f, 0))
        assertEquals("pinch", kind)
        assertEquals(3, frames)
        assertEquals(1, ended)
        assertEquals(1, zoomOpened)
        assertTrue(!v.isTouchActive)
    }

    @Test fun holdZoomSignalsTemporaryEntryAndRelease() {
        // View.postDelayed is queued until attachment; model a real host window.
        val host = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        host.get().setContentView(v)
        try {
            val t = SystemClock.uptimeMillis()
            var kind = ""
            var ended = 0
            v.onZoomStart = { reason, _, _ -> kind = reason }
            v.onZoomEnd = { ended++ }
            v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 400f, 1200f, 0))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(550))
            assertEquals("hold", kind)
            v.onTouch(v, MotionEvent.obtain(t, t + 600, MotionEvent.ACTION_UP, 400f, 1200f, 0))
            assertEquals(1, ended)
        } finally { host.pause().stop().destroy() }
    }

    @Test fun edgeCloseIsSeparateFromTheAdjacentPageTapShortcut() {
        v.layout(0, 0, 1080, 1920)
        v.edgeSwipeEnabled = true
        v.doubleTapZoomEnabled = false
        var closed = 0
        var taps = 0
        v.onEdgeBack = { closed++ }
        v.onQuickTap = { _, _ -> taps++ }
        val t = SystemClock.uptimeMillis()
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 4f, 800f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 100, MotionEvent.ACTION_MOVE, 250f, 800f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 150, MotionEvent.ACTION_UP, 250f, 800f, 0))
        assertEquals(1, closed)
        v.onTouch(v, MotionEvent.obtain(t + 300, t + 300, MotionEvent.ACTION_DOWN, 4f, 800f, 0))
        v.onTouch(v, MotionEvent.obtain(t + 300, t + 340, MotionEvent.ACTION_UP, 4f, 800f, 0))
        assertEquals(1, closed)
        assertEquals(1, taps)
    }

    private lateinit var v: ComicCurlView
    private var zoomOpened = 0

    @Before
    fun setUp() {
        v = ComicCurlView(ApplicationProvider.getApplicationContext<Context>())
        v.onZoomGesture = { zoomOpened++ }
        v.doubleTapZoomEnabled = true
        v.longPressZoomEnabled = true
        v.swipeEnabled = true
    }

    private fun twoFingerEvent(action: Int, t: Long): MotionEvent {
        val c0 = MotionEvent.PointerCoords().apply { x = 400f; y = 1200f; pressure = 1f; size = 1f }
        val c1 = MotionEvent.PointerCoords().apply { x = 680f; y = 1200f; pressure = 1f; size = 1f }
        return MotionEvent.obtain(
            t, t, action, 2, intArrayOf(0, 1), arrayOf(c0, c1),
            0 /*metaState*/, 0f /*xPrecision*/, 0f /*yPrecision*/,
            0 /*deviceId*/, 0 /*edgeFlags*/, InputDevice.SOURCE_TOUCHSCREEN, 0 /*flags*/,
        )
    }

    @Test
    fun `双指POINTER_DOWN打开缩放覆盖层并吞掉余下事件`() {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 400f, 1200f, 0)
        assertTrue(v.onTouch(v, down))

        val pointerDown = twoFingerEvent(
            MotionEvent.ACTION_POINTER_DOWN + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            t + 50,
        )
        assertTrue("POINTER_DOWN 必须被仲裁层消费", v.onTouch(v, pointerDown))
        assertEquals("onZoomGesture 应恰好触发一次", 1, zoomOpened)

        // 双指激活后：余下 MOVE（含双指）与单指 UP 全部吞掉，不再触发卷页/翻页
        val move = twoFingerEvent(MotionEvent.ACTION_MOVE, t + 100)
        assertTrue(v.onTouch(v, move))
        val up = MotionEvent.obtain(t + 200, t + 200, MotionEvent.ACTION_UP, 448f, 1200f, 0)
        assertTrue(v.onTouch(v, up))
        assertEquals("手势期间不得重复打开", 1, zoomOpened)
    }

    @Test
    fun `双指抬净后仲裁复位不残留`() {
        val t = SystemClock.uptimeMillis()
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 400f, 1200f, 0))
        v.onTouch(
            v,
            twoFingerEvent(
                MotionEvent.ACTION_POINTER_DOWN + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                t + 30,
            ),
        )
        assertEquals(1, zoomOpened)
        // 最后一根手指抬起（pointerCount=1 的 UP）→ multiTouch 复位
        v.onTouch(v, MotionEvent.obtain(t + 60, t + 60, MotionEvent.ACTION_UP, 400f, 1200f, 0))
        // 复位后再来一次双指 → 覆盖层应能再次打开（无残留死锁）
        v.onTouch(v, MotionEvent.obtain(t + 100, t + 100, MotionEvent.ACTION_DOWN, 400f, 1200f, 0))
        v.onTouch(
            v,
            twoFingerEvent(
                MotionEvent.ACTION_POINTER_DOWN + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                t + 130,
            ),
        )
        assertEquals("复位后双指应重新打开覆盖层", 2, zoomOpened)
    }

    @Test
    fun `双击第二击直接进缩放不再走点按`() {
        val t = SystemClock.uptimeMillis()
        // 第一击：快 tap（<250ms 抬起）
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 500f, 1200f, 0))
        var quickTap = 0
        v.onQuickTap = { _, _ -> quickTap++ }
        v.onTouch(v, MotionEvent.obtain(t, t + 120, MotionEvent.ACTION_UP, 500f, 1200f, 0))
        assertEquals("第一击应等待双击判定，不能提前翻页或打开面板", 0, quickTap)
        // 第二击（双击窗口内）：DOWN 即进缩放
        v.onTouch(v, MotionEvent.obtain(t + 180, t + 180, MotionEvent.ACTION_DOWN, 505f, 1200f, 0))
        assertEquals("双击第二击应打开缩放", 1, zoomOpened)
        v.onTouch(v, MotionEvent.obtain(t + 180, t + 260, MotionEvent.ACTION_UP, 505f, 1200f, 0))
        assertEquals("UP 不重复触发", 1, zoomOpened)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        assertEquals("双击不能触发单击动作", 0, quickTap)
    }

    private fun edgeDrag(start: Float, finish: Float, finalAction: Int = MotionEvent.ACTION_UP) {
        val t = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, start, 500f, 0),
            MotionEvent.obtain(t, t + 80, MotionEvent.ACTION_MOVE, finish, 500f, 0),
            MotionEvent.obtain(t, t + 180, finalAction, finish, 500f, 0),
        ).forEach { event -> v.onTouch(v, event); event.recycle() }
    }

    @Test fun verticalDragNeverTurnsIntoAnEdgeTap() {
        var taps = 0
        v.doubleTapZoomEnabled = false
        v.onQuickTap = { _, _ -> taps++ }
        val t = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 80f, 500f, 0),
            MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_MOVE, 85f, 650f, 0),
            MotionEvent.obtain(t, t + 100, MotionEvent.ACTION_UP, 85f, 650f, 0),
        ).forEach { event -> v.onTouch(v, event); event.recycle() }
        assertEquals(0, taps)
        assertTrue(!v.isDraggingPage)
    }

    @Test fun curlChapterEdgesWorkInBothReadingDirections() {
        val opened = mutableListOf<Boolean>()
        v.onChapterEdge = { opened += it }
        v.doubleTapZoomEnabled = false
        for (sign in listOf(-1f, 1f)) {
            v.forwardSign = sign
            v.isAtForwardEdge = { true }; v.isAtBackwardEdge = { false }
            edgeDrag(500f, 500f + 200f * sign)
            v.isAtForwardEdge = { false }; v.isAtBackwardEdge = { true }
            edgeDrag(500f, 500f - 200f * sign)
        }
        assertEquals(listOf(true, false, true, false), opened)
    }

    @Test fun curlCancelledOrReversedEdgeDragDoesNotNavigate() {
        var opened = 0
        v.onChapterEdge = { opened++ }
        v.isAtForwardEdge = { true }
        v.forwardSign = -1f
        edgeDrag(500f, 300f, MotionEvent.ACTION_CANCEL)
        val t = SystemClock.uptimeMillis()
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 500f, 500f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 80, MotionEvent.ACTION_MOVE, 300f, 500f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 160, MotionEvent.ACTION_MOVE, 490f, 500f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 180, MotionEvent.ACTION_UP, 490f, 500f, 0))
        assertEquals(0, opened)
    }

    @Test fun zoomedSingleFingerDragPansInsteadOfStartingACurl() {
        v.layout(0, 0, 1080, 1920)
        v.setPageProvider(object : fi.harism.curl.CurlView.PageProvider {
            override fun getPageCount() = 10
            override fun updatePage(page: fi.harism.curl.CurlPage, w: Int, h: Int, index: Int) {
                page.setColor(android.graphics.Color.WHITE, fi.harism.curl.CurlPage.SIDE_BOTH)
            }
        })
        var zoomMotions = 0
        var ended = 0
        v.onZoomMotion = { zoomMotions++ }
        v.onZoomEnd = { ended++ }
        v.isZoomed = { true }
        val t = SystemClock.uptimeMillis()
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 400f, 800f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_MOVE, 500f, 820f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 120, MotionEvent.ACTION_UP, 520f, 830f, 0))
        assertTrue("放大态拖拽必须交给平移", zoomMotions >= 1)
        assertEquals(1, ended)
        assertTrue("放大态不得启动卷页", !v.isDraggingPage)
    }

    @Test fun curlMultitouchTakesOverEdgeDragWithoutNavigating() {
        var opened = 0
        v.onChapterEdge = { opened++ }
        v.isAtForwardEdge = { true }
        v.forwardSign = -1f
        val t = SystemClock.uptimeMillis()
        v.onTouch(v, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 500f, 500f, 0))
        v.onTouch(v, MotionEvent.obtain(t, t + 80, MotionEvent.ACTION_MOVE, 300f, 500f, 0))
        v.onTouch(v, twoFingerEvent(MotionEvent.ACTION_POINTER_DOWN + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), t + 100))
        v.onTouch(v, MotionEvent.obtain(t, t + 180, MotionEvent.ACTION_UP, 300f, 500f, 0))
        assertEquals(0, opened)
        assertEquals(1, zoomOpened)
    }

    private fun prepareRendererGeometry(width: Int = 1080, height: Int = 1920) {
        v.layout(0, 0, width, height)
        val renderer = fi.harism.curl.CurlView::class.java.getDeclaredField("mRenderer")
            .apply { isAccessible = true }.get(v) as fi.harism.curl.CurlRenderer
        for ((name, value) in listOf("mViewportWidth" to width, "mViewportHeight" to height)) {
            fi.harism.curl.CurlRenderer::class.java.getDeclaredField(name)
                .apply { isAccessible = true }.setInt(renderer, value)
        }
        (fi.harism.curl.CurlRenderer::class.java.getDeclaredField("mViewRect")
            .apply { isAccessible = true }.get(renderer) as android.graphics.RectF)
            .set(-width / height.toFloat(), 1f, width / height.toFloat(), -1f)
        renderer.setPageRectPixels(
            android.graphics.RectF(0f, 0f, 0f, height.toFloat()),
            android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()),
        )
        v.setBookTouchBounds(0f, width.toFloat())
        v.setPageProvider(object : fi.harism.curl.CurlView.PageProvider {
            override fun getPageCount() = 10
            override fun updatePage(page: fi.harism.curl.CurlPage, w: Int, h: Int, index: Int) {
                page.setColor(android.graphics.Color.WHITE, fi.harism.curl.CurlPage.SIDE_BOTH)
            }
        })
        v.currentIndex = 2
    }

    @Test fun zoomedDragFromInsideReachesEdgeAndPast56dpTriggersTurnInLtrAndRtl() {
        prepareRendererGeometry()
        val d = v.resources.displayMetrics.density
        val turned = mutableListOf<Int>()
        var ends = 0
        var atEdge = false
        v.isZoomed = { true }
        v.isRealZoomed = { true }
        v.canPanHorizontally = { true }
        v.zoomWhileTurnEnabled = true
        v.isAtHorizontalPanEdge = { atEdge }
        v.onZoomMotion = { atEdge = true }
        v.onZoomEnd = { ends++ }
        v.onZoomedEdgeTurn = { turned += it }

        // LTR: swipe left (dir = -1)
        v.forwardSign = -1f
        atEdge = false
        val t0 = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 700f, 800f, 0),
            MotionEvent.obtain(t0, t0 + 30, MotionEvent.ACTION_MOVE, 700f - 40f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_MOVE, 700f - 80f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 90, MotionEvent.ACTION_MOVE, 700f - 110f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 120, MotionEvent.ACTION_UP, 700f - 110f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        // RTL: swipe right (dir = +1)
        v.forwardSign = 1f
        atEdge = false
        val t1 = t0 + 200
        listOf(
            MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 300f, 800f, 0),
            MotionEvent.obtain(t1, t1 + 30, MotionEvent.ACTION_MOVE, 300f + 40f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 60, MotionEvent.ACTION_MOVE, 300f + 80f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 90, MotionEvent.ACTION_MOVE, 300f + 110f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 120, MotionEvent.ACTION_UP, 300f + 110f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        assertEquals(listOf(-1, 1), turned)
        assertEquals(0, ends)
    }

    @Test fun zoomedDragUnderThresholdOrPulledBackDoesNotTurnAndCallsZoomEnd() {
        prepareRendererGeometry()
        val d = v.resources.displayMetrics.density
        val turned = mutableListOf<Int>()
        var ends = 0
        var atEdge = false
        v.forwardSign = -1f
        v.isZoomed = { true }
        v.isRealZoomed = { true }
        v.canPanHorizontally = { true }
        v.zoomWhileTurnEnabled = true
        v.isAtHorizontalPanEdge = { atEdge }
        v.onZoomMotion = { atEdge = true }
        v.onZoomEnd = { ends++ }
        v.onZoomedEdgeTurn = { turned += it }

        // Under 56dp over-drag after hitting edge
        val t0 = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 700f, 800f, 0),
            MotionEvent.obtain(t0, t0 + 30, MotionEvent.ACTION_MOVE, 700f - 40f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_MOVE, 700f - 70f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 90, MotionEvent.ACTION_UP, 700f - 70f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        // Pulled back below disarm threshold after arming
        atEdge = false
        val t1 = t0 + 200
        listOf(
            MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 700f, 800f, 0),
            MotionEvent.obtain(t1, t1 + 30, MotionEvent.ACTION_MOVE, 700f - 40f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 60, MotionEvent.ACTION_MOVE, 700f - 105f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 90, MotionEvent.ACTION_MOVE, 700f - 65f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 120, MotionEvent.ACTION_UP, 700f - 65f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        assertTrue(turned.isEmpty())
        assertEquals(2, ends)
    }

    @Test fun zoomedDragStartingAtEdgeTriggersPast36dpOrOnFastFlick() {
        prepareRendererGeometry()
        val d = v.resources.displayMetrics.density
        val turned = mutableListOf<Int>()
        v.forwardSign = -1f
        v.isZoomed = { true }
        v.isRealZoomed = { true }
        v.canPanHorizontally = { true }
        v.zoomWhileTurnEnabled = true
        v.isAtHorizontalPanEdge = { dir -> dir == -1 }
        v.onZoomedEdgeTurn = { turned += it }

        // Started at edge, slow drag past 36dp
        val t0 = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_MOVE, 600f - 20f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 120, MotionEvent.ACTION_MOVE, 600f - 42f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 220, MotionEvent.ACTION_UP, 600f - 42f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        // Started at edge, short fast flick (>= 18dp, >= 850dp/s)
        val t1 = t0 + 400
        listOf(
            MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t1, t1 + 10, MotionEvent.ACTION_MOVE, 600f - 26f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 15, MotionEvent.ACTION_UP, 600f - 28f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        assertEquals(listOf(-1, -1), turned)
    }

    @Test fun actionCancelNeverTriggersZoomedEdgeTurn() {
        prepareRendererGeometry()
        val d = v.resources.displayMetrics.density
        val turned = mutableListOf<Int>()
        var ends = 0
        v.forwardSign = -1f
        v.isZoomed = { true }
        v.isRealZoomed = { true }
        v.canPanHorizontally = { true }
        v.zoomWhileTurnEnabled = true
        v.isAtHorizontalPanEdge = { true }
        v.onZoomEnd = { ends++ }
        v.onZoomedEdgeTurn = { turned += it }

        val t = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t, t + 30, MotionEvent.ACTION_MOVE, 600f - 80f * d, 800f, 0),
            MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_CANCEL, 600f - 80f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        assertTrue(turned.isEmpty())
        assertEquals(1, ends)
    }

    @Test fun zoomWhileTurnDisabledBlocksRealZoomEdgeTurnButAllows1xLayoutOverflow() {
        prepareRendererGeometry()
        val d = v.resources.displayMetrics.density
        val turned = mutableListOf<Int>()
        var ends = 0
        var realZoomed = true
        v.forwardSign = -1f
        v.isZoomed = { true }
        v.isRealZoomed = { realZoomed }
        v.canPanHorizontally = { true }
        v.zoomWhileTurnEnabled = false
        v.isAtHorizontalPanEdge = { true }
        v.onZoomEnd = { ends++ }
        v.onZoomedEdgeTurn = { turned += it }

        val t0 = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t0, t0 + 30, MotionEvent.ACTION_MOVE, 600f - 70f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_UP, 600f - 70f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }
        assertTrue(turned.isEmpty())
        assertEquals(1, ends)

        realZoomed = false
        val t1 = t0 + 200
        listOf(
            MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t1, t1 + 30, MotionEvent.ACTION_MOVE, 600f - 70f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 60, MotionEvent.ACTION_UP, 600f - 70f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }
        assertEquals(listOf(-1), turned)
    }

    @Test fun bookBoundaryChecksHasChapterEdgeBeforeTriggeringZoomedEdgeTurn() {
        prepareRendererGeometry()
        val d = v.resources.displayMetrics.density
        val turned = mutableListOf<Int>()
        var ends = 0
        var hasNextChapter = false
        v.forwardSign = -1f
        v.isAtForwardEdge = { true }
        v.isAtBackwardEdge = { false }
        v.hasChapterEdge = { forward -> if (forward) hasNextChapter else false }
        v.isZoomed = { true }
        v.isRealZoomed = { true }
        v.canPanHorizontally = { true }
        v.zoomWhileTurnEnabled = true
        v.isAtHorizontalPanEdge = { true }
        v.onZoomEnd = { ends++ }
        v.onZoomedEdgeTurn = { turned += it }

        val t0 = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t0, t0 + 30, MotionEvent.ACTION_MOVE, 600f - 70f * d, 800f, 0),
            MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_UP, 600f - 70f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }
        assertTrue(turned.isEmpty())
        assertEquals(1, ends)

        hasNextChapter = true
        val t1 = t0 + 200
        listOf(
            MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 600f, 800f, 0),
            MotionEvent.obtain(t1, t1 + 30, MotionEvent.ACTION_MOVE, 600f - 70f * d, 800f, 0),
            MotionEvent.obtain(t1, t1 + 60, MotionEvent.ACTION_UP, 600f - 70f * d, 800f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }
        assertEquals(listOf(-1), turned)
    }

    @Test fun unzoomedVerticalOverflowAllowsHorizontalDragToStartNativeCurl() {
        prepareRendererGeometry()
        v.doubleTapZoomEnabled = false
        v.longPressZoomEnabled = false
        v.swipeEnabled = true
        v.isZoomed = { true }
        v.isRealZoomed = { false }
        v.canPanHorizontally = { false }
        var zoomMotions = 0
        v.onZoomMotion = { zoomMotions++ }

        val t = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 700f, 800f, 0),
            MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_MOVE, 580f, 805f, 0),
        ).forEach { v.onTouch(v, it); it.recycle() }

        assertTrue("横向无溢出时未放大水平拖应直接走原生 3D 卷页", v.isDraggingPage)
        assertEquals(0, zoomMotions)
    }
}
