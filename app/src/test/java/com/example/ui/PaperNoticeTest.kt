package com.example.ui

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.components.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class PaperNoticeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var queue: AppNoticeQueue
    private lateinit var scope: CoroutineScope

    private fun mount() {
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    LocalDensity provides Density(LocalDensity.current.density, 1.5f),
                ) {
                    queue = rememberAppNoticeQueue()
                    scope = rememberCoroutineScope()
                    AppNoticeHost(queue)
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun copyingKeepsTheOriginalLogWithoutFiringRetryOrDismissing() {
        mount()
        val raw = "connect timeout: origin #14"
        var result: SnackbarResult? = null
        compose.runOnIdle {
            scope.launch {
                result = queue.host.showAppSnackbar(raw, AppSnackKind.ERROR, "重试", SnackbarDuration.Indefinite)
            }
        }
        compose.onNodeWithText("网络连接超时，请检查网络设置").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithTag("app_notice_copy").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle {
            val clip = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(raw, clip.primaryClip?.getItemAt(0)?.text?.toString())
            assertNull(result)
            assertEquals(raw, queue.host.currentSnackbarData?.visuals?.message)
        }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithTag("app_notice_action").assertIsDisplayed().performClick()
        compose.waitUntil(2_000) { result != null }
        compose.runOnIdle { assertEquals(SnackbarResult.ActionPerformed, result) }
    }

    @Test fun dismissibleReceiptCannotDelayUndoAndBurstNeverEvictsThatAction() {
        mount()
        var result: SnackbarResult? = null
        compose.runOnIdle { queue.post("已保存") }
        compose.onNodeWithText("已保存").assertIsDisplayed()
        compose.runOnIdle {
            scope.launch {
                result = queue.host.showAppSnackbar("已移动", actionLabel = "撤销", duration = SnackbarDuration.Indefinite)
            }
        }
        compose.onNodeWithText("已移动").assertIsDisplayed()
        compose.runOnIdle {
            repeat(6) { queue.post("消息$it") }
            queue.post("消息5")
        }
        compose.onNodeWithText("操作出错").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithTag("app_notice_action").assertIsDisplayed().performClick()
        compose.waitUntil(2_000) { result != null }
        compose.runOnIdle { assertEquals(SnackbarResult.ActionPerformed, result) }
        compose.waitForIdle()
        val seen = mutableListOf<String>()
        repeat(5) {
            compose.runOnIdle {
                queue.host.currentSnackbarData?.let {
                    seen.add(it.visuals.message)
                    it.dismiss()
                }
            }
            compose.waitForIdle()
        }
        assertTrue(seen.size in 1..4)
        assertEquals("消息5", seen.last())
        assertEquals(seen.distinct(), seen)
        compose.waitUntil(2_000) { queue.host.currentSnackbarData == null }
        compose.runOnIdle { assertNull(queue.host.currentSnackbarData) }
    }

    @Test fun hiddenHostRestoresItsParentAndStoppedActivityDoesNotSwallowNotices() {
        val child = mutableStateOf(true)
        lateinit var home: AppNoticeQueue
        lateinit var nested: AppNoticeQueue
        val app = compose.activity.applicationContext
        fun post(text: String) { AppToast.makeText(app, text, Toast.LENGTH_SHORT).show() }
        compose.setContent {
            MyApplicationTheme {
                Column {
                    home = rememberAppNoticeQueue()
                    BindAppToastHost(home.host)
                    AppNoticeHost(home)
                    if (child.value) {
                        nested = rememberAppNoticeQueue()
                        BindAppToastHost(nested.host)
                        AppNoticeHost(nested)
                    }
                }
            }
        }
        compose.runOnIdle { post("子页") }
        compose.onNodeWithText("子页").assertIsDisplayed()
        compose.runOnIdle { assertNull(home.host.currentSnackbarData); child.value = false }
        compose.waitForIdle()
        Thread { post("主页") }.apply { start(); join() }
        compose.waitForIdle()
        compose.onNodeWithText("主页").assertIsDisplayed()
        compose.runOnIdle { assertNull(nested.host.currentSnackbarData) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { post("后台") }
        assertEquals("后台", ShadowToast.getTextOfLatestToast())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle { post("恢复") }
        compose.onNodeWithText("恢复").assertIsDisplayed()
        assertEquals("后台", ShadowToast.getTextOfLatestToast())
    }

    @Test fun localFailurePreemptsReceiptAndDismissRemainsAccessible() {
        mount()
        compose.runOnIdle { queue.post("已保存") }
        compose.onNodeWithText("已保存").assertIsDisplayed()
        compose.runOnIdle { queue.post("无法打开相册", AppSnackKind.ERROR) }
        compose.onNodeWithText("无法打开相册").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithContentDescription("关闭").assertHasClickAction().performClick()
        compose.waitUntil(2_000) { queue.host.currentSnackbarData == null }
        compose.runOnIdle { assertNull(queue.host.currentSnackbarData) }
    }
}
