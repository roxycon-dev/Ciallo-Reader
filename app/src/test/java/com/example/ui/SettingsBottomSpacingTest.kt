package com.example.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.BackupManager
import com.example.data.PreferencesManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h873dp")
class SettingsBottomSpacingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "zh-rCN-w840dp-h960dp-320dpi")
    fun tabletReadingCardsUseTwoColumnsAndKeepFullWidthPageTurnWithoutChangingGridKeys() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesManager(context)
        compose.setContent {
            MaterialTheme {
                SettingsTabScreen(prefs, emptyList(), extraBottomPadding = 112.dp)
            }
        }
        val grid = compose.onNodeWithTag("settings_content")
        grid.performScrollToKey("settings-屏幕方向")
        val bounds = grid.getUnclippedBoundsInRoot()
        val direction = compose.onNodeWithTag("settings_rotation_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val quality = compose.onNodeWithText("渲染画质").assertIsDisplayed().getUnclippedBoundsInRoot()
        val width = (bounds.right - bounds.left).value
        val outerPadding = 16f
        val gutter = 16f
        val columnWidth = (width - 2 * outerPadding - gutter) / 2f
        assertEquals("Rotation starts at the first column", outerPadding, (direction.left - bounds.left).value, 1f)
        assertEquals("Equal-width columns with a 16dp gutter", columnWidth, (direction.right - direction.left).value, 1f)
        val secondColumnLeft = direction.right.value + gutter
        assertTrue("Quality stays in the second column", quality.left.value >= secondColumnLeft)
        assertTrue("Quality stays within the grid padding", quality.right.value <= bounds.right.value - outerPadding)
        assertTrue("Rotation and rendering quality are accessible in the same row",
            quality.top >= direction.top && quality.bottom <= direction.bottom)

        grid.performScrollToKey("settings-翻页效果")
        val pageTurn = compose.onNodeWithTag("settings_page_turn_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals("Page turn gallery still spans both columns", width - 2 * outerPadding,
            (pageTurn.right - pageTurn.left).value, 1f)
    }

    @Test
    fun lastCardLeavesOnlyDockClearanceAndOneContentGap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesManager(context)
        compose.setContent {
            MaterialTheme {
                SettingsTabScreen(prefs, emptyList(),
                    extraBottomPadding = 112.dp)
            }
        }
        val grid = compose.onNodeWithTag("settings_content")
        grid.performScrollToKey("language_card")
        compose.waitForIdle()
        val card = compose.onNodeWithTag("settings_language_card")
        val reserved = grid.getUnclippedBoundsInRoot().bottom - card.getUnclippedBoundsInRoot().bottom
        assertEquals(124f, reserved.value, 2f)
    }
}
