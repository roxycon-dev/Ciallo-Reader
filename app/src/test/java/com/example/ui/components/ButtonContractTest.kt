package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuIconButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "zh-rCN-w360dp-h640dp-160dpi")
class ButtonContractTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test fun loadingPreservesNameAndBecomesNonActionableAcrossQualityChanges() {
        val quality = mutableStateOf(RenderQuality.HIGH)
        val busy = mutableStateOf(true)
        var count = 0
        compose.setContent {
            CompositionLocalProvider(
                LocalRenderQuality provides quality.value, LocalReduceMotion provides true
            ) {
                MaterialTheme {
                    AppActionButton("保存", { count++ }, Modifier.testTag("action"),
                        buttonSize = AppButtonSize.Small, loading = busy.value)
                }
            }
        }
        for (option in listOf(RenderQuality.HIGH, RenderQuality.MINIMAL)) {
            compose.runOnIdle { quality.value = option }
            compose.onNodeWithTag("action")
                .assert(button).assertIsNotEnabled().assertContentDescriptionEquals("保存")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "处理中…"))
                .assertHeightIsAtLeast(48.dp).performTouchInput { click() }
            compose.runOnIdle { assertEquals(0, count) }
        }
        compose.runOnIdle { busy.value = false }
        compose.onNodeWithTag("action").assertIsEnabled().assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(1, count) }
    }

    @Test fun namedIconsHaveOneActionAndSelectedState() {
        var count = 0
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                MaterialTheme {
                    Column {
                        AppIconButton(Icons.Default.Add, "收藏", { count++ }, active = true)
                        WenkuIconButton(Icons.Default.Add, "添加", { count++ })
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("收藏").assertIsSelected()
        for (label in listOf("收藏", "添加")) {
            compose.onAllNodesWithContentDescription(label).assertCountEquals(1)
            compose.onNodeWithContentDescription(label).assert(button)
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .assertHasClickAction().performClick()
        }
        compose.runOnIdle { assertEquals(2, count) }
    }

    @OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun enterCenterSpaceAndFocusMoveActivateOnlyOnce() {
        val actions = mutableListOf<String>()
        lateinit var input: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            CompositionLocalProvider(LocalReduceMotion provides true) {
                MaterialTheme {
                    Column {
                        AppActionButton("保存", { actions += "保存" }, Modifier.testTag("first"))
                        AppButton({ actions += "继续" }, Modifier.testTag("second")) { Text("继续") }
                    }
                }
            }
        }
        val first = compose.onNodeWithTag("first").assert(button)
        compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
        first.performSemanticsAction(SemanticsActions.RequestFocus)
        first.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(listOf("保存"), actions) }
        first.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf("保存", "保存"), actions) }
        first.performKeyInput { pressKey(Key.Spacebar) }
        compose.runOnIdle { assertEquals(listOf("保存", "保存", "保存"), actions) }
        first.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("second").assert(button).assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
        compose.runOnIdle { assertEquals(listOf("保存", "保存", "保存", "继续"), actions) }
    }
}
