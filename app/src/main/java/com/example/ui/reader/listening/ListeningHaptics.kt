package com.example.ui.reader.listening

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import com.example.ui.feedback.HapticsGate

internal enum class ListeningHaptic { Toggle, Sentence, Chapter, Stop, Snap }

internal fun View.listeningHaptic(event: ListeningHaptic) {
    if (!HapticsGate.enabled) return
    val effect = when (event) {
        ListeningHaptic.Toggle -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP
        ListeningHaptic.Stop -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        ListeningHaptic.Sentence -> HapticFeedbackConstants.CLOCK_TICK
        ListeningHaptic.Chapter -> HapticFeedbackConstants.CONTEXT_CLICK
        ListeningHaptic.Snap -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK
    }
    performHapticFeedback(effect)
}
