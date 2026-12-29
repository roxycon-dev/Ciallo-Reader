package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

class ListeningFocusPolicyTest {
    private fun ctx(active: Boolean = true, reason: ListeningPauseReason? = null, elapsed: Long = 0) =
        FocusContext(active, reason, 100, 100 + elapsed)

    @Test fun activeLossesPauseWithTheCorrectFocusOwnership() {
        assertEquals(FocusAction.Pause(ListeningPauseReason.FocusLost, false), focusAction(-1, ctx()))
        assertEquals(FocusAction.Pause(ListeningPauseReason.FocusTransient, true), focusAction(-2, ctx()))
        assertEquals(FocusAction.Pause(ListeningPauseReason.FocusTransient, true), focusAction(-3, ctx()))
        for (loss in -3..-1) assertEquals(FocusAction.None, focusAction(loss, ctx(active = false)))
    }

    @Test fun gainOnlyResumesARecentTransientPause() {
        val transient = ListeningPauseReason.FocusTransient
        for ((elapsed, rewind) in listOf(2900L to false, 3000L to false, 3100L to true, 600000L to true)) {
            assertEquals(FocusAction.Resume(rewind), focusAction(1, ctx(false, transient, elapsed)))
        }
        assertEquals(FocusAction.None, focusAction(1, ctx(false, transient, 600001)))
        for (reason in ListeningPauseReason.entries - transient) {
            assertEquals(FocusAction.None, focusAction(1, ctx(false, reason, 100)))
        }
        assertEquals(FocusAction.None, focusAction(1, ctx()))
    }
}
