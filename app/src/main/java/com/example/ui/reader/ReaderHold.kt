package com.example.ui.reader

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.pointer.PointerInputChange

/** Main-thread gesture arbitration. Ownership is sticky until a *new down*, even
 * if the selection sheet closes or the callback changes before the finger lifts. */
internal class ReaderHold(
    val selectionEnabled: Boolean = true,
    private val selectionHoldMs: Int = 0,
) {
    // A real text hit reserves only the long press. Short taps and swipes still
    // reach the page controller, even when the selection delay exceeds 1 second.
    private var textId = Long.MIN_VALUE
    private var textStarted = Long.MIN_VALUE

    fun selectionMillis(system: Long): Long =
        if (selectionHoldMs > 0) selectionHoldMs.toLong() else system

    fun reserveText(down: PointerInputChange) {
        textId = down.id.value
        textStarted = down.uptimeMillis
    }

    fun textReserved(down: PointerInputChange): Boolean =
        selectionEnabled && textId == down.id.value && textStarted == down.uptimeMillis

    fun ignorePendingRelease(down: PointerInputChange, upAt: Long, system: Long): Boolean =
        textReserved(down) && upAt - down.uptimeMillis >= minOf(system, selectionMillis(system))

    private var id = Long.MIN_VALUE
    private var started = Long.MIN_VALUE

    fun claimed(pointer: Long, downAt: Long) = id == pointer && started == downAt
    fun claim(pointer: Long, downAt: Long): Boolean {
        if (claimed(pointer, downAt)) return false
        id = pointer
        started = downAt
        return true
    }

    fun claimed(down: PointerInputChange) = claimed(down.id.value, down.uptimeMillis)
    fun claim(down: PointerInputChange) = claim(down.id.value, down.uptimeMillis)
}

internal val LocalReaderHold = compositionLocalOf<ReaderHold?> { null }

// The page preview respects accessibility timing, independently of the text delay.
internal fun scrubHoldMillis(selectionMillis: Long): Long = maxOf(1000L, selectionMillis + 50L)

@androidx.compose.runtime.Composable
internal fun rememberReaderHold(prefs: com.example.data.PreferencesManager, chapter: Any?, bookId: Int? = null): ReaderHold {
    val policy = rememberSelectionPolicy(prefs)
    return androidx.compose.runtime.remember(prefs, chapter, bookId, policy) {
        ReaderHold(policy.enabled, policy.delayMs)
    }
}
