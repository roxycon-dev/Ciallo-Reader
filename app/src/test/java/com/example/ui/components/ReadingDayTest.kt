package com.example.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.i18n.yearMonthLabel
import com.example.ui.feedback.LocalReduceMotion
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-420dpi")
class ReadingDayTest {
    @get:Rule val compose = createComposeRule()

    private fun day(year: Int, month: Int, day: Int, zone: String = "UTC"): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }

    @Test fun refreshAtCivilMidnightIncludesBothDstTransitions() {
        val ny = "America/New_York"
        assertEquals(23 * 3600000L, millisecondsUntilTomorrow(day(2024, 3, 10, ny)))
        assertEquals(25 * 3600000L, millisecondsUntilTomorrow(day(2024, 11, 3, ny)))
        val sunday = day(2023, 12, 31)
        val monday = day(2024, 1, 1)
        assertEquals("2023-12-25", dateStrOf(weekDatesOf(sunday).first()))
        assertEquals("2024-01-01", dateStrOf(weekDatesOf(monday).first()))
        assertTrue(changedReadingDate(sunday, monday))
        assertFalse(changedReadingDate(monday, monday.clone() as Calendar))
    }

    @Test fun keysUseTheReadersTimezoneRatherThanTheHostTimezone() {
        val tokyo = day(2024, 1, 1, "Asia/Tokyo")
        val la = (tokyo.clone() as Calendar).apply {
            timeInMillis = tokyo.timeInMillis
            timeZone = TimeZone.getTimeZone("America/Los_Angeles")
        }
        assertEquals("2024-01-01", dateStrOf(tokyo))
        assertEquals("2023-12-31", dateStrOf(la))
        assertTrue(changedReadingDate(tokyo, day(2024, 1, 1, "Asia/Shanghai")))
        val data = mapOf("2023-12-31" to 5L, "2024-01-01" to 12L)
        assertEquals(listOf("2023-12" to 5L, "2024-01" to 12L), monthlySeries(data, 2, tokyo))
        assertEquals(listOf("2023-12" to 5L), monthlySeries(data, 1, la))
    }

    @Test fun followTodayButKeepBrowsingHistoryAcrossRollovers() {
        val now = mutableStateOf(day(2023, 12, 31))
        var picked = ""
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true,
                    LocalReadingDay provides now.value
                ) {
                    ReadingCalendarCard(mapOf("2024-01-01" to 77L), { picked = it })
                }
            }
        }
        compose.onNodeWithText(yearMonthLabel("2023", 12)).assertIsDisplayed()
        compose.runOnIdle { now.value = day(2024, 1, 1) }
        compose.waitForIdle()
        compose.onNodeWithText(yearMonthLabel("2024", 1)).assertIsDisplayed()
        compose.onNodeWithContentDescription("2024-01-01").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals("2024-01-01", picked) }
        compose.onNodeWithContentDescription("上个月/年").performClick()
        compose.waitForIdle()
        compose.runOnIdle { now.value = day(2024, 2, 1) }
        compose.onNodeWithText(yearMonthLabel("2023", 12)).assertIsDisplayed()
        compose.onNodeWithText("回到今天").performClick()
        compose.onNodeWithText(yearMonthLabel("2024", 2)).assertIsDisplayed()
        compose.onNodeWithText("年").performClick()
        compose.waitForIdle()
        val count = compose.onAllNodesWithTag("year_heat_cell", useUnmergedTree = true)
            .fetchSemanticsNodes().size
        println("READING_DAY initial_year_cells=$count / 366")
        assertTrue("Expected only the visible weeks, got $count days", count in 7 until 366)
    }
}
