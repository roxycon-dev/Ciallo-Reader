package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.ReadingRecord
import com.example.ui.components.dateStrOf
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h720dp-320dpi")
class StatisticsPlateEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun annualReportOpensAnonymousPreviewAndNumberingIsContiguous() {
        val today = dateStrOf(Calendar.getInstance())
        val total = MutableStateFlow(3782L)
        val records = listOf(ReadingRecord(1, null, "不要导出此标题", today, total.value))
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    StatisticsScreen(
                        books = emptyList(), totalReadTimeSecondsFlow = total, readingRecords = records,
                        plateCategories = emptyList(), plateIncognito = false,
                    )
                }
            }
        }
        compose.onNodeWithText("01 / READING OVERVIEW").assertIsDisplayed()
        compose.onAllNodesWithText("年").onFirst().performClick()
        compose.onNodeWithContentDescription("分享今年阅读报告").performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("plate_artwork").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("plate_artwork")
            .assert(hasContentDescription(today.take(4) + ".01.01", substring = true))
            .assert(hasContentDescription("1小时3分钟", substring = true))
            .assert(!hasContentDescription("不要导出此标题", substring = true))
        compose.onNodeWithTag("plate_choices").assertDoesNotExist()
        compose.onNodeWithTag("plate_close").performClick()
        compose.onNodeWithTag("plate_preview").assertDoesNotExist()
        val grid = compose.onAllNodes(hasScrollToIndexAction()).onFirst()
        grid.performScrollToIndex(1)
        compose.onNodeWithText("02 / READING PATTERNS").assertIsDisplayed()
        grid.performScrollToIndex(5)
        compose.onNodeWithText("03 / READING LOG").assertIsDisplayed()
    }
}
