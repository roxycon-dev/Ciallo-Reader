package com.example.source.sync

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Explicit development preview for one data-only repository bundle. Never registers or executes a source. */
internal class DevelopmentWholeSourceSync(
    private val root: File,
    private val developerBuild: Boolean,
    private val fetcher: DevelopmentSourceBundleFetcher = DevelopmentSourceBundleFetcher(),
    private val storeFactory: (File) -> WholeSourcePreviewStore = { WholeSourcePreviewStore(it) },
) {
    sealed interface Outcome {
        data object NotConfirmed : Outcome
        data class Installed(val snapshot: WholeSourcePreviewSnapshot, val verifiedArtifactCount: Int) : Outcome
        data class Failed(val errorType: String, val retained: WholeSourcePreviewSnapshot?) : Outcome
    }

    private val syncMutex = Mutex()

    /** Reads verified data-only state; no fetching or external access. */
    fun current(): WholeSourcePreviewSnapshot? =
        if (developerBuild) storeFactory(root).current() else null

    /** No automatic/startup path: callers must get an affirmative user choice for this refresh. */
    suspend fun manualSync(userOptIn: Boolean): Outcome {
        if (!developerBuild || !userOptIn) return Outcome.NotConfirmed
        return syncMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val bundle = fetcher.fetch()
                    currentCoroutineContext().ensureActive()
                    val snapshot = storeFactory(root).install(bundle)
                    Outcome.Installed(snapshot, verifiedArtifactCount = bundle.files.size + 1)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Outcome.Failed(e.javaClass.simpleName, runCatching { current() }.getOrNull())
                }
            }
        }
    }
}
