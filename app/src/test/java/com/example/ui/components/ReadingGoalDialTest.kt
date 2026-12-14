package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.ReadingRecord
import com.example.ui.StatisticsScreen
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class GoalDetentTest {
    @Test fun allThirtyTwoDetentsReverseAndClampAcrossSeams() {
        val drag = PolarGoalDrag(120f, 15)
        val arc = (0..31).map { (120f + 300f * it / 31f + 180f) % 360f - 180f }
        arc.forEachIndexed { i, angle -> assertEquals(15 * (i + 1), drag.move(angle)) }
        assertEquals(480, drag.move(95f))
        assertEquals(480, drag.move(130f))
        val reverse = PolarGoalDrag(60f, 480)
        for (i in 31 downTo 0) assertEquals(15 * (i + 1), reverse.move(arc[i]))
        assertEquals(15, reverse.move(50f))
        assertEquals(15, reverse.move(Float.NaN))
        assertEquals(480, snapGoal(Float.MAX_VALUE))
        assertEquals(15, snapGoal(-80f))
        assertEquals(120, snapGoal(119.9f))
        val jitter = PolarGoalDrag(120f, 15)
        repeat(10) {
            assertEquals(15, jitter.move(124.92f))
            assertEquals(15, jitter.move(124.80f))
        }
        assertEquals(30, jitter.move(126f))
        assertEquals(30, jitter.move(124.8f))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h800dp-320dpi")
class ReadingGoalDialTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun realStatisticsDialCommitsOnceOnLiftAndCancelsWithoutWritingPrefs() {
        val events = mutableListOf<Int>()
        val today = dateStrOf(Calendar.getInstance())
        val records = listOf(ReadingRecord(1, null, "测试", today, 2100L))
        val total = MutableStateFlow(2100L)
        var minutes by mutableIntStateOf(15)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    StatisticsScreen(books = emptyList(), totalReadTimeSecondsFlow = total,
                        readingRecords = records, dailyGoalMinutes = minutes,
                        onGoalChange = { events.add(it); minutes = it })
                }
            }
        }
        val dial = compose.onNodeWithTag("daily_goal_dial").performScrollTo()
        fun arc(cancelled: Boolean) {
            dial.performTouchInput {
                fun at(degrees: Int): Offset {
                    val rad = Math.toRadians(degrees.toDouble())
                    val r = width * .385f
                    return center + Offset(cos(rad).toFloat() * r, sin(rad).toFloat() * r)
                }
                down(at(120))
                for (i in 130..270 step 10) moveTo(at(i), delayMillis = 20)
                if (cancelled) cancel() else up()
            }
        }
        arc(true)
        compose.runOnIdle { assertTrue(events.isEmpty()) }
        arc(false)
        compose.runOnIdle {
            assertEquals(1, events.size)
            assertTrue(minutes == 240 || minutes == 255)
        }
        dial.performSemanticsAction(SemanticsActions.SetProgress) {
            assertFalse(it(Float.NaN))
            assertTrue(it(999f))
        }
        compose.onNodeWithContentDescription("增加目标15分钟").assertIsNotEnabled()
        compose.onNodeWithContentDescription("减少目标15分钟").performScrollTo().assertIsEnabled()
            .assertHasClickAction().assertWidthIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf(480, 465), events.takeLast(2)) }
    }

    @Test
    @Config(sdk = [24], qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
    fun lowApiLargeTypeAndReducedMotionRetainStepperAndAdjustableRing() {
        var minutes by mutableIntStateOf(60)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true,
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    ReadingGoalControl(minutes, 3600L) { minutes = it }
                }
            }
        }
        compose.onNodeWithTag("daily_goal_dial").assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(91f)) }
        compose.onNodeWithContentDescription("减少目标15分钟").assertIsDisplayed()
            .assertIsEnabled().assertHasClickAction().assertWidthIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("增加目标15分钟").assertIsDisplayed()
        compose.runOnIdle { assertEquals(75, minutes) }
        compose.onNodeWithContentDescription("增加目标15分钟")
            .performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        compose.runOnIdle { assertEquals(90, minutes) }
    }
}
