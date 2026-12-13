package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.BasePrimaryColors
import com.example.ui.theme.darkPrimaryColors
import com.example.ui.theme.themeTextContrast
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class CalendarAndGlassBudgetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun calendarHeatLevelsKeepReadableNumbersOnDayAndNightPaper() {
        for (paper in listOf(Color.White, Color(0xfffaf8f0), Color(0xff15171a), Color.Black)) {
            for (heat in BasePrimaryColors + darkPrimaryColors) {
                for (seconds in listOf(1L, 599L, 600L, 1799L, 1800L, 3599L, 3600L)) {
                    val fill = heat.copy(alpha = heatAlpha(seconds)).compositeOver(paper)
                    val ink = calendarHeatInk(heat, paper, seconds)
                    assertTrue(themeTextContrast(ink, fill) >= 4.5f)
                }
            }
        }
    }

    @Test fun oneGlassClockStopsWhenReducedMinimalOrRemoved() {
        val reduced = mutableStateOf(false)
        val quality = mutableStateOf(RenderQuality.MAX)
        val shown = mutableStateOf(true)
        lateinit var clock: GlassClock
        compose.mainClock.autoAdvance = false
        compose.setContent {
            clock = rememberGlassClock()
            CompositionLocalProvider(
                LocalReduceMotion provides reduced.value,
                LocalRenderQuality provides quality.value,
                LocalGlassClock provides clock
            ) {
                if (shown.value) Box(Modifier.size(100.dp)
                    .chromaFlowEdge(Color.Blue, Color.Green)
                    .shimmerPearl(Color.Blue))
            }
        }
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle { assertEquals(2, clock.users); assertTrue(clock.elapsed.floatValue > 0f) }
        fun checkStopped() {
            compose.mainClock.advanceTimeBy(96)
            val stopped = compose.runOnIdle { assertEquals(0, clock.users); clock.elapsed.floatValue }
            compose.mainClock.advanceTimeBy(320)
            compose.runOnIdle { assertEquals(stopped, clock.elapsed.floatValue, 0f) }
        }
        compose.runOnIdle { reduced.value = true }
        checkStopped()
        compose.runOnIdle { reduced.value = false; quality.value = RenderQuality.MINIMAL }
        checkStopped()
        val pausedAt = compose.runOnIdle {
            quality.value = RenderQuality.MAX
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            clock.elapsed.floatValue
        }
        compose.mainClock.advanceTimeBy(128)
        compose.runOnIdle {
            assertEquals(2, clock.users)
            assertTrue(clock.elapsed.floatValue > pausedAt)
            shown.value = false
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        checkStopped()
    }
}
