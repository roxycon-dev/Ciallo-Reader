package com.example.data

import org.junit.Assert.*
import org.junit.Test

class UpdateReminderPolicyTest {
    @Test
    fun muteUntilAndRemainingDaysComputeAndClampCleanly() {
        val now = 1_700_000_000_000L
        assertEquals(0L, UpdateReminderPolicy.muteUntilForDays(0, now))
        assertEquals(0L, UpdateReminderPolicy.muteUntilForDays(-5, now))
        assertEquals(now + 7 * UpdateReminderPolicy.DAY_MS, UpdateReminderPolicy.muteUntilForDays(7, now))
        assertEquals(now + 365 * UpdateReminderPolicy.DAY_MS, UpdateReminderPolicy.muteUntilForDays(999, now))

        assertEquals(0, UpdateReminderPolicy.remainingMuteDays(0L, now))
        assertEquals(0, UpdateReminderPolicy.remainingMuteDays(now, now))
        assertEquals(1, UpdateReminderPolicy.remainingMuteDays(now + 1_000L, now))
        assertEquals(3, UpdateReminderPolicy.remainingMuteDays(now + 2 * UpdateReminderPolicy.DAY_MS + 10_000L, now))
        assertEquals(7, UpdateReminderPolicy.remainingMuteDays(now + 7 * UpdateReminderPolicy.DAY_MS, now))
    }

    @Test
    fun suppressAutoOfferMatchesIgnoredVersionCaseInsensitivelyAndRespectsMuteWindow() {
        val now = 1_700_000_000_000L
        assertFalse(UpdateReminderPolicy.shouldSuppressAutoOffer("v1.9.11.8", null, 0L, now))
        assertTrue(UpdateReminderPolicy.shouldSuppressAutoOffer("v1.9.11.8", "v1.9.11.8", 0L, now))
        assertTrue(UpdateReminderPolicy.shouldSuppressAutoOffer("v1.9.11.8", " V1.9.11.8 ", 0L, now))
        // Newer release is not suppressed by an older ignored version.
        assertFalse(UpdateReminderPolicy.shouldSuppressAutoOffer("v1.9.11.9", "v1.9.11.8", 0L, now))
        // Active mute window suppresses even a newer release.
        assertTrue(UpdateReminderPolicy.shouldSuppressAutoOffer("v1.9.11.9", "v1.9.11.8", now + 60_000L, now))
        // Expired mute window does not suppress a newer release.
        assertFalse(UpdateReminderPolicy.shouldSuppressAutoOffer("v1.9.11.9", "v1.9.11.8", now - 1L, now))
    }
}
