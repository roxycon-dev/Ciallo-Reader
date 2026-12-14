package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.RenderNode
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiquidBendingSliderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val slider get() = compose.onNodeWithTag("bend")
    private val ink = Color(0xFF055347)
    private val track = CrystalTrack(360f, 1f, false)
    private val tiers = listOf(RenderQuality.HIGH, RenderQuality.MAX)

    private fun state() = CialloSliderState(CrystalScale(0f..1f, 0, false, 0f, null), false, true, .5f, 1f)

    @Test fun asymmetricLimitsAndPluckedStringStopBothHeldAndReleased() {
        assertEquals(96, LiquidBendConfig.SAMPLES)
        assertEquals(-18f, bendForY(-1e6f), 0f)
        assertEquals(16f, bendForY(1e6f), 0f)
        assertEquals(0f, bendForY(0f), 0f)
        assertEquals(-13.7087f, bendForY(-28.8f), .001f)
        assertEquals(12.1855f, bendForY(25.6f), .001f)
        for (hz in listOf(30, 60, 90, 120, 144)) {
            val s = state()
            s.begin(0)
            s.drag(.55f, track, 1f, 340f, 100L, -32f)
            val dt = 1f / hz
            repeat(3 * hz) { s.advance(dt) }
            assertFalse(s.advance(dt))
            assertEquals(bendForY(-32f), s.startBend.bend, 0f)
            s.release()
            var rebound = false
            repeat(3 * hz) {
                s.advance(dt)
                if (s.startBend.bend > 1f) rebound = true
            }
            assertTrue("must pluck back through the centre at $hz Hz", rebound)
            assertFalse(s.advance(dt))
            assertEquals(0f, s.startBend.bend, 0f)
            assertEquals(0f, s.startBend.velocity, 0f)
        }
    }

    @Test fun centrelineTailAndLiquidWidthUseDifferentPhysicalGaussians() {
        val s = state()
        val art = LiquidBendDrawing(s, 308f, ink, false, false)
        s.begin(0)
        s.drag(.5f, track, 1f, 0f, 100L, -26f)
        repeat(360) { s.advance(1f / 120) }
        art.buildGeometry()
        val axis = s.startBend
        assertEquals(bendForY(-26f), art.y(154f), .0001f)
        assertEquals(axis.bend * exp(-1f), art.y(154f + 308f * .28f), .0001f)
        assertEquals(9f, art.liquidWidth(154f), .001f)
        assertEquals(6f + 3f * exp(-1f), art.liquidWidth(188f), .0001f)
        for (speed in listOf(900f, -900f)) {
            s.drag(.5f, track, 1f, speed, 120L, -26f)
            art.buildGeometry()
            assertEquals(154f - speed * .045f, axis.tailCenter(308f), .0001f)
            assertEquals(axis.bend, art.y(axis.tailCenter(308f)), .0001f)
            assertEquals(13.5f, art.liquidWidth(154f), .001f)
            assertEquals(art.y(154f), s.bendAtThumb(0, 308f), .0001f)
            assertTrue(axis.vy < 0f && axis.vx(308f) == speed)
        }
    }

    @Test fun popupFollowsTheSpringInBothDirectionsAndSwitchingToReducedClearsIt() {
        val s = state()
        val provider = ThumbCalloutPositionProvider(s, 0, 2f)
        fun top(at: Int) = provider.calculatePosition(IntRect(0, at, 720, at + 96),
            IntSize(720, 1000), LayoutDirection.Ltr, IntSize(110, 44)).y
        s.begin(0)
        for (dy in listOf(-45f, 45f)) {
            s.drag(.5f, track, 1f, 0f, 80L, dy)
            repeat(360) { s.advance(1f / 120) }
            val offset = (2f * bendForY(dy)).roundToInt()
            assertEquals(252 + offset, top(300))
            assertEquals(100 + offset, top(0))
        }
        s.bind(.5f, 1f, true, RenderQuality.MAX)
        assertEquals(252, top(300))
        assertFalse(s.advance(1f / 60))
    }

    @Test fun overlappingSpringsCannotCrossInEitherReadingDirection() {
        for (q in tiers) for (reverse in listOf(true, false)) {
            val scale = CrystalScale(0f..1f, 9, true, .15f, null)
            val s = CialloSliderState(scale, reverse, true, .2f, .4f)
            val rail = CrystalTrack(360f, 1f, reverse)
            s.bind(.7f, .9f, false, q)
            s.advance(.008f)
            s.begin(0)
            s.drag(.99f, rail, 1f, 800f, 100L, -31f)
            assertEquals(.7f, s.value(0), 0f)
            assertTrue(s.endLens!!.position - s.startLens.position >= .19999f)
            s.release()
            s.begin(1)
            s.drag(-.5f, rail, 1f, -800f, 200L, 40f)
            val art = LiquidBendDrawing(s, 308f, ink, false, true)
            repeat(90) {
                s.advance(1f / 120)
                art.buildGeometry()
                val a = s.startBend.x(308f)
                val b = s.endBend!!.x(308f)
                assertEquals(reverse, b < a)
                assertTrue(abs(b - a) >= 61.59f)
                assertEquals(art.y(a), s.bendAtThumb(0, 308f), .0001f)
                assertEquals(art.y(b), s.bendAtThumb(1, 308f), .0001f)
            }
            s.release()
            assertEquals(.9f, s.value(1), 0f)
        }
    }

    @Test fun fiveTiersKeepTheirOwnMotionContractAndReduceMotionWins() {
        for (q in RenderQuality.entries) for (reduce in listOf(false, true)) {
            val s = state()
            s.bind(.8f, 1f, reduce, q)
            val snap = reduce || q == RenderQuality.MINIMAL
            assertEquals(if (snap) .8f else .5f, s.startLens.position, .0001f)
            repeat(90) {
                s.advance(1f / 60)
                assertTrue(s.startLens.position <= .8f)
            }
            s.begin(0)
            s.drag(.55f, track, 1f, 760f, 400L, -30f)
            assertEquals(q.decorativeEffects && !reduce, s.startLens.stretch > 0f)
            assertEquals(q in tiers && !reduce, s.startBend.bendTarget < 0f)
            assertEquals(.55f, s.value(0), .001f)
            assertEquals(.55f, s.startLens.position, .001f)
        }
    }

    @Test fun interruptedPreviewsNeverCommitAndQualitySwitchesDoNotStealThePointer() {
        var quality by mutableStateOf(RenderQuality.HIGH)
        var value by mutableFloatStateOf(.5f)
        val drags = mutableListOf<Boolean>()
        var commits = 0
        var rollbacks = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides quality, LocalHapticsEnabled provides false) {
                    Box(Modifier.width(360.dp)) {
                        CialloCrystalSlider(value, { value = it }, Modifier.testTag("bend"),
                            onDraggingChange = { drags += it }, showThumbCallout = false,
                            onValueChangeCancelled = { value = .5f; rollbacks++ }, onValueChangeFinished = { commits++ })
                    }
                }
            }
        }
        slider.assertHeightIsEqualTo(48.dp)
        for (tier in tiers) for (twoFingers in listOf(false, true)) {
            compose.runOnIdle { quality = tier; drags.clear() }
            slider.performTouchInput { down(center); moveBy(Offset(62f, -16f)) }
            compose.runOnIdle { assertTrue(value > .65f); assertEquals(listOf(true), drags) }
            slider.performTouchInput {
                if (twoFingers) { down(1, center); up(1); up(0) } else cancel()
            }
            compose.runOnIdle {
                assertEquals(.5f, value, 0f)
                assertEquals(0, commits)
                assertEquals(listOf(true, false), drags)
            }
        }
        assertEquals(4, rollbacks)
        compose.runOnIdle { drags.clear() }
        slider.performTouchInput { down(center); moveBy(Offset(55f, 10f)) }
        for (tier in RenderQuality.entries) {
            compose.runOnIdle { quality = tier }
            slider.performTouchInput { moveBy(Offset(1f, -5f)) }
            compose.runOnIdle { assertEquals(listOf(true), drags); assertEquals(0, commits) }
        }
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(4, rollbacks)
            assertEquals(listOf(true, false), drags)
            assertEquals(1, commits)
            assertEquals(.5f + 60f / 308, value, .001f)
        }
    }

    @Test fun detentAndDoubleTapUseTheSameAnchorInBothBendingTiers() {
        var value by mutableFloatStateOf(.25f)
        var quality by mutableStateOf(RenderQuality.HIGH)
        var commits = 0
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides quality, LocalHapticsEnabled provides false) {
                Box(Modifier.width(360.dp)) {
                    CialloCrystalSlider(value, { value = it }, Modifier.testTag("bend"), anchorValue = .5f,
                        onValueChangeFinished = { commits++ }, showThumbCallout = false)
                }
            }
        }
        for (q in tiers) {
            compose.runOnIdle { value = .25f; quality = q; commits = 0 }
            slider.performTouchInput { down(Offset(103f, 24f)); moveBy(Offset(71f, 16f)); up() }
            compose.runOnIdle { assertEquals(.5f, value, 0f); assertEquals(1, commits); value = .25f }
            slider.performTouchInput { doubleClick(Offset(103f, 24f)) }
            compose.runOnIdle { assertEquals(.5f, value, 0f); assertEquals(2, commits) }
        }
    }

    private fun save(name: String, image: Bitmap) {
        val dir = File("build/reports/crystal-slider").apply { mkdirs() }
        File(dir, "$name-${Build.VERSION.SDK_INT}.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun nativeFrame(s: CialloSliderState, rim: Boolean, hardware: Boolean): Bitmap {
        val art = LiquidBendDrawing(s, 308f, ink, false, rim)
        fun render(canvas: android.graphics.Canvas) {
            canvas.drawColor(Color.White.toArgb())
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(360f, 100f)) {
                withTransform({ translate(26f, 50f) }) { art.draw(this) }
            }
        }
        if (!hardware) return Bitmap.createBitmap(360, 100, Bitmap.Config.ARGB_8888).also {
            render(android.graphics.Canvas(it))
        }
        val node = RenderNode("droplet").apply { setPosition(0, 0, 360, 100) }
        try {
            val canvas = node.beginRecording(360, 100)
            try {
                assertTrue(canvas.isHardwareAccelerated)
                render(canvas)
            } finally { node.endRecording() }
            val bitmap = HardwareRenderer::class.java.getDeclaredMethod("createHardwareBitmap",
                RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(null, node, 360, 100) as Bitmap
            return try { requireNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)) }
            finally { bitmap.recycle() }
        } finally { node.discardDisplayList() }
    }

    @Test @Config(sdk = [35])
    fun nativeAgslCompilesAndChangesOnlyTheOuterAnnulus() {
        val rim = LiquidDropletRim(ink)
        val shader = rim.brush()
        assertNotNull("SDK 35 must compile the real AGSL, not silently take the fallback", shader)
        assertSame(shader, rim.brush())
        val state = state()
        val high = nativeFrame(state, rim = false, hardware = true)
        val max = nativeFrame(state, rim = true, hardware = true)
        try {
            save("liquid-high", high)
            save("liquid-max", max)
            var changes = 0
            for (y in 0 until max.height) for (x in 0 until max.width) {
                if (high.getPixel(x, y) == max.getPixel(x, y)) continue
                val r = hypot(x + .5f - 180f, y + .5f - 50f) / 14f
                assertTrue("AGSL leaked into the centre or background: r=$r at $x,$y", r in .72f..1.0f)
                changes++
            }
            assertTrue("a hardware MAX frame must actually render the refracted rim ($changes pixels)", changes >= 40)
        } finally { high.recycle(); max.recycle() }
    }

    @Test @Config(sdk = [28, 35])
    fun softwareMaxMatchesHighExactlyAndKeepsTheUnderlyingRailMagnified() {
        if (Build.VERSION.SDK_INT < 33) assertNull(LiquidDropletRim(ink).brush())
        val s = state()
        val high = nativeFrame(s, rim = false, hardware = false)
        val max = nativeFrame(s, rim = true, hardware = false)
        try {
            assertTrue(high.sameAs(max))
            // 6dp rail -> 9.6dp through glass. Read its upper and lower edges away
            // from the flare, then compare the unmodified track outside the aperture.
            fun darkAt(x: Int, y: Int) = android.graphics.Color.red(high.getPixel(x, y)) < 150
            assertTrue(darkAt(130, 52))
            assertFalse(darkAt(130, 53))
            assertTrue(darkAt(173, 53))
            assertTrue(darkAt(173, 54))
            assertFalse(darkAt(173, 55))
        } finally { high.recycle(); max.recycle() }
        s.begin(0)
        s.drag(.7f, track, 1f, 620f, 120L, -48f)
        repeat(12) { s.advance(1f / 120) }
        val bent = nativeFrame(s, rim = true, hardware = false)
        val reference = nativeFrame(s, rim = false, hardware = false)
        try {
            assertTrue(bent.sameAs(reference))
            save("liquid-moving", bent)
        } finally { bent.recycle(); reference.recycle() }
    }

    @Test @Config(sdk = [28, 35])
    fun realComposeRowStays48dpWhileOnlyUpperTiersPaintAboveItsBounds() {
        var quality by mutableStateOf(RenderQuality.HIGH)
        var reduced by mutableStateOf(false)
        var value by mutableFloatStateOf(.5f)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalContentColor provides Color.Black, LocalReduceMotion provides reduced,
                    LocalHapticsEnabled provides false, LocalRenderQuality provides quality) {
                    Box(Modifier.width(360.dp).background(Color.White).padding(vertical = 34.dp)) {
                        CialloCrystalSlider(value, { value = it }, Modifier.testTag("bend"),
                            tint = ink, showThumbCallout = false)
                    }
                }
            }
        }
        slider.assertHeightIsEqualTo(48.dp)
        slider.performTouchInput { down(center); moveBy(Offset(60f, 0f)); moveBy(Offset(0f, -80f)) }
        for (tier in RenderQuality.entries.reversed()) for (reduce in listOf(false, true)) {
            compose.runOnIdle { quality = tier; reduced = reduce }
            val rect = slider.fetchSemanticsNode().boundsInWindow
            assertEquals(48f, rect.height, .01f)
            compose.runOnIdle {
                val decor = compose.activity.window.decorView
                val image = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                try {
                    decor.draw(android.graphics.Canvas(image))
                    val frame = Bitmap.createBitmap(image, rect.left.roundToInt(), rect.top.roundToInt() - 26, 360, 100)
                    try {
                        save("live-$tier-$reduce", frame)
                        val darkAbove = (5..24).sumOf { y ->
                            (220..260).count { x -> android.graphics.Color.red(frame.getPixel(x, y)) < 215 }
                        }
                        if (tier in tiers && !reduce) assertTrue("$tier body was clipped ($darkAbove)", darkAbove > 10)
                        else assertEquals("unexpected bend in $tier reduce=$reduce", 0, darkAbove)
                        assertEquals(.5f + 60f / 308, value, .001f)
                    } finally { if (frame !== image) frame.recycle() }
                } finally { image.recycle() }
            }
        }
        slider.performTouchInput { up() }
    }
}
