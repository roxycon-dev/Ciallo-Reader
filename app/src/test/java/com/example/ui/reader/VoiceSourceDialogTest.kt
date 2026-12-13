package com.example.ui.reader

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.SpeechSource
import com.example.ui.feedback.LocalReduceMotion
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "zh-rCN-w400dp-h800dp-160dpi")
class VoiceSourceDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val fallback = VoiceRow("fallback", "离线默认", "示例")

    @Test fun emptySystemInventoryCanRetryAndChooseByStableId() = checkRetry(SpeechSource.System)
    @Test fun edgeFailureRetainsFallbackThenRetriesWithoutDuplicateRows() = checkRetry(SpeechSource.Edge)

    private fun checkRetry(provider: SpeechSource) {
        val edge = provider == SpeechSource.Edge
        val selected = mutableStateOf("")
        var attempts = 0
        val choices = mutableListOf<Pair<SpeechSource, String>>()
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                MaterialTheme {
                    VoiceSourceDialog(
                        owner = Unit, provider = provider, selectedId = selected.value,
                        edgeDefaults = listOf(fallback),
                        load = { requested ->
                            assertEquals(provider, requested)
                            attempts++
                            if (attempts == 1) {
                                if (edge) throw IOException("offline")
                                emptyList()
                            } else listOf(VoiceRow("fixture", "示例音色", "本地夹具")) +
                                if (edge) listOf(fallback) else emptyList()
                        },
                        onPick = { source, id -> choices += source to id; selected.value = id },
                        onDismiss = {},
                    )
                }
            }
        }
        val message = if (edge) "在线音色列表加载失败" else "系统音色列表加载失败"
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onNodeWithText("自动匹配").assertIsSelected()
        if (edge) compose.onNodeWithText("离线默认").assertIsDisplayed()
        else compose.onNodeWithText("离线默认").assertDoesNotExist()
        compose.onNodeWithText(if (edge) "重试在线音色" else "重试系统音色").performClick()
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.onAllNodesWithText("离线默认").assertCountEquals(if (edge) 1 else 0)
        compose.onNodeWithText("示例音色")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("示例音色").assertIsSelected()
        compose.onNodeWithText("自动匹配").assertIsNotSelected().performClick()
        compose.runOnIdle {
            assertEquals(2, attempts)
            assertEquals(listOf(provider to "fixture", provider to ""), choices)
        }
    }

    @Test fun changingProviderCancelsOldRequestAndDoesNotLeakEdgeRows() {
        val source = mutableStateOf(SpeechSource.Edge)
        var cancelled = false
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                MaterialTheme {
                    VoiceSourceDialog(Unit, source.value, "", listOf(fallback), load = {
                        if (it == SpeechSource.Edge) {
                            try { awaitCancellation() } finally { cancelled = true }
                        }
                        listOf(VoiceRow("system", "系统列表", "本地夹具"))
                    }, onPick = { _, _ -> }, onDismiss = {})
                }
            }
        }
        compose.onNodeWithText("离线默认").assertIsDisplayed()
        compose.runOnIdle { source.value = SpeechSource.System }
        compose.onNodeWithText("系统列表").assertIsDisplayed()
        compose.onNodeWithText("离线默认").assertDoesNotExist()
        compose.onNodeWithText("在线音色列表加载失败").assertDoesNotExist()
        compose.runOnIdle { assertTrue(cancelled) }
    }
}
