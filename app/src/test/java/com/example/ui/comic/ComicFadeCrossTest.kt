package com.example.ui.comic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D4（§3.5）渐变残页修复的纯函数回归：
 * - 落定后离场页 alpha 必须为 0（旧实现恒 1 → 旧页永久垫底透出信箱区）；
 * - 拖拽中段交叉合成不得下陷发黑；
 * - 层序符号：进场页在上（zIndex > 0）、离场页在下（zIndex < 0）。
 */
class ComicFadeCrossTest {

    @Test
    fun `落定后离场页完全消失`() {
        assertEquals(0f, fadeCrossAlpha(1f), 0.0001f)
        assertEquals(0f, fadeCrossAlpha(1.25f), 0.0001f)
        assertEquals(0f, fadeCrossAlpha(2f), 0.0001f)
    }

    @Test
    fun `离场页在后半段平滑淡出`() {
        assertEquals(1f, fadeCrossAlpha(0f), 0.0001f)
        assertEquals(1f, fadeCrossAlpha(0.35f), 0.0001f)
        assertEquals(1f, fadeCrossAlpha(0.5f), 0.0001f)
        assertEquals(0.5f, fadeCrossAlpha(0.75f), 0.0001f)
        assertEquals(0f, fadeCrossAlpha(1f), 0.0001f)
    }

    @Test
    fun `进场页自 0 淡入且中点合成不下陷`() {
        assertEquals(0f, fadeCrossAlpha(-1f), 0.0001f)
        assertEquals(0.5f, fadeCrossAlpha(-0.75f), 0.0001f)
        assertEquals(1f, fadeCrossAlpha(-0.5f), 0.0001f)
        assertEquals(1f, fadeCrossAlpha(0f), 0.0001f)
        val outgoing = fadeCrossAlpha(0.5f)
        val incoming = fadeCrossAlpha(-0.5f)
        assertEquals(1f, outgoing, 0.0001f)
        assertEquals(1f, incoming, 0.0001f)
        val composite = incoming + outgoing * (1f - incoming)
        assertTrue("中段合成应保持满覆盖（>0.99），实际 $composite", composite > 0.99f)
    }

    @Test
    fun `zIndex 进场页在上离场页在下`() {
        assertTrue(fadeZIndex(-0.4f) > 0f)
        assertEquals(0f, fadeZIndex(0f), 0.0001f)
        assertTrue(fadeZIndex(0.4f) < 0f)
        // 落定后的旧页必须沉到最底，不能盖住新页
        assertTrue(fadeZIndex(1f) < 0f)
    }
}
