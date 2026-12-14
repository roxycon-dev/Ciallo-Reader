package com.example.ui.pageturn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubberFeedbackTest {
    @Test fun goldFadesContinuouslyBetweenAdjacentPages() {
        assertEquals(1f, scrubberGoldStrength(0f))
        assertEquals(.5f, scrubberGoldStrength(.5f))
        assertEquals(0f, scrubberGoldStrength(1.1f))
        for (n in 0..50) {
            val t = n / 50f
            assertEquals(scrubberGoldStrength(t), scrubberGoldStrength(-t))
            assertEquals(1f, scrubberGoldStrength(t) + scrubberGoldStrength(1f - t), .0001f)
        }
    }

    @Test fun rateIsBoundedAtSlowAndFastExtremes() {
        assertEquals(.92f, scrubberRate(1L, 1000L))
        assertEquals(1.25f, scrubberRate(20L, 46L))
        assertTrue(scrubberRate(2L, 350L) < scrubberRate(2L, 100L))
        assertEquals(.92f, scrubberRate(0L, 0L))
    }

    @Test fun rapidReversalAccumulatesTravelButCancelDropsPendingCues() {
        val cues = ScrubberCues(7, 0)
        assertNull(cues.cross(8, 20, true))
        assertNull(cues.cross(9, 38, true))
        assertEquals(1.25f, cues.cross(8, 55, true))
        assertNull(cues.cross(8, 90, true))
        assertNull(cues.cross(5, 92, true))
        assertNull(cues.cross(7, 240, false))
        assertNull(cues.cross(10, 270, false))
        assertEquals(.92f, cues.cross(9, 920, true))
        assertNull(cues.cross(6, 500, true))
    }
}
