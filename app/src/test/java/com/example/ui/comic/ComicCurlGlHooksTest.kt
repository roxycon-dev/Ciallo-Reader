package com.example.ui.comic

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S4 / §3.1：GL 三态集成钩子。
 * - 网格可见性默认 true（行为不变），切换原子生效；
 * - onDrawFrameFinished 每帧递增 glFrameEpoch 并通知监听器（交接等待的信号源）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ComicCurlGlHooksTest {

    private fun view() = ComicCurlView(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `页面网格默认可见且可原子切换`() {
        val v = view()
        assertTrue(v.isPageMeshesVisible())
        v.setPageMeshesVisible(false)
        assertFalse(v.isPageMeshesVisible())
        v.setPageMeshesVisible(true)
        assertTrue(v.isPageMeshesVisible())
    }

    @Test
    fun `每帧递增纪元并通知监听器`() {
        val v = view()
        val seen = mutableListOf<Long>()
        v.frameEpochListener = { seen += it }
        val start = v.glFrameEpoch
        v.onDrawFrame()
        assertEquals(start, v.glFrameEpoch)
        v.onDrawFrameFinished()
        v.onDrawFrameFinished()
        assertEquals(start + 2, v.glFrameEpoch)
        assertEquals(listOf(start + 1, start + 2), seen)
        v.frameEpochListener = null
        v.onDrawFrameFinished()
        assertEquals(start + 3, v.glFrameEpoch)
        assertEquals(2, seen.size)
    }
}
