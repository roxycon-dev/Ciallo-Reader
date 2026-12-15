package com.example.ui.comic

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ComicLoadingFeedbackTimingDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun retryAndSlowLabelUseOriginalThresholdsAndResetOnPageChange() {
        val page = mutableStateOf("first")
        val retries = AtomicInteger()
        compose.setContent {
            MaterialTheme {
                ComicLoadingFeedback(ComicPageRef.Local(page.value, "/unused")) { retries.incrementAndGet() }
            }
        }
        val loading = tr("\u6b63\u5728\u52a0\u8f7d\u9875\u9762\u2026")
        val slow = tr("\u8fde\u63a5\u8f83\u6162\uff0c\u6b63\u5728\u52a0\u8f7d\u2026")
        val retry = tr("\u91cd\u65b0\u52a0\u8f7d")
        compose.onNodeWithText(loading).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(4500)
        compose.onNodeWithText(loading).assertIsDisplayed()
        compose.onNodeWithText(retry).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText(slow).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithText(retry).assertDoesNotExist()
        compose.runOnIdle { page.value = "second" }
        compose.mainClock.advanceTimeByFrame()
        // The first page would reach retry here if the old effect survived.
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText(loading).assertIsDisplayed()
        compose.onNodeWithText(retry).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(7500)
        compose.onNodeWithText(slow).assertIsDisplayed()
        compose.onNodeWithText(retry).assertIsDisplayed().performClick()
        assertEquals(1, retries.get())
    }
}
