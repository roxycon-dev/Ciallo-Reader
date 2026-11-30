package com.example.ui.comic

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 长按放大动效：必须与松手还原同一条 tween 逐渐放大，不能瞬跳。
 *
 * 旧实现用 snapZoomTo 一步到位，与松手 animateReset 的 220ms 缩回不对称；
 * 现在放大同样走 [ComicZoomState.animateHoldZoomIn]，本测试用帧时钟逐步
 * 推进验证"逐帧放大 + 动画期间跟手 + 中途松手连续回缩"。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class ComicHoldZoomMotionTest {
    @get:Rule val compose = createComposeRule()

    private val state = ComicZoomState().apply {
        contentSize = Size(320f, 480f)
        containerSize = Size(320f, 600f)
    }
    private lateinit var scope: CoroutineScope

    private fun host() {
        compose.setContent {
            scope = rememberCoroutineScope()
            Box(Modifier.size(320.dp, 600.dp))
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** 以容器中心为焦点起一次长按放大（与手势回调同参数） */
    private fun startHoldZoom(target: Float = 2.5f) {
        host()
        compose.runOnIdle {
            scope.launch { state.animateHoldZoomIn(target, Offset(160f, 300f)) }
        }
    }

    @Test
    fun `long press zoom in animates across frames instead of snapping`() {
        startHoldZoom()
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            assertTrue("首帧不得瞬跳到目标：scale=${state.scale}", state.scale < 2.5f - 0.05f)
            assertTrue("应从 1x 起放大：scale=${state.scale}", state.scale >= 1f)
        }
        compose.mainClock.advanceTimeBy(120L)
        compose.runOnIdle {
            assertTrue("中途仍在放大途中：scale=${state.scale}", state.scale in 1.05f..2.45f)
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.runOnIdle {
            assertEquals("动画结束应到目标倍数", 2.5f, state.scale, 0.01f)
        }
    }

    @Test
    fun `pan during the zoom in merges into animation frames`() {
        startHoldZoom()
        compose.mainClock.advanceTimeBy(140L)
        val before = compose.runOnIdle { state.offsetX }
        compose.runOnIdle { state.holdPanBy(Offset(-40f, -16f)) }
        compose.runOnIdle {
            assertEquals(
                "动画期间不得直接写 offset（会被下一帧插值覆盖而抖动）",
                before, state.offsetX, 0.01f,
            )
        }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            assertTrue("下一帧应合成跟手位移：offsetX=${state.offsetX}", state.offsetX < -30f)
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.runOnIdle {
            assertEquals("落定后跟手位移保留，不跳变", -40f, state.offsetX, 1f)
            assertEquals(-16f, state.offsetY, 1f)
        }
    }

    @Test
    fun `hold pan falls back to regular panning once the zoom in settles`() {
        startHoldZoom()
        compose.mainClock.advanceTimeBy(500L)
        compose.runOnIdle {
            val before = state.offsetX
            state.holdPanBy(Offset(-24f, 0f))
            assertTrue(
                "动画结束后应直接跟手：$before → ${state.offsetX}",
                state.offsetX < before - 10f,
            )
        }
    }

    @Test
    fun `releasing mid zoom in reverses from the current scale`() {
        startHoldZoom()
        compose.mainClock.advanceTimeBy(80L)
        val mid = compose.runOnIdle { state.scale }
        assertTrue("前置：应处于放大途中 mid=$mid", mid > 1.02f && mid < 2.5f)
        compose.runOnIdle { scope.launch { state.animateReset() } }
        // 首帧是动画的起点帧（进度 0），推进两帧后才看得出收缩
        compose.mainClock.advanceTimeBy(40L)
        compose.runOnIdle {
            assertTrue("还原不得先跳到 1x：mid=$mid now=${state.scale}", state.scale > 1f)
            assertTrue("应真的在收缩：mid=$mid now=${state.scale}", state.scale < mid)
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.runOnIdle {
            assertEquals("还原结束回到原图", 1f, state.scale, 0.01f)
        }
    }
}
