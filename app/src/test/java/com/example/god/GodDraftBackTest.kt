package com.example.god

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h891dp-420dpi")
class GodDraftBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun systemBackAsksBeforeDiscardAndContinueKeepsTheDraft() {
        val vm = GodMomentViewModel(ApplicationProvider.getApplicationContext<Application>())
        var dismissed = 0
        compose.setContent {
            CompositionLocalProvider(
                LocalReduceMotion provides true, LocalRenderQuality provides RenderQuality.MINIMAL
            ) {
                GodMomentSheet(
                    request = GodMomentRequest(bookId = "local", chapterId = "one", bookTitle = "Fixture"),
                    existing = null, viewModel = vm, onDismiss = { dismissed++ },
                    onSaved = { fail("Back must never save the draft") }
                )
            }
        }
        compose.onAllNodes(hasSetTextAction()).onFirst().performScrollTo().performTextInput("draft-123")
        compose.waitForIdle()
        val dialog = compose.runOnIdle { ShadowDialog.getLatestDialog() as ComponentDialog }
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("放弃这次编辑？").assertIsDisplayed()
        compose.onNodeWithText("继续编辑").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText("draft-123")).assertExists()
        // Both the editable title and the action bar preview still show the draft.
        compose.onAllNodesWithText("draft-123").assertCountEquals(2)
        compose.runOnIdle {
            assertEquals(0, dismissed)
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        compose.onNodeWithText("放弃").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, dismissed) }
    }
}
