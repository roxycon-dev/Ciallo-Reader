package com.example.data

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsAudioFocusTest {
    @Test
    fun `notification ducking does not pause speech`() {
        assertFalse(ttsFocusShouldPause(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertTrue(ttsFocusShouldDuck(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertFalse(ttsFocusShouldPause(AudioManager.AUDIOFOCUS_GAIN))
    }

    @Test
    fun `calls and permanent focus loss still pause speech`() {
        assertTrue(ttsFocusShouldPause(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
        assertTrue(ttsFocusShouldPause(AudioManager.AUDIOFOCUS_LOSS))
    }
}
