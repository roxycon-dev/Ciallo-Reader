package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.i18n.yearMonthLabel
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class CalendarGeometryTest {
    @Test fun dragThresholdIsDensityAwareBoundedAndReversesInRtl() {
        assertEquals(0, calendarSwipe(71f, 300, 2f, false))
        assertEquals(-1, calendarSwipe(72f, 300, 2f, false))
        assertEquals(1, calendarSwipe(-144f, 2000, 2f, false))
        assertEquals(-1, calendarSwipe(-144f, 2000, 2f, true))
        assertEquals(0, calendarSwipe(Float.NaN, 300, 2f, false))
        assertEquals(0, calendarSwipe(500f, 0, 2f, false))
    }

    @Test fun zoomUsesVisibleMonthMidpointNotTheCenterOfTheWholeRow() {
        assertEquals(40f / 320f, calendarDrillOrigin(-40, 80, 300, 20, false), .00001f)
        assertEquals(300f / 320f, calendarDrillOrigin(260, 80, 300, 20, false), .00001f)
        assertEquals(20f / 320f, calendarDrillOrigin(260, 80, 300, 20, true), .00001f)
        assertEquals(.5f, calendarDrillOrigin(10, 0, 300, 20, true), 0f)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h840dp-320dpi")
class ReadingCalendarMotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val picked = mutableListOf<String>()
    private fun open(reduced: Boolean) {
        val today = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2024, Calendar.FEBRUARY, 29)
        }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReadingDay provides today,
                    LocalRenderQuality provides if (reduced) RenderQuality.MINIMAL else RenderQuality.MID,
                    LocalReduceMotion provides reduced,
                ) {
                    ReadingCalendarCard(mapOf("2024-02-29" to 77L), { picked.add(it) })
                }
            }
        }
    }

    private fun checkMonth(year: Int, month: Int) {
        compose.onNodeWithText(yearMonthLabel(year.toString(), month)).assertIsDisplayed()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun pagerAndHeatmapDrillRetainDayActionsAcrossLeapDayAndYearBoundary() {
        open(false)
        val pager = compose.onNodeWithTag("reading_month_grid")
        pager.performTouchInput { swipeLeft() }
        checkMonth(2024, 3)
        pager.performTouchInput { swipeRight() }
        checkMonth(2024, 2)
        compose.onNodeWithContentDescription("2024-02-29").performClick()
        compose.onNodeWithText("年").performClick()
        compose.onNodeWithTag("reading_year_heatmap").performScrollToIndex(0)
        compose.onNodeWithContentDescription("2024-01-01", substring = true).performClick()
        compose.onNodeWithTag("year_month_1").assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp).performTouchInput { click() }
        checkMonth(2024, 1)
        pager.performTouchInput { swipeRight() }
        checkMonth(2023, 12)
        compose.onNodeWithContentDescription("2023-12-31").performClick()
        compose.onNodeWithText("回到今天").performClick()
        checkMonth(2024, 2)
        compose.runOnIdle {
            assertEquals(listOf("2024-02-29", "2024-01-01", "2023-12-31"), picked)
        }
    }

    @Test @Config(sdk = [24])
    fun reducedFallbackCommitsOnlyCompletedDragAndCanDrillByLabel() {
        open(true)
        val month = compose.onNodeWithTag("reading_month_grid")
        month.performTouchInput {
            down(center)
            moveBy(Offset(-width * .45f, 0f))
            cancel()
        }
        checkMonth(2024, 2)
        month.performTouchInput { swipeLeft() }
        checkMonth(2024, 3)
        compose.onNodeWithText("年").performClick()
        compose.onNodeWithTag("reading_year_heatmap").performScrollToIndex(11)
        compose.onNodeWithTag("year_month_12").performClick()
        checkMonth(2024, 12)
        month.performTouchInput { swipeLeft() }
        checkMonth(2025, 1)
        compose.runOnIdle { assertTrue(picked.isEmpty()) }
    }
}
