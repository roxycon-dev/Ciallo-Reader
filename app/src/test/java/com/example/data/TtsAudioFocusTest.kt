package com.example.data

import android.media.AudioManager
import com.example.data.listening.FocusAction
import com.example.data.listening.FocusContext
import com.example.data.listening.ListeningPauseReason
import com.example.data.listening.focusAction
import org.junit.Assert.assertEquals
import org.junit.Test

class TtsAudioFocusTest {
    private val active = FocusContext(active = true, pauseReason = null, pausedAtElapsed = 0, now = 10)

    @Test fun notificationFocusLossPausesSpeech() {
        assertEquals(FocusAction.Pause(ListeningPauseReason.FocusTransient, true),
            focusAction(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, active))
        assertEquals(FocusAction.None, focusAction(AudioManager.AUDIOFOCUS_GAIN, active))
    }

    @Test fun callsRetainFocusRegistrationAndPermanentLossReleasesIt() {
        assertEquals(FocusAction.Pause(ListeningPauseReason.FocusTransient, true),
            focusAction(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, active))
        assertEquals(FocusAction.Pause(ListeningPauseReason.FocusLost, false),
            focusAction(AudioManager.AUDIOFOCUS_LOSS, active))
    }
}
