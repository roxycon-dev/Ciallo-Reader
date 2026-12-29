package com.example.data.listening

enum class ListeningPauseReason { User, FocusTransient, FocusLost, Noisy, SleepTimer, Error, Network }

internal sealed interface FocusAction {
    data class Pause(val reason: ListeningPauseReason, val keepFocus: Boolean) : FocusAction
    data class Resume(val rewindToClause: Boolean) : FocusAction
    data object None : FocusAction
}

internal data class FocusContext(
    val active: Boolean,
    val pauseReason: ListeningPauseReason?,
    val pausedAtElapsed: Long,
    val now: Long,
)

internal enum class FocusGrant { Granted, Delayed, Failed }
internal const val CLAUSE_REWIND_MS = 3_000L

// AudioManager's stable focus event values, kept here for JVM callers.
internal fun focusAction(change: Int, ctx: FocusContext): FocusAction = when {
    change == 1 && ctx.pauseReason == ListeningPauseReason.FocusTransient &&
        ctx.now - ctx.pausedAtElapsed in 0..600_000L ->
        FocusAction.Resume(ctx.now - ctx.pausedAtElapsed > CLAUSE_REWIND_MS)
    !ctx.active -> FocusAction.None
    change == -1 -> FocusAction.Pause(ListeningPauseReason.FocusLost, false)
    change == -2 || change == -3 -> FocusAction.Pause(ListeningPauseReason.FocusTransient, true)
    else -> FocusAction.None
}
