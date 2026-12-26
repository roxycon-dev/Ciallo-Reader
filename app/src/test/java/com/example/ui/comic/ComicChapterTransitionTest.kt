package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.example.ui.feedback.LocalReduceMotion
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night")
class ComicChapterTransitionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test
    fun computeSkippedChaptersDetectsExactGap() {
        assertEquals(4, computeSkippedChapters("第71话", "第76话"))
        assertEquals(4, computeSkippedChapters("第71话（14P）", "第76话（17P）"))
        assertEquals(2, computeSkippedChapters("Ch. 10", "Ch. 13"))
        assertEquals(1, computeSkippedChapters("第1话", "第3话"))
    }

    @Test
    fun computeSkippedChaptersDoesNotFalsePositive() {
        assertEquals(0, computeSkippedChapters("第71话", "第72话"))
        assertEquals(0, computeSkippedChapters("第71话", "第71.5话"))
        assertEquals(0, computeSkippedChapters("第71.5话", "第72话"))
        assertEquals(0, computeSkippedChapters("第1卷 第10话", "第2卷 第1话"))
        assertEquals(0, computeSkippedChapters("第71话", "番外1"))
        assertEquals(0, computeSkippedChapters("第76话", "第71话"))
        assertEquals(0, computeSkippedChapters(null, "第76话"))
        assertEquals(0, computeSkippedChapters("第71话", null))
    }

    @Test
    fun chapterTransitionPageSettingRoundTripsWithDefaultTrue() {
        val defaultCfg = ComicReaderConfig()
        assertTrue(defaultCfg.chapterTransitionPage)

        val legacyJson = JSONObject().put("mode", "SINGLE")
        assertTrue(ComicReaderConfig.fromJson(legacyJson).chapterTransitionPage)

        val disabledCfg = defaultCfg.copy(chapterTransitionPage = false)
        val restored = ComicReaderConfig.fromJson(disabledCfg.toJson())
        assertFalse(restored.chapterTransitionPage)
    }

    @Test
    fun rendersAllThreeTransitionStatesAndRoutesTaps() {
        val outDir = System.getenv("PREVIEW_OUT_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File("build/transition-previews")
        fun savePng(name: String) {
            outDir.mkdirs()
            compose.runOnIdle {
                val view = compose.activity.window.decorView
                val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bmp))
                File(outDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
            }
        }
        var current by mutableStateOf(
            ComicChapterTransitionInfo(
                currentTitle = "第03话",
                currentPageCount = 24,
                nextTitle = "第04话",
                skippedChapters = 0,
            ),
        )
        var hasNext by mutableStateOf(true)
        var taps = 0

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ComicChapterTransitionPage(
                        info = current,
                        bgType = ComicBgType.BLACK,
                        verticalMode = false,
                        hasNextChapter = hasNext,
                        onTap = { _, _ -> taps++ },
                    )
                }
            }
        }

        // 1. Normal transition
        compose.waitForIdle()
        compose.onNodeWithText("第03话（24P）").assertIsDisplayed()
        compose.onNodeWithText("第04话").assertIsDisplayed()
        savePng("transition_normal.png")
        compose.onRoot().performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, taps) }

        // 2. Skipped chapters warning
        compose.runOnIdle {
            current = ComicChapterTransitionInfo(
                currentTitle = "第71话",
                currentPageCount = 14,
                nextTitle = "第76话",
                nextPageCount = 17,
                skippedChapters = 4,
            )
            hasNext = true
        }
        compose.waitForIdle()
        compose.onNodeWithText("第71话（14P）").assertIsDisplayed()
        compose.onNodeWithText("第76话（17P）").assertIsDisplayed()
        savePng("transition_skipped.png")

        // 3. End of comic
        compose.runOnIdle {
            current = ComicChapterTransitionInfo(
                currentTitle = "第76话",
                currentPageCount = 17,
                nextTitle = null,
            )
            hasNext = false
        }
        compose.waitForIdle()
        compose.onNodeWithText("第76话（17P）").assertIsDisplayed()
        compose.onNodeWithText("后面没有啦").assertIsDisplayed()
        savePng("transition_end.png")
    }
}
