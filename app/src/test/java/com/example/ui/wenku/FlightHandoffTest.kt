package com.example.ui.wenku

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlightHandoffTest {
    @get:Rule val compose = createComposeRule()
    private val bridge = WenkuVolumeFlightBridge

    @Before @After fun resetFlight() { bridge.cancel() }

    private fun art(cover: ImageBitmap? = ImageBitmap(64, 100)): ShelfVolumeArt {
        val palette = ShelfPalette(WenkuColors(
            paper = Color.White, panel = Color.White, milk = Color.White, raised = Color.LightGray,
            raisedHigh = Color.LightGray, outline = Color.Gray, ink = Color.Black,
            inkSecondary = Color.DarkGray, isDark = false
        ), 1f)
        return ShelfVolumeArt(
            id = 5, coverWidth = 64f, body = 100f, thickness = 8f, topInset = 0f,
            tint = 0xFFEFE9DC.toInt(), material = MATERIAL_MATTE, cover = cover,
            number = "05", fileCode = "WK-00005", runs = emptyList(), truncated = false,
            palette = palette, unit = 1f
        )
    }

    private fun open(art: ShelfVolumeArt): WenkuVolumeFlightRequest {
        assertTrue(bridge.begin("5", 5, art, 10f, 72f))
        return checkNotNull(bridge.request)
    }

    @Test fun reverseUsesLiveArtAndWaitsForCoverageNotTime() = runBlocking {
        assertFalse(bridge.begin("5", 5, art(null), 10f, 72f))
        val outward = open(art())
        bridge.finished(outward)
        assertFalse(bridge.canReturn("6"))
        assertTrue(bridge.canReturn("5"))
        val pose = ReaderReturnPose(.63f, -1f)
        assertTrue(bridge.reverse("5", pose))
        assertFalse(bridge.reverse("5", pose))
        val back = checkNotNull(bridge.request)
        assertSame(outward.art, back.art)
        assertSame(pose, back.handoff)
        assertNull(back.onArrive)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { bridge.awaitCover(back) }
        bridge.publish(back, 1f - CLOSE_FADE_IN / 2)
        Snapshot.sendApplyNotifications()
        yield()
        assertFalse(waiting.isCompleted)
        bridge.publish(back, 1f - CLOSE_FADE_IN)
        Snapshot.sendApplyNotifications()
        withTimeout(1_000L) { waiting.await() }
        assertSame(back, bridge.request)
        bridge.finished(back)
        assertFalse(bridge.canReturn("5"))
        assertFalse(bridge.suppressRouteMotion)
    }

    @Test fun replacingOrCancellingAFlightUnblocksOnlyItsOwnWaiter() = runBlocking {
        val art = art()
        val first = open(art)
        val firstWaiter = async(start = CoroutineStart.UNDISPATCHED) { bridge.awaitIdle("5") }
        assertFalse(firstWaiter.isCompleted)
        val second = open(art)
        assertNotSame(first.token, second.token)
        Snapshot.sendApplyNotifications()
        withTimeout(1_000L) { firstWaiter.await() }
        bridge.publish(first, 1f)
        bridge.finished(first)
        assertSame(second, bridge.request)
        assertEquals(0f, bridge.progress, 0f)
        val interrupted = async(start = CoroutineStart.UNDISPATCHED) { bridge.awaitIdle("5") }
        interrupted.cancelAndJoin()
        assertSame(second, bridge.request)
        val active = async(start = CoroutineStart.UNDISPATCHED) { bridge.awaitIdle("5") }
        bridge.cancel()
        Snapshot.sendApplyNotifications()
        withTimeout(1_000L) { active.await() }
        assertFalse(bridge.canReturn("5"))
    }

    @Test fun rapidSameTitleRestartResetsOverlayAndFinishes() {
        val art = art()
        compose.setContent { WenkuVolumeFlightOverlay() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { open(art); Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(320)
        val old = compose.runOnIdle { bridge.progress }
        assertTrue("Opening progress " + old + ", request " + bridge.request, old in .01f.. .9f)
        compose.runOnIdle { open(art); Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle { assertTrue(bridge.progress < old) }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle {
            assertNull(bridge.request)
            assertTrue(bridge.canReturn("5"))
            assertTrue(bridge.reverse("5", ReaderReturnPose(.6f, 1f)))
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle {
            assertNull(bridge.request)
            assertFalse(bridge.canReturn("5"))
            assertFalse(bridge.suppressRouteMotion)
        }
    }
}
