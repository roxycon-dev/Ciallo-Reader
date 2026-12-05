package com.example.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.BackupManager
import com.example.data.PreferencesManager
import org.junit.Assert.assertEquals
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
    fun lastCardLeavesOnlyDockClearanceAndOneContentGap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesManager(context)
        compose.setContent {
            MaterialTheme {
                SettingsTabScreen(prefs, BackupManager(context, prefs), emptyList(), {},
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
