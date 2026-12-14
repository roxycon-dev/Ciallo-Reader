package com.example.ui.pageturn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntRect
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.ui.feedback.ProvideMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageScrubberEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var dismissals = 0
    private val selections = mutableListOf<Int>()

    private fun open() {
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                    PageScrubberOverlay(
                        pageCount = 16, initialPage = 3,
                        pageContent = { i ->
                            Box(Modifier.fillMaxSize().background(if (i == 3) Color.White else Color(0xFFCCE5DD)))
                        },
                        onDismiss = { dismissals++ },
                        onPageSelected = { selections += it },
                        modifier = Modifier.testTag("scrub"),
                        soundEnabled = false
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
    }

    @Test fun openingDrawsTheRimAndCancelDoesNotSelectAnyPage() {
        open()
        val count = compose.runOnIdle {
            val view = compose.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val directory = File("build/reports/crystal-scrubber").apply { mkdirs() }
            File(directory, "preview-28.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            var gold = 0
            for (y in image.height / 7 until 6 * image.height / 7) {
                for (x in 0 until image.width) {
                    val pixel = image.getPixel(x, y)
                    if (android.graphics.Color.red(pixel) in 216..232 &&
                        android.graphics.Color.green(pixel) in 184..200 &&
                        android.graphics.Color.blue(pixel) in 114..130) gold++
                }
            }
            image.recycle()
            gold
        }
        assertTrue("No continuous gold frame: $count pixels", count > 300)
        compose.onNodeWithText("取消").performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.waitUntil(4_000) { dismissals == 1 }
        assertTrue(selections.isEmpty())
    }

    @Test fun swipingDoesNotCommitUntilTheCenteredRigidCardIsTapped() {
        open()
        compose.onNodeWithTag("scrub").performTouchInput {
            down(Offset(width * .82f, centerY))
            moveBy(Offset(-width * .30f, 0f), 110)
            moveBy(Offset(-width * .36f, 0f), 110)
            advanceEventTime(180)
            up()
        }
        compose.mainClock.advanceTimeBy(1200)
        assertEquals(0, dismissals)
        assertTrue(selections.isEmpty())
        compose.onNodeWithTag("scrub").performTouchInput { down(center); up() }
        compose.mainClock.advanceTimeBy(800)
        compose.waitUntil(4_000) { dismissals == 1 }
        assertEquals(1, selections.size)
        assertTrue("Drag should advance beyond the opening page", selections.single() in 4..15)
    }

    @Test fun tappingBetweenVisiblePagesNeverSelectsAShadowSlotOnTheFarArc() {
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH) {
                        PageScrubberOverlay(
                            pageCount = 16, initialPage = 3,
                            sourceBounds = IntRect(98, 100, 313, 791),
                            pageContent = { i ->
                                Box(Modifier.fillMaxSize().testTag("rigid-$i").background(Color.White))
                            },
                            onDismiss = { dismissals++ }, onPageSelected = { selections += it },
                            modifier = Modifier.testTag("scrub"), soundEnabled = false,
                        )
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        val scrub = compose.onNodeWithTag("scrub")
        val viewport = scrub.fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        try {
            // Arrest the ring a quarter-step left. Slot +6 is near 172.5°, so its
            // perspective projection falls in the gap to the right of the centre.
            scrub.performTouchInput {
                down(center)
                moveBy(Offset(-width * .135f, 0f), 140)
                advanceEventTime(180)
            }
            compose.mainClock.advanceTimeByFrame()
            fun card(i: Int) = compose.onNodeWithTag("rigid-$i", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val right = card(3).right
            val left = card(4).left
            assertTrue("Test needs a genuine gap: $right..$left", left - right > 10f)
            val at = Offset((right + left) * .5f - viewport.left, viewport.height * .5f)
            scrub.performTouchInput { up() }
            scrub.performTouchInput { down(at); up() }
            compose.mainClock.advanceTimeBy(920)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertEquals(1, dismissals)
        assertTrue("Gap tap reached a rear slot: $selections", selections.isEmpty())
    }

    @Test fun soundEffectGateHonorsSystemMuteAndTheSoundEffectsPreference() {
        val context = compose.activity
        val audio = context.getSystemService(AudioManager::class.java)
        val key = Settings.System.SOUND_EFFECTS_ENABLED
        val before = Settings.System.getString(context.contentResolver, key)
        val mode = audio.ringerMode
        try {
            Settings.System.putInt(context.contentResolver, key, 0)
            assertFalse(scrubberSoundAllowed(context))
            Settings.System.putInt(context.contentResolver, key, 1)
            audio.ringerMode = AudioManager.RINGER_MODE_SILENT
            assertFalse(scrubberSoundAllowed(context))
        } finally {
            audio.ringerMode = mode
            Settings.System.putString(context.contentResolver, key, before)
        }
    }
}
