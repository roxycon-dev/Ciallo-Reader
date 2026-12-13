package com.example.transfer

import kotlinx.coroutines.CompletableDeferred

/** One receipt only. Keep the chosen mode in memory across an Activity
 * recreation. No PIN, authorization, archive or saved-instance state here.
 * Ticket identity also fences delayed callbacks from a dismissed dialog. */
internal class TransferImportDecision {
    class PinPrompt internal constructor(val mode: ImportMode)

    private val result = CompletableDeferred<ImportMode>()
    @Volatile
    var pending: PinPrompt? = null
        private set

    @Synchronized fun request(mode: ImportMode): PinPrompt? {
        if (!result.isActive) return null
        return PinPrompt(mode).also { pending = it }
    }

    @Synchronized fun dismiss(prompt: PinPrompt) {
        if (pending === prompt) pending = null
    }

    @Synchronized fun finish(prompt: PinPrompt): Boolean {
        if (pending !== prompt) return false
        pending = null
        return result.complete(prompt.mode)
    }

    @Synchronized fun choose(mode: ImportMode): Boolean = pending == null && result.complete(mode)

    @Synchronized fun cancel() {
        pending = null
        result.cancel()
    }

    suspend fun await(): ImportMode = result.await()
}

internal fun TransferSessionState.matchesPrompt(other: TransferSessionState): Boolean =
    phase == other.phase && incoming == other.incoming && peer?.id == other.peer?.id &&
        verificationCode == other.verificationCode && preview?.packageId == other.preview?.packageId
