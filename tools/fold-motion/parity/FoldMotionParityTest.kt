package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.swapnil.squishyswitch.presentation.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w800dp-h1200dp-mdpi")
@org.junit.FixMethodOrder(org.junit.runners.MethodSorters.NAME_ASCENDING)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class FoldMotionParityTest {
    @get:Rule val compose = createComposeRule()
    private val out get() = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "gradlew.bat").exists() }.resolve("artifacts/fold-motion/parity").apply { mkdirs() }

    private fun compare(a: Bitmap, b: Bitmap, label: String) {
        assertEquals(label, a.width, b.width); assertEquals(label, a.height, b.height)
        val x = IntArray(a.width * a.height); val y = IntArray(x.size)
        a.getPixels(x, 0, a.width, 0, 0, a.width, a.height)
        b.getPixels(y, 0, b.width, 0, 0, b.width, b.height)
        val changed = x.indices.count { x[it] != y[it] }
        if (changed != 0) {
            File(out, "$label-old.png").outputStream().use { a.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(out, "$label-new.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals("$label changed pixels", 0, changed)
    }

    @Test fun paperSpringKeepsExactTrajectoriesAcrossReversalsAndFrameRates() {
        val random = kotlin.random.Random(42)
        val old = BaselinePaperSpring(); val next = PaperSpring()
        repeat(10000) { frame ->
            val opening = frame % 71 < 37
            val lightweight = frame % 127 < 40
            val target = if (opening) .7f else 0f
            val dt = random.nextFloat() * .05f
            assertEquals(old.advance(target, opening, dt, lightweight), next.advance(target, opening, dt, lightweight))
            assertEquals(old.position, next.position, 0f)
            assertEquals(old.velocity, next.velocity, 0f)
        }
    }

    // The new ruler has different artwork and no View.draw/advancePhysics loop. Don't
    // compare dissimilar CPU samples or publish self-comparison pixels as an improvement.
    @Test fun sliderAgreesWithTheFrozenTouchAndCommitContract() {
        data class Probe(val ranged: Boolean, val reversed: Boolean, val fraction: Float)
        val probes = buildList {
            for (range in listOf(false, true)) for (reverse in listOf(false, true)) {
                for (fraction in listOf(.05f, .375f, .625f, .95f)) add(Probe(range, reverse, fraction))
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        var index by mutableIntStateOf(0)
        var value = .25f
        var end = .75f
        var commits = 0
        compose.setContent {
            MaterialTheme {
                key(index) {
                    val probe = probes[index]
                    CialloCrystalSlider(
                        .25f, { value = it }, Modifier.width(411.dp).testTag("crystal"),
                        steps = 7, reverse = probe.reversed, minGap = .125f,
                        rangeEnd = if (probe.ranged) .75f else null,
                        onRangeChange = { a, b -> value = a; end = b }, onValueChangeFinished = { commits++ },
                    )
                }
            }
        }
        for ((n, probe) in probes.withIndex()) {
            compose.runOnIdle { index = n; value = .25f; end = .75f; commits = 0 }
            val physical = if (probe.reversed) 1f - probe.fraction else probe.fraction
            val px = 26f + (411 - 52) * physical
            var expected = .25f
            var expectedEnd = .75f
            var expectedCommits = 0
            val old = BaselineLiquidSliderView(context)
            try {
                old.configure(0f..1f, 7, true, probe.reversed, .125f, 0xff417c67.toInt(), false, false, false)
                old.layout(0, 0, 411, 110)
                old.setValues(.25f, if (probe.ranged) .75f else null)
                old.change = { a, b -> expected = a; if (probe.ranged) expectedEnd = b }
                old.finished = { expectedCommits++ }
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(1000L, 1000L + 32L * action, action, px, 68f, 0)
                    try { old.onTouchEvent(event) } finally { event.recycle() }
                }
            } finally {
                old.stop()
            }
            compose.onNodeWithTag("crystal").performTouchInput { click(center.copy(x = px)) }
            compose.runOnIdle {
                assertEquals("$probe baseline must move", 1, expectedCommits)
                assertEquals("$probe commit", expectedCommits, commits)
                assertEquals("$probe start", expected, value, .001f)
                assertEquals("$probe end", expectedEnd, end, .001f)
            }
        }
        File(out, "slider-behavior.txt").writeText("${probes.size} matched value and commit transactions")
    }

    @Test fun sliderShowsTheSameRestingArtworkAtEveryQualityTier() {
        var quality by mutableStateOf(RenderQuality.HIGH)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides quality) {
                    Column(Modifier.width(320.dp).background(Color.White).testTag("panel")) {
                        for (variant in CrystalSliderVariant.entries) {
                            CialloCrystalSlider(
                                .25f, {}, steps = 7, variant = variant,
                                rangeEnd = if (variant == CrystalSliderVariant.Range) .75f else null,
                                onRangeChange = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }
        var reference: Bitmap? = null
        try {
            for (tier in RenderQuality.entries) {
                compose.runOnIdle { quality = tier }
                compose.waitForIdle()
                val file = File(out, "crystal-tier-$tier.png")
                compose.onNodeWithTag("panel").captureRoboImage(
                    file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
                )
                val shot = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
                val initial = reference
                if (initial == null) {
                    assertNotEquals("Empty slider image", shot.getPixel(0, 0), shot.getPixel(100, 24))
                    reference = shot
                } else try {
                    compare(initial, shot, "crystal-tier-$tier")
                } finally {
                    shot.recycle()
                }
            }
        } finally {
            reference?.recycle()
        }
    }

    @Test fun switchColorSquishAndReversalsMatchFrozenFrames() {
        var checked by mutableStateOf(false)
        var baseline by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent { MaterialTheme {
            Box(Modifier.size(100.dp, 80.dp).background(Color.White).testTag("surface")) {
                key(baseline) {
                    if (baseline) BaselineSquishyToggleSwitch(Color(0xff417c67), checked, { checked = it })
                    else SquishyToggleSwitch(Color(0xff417c67), checked, { checked = it })
                }
            }
        } }
        val original = mutableListOf<Bitmap>()
        for (useBaseline in listOf(true, false)) {
            compose.runOnIdle { checked = false; baseline = useBaseline }
            compose.mainClock.advanceTimeBy(1000); compose.waitForIdle()
            var frame = 0
            repeat(3) {
                compose.runOnIdle { checked = !checked }
                for (dt in listOf(16L, 32L, 64L, 80L, 160L)) {
                    compose.mainClock.advanceTimeBy(dt); compose.waitForIdle()
                    val file = File(out, "switch-$useBaseline-$frame.png")
                    compose.onNodeWithTag("surface").captureRoboImage(file.absolutePath,
                        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
                    val shot = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
                    if (useBaseline) original.add(shot) else {
                        compare(original[frame], shot, "switch-$frame"); shot.recycle()
                    }
                    frame++
                }
            }
        }
        original.forEach { it.recycle() }
    }

    @Test fun aButtonBaselineFrames() = buttonFrames(true)
    @Test fun bButtonOptimizedFrames() = buttonFrames(false)

    private fun buttonFrames(baseline: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH) {
                Column {
                    AppButtonVariant.entries.forEach { variant ->
                        Box(Modifier.size(280.dp, 100.dp).background(Color.White).testTag("surface-${variant.name}")) {
                            if (baseline) BaselineAppActionButton("同一按钮 ${variant.name}", {}, variant = variant)
                            else AppActionButton("同一按钮 ${variant.name}", {}, variant = variant)
                        }
                    }
                }
            }
        } }
        compose.mainClock.advanceTimeBy(1000); compose.waitForIdle()
        for (variant in AppButtonVariant.entries) {
            compose.onNodeWithText("同一按钮 ${variant.name}").performTouchInput { down(center) }
            for ((index, dt) in listOf(16L, 48L, 100L, 300L, 16L, 48L, 100L, 300L).withIndex()) {
                if (index == 4) compose.onNodeWithText("同一按钮 ${variant.name}").performTouchInput { up() }
                compose.mainClock.advanceTimeBy(dt); compose.waitForIdle()
                val file = File(out, "button-$baseline-${variant.name}-$index.png")
                compose.onNodeWithTag("surface-${variant.name}").captureRoboImage(file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
                val shot = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
                if (!baseline) {
                    val original = requireNotNull(android.graphics.BitmapFactory.decodeFile(File(out, "button-true-${variant.name}-$index.png").absolutePath))
                    compare(original, shot, "button-${variant.name}-$index"); original.recycle()
                }
                shot.recycle()
            }
            compose.mainClock.advanceTimeBy(1000); compose.waitForIdle()
        }
    }
}
