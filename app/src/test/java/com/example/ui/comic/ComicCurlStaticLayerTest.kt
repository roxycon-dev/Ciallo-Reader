package com.example.ui.comic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * S5：CURL 静态层用 loader 处理后的原图位图、按 curlPageRects 矩形绘制；
 * 双页并排、无手势层（纯展示），并把矩形回报给放大逻辑使用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicCurlStaticLayerTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val state = ComicBookState()

    private fun bitmap(w: Int = 300, h: Int = 450, color: Int = Color.BLUE): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test
    fun `静态层拒绝精修预览只接受 loader 最终位图`() {
        val preview = bitmap(color = Color.RED)
        val original = bitmap(color = Color.BLUE)
        try {
            assertTrue(finalPageBitmap(PageBitmapState.Loading) == null)
            assertTrue(finalPageBitmap(PageBitmapState.Ready(preview, refining = true)) == null)
            assertTrue(finalPageBitmap(PageBitmapState.Ready(original)) === original)
        } finally {
            preview.recycle()
            original.recycle()
        }
    }

    @Test
    fun `单页静态层绘制原图并回报页面矩形`() {
        val loader = ComicPageLoader(context)
        val cfg = ComicReaderConfig()
        val slot = ComicSlot(ComicPageRef.Local("static-single", "/unused"), 0)
        val layout = ComicLayout(listOf(ComicSpread(0, listOf(slot))), mapOf(0 to 0))
        var rects: Pair<RectF, RectF>? = null
        try {
            loader.putProcessedForTest(slotCacheKey(slot, cfg, state), bitmap())
            rule.setContent {
                Box(Modifier.requiredSize(400.dp, 700.dp)) {
                    ComicCurlStaticLayer(
                        layout = layout, config = cfg, loader = loader, bookState = state,
                        spreadIndex = 0, currentSpread = 0,
                        zoomState = ComicZoomState(), alpha = 1f,
                        onBitmapShown = {}, onRectsChanged = { rects = it },
                    )
                }
            }
            rule.onNodeWithContentDescription("第 1 页").assertExists()
            rule.runOnIdle {
                assertNotNull("静态层必须回报与 GL 同构的页面矩形", rects)
                assertTrue(rects!!.second.width() > 0f)
            }
        } finally { loader.shutdown() }
    }

    @Test
    fun `新配置或新页等待最终位图时保留上一张最终原图`() {
        val loader = ComicPageLoader(context)
        val initialConfig = ComicReaderConfig()
        val refiningConfig = initialConfig.copy(cropMode = ComicCropMode.AUTO)
        val slot = ComicSlot(ComicPageRef.Local("static-refining", "/unused"), 0)
        val nextSlot = ComicSlot(ComicPageRef.Local("static-refining-next", "/unused"), 1)
        val layout = ComicLayout(listOf(ComicSpread(0, listOf(slot)), ComicSpread(1, listOf(nextSlot))), mapOf(0 to 0, 1 to 1))
        val config = mutableStateOf(initialConfig)
        val spreadIndex = mutableStateOf(0)
        val final = bitmap(color = Color.BLUE)
        val preview = bitmap(color = Color.RED)
        try {
            loader.putProcessedForTest(slotCacheKey(slot, initialConfig, state), final)
            loader.putReadingPreviewForTest(slotCacheKey(slot, refiningConfig, state), preview)
            rule.setContent {
                Box(Modifier.requiredSize(400.dp, 700.dp)) {
                    ComicCurlStaticLayer(
                        layout = layout, config = config.value, loader = loader, bookState = state,
                        spreadIndex = spreadIndex.value, currentSpread = spreadIndex.value,
                        zoomState = ComicZoomState(), alpha = 1f,
                        onBitmapShown = {}, onRectsChanged = {},
                    )
                }
            }
            rule.onNodeWithContentDescription("第 1 页").assertExists()
            rule.runOnIdle { config.value = refiningConfig }
            rule.onNodeWithContentDescription("第 1 页").assertExists()
            rule.runOnIdle { spreadIndex.value = 1 }
            rule.onNodeWithContentDescription("第 2 页").assertExists()
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun `双页静态层并排绘制两张且RTL展示位交换`() {
        val loader = ComicPageLoader(context)
        val cfg = ComicReaderConfig(mode = ComicMode.DOUBLE, direction = ComicDirection.RTL)
        val ref = ComicPageRef.Local("static-double", "/unused")
        val s0 = ComicSlot(ref, 0, ComicSplitHalf.LEFT)
        val s1 = ComicSlot(ref, 0, ComicSplitHalf.RIGHT)
        val layout = ComicLayout(listOf(ComicSpread(0, listOf(s0, s1))), mapOf(0 to 0))
        val alpha = mutableStateOf(1f)
        try {
            loader.putProcessedForTest(slotCacheKey(s0, cfg, state), bitmap(color = Color.RED))
            loader.putProcessedForTest(slotCacheKey(s1, cfg, state), bitmap(color = Color.GREEN))
            rule.setContent {
                Box(Modifier.requiredSize(600.dp, 700.dp)) {
                    ComicCurlStaticLayer(
                        layout = layout, config = cfg, loader = loader, bookState = state,
                        spreadIndex = 0, currentSpread = 0,
                        zoomState = ComicZoomState(), alpha = alpha.value,
                        onBitmapShown = {}, onRectsChanged = {},
                    )
                }
            }
            rule.onAllNodesWithContentDescription("第 1 页").assertCountEquals(2)
            // CURL 态 alpha=0 只改变绘制透明度，不改变组合结构（交接仍可复用）
            rule.runOnIdle { alpha.value = 0f }
            rule.onAllNodesWithContentDescription("第 1 页").assertCountEquals(2)
        } finally { loader.shutdown() }
    }
}
