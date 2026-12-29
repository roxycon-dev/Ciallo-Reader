package com.example.ui.reader

import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.descendants
import com.example.comments.CommentBindingStore
import com.example.comments.CommentCacheStore
import com.example.comments.NovelCommentRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommentWebLoginDialogTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun qidianChromeUsesSurfaceInkAndSwitchesViewportWithTheLoginEntry() {
        val scheme = darkColorScheme(onBackground = Color.Transparent)
        val repository = NovelCommentRepository(
            CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")),
            emptyList(),
        )
        var dismissed = false
        compose.setContent {
            MaterialTheme(colorScheme = scheme) {
                CommentWebLoginDialog("qidian", repository, onOutcome = { _, _ -> }, onDismiss = { dismissed = true })
            }
        }

        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("passport.yuewen.com").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertEquals(scheme.onSurface, layout.single().layoutInput.style.color)
        for (control in listOf("关闭", "返回", "刷新", "切换浏览模式")) {
            compose.onNodeWithContentDescription(control).assertIsDisplayed()
        }

        fun assertViewport(desktop: Boolean) = compose.runOnIdle {
            val decor = checkNotNull(ShadowDialog.getLatestDialog().window).decorView as ViewGroup
            val webView = decor.descendants.filterIsInstance<WebView>().single()
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, webView.layoutParams.width)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, webView.layoutParams.height)
            with(webView.settings) {
                assertTrue(javaScriptEnabled)
                assertTrue(domStorageEnabled)
                assertEquals(100, textZoom)
                assertTrue(supportZoom())
                assertTrue(builtInZoomControls)
                assertFalse(displayZoomControls)
                assertTrue(useWideViewPort)
                assertEquals(desktop, loadWithOverviewMode)
                assertEquals(desktop, userAgentString.contains("Windows NT"))
            }
        }

        assertViewport(desktop = false)
        val switchMode = compose.onNodeWithContentDescription("切换浏览模式")
        switchMode.performClick()
        assertViewport(desktop = false)
        switchMode.performClick()
        assertViewport(desktop = true)
        switchMode.performClick()
        assertViewport(desktop = false)
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }
}
