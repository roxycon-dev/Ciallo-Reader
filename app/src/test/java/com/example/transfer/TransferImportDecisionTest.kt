package com.example.transfer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class TransferImportDecisionTest {
    @Test fun recreatedHostFindsTheSameChoiceAndCompletesOnlyOnce() = runBlocking<Unit> {
        for (mode in listOf(ImportMode.MERGE, ImportMode.REPLACE)) {
            val decision = TransferImportDecision()
            val oldDialog = requireNotNull(decision.request(mode))
            val newDialog = requireNotNull(decision.pending)
            assertSame(oldDialog, newDialog)
            assertEquals(mode, newDialog.mode)
            assertFalse(decision.choose(ImportMode.MERGE))
            assertTrue(decision.finish(newDialog))
            assertFalse(decision.finish(oldDialog))
            assertNull(decision.pending)
            assertNull(decision.request(mode))
            assertEquals(mode, withTimeout(1_000) { decision.await() })
        }
    }

    @Test fun delayedDismissAndConfirmCannotReplaceANewerChoice() = runBlocking<Unit> {
        val decision = TransferImportDecision()
        val old = requireNotNull(decision.request(ImportMode.MERGE))
        decision.dismiss(old)
        val latest = requireNotNull(decision.request(ImportMode.REPLACE))
        decision.dismiss(old)
        assertSame(latest, decision.pending)
        assertFalse(decision.finish(old))
        assertTrue(decision.finish(latest))
        assertEquals(ImportMode.REPLACE, withTimeout(1_000) { decision.await() })
    }

    @Test fun cancelledReceiptDoesNotAuthorizeOrChangeNextReceipt() = runBlocking<Unit> {
        val old = TransferImportDecision()
        val prompt = requireNotNull(old.request(ImportMode.REPLACE))
        old.cancel()
        assertTrue(runCatching { old.await() }.exceptionOrNull() is CancellationException)
        assertNull(old.pending)
        assertFalse(old.finish(prompt))
        val next = TransferImportDecision()
        assertFalse(next.finish(prompt))
        assertTrue(next.choose(ImportMode.MERGE))
        assertFalse(next.choose(ImportMode.REPLACE))
        assertEquals(ImportMode.MERGE, withTimeout(1_000) { next.await() })
    }

    @Test fun stalePromptsDoNotMatchANewArchiveOrChangedPhase() {
        val preview = ArchivePreview("one", 1, emptyMap(), 0L, emptySet(), emptyList(), containsProtected = true)
        val state = TransferSessionState(TransferPhase.RECEIVED, incoming = true, preview = preview)
        assertTrue(state.matchesPrompt(state.copy(message = "Updated")))
        assertFalse(state.matchesPrompt(state.copy(preview = preview.copy(packageId = "two"))))
        assertFalse(state.matchesPrompt(state.copy(phase = TransferPhase.IMPORTING)))
        assertFalse(state.matchesPrompt(state.copy(incoming = false)))
    }
}
