package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import com.example.data.*
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.reader.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.ListeningRotor
import com.example.ui.wenku.WenkuCoverSnapshots
import com.example.ui.wenku.linkedListeningArtwork
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import eu.wewox.pagecurl.ExperimentalPageCurlApi
import eu.wewox.pagecurl.page.Edge
import eu.wewox.pagecurl.page.PageCurlState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ListeningRotorTest {
    @Test fun interruptedStartAndStopAreFrameRateIndependent() {
        fun exercise(rate: Int): ListeningRotor {
            val rotor = ListeningRotor()
            repeat(rate) { rotor.advance(1f / rate, true) }
            assertTrue(rotor.speed in 59f..60f)
            val first = rotor.degrees
            repeat(rate / 5) { rotor.advance(1f / rate, false) }
            assertTrue(rotor.speed in 10f..20f)
            assertTrue(rotor.degrees > first)
            repeat(rate / 5) { rotor.advance(1f / rate, true) }
            assertTrue(rotor.speed in 40f..50f)
            repeat(rate * 2) { rotor.advance(1f / rate, false) }
            assertEquals(0f, rotor.speed, 0f)
            val stopped = rotor.degrees
            rotor.advance(.1f, false)
            rotor.advance(Float.NaN, true)
            assertEquals(stopped, rotor.degrees, 0f)
            return rotor
        }
        assertEquals(exercise(60).degrees, exercise(120).degrees, .003f)
    }

    @Test fun speedDoesNotDismissJitterReversalsOrCorruptMotion() {
        for (scale in listOf(1f, 2f, 3.5f)) {
            val width = (scale * 328).toInt()
            assertTrue(dismissListeningPill(24 * scale, width, scale, 1100f * scale))
            assertTrue(dismissListeningPill(-24 * scale, width, scale, -1100f * scale))
            assertFalse(dismissListeningPill(24 * scale, width, scale, -1100f * scale))
            assertFalse(dismissListeningPill(8 * scale, width, scale, 2200f * scale))
            assertFalse(dismissListeningPill(-24 * scale, width, scale, Float.NaN))
        }
    }

    @Test fun anOpaqueIdentifierCollisionCannotResurfaceThePreviousCoverOrOperateAnotherSession() {
        val a = ListeningOnlineBook("fixture:one", "key", "", null)
        val b = ListeningOnlineBook("fixture", "one:key", "", null)
        assertEquals(a.key, b.key)
        val original = ListeningTarget(a.key, "甲", "", null, online = a)
        val next = ListeningTarget(b.key, "乙", "", null, online = b)
        val active = ListeningState(ListeningChapter(a.key, "1", "甲", "一", spokenParagraphs("甲"), a),
            playing = true)
        assertFalse(original.sameWorkAs(next))
        assertFalse(active.matchesTarget(next))
        assertTrue(active.matchesTarget(original))
        assertTrue(active.drivesRecord())
        assertFalse(active.copy(preparing = true).drivesRecord())
        assertFalse(active.copy(buffering = "…").drivesRecord())
        assertFalse(active.copy(finished = true).drivesRecord())
        assertFalse(active.copy(error = "offline").drivesRecord())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
class ListeningMotionTest {
    private lateinit var compose: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>
    private val frameDispatcher = StandardTestDispatcher()

    @OptIn(ExperimentalTestApi::class)
    @get:Rule val listeningFixture = TestRule { base, description ->
        // The privacy test below must distinguish pending snapshot/recomposer work
        // at the current virtual timestamp from the first actual exit frame.
        compose = if (description.methodName == "stopDisposesMetadataBeforeTheFirstExitFrameAndRelockDoesNotWaitForExit") {
            createAndroidComposeRule<ComponentActivity>(effectContext = frameDispatcher)
        } else {
            createAndroidComposeRule<ComponentActivity>()
        }
        compose.apply(base, description)
    }
    private val target = ListeningTarget("local:2", "敏感标题", "", null)
    private val state = ListeningState(ListeningChapter(target.key, "1", target.title,
        "章节摘要", spokenParagraphs("甲\n乙")))

    @OptIn(ExperimentalPageCurlApi::class, ExperimentalCoroutinesApi::class)
    @Test fun cancelingANarrationCurlResetsTheEdgeWithoutCommitting() = runTest {
        val curl = PageCurlState(initialMax = 3, initialCurrent = 1)
        curl.setup(3, Constraints.fixed(360, 640))
        val commits = mutableListOf<Int>()
        curl.onAtomicTurnCommit = { commits += it }

        val turn = launch {
            curl.next(commitOnCancel = false) {
                snapTo(Edge(Offset(180f, 0f), Offset(180f, 640f)))
                awaitCancellation()
            }
        }
        runCurrent()
        assertEquals(.5f, curl.progress, .001f)
        turn.cancelAndJoin()
        assertEquals(0f, curl.progress, .001f)
        assertEquals(1, curl.current)
        assertTrue(commits.isEmpty())

        curl.next(commitOnCancel = false) { snapTo(Edge(Offset.Zero, Offset(0f, 640f))) }
        assertEquals(listOf(1), commits)
    }

    @Test fun staleShelfArtworkCannotResurfaceAsAReplacementGlobalCover() {
        val id = "w5-artwork-test"
        val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            WenkuCoverSnapshots.put(id, bitmap.asImageBitmap())
            assertSame(bitmap, linkedListeningArtwork("local:$id", readerSnapshot = true))
            assertNull(linkedListeningArtwork("local:$id", readerSnapshot = false))
        } finally {
            WenkuCoverSnapshots.put(id, null)
            bitmap.recycle()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun stopDisposesMetadataBeforeTheFirstExitFrameAndRelockDoesNotWaitForExit() {
        var visible by mutableStateOf(true)
        var ended by mutableStateOf(false)
        var mounted = false
        var appliedVisible = false
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    val show = visible
                    SideEffect { appliedVisible = show }
                    ListeningPillPresence(if (show) PillBounds(ListeningDock(0.dp, false), 64.dp) else null,
                        ended = ended) { fling ->
                        DisposableEffect(Unit) {
                            mounted = true
                            onDispose { mounted = false }
                        }
                        ListeningPillContent(target, state, 64.dp, {}, {}, {}, fling)
                    }
                }
            }
        }
        compose.onNodeWithText(target.title, useUnmergedTree = true).assertExists()
        compose.mainClock.autoAdvance = false
        fun publishVisibility(show: Boolean, end: Boolean) {
            val before = compose.mainClock.currentTime
            compose.runOnIdle {
                if (!show) assertTrue(mounted)
                // Apply the two states atomically, rather than racing the global
                // snapshot notifier. Run the pending recomposer invalidation on
                // the UI thread at the current timestamp, before frame one.
                Snapshot.withMutableSnapshot {
                    ended = end
                    visible = show
                }
                frameDispatcher.scheduler.runCurrent()
            }
            // A pending scheduler task cannot consume an extra animation frame.
            assertEquals("Publishing visibility must not advance the frame clock", before, compose.mainClock.currentTime)
        }
        fun hide(end: Boolean) {
            publishVisibility(false, end)
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle {
                assertFalse("Visibility update must be applied in frame one", appliedVisible)
                assertFalse("No retained composable, even with empty semantics", mounted)
            }
            compose.onNodeWithTag("listening_mini_pill", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("listening_record", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText(target.title, useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("章节摘要", useUnmergedTree = true).assertDoesNotExist()
        }
        hide(true)
        publishVisibility(true, false)
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("listening_mini_open").assertExists()
        hide(false)
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithTag("listening_mini_toggle").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
    }

    @Test fun flingFromTitleStopsExactlyOnceButAnInterruptedDragDoesNotStopOrOpen() {
        var opens = 0
        var stops = 0
        var release: PillThrow? = null
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    ListeningPillContent(target, state, 64.dp, { opens++ }, {}, { stops++ }, { release = it })
                }
            }
        }
        val pill = compose.onNodeWithTag("listening_mini_pill")
        pill.performTouchInput {
            down(center)
            moveBy(Offset(180f, 0f), delayMillis = 48)
            cancel()
        }
        compose.runOnIdle { assertEquals(0, stops) }
        pill.performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(24f, 0f), delayMillis = 8) }
            up()
        }
        compose.runOnIdle {
            assertEquals(0, opens)
            assertEquals(1, stops)
            val fling = requireNotNull(release)
            assertTrue(fling.velocity > 0)
            assertFalse(dismissListeningPill(fling.offset, fling.width, 2f))
        }
    }
}
