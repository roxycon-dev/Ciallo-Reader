package com.example.god

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class VinylPoseTest {
    @Test fun noHalfPageJumpAndNoExposedRecordAwayFromCenter() {
        val atCenter = VinylPose.at(2, 0f, 2, false)
        assertEquals(.35f, atCenter.exposure, 0f)
        var previous = atCenter
        for (step in 1..256) {
            val offset = step / 256f
            val frame = if (offset < .5f) VinylPose.at(2, offset, 2, false)
                else VinylPose.at(3, offset - 1f, 2, false)
            val mirror = VinylPose.at(2, -offset, 2, false)
            assertEquals(mirror.scale, frame.scale, 0f)
            assertEquals(-mirror.rotation, frame.rotation, 0f)
            assertEquals(-mirror.yaw, frame.yaw, 0f)
            assertEquals(.35f / 256f, previous.exposure - frame.exposure, 1e-6f)
            assertEquals(-108f / 256f, frame.rotation - previous.rotation, 1e-6f)
            assertEquals(atCenter, VinylPose.at(2, offset, 2, true))
            previous = frame
        }
        assertEquals(0f, previous.exposure, 0f)
        assertEquals(atCenter, VinylPose.at(1, Float.NaN, 3, false))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h900dp-320dpi")
class GodVinylMotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun swipingOnCoverNavigatesInsteadOfTiltingAndStyleChangesStayInPlace() {
        val books = List(3) {
            GodMomentEntity(id = it + 1L, bookId = "fixture-$it", chapterId = "0",
                bookTitle = "作品$it", title = "藏品$it", titleIsCustom = true, rating = 5f - it)
        }
        var moments by mutableStateOf(books)
        var style by mutableStateOf(GodRankingStyle.PODIUM)
        var opened = 0L
        var reduce by mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID,
                    LocalReduceMotion provides reduce) {
                    key(moments) {
                        GodRankingScreen(moments, style, false, {}, { opened = it.id }, {}, {},
                            onStyleChange = { style = it })
                    }
                }
            }
        }
        compose.onNodeWithTag("god_style_vinyl").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("god_style_vinyl").assertIsSelected()
        val viewer = compose.onNodeWithTag("god_vinyl_pager").fetchSemanticsNode().boundsInRoot
        val adjacent = compose.onNodeWithTag("god_vinyl_sleeve_1").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Side sleeve must be visible at rest", adjacent.width >= viewer.width * .04f)
        compose.onNodeWithTag("god_vinyl_sleeve_0").performScrollTo().performTouchInput {
            swipeLeft(durationMillis = 450)
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("藏品1").assertExists()
        compose.runOnIdle { assertEquals(0L, opened) }
        compose.onNodeWithTag("god_vinyl_sleeve_1").performClick()
        compose.runOnIdle {
            assertEquals(2L, opened)
            reduce = true
            moments = books.take(1)
        }
        compose.onNodeWithText("藏品1").assertDoesNotExist()
        compose.onNodeWithTag("god_style_polaroid").performScrollTo().performClick()
        compose.onNodeWithTag("god_style_polaroid").assertIsSelected()
        compose.onNodeWithTag("god_vinyl_pager").assertDoesNotExist()
        compose.onNodeWithTag("god_style_podium").performClick()
        compose.onNodeWithTag("god_style_podium").assertIsSelected()
        compose.runOnIdle { assertEquals(2L, opened) }
    }
}
