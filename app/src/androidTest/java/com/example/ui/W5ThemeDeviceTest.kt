package com.example.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.LocalThemeReveal
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.ThemeReveal
import com.example.ui.theme.rememberThemeOrigin
import com.example.ui.theme.rememberThemeReveal
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Hardware-rendered, generated content only. No storage, live app data or external URLs. */
@RunWith(AndroidJUnit4::class)
class W5ThemeDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun sample(name: String): Pair<Int, Int> {
        val source = compose.onNodeWithTag("reveal").captureToImage().asAndroidBitmap()
        val bitmap = checkNotNull(source.copy(Bitmap.Config.ARGB_8888, false))
        return try {
            val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            File(cache, "w5").apply { mkdirs() }.resolve("theme-$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.getPixel(bitmap.width / 5, bitmap.height / 5) to
                bitmap.getPixel(bitmap.width * 9 / 10, bitmap.height * 9 / 10)
        } finally {
            bitmap.recycle()
            source.recycle()
        }
    }

    @Test fun actualGraphicsLayerPreservesTheOldFrameDuringBothDirections() {
        var night by mutableStateOf(false)
        var commits = 0
        lateinit var reveal: ThemeReveal
        compose.setContent {
            reveal = rememberThemeReveal(privateMode = false)
            MyApplicationTheme(darkTheme = night) {
                CompositionLocalProvider(LocalThemeReveal provides reveal) {
                    val trigger = rememberThemeOrigin()
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Box(Modifier.fillMaxSize().testTag("reveal").then(reveal.modifier)
                            .background(MaterialTheme.colorScheme.background)) {
                            Text(if (night) "日间" else "夜间", color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(12.dp).size(64.dp, 48.dp).testTag("switch")
                                    .then(trigger.modifier).clickable {
                                        trigger.change(contract = night) { night = !night; commits++ }
                                    })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val day = sample("day")
        assertEquals(day.first, day.second)
        compose.mainClock.autoAdvance = false
        fun change(expected: Int) {
            compose.onNodeWithTag("switch").performTouchInput { click() }
            compose.waitUntil(5000) {
                compose.mainClock.advanceTimeByFrame()
                compose.runOnUiThread { commits == expected }
            }
            compose.mainClock.advanceTimeBy(160)
            compose.runOnIdle { assertTrue("Fallback instead of retained frame", reveal.active) }
        }
        change(1)
        val outward = sample("expand")
        compose.mainClock.advanceTimeBy(600)
        val dark = sample("night")
        assertEquals(dark.first, dark.second)
        assertNotEquals(day.second, dark.second)
        assertEquals(dark.first to day.second, outward)
        change(2)
        assertEquals(dark.first to day.second, sample("contract"))
        compose.mainClock.advanceTimeBy(600)
        assertEquals(day, sample("restored"))
        compose.runOnIdle { assertFalse(reveal.active); assertEquals(2, commits) }
    }

    @Test fun realPaletteTileChangesOnceAndLeavesSelectionOnTheChosenColor() {
        var selected by mutableIntStateOf(0)
        var commits = 0
        compose.setContent {
            val reveal = rememberThemeReveal(privateMode = false)
            MyApplicationTheme(colorPrimaryIndex = selected) {
                CompositionLocalProvider(LocalThemeReveal provides reveal) {
                    Box(Modifier.fillMaxSize().testTag("reveal").then(reveal.modifier)
                        .background(MaterialTheme.colorScheme.background)) {
                        ThemePaletteScreen(selected, 0, { selected = it; commits++ }, {}, {})
                    }
                }
            }
        }
        val green = compose.onNodeWithContentDescription("主色调 · 绿")
        green.performScrollTo().performTouchInput { click() }
        compose.waitUntil(5000) { compose.runOnUiThread { selected == 2 } }
        green.assertIsSelected()
        compose.runOnIdle { assertEquals(1, commits) }
        sample("palette")
    }

    @Test fun realCatalogueScrollShowsTheTitleAboveTheGlassAndKeepsBackClickable() {
        val chapters = (1..60).map { com.example.source.ComicChapter("c$it", "第 $it 话", order = it.toFloat()) }
        var exits = 0
        var opens = 0
        compose.setContent {
            MyApplicationTheme {
                Box(Modifier.fillMaxSize().testTag("reveal").background(MaterialTheme.colorScheme.background)) {
                    ComicChaptersScreen(
                        book = com.example.source.SearchBook("book", "source", "春光藏在书页里", "测试作者"),
                        chapters = chapters, loading = false, error = null, downloadingChapters = emptySet(),
                        downloadProgress = emptyMap(), pausedChapters = emptySet(),
                        onBack = { exits++ }, onRetry = {}, onChapterClick = { opens++ },
                        onDownloadChapter = {}, onDownloadAll = {}, onPauseDownload = {},
                        onResumeDownload = {}, onCancelDownload = {},
                    )
                }
            }
        }
        compose.onNodeWithText("漫画详情").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(18)
        val title = compose.onNodeWithText("春光藏在书页里")
        title.assertIsDisplayed().performTouchInput { click() }
        compose.waitForIdle()
        sample("catalog")
        compose.onNodeWithContentDescription("返回").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, exits); assertEquals(0, opens) }
    }

    @Test fun welcomePhysicalSwipesAndFinishWorkInOneSequence() {
        var finishes = 0
        compose.setContent {
            MyApplicationTheme {
                Box(Modifier.fillMaxSize().testTag("reveal")) {
                    OnboardingScreen { finishes++ }
                }
            }
        }
        repeat(3) { index ->
            compose.onNodeWithTag("onboarding_content_container").performTouchInput { swipeLeft() }
            compose.onNodeWithTag("onboarding_description_" + (index + 1), useUnmergedTree = true)
                .assertIsDisplayed()
        }
        compose.onNodeWithTag("onboarding_content_container").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(0, finishes) }
        sample("welcome")
        compose.onNodeWithTag("onboarding_action_button").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, finishes) }
    }
}
