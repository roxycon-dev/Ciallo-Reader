package com.example.ui.comic

import android.graphics.RectF
import androidx.compose.ui.geometry.Size
import fi.harism.curl.CurlRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D3 / §3.4 页面矩形鲁棒性：
 * - 原始内禀尺寸回退链的槽位换算（拆页/旋转）；
 * - 裁切输出尺寸缓存键稳定；
 * - CurlRenderer 显式矩形在视口/模式重算时按比例沿用，绝不回退整屏。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ComicCurlRectsTest {

    @Test
    fun `原始内禀按拆页位置换算`() {
        val raw = SizeI(2000, 3000)
        assertEquals(Size(2000f, 3000f), rawSlotDisplaySize(raw, ComicSplitHalf.FULL, 0.5f, 0))
        assertEquals(Size(1000f, 3000f), rawSlotDisplaySize(raw, ComicSplitHalf.LEFT, 0.5f, 0))
        assertEquals(Size(1200f, 3000f), rawSlotDisplaySize(raw, ComicSplitHalf.RIGHT, 0.4f, 0))
        // 90° 旋转宽高互换
        assertEquals(Size(3000f, 1000f), rawSlotDisplaySize(raw, ComicSplitHalf.LEFT, 0.5f, 90))
        assertEquals(Size(3000f, 2000f), rawSlotDisplaySize(raw, ComicSplitHalf.FULL, 0.5f, 270))
    }

    @Test
    fun `旋转尺寸纯函数`() {
        assertEquals(Size(10f, 20f), rotatedSize(Size(10f, 20f), 0))
        assertEquals(Size(20f, 10f), rotatedSize(Size(10f, 20f), 90))
        assertEquals(Size(10f, 20f), rotatedSize(Size(10f, 20f), 180))
        assertEquals(Size(20f, 10f), rotatedSize(Size(10f, 20f), -90))
    }

    @Test
    fun `裁切输出尺寸缓存键包含全部裁切输入且稳定`() {
        val geo = ComicImagePipeline.Geometry(
            half = ComicSplitHalf.LEFT,
            splitPosition = 0.42f,
            rotationDeg = 90,
            cropMode = ComicCropMode.AUTO,
            manualCrop = listOf(0.1f, 0.2f, 0.9f, 0.95f),
        )
        val k1 = ComicImagePipeline.cropSizeCacheKey("page-1", geo)
        val k2 = ComicImagePipeline.cropSizeCacheKey("page-1", geo.copy(rotationDeg = 0))
        assertEquals("旋转不进裁切尺寸键（消费方换算）", k1, k2)
        assertTrue(k1.startsWith("page-1|"))
        assertTrue(k1.contains("AUTO"))
        assertTrue(k1.contains("0.42"))
        ComicImagePipeline.rememberCropOutputSize("page-1", geo, 900, 1200)
        assertEquals(SizeI(900, 1200), ComicImagePipeline.cropOutputSize("page-1", geo))
        ComicImagePipeline.clearCropOutputSizesForTest()
    }

    @Test
    fun `静态层双页位置与RTL展示位同构`() {
        val s0 = ComicSlot(ComicPageRef.Local("s0", "/s0"), 0)
        val s1 = ComicSlot(ComicPageRef.Local("s1", "/s1"), 1)
        val spread = ComicSpread(0, listOf(s0, s1))
        val sizes = mapOf(s0 to Size(800f, 1200f), s1 to Size(800f, 1200f))
        val ltr = curlStaticPlacements(
            twoPage = true, spread = spread,
            config = ComicReaderConfig(mode = ComicMode.DOUBLE, doubleGapDp = 10f, direction = ComicDirection.LTR),
            containerW = 1600f, containerH = 1200f, density = 1f,
            intrinsicOf = { sizes[it] },
        )
        assertEquals(listOf(0, 1), ltr.map { it.slotIndex })
        assertTrue(ltr[0].rect.right <= ltr[1].rect.left)
        val rtl = curlStaticPlacements(
            twoPage = true, spread = spread,
            config = ComicReaderConfig(mode = ComicMode.DOUBLE, doubleGapDp = 10f, direction = ComicDirection.RTL),
            containerW = 1600f, containerH = 1200f, density = 1f,
            intrinsicOf = { sizes[it] },
        )
        // RTL 首读页在右：s1 画在左、s0 画在右
        assertEquals(listOf(1, 0), rtl.map { it.slotIndex })
    }

    @Test
    fun `静态层单页矩形与curlPageRects完全一致`() {
        val slot = ComicSlot(ComicPageRef.Local("p", "/p"), 0)
        val spread = ComicSpread(0, listOf(slot))
        val config = ComicReaderConfig(fit = ComicFit.FIT_PAGE)
        val rects = curlPageRects(
            twoPage = false, spread = spread, config = config,
            containerW = 1080f, containerH = 1920f, density = 1f,
            intrinsicOf = { Size(1000f, 1500f) },
        )!!
        val placements = curlStaticPlacements(
            twoPage = false, spread = spread, config = config,
            containerW = 1080f, containerH = 1920f, density = 1f,
            intrinsicOf = { Size(1000f, 1500f) },
        )
        assertEquals(1, placements.size)
        assertEquals(rects.second.left, placements[0].rect.left, 0.001f)
        assertEquals(rects.second.top, placements[0].rect.top, 0.001f)
        assertEquals(rects.second.right, placements[0].rect.right, 0.001f)
        assertEquals(rects.second.bottom, placements[0].rect.bottom, 0.001f)
    }

    @Test
    fun `缩放边界排除单页离屏矩形并保留双页shift`() {
        val rects = RectF(-100f, 200f, 500f, 1800f) to RectF(520f, 100f, 1120f, 1700f)
        assertEquals(RectF(520f, 100f, 1120f, 1700f), curlZoomBounds(false, rects))
        assertEquals(RectF(-100f, 100f, 1120f, 1800f), curlZoomBounds(true, rects))
    }

    private class RecordingObserver : CurlRenderer.Observer {
        var lastW = 0
        var lastH = 0
        override fun onDrawFrame() {}
        override fun onPageSizeChanged(width: Int, height: Int) { lastW = width; lastH = height }
        override fun onSurfaceCreated() {}
    }

    @Test
    fun `显式矩形在视口变化时按比例沿用而非整屏`() {
        val observer = RecordingObserver()
        val renderer = CurlRenderer(observer)
        val wField = CurlRenderer::class.java.getDeclaredField("mViewportWidth").apply { isAccessible = true }
        val hField = CurlRenderer::class.java.getDeclaredField("mViewportHeight").apply { isAccessible = true }
        val rectField = CurlRenderer::class.java.getDeclaredField("mViewRect").apply { isAccessible = true }
        fun setViewport(w: Int, h: Int) {
            wField.setInt(renderer, w)
            hField.setInt(renderer, h)
            (rectField.get(renderer) as RectF).set(-w / h.toFloat(), 1f, w / h.toFloat(), -1f)
        }
        setViewport(1000, 2000)
        renderer.setPageRectPixels(RectF(100f, 200f, 500f, 1800f), RectF(500f, 200f, 900f, 1800f))
        assertTrue(renderer.hasExplicitPageRect())
        assertEquals(400, observer.lastW)

        // 视口变为 2×：显式矩形按比例放大，且不能被清掉回退整屏。
        setViewport(2000, 4000)
        renderer.setMargins(0f, 0f, 0f, 0f) // 触发 updatePageRects 重算
        assertTrue("显式矩形必须沿用", renderer.hasExplicitPageRect())
        val right = renderer.getPageRect(CurlRenderer.PAGE_RIGHT)
        // 视口与矩形同比例放大 → 视坐标不变（原 900px/1000 视口 = 1800px/2000 视口）
        assertEquals(0.4f, right.right, 0.01f)
        assertEquals(800, observer.lastW)
        assertNotNull(right)
    }
}
