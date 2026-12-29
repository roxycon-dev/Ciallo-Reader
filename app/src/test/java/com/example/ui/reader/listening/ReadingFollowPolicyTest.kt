package com.example.ui.reader.listening

import org.junit.Assert.*
import org.junit.Test

class ReadingFollowPolicyTest {
    @Test fun pausesDuringGesturesAndReengagesInsideTheComfortZone() {
        fun decision(active: Boolean, elapsed: Long, visible: Boolean) = followDecision(
            1300, 1400, 1000, 1000, 20_000, active, elapsed, visible)
        assertEquals(FollowDecision.Suspended, decision(true, 8000, true))
        assertEquals(FollowDecision.Hold, decision(false, 3999, false))
        assertEquals(FollowDecision.Hold, decision(false, 200, true))
        assertEquals(FollowDecision.Hold, decision(false, 4000, false))
    }

    @Test fun visibleLineOutsideComfortZoneStaysSuspendedAfterFingerLift() {
        assertEquals(FollowDecision.Suspended,
            followDecision(1720, 1780, 1000, 1000, 20_000, false, 3999, true, userScrolledAway = true))
        assertEquals(FollowDecision.Glide(1400, 440),
            followDecision(1720, 1780, 1000, 1000, 20_000, false, 4000, true, userScrolledAway = true))
        assertEquals(FollowDecision.Hold,
            followDecision(1300, 1400, 1000, 1000, 20_000, false, 0, true, userScrolledAway = true))
    }

    @Test fun offscreenNarrationStaysSuspendedAfterTheGraceWindow() {
        for (elapsed in listOf(3999L, 4000L, 60_000L)) {
            assertEquals(FollowDecision.Suspended, followDecision(
                5000, 5100, 1000, 1000, 8000, false, elapsed,
                narrationVisible = false, userScrolledAway = true,
            ))
        }
    }

    @Test fun glidesAndJumpsWithinDocumentBounds() {
        assertEquals(FollowDecision.Glide(0, 400), followDecision(20, 70, 1000, 200, 8000, false, 5000, true))
        assertEquals(FollowDecision.Glide(1000, 480), followDecision(5300, 5400, 1000, 400, 1000, false, 5000, false))
        assertEquals(FollowDecision.Glide(3380, 640), followDecision(3700, 3800, 1000, 1000, 8000, false, 5000, false))
        assertEquals(FollowDecision.Jump(4680), followDecision(5000, 5100, 1000, 1000, 8000, false, 5000, false))
        assertEquals(FollowDecision.Hold, followDecision(10, 35, 1000, 0, 8000, false, 5000, true))
        assertTrue(followDecision(179, 182, 1000, 0, 8000, false, 5000, true) is FollowDecision.Hold)
    }
}
