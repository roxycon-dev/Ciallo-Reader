package com.example.data.listening

import kotlin.math.PI
import kotlin.math.sin

enum class SleepMode { Off, Minutes, EndOfChapter }
data class SleepTimerState(
    val mode: SleepMode = SleepMode.Off,
    val totalMs: Long = 0,
    val remainingMs: Long = 0,
    val runningSince: Long? = null,
    val fading: Boolean = false,
) {
    fun remaining(now: Long): Long =
        (remainingMs - (runningSince?.let { (now - it).coerceAtLeast(0) } ?: 0)).coerceAtLeast(0)
}

internal class SleepTimerMachine(private val clock: () -> Long) {
    var state = SleepTimerState()
        private set
    private var playing = false
    private var nextChapter = false

    fun start(minutes: Int, now: Long = clock()) {
        state = when {
            minutes > 0 -> (minutes * 60_000L).let {
                SleepTimerState(SleepMode.Minutes, it, it, now.takeIf { playing })
            }
            minutes == -1 -> SleepTimerState(SleepMode.EndOfChapter)
            else -> SleepTimerState()
        }
    }

    fun extend(ms: Long, now: Long = clock()) {
        if (state.mode != SleepMode.Minutes || ms <= 0) return
        val remaining = remaining(now) + ms
        state = state.copy(totalMs = state.totalMs + ms, remainingMs = remaining,
            runningSince = now.takeIf { playing }, fading = remaining <= 10_000)
    }

    fun onPlay(now: Long = clock()) {
        playing = true
        if (state.mode == SleepMode.Minutes && state.runningSince == null) state = state.copy(runningSince = now)
    }

    fun onPause(now: Long = clock()) {
        playing = false
        state = state.copy(remainingMs = remaining(now), runningSince = null, fading = false)
    }

    fun remaining(now: Long = clock()): Long = state.remaining(now)
    fun fadeVolume(now: Long = clock()): Float = if (state.mode != SleepMode.Minutes) 1f
        else sin(PI / 2 * (remaining(now) / 10_000.0).coerceIn(0.0, 1.0)).toFloat()

    fun tick(now: Long = clock()): Boolean {
        if (state.runningSince == null || state.mode != SleepMode.Minutes) return false
        val remaining = remaining(now)
        state = if (remaining == 0L) SleepTimerState() else state.copy(fading = remaining <= 10_000)
        return remaining == 0L
    }

    fun onChapterEnd(): Boolean {
        if (state.mode != SleepMode.EndOfChapter) return false
        state = SleepTimerState()
        nextChapter = true
        return true
    }

    fun consumeNextChapter(): Boolean = nextChapter.also { nextChapter = false }

    fun restore(restored: SleepTimerState, now: Long = clock()) {
        state = restored.copy(runningSince = now.takeIf { playing && restored.mode == SleepMode.Minutes }, fading = false)
    }
}
