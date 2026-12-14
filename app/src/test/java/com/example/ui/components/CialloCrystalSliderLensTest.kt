package com.example.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CialloCrystalSliderLensTest {
    @Test
    @Config(sdk = [28, 33])
    fun optionalOpticNeverLoadsOnOldAndroidAndReusesTheCompiledShaderOnT() {
        val optic = CrystalMicroLens(Color(0xFF39715F), CrystalSliderVariant.Standard, 1f)
        val brush = optic.brush()
        if (Build.VERSION.SDK_INT < 33) assertNull(brush) else assertNotNull(brush)
        assertSame(brush, optic.brush())
        val image = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image.asImageBitmap()), Size(64f, 48f)) {
            withTransform({ translate(32f, 24f) }) { optic.draw(this, inkOnRight = false, press = 1f) }
        }
        // Android rejects RuntimeShader on *any* software Canvas. Validate that the
        // software fallback leaves this layer transparent and still permits GPU use.
        assertEquals(0, image.getPixel(38, 24))
        assertEquals(0, image.getPixel(28, 12))
        assertEquals(0, image.getPixel(28, 24))
        assertSame(brush, optic.brush())
        image.recycle()
        if (Build.VERSION.SDK_INT >= 33) {
            val node = android.graphics.RenderNode("crystal-rail").apply { setPosition(0, 0, 64, 48) }
            val canvas = node.beginRecording(64, 48)
            try {
                assertTrue(canvas.isHardwareAccelerated)
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(64f, 48f)) {
                    withTransform({ translate(32f, 24f) }) { optic.draw(this, inkOnRight = false, press = 1f) }
                }
            } finally { node.endRecording() }
            assertTrue(node.hasDisplayList())
            assertSame("The recording must not disable the effect", brush, optic.brush())
            node.discardDisplayList()
        }
    }

    @Test fun aStationaryHoldAndAReleasedSliderStopRequestingFrames() = runBlocking {
        val state = CialloSliderState(CrystalScale(0f..1f, 0, false, 0f, null), false, true, .5f, 1f)
        val clock = BroadcastFrameClock()
        val job = launch(Dispatchers.Unconfined + clock) { state.runFrames() }
        try {
            assertFalse(clock.hasAwaiters)
            state.begin(0)
            assertTrue(clock.hasAwaiters)
            repeat(120) { clock.sendFrame((it + 1L) * 8_333_333L) }
            assertFalse(clock.hasAwaiters)
            state.release()
            assertTrue(clock.hasAwaiters)
            repeat(120) { clock.sendFrame((it + 121L) * 8_333_333L) }
            assertFalse(clock.hasAwaiters)
            val count = state.frameTick
            repeat(10) { clock.sendFrame((it + 241L) * 8_333_333L) }
            assertEquals(count, state.frameTick)
            state.bind(.9f, 1f, reduceMotion = true)
            assertEquals(.9f, state.startLens.position, 0f)
            assertFalse(clock.hasAwaiters)
        } finally { job.cancelAndJoin() }
    }

    @Test fun calloutFollowsTheThumbFlipsBelowAndStaysOnScreen() {
        val state = CialloSliderState(CrystalScale(0f..1f, 0, false, 0f, null), false, true, 0f, 1f)
        val provider = ThumbCalloutPositionProvider(state, 0, 1f)
        fun at(top: Int) = provider.calculatePosition(IntRect(0, top, 360, top + 48),
            IntSize(360, 640), LayoutDirection.Ltr, IntSize(80, 28))
        assertEquals(0, at(3).x)
        assertTrue(at(3).y > 51)
        state.bind(.5f, 1f, reduceMotion = true)
        assertEquals(140, at(100).x)
        assertTrue(at(100).y < 72)
        state.bind(1f, 1f, reduceMotion = true)
        assertEquals(280, at(100).x)
    }
}
