package com.example.source.sync

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object SourceCatalogRuntime {
    @Volatile private var controller: SourceCatalogSyncController? = null

    fun get(context: Context): SourceCatalogSyncController = controller ?: synchronized(this) {
        controller ?: create(context.applicationContext).also { controller = it }
    }

    private fun create(context: Context): SourceCatalogSyncController {
        val settings = context.getSharedPreferences("official_source_catalog_sync", Context.MODE_PRIVATE)
        val runtimeFetcher = GitHubSourceCatalogFetcher(runtime = true)
        val backend = ManagedRuntimeCatalogBackend(
            // Keep the last v1 cache available on first startup without hitting the old network channel.
            store = SourceCatalogStore(
                AndroidSourceCatalogStorage(File(context.noBackupFilesDir, "official-source-catalog-runtime-v5.json")),
                ManagedSourceCatalogDecoder.stableVerifier(),
                permitsFallback = { older, candidate -> candidate.permitsDevelopmentFallbackTo(older) &&
                    older.pausedSourceIds.containsAll(candidate.pausedSourceIds) },
                preservesIdentities = { previous, candidate -> candidate.preservesIdsFrom(previous) },
            ),
            fetcher = runtimeFetcher,
            versionMetadata = RuntimeCatalogVersionMetadata(
                AndroidSourceCatalogStorage(File(context.noBackupFilesDir, "official-source-catalog-runtime-v5-version.json")),
                SourceCatalogFetcher(runtimeFetcher::fetchRuntimeVersion),
            ),
            legacyStore = SourceCatalogStore(
                AndroidSourceCatalogStorage(File(context.noBackupFilesDir, "official-source-catalog-public.json")),
                SourceCatalogVerifier(decodeSources = ManagedSourceCatalogDecoder::decode),
            ),
        )
        return SourceCatalogSyncController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            backend = backend,
            preferences = object : SourceCatalogSyncPreferences {
                override fun loadAutoSync(): Boolean = settings.getBoolean("auto_sync", true)
                override fun saveAutoSync(enabled: Boolean) {
                    settings.edit().putBoolean("auto_sync", enabled).apply()
                }
                override fun lastCheckedAt(): Long? = settings.getLong("last_runtime_check_ms", 0L).takeIf { it > 0L }
                override fun saveLastCheckedAt(value: Long) {
                    settings.edit().putLong("last_runtime_check_ms", value).apply()
                }
            },
            elapsedMillis = SystemClock::elapsedRealtime,
            wallMillis = System::currentTimeMillis
        )
    }

}

/** The same store -> activation pipeline is used by App startup/updates and integration tests. */
internal class ManagedRuntimeCatalogBackend(
    private val store: SourceCatalogStore<ManagedSourceCatalog>,
    private val fetcher: SourceCatalogFetcher,
    private val legacyStore: SourceCatalogStore<ManagedSourceCatalog>? = null,
    private val versionMetadata: RuntimeCatalogVersionMetadata? = null,
    private val publish: suspend (ManagedSourceCatalog) -> Unit = { ManagedSourceCatalogRegistry.install(it) },
) : SourceCatalogSyncBackend {
    private val operations = Mutex()
    private var activatedDigest: String? = null

    override suspend fun restore(): SourceCatalogStatus? = operations.withLock {
        withContext(Dispatchers.IO) {
            fun readCache(candidate: SourceCatalogStore<ManagedSourceCatalog>?): VerifiedSourceCatalog<ManagedSourceCatalog>? =
                try { candidate?.current() } catch (_: IOException) { null }
            readCache(store)?.let { activate(it, versionChannel = true) }
                ?: readCache(legacyStore)?.let { activate(it, versionChannel = false) }
        }
    }

    override suspend fun refresh(stillRequested: () -> Boolean): SourceCatalogRefresh? = operations.withLock {
        withContext(Dispatchers.IO) {
            if (!stillRequested()) return@withContext null
            val bytes = try {
                fetcher.fetch()
            } catch (exception: IOException) {
                throw SourceCatalogSyncException(exception.toSyncFailure())
            }
            currentCoroutineContext().ensureActive()
            if (!stillRequested()) return@withContext null
            val installed = try {
                store.installIfRequested(bytes, stillRequested) ?: return@withContext null
            } catch (exception: SourceCatalogRejected) {
                throw SourceCatalogSyncException(exception.toSyncFailure())
            } catch (_: IOException) {
                throw SourceCatalogSyncException(SourceCatalogSyncFailure.Storage)
            }
            SourceCatalogRefresh(activate(installed.catalog, versionChannel = true, fetchVersion = true), installed.changed)
        }
    }

    private suspend fun activate(
        catalog: VerifiedSourceCatalog<ManagedSourceCatalog>,
        versionChannel: Boolean,
        fetchVersion: Boolean = false,
    ): SourceCatalogStatus {
        val managed = catalog.sources
        if (activatedDigest != catalog.payloadSha256Hex) {
            publish(managed)
            activatedDigest = catalog.payloadSha256Hex
        }
        // Activate verified rules before any optional network operation. Cache restoration is
        // network-free, and the old v1 channel never consumes v5 metadata.
        val displayVersion = if (!versionChannel) null
            else if (fetchVersion) versionMetadata?.refresh(catalog)
            else versionMetadata?.cached(catalog)
        return SourceCatalogStatus(
            catalog.revision, managed.sources.size, managed.appliedRuleCount,
            managed.publicSources.count { it.id !in managed.pausedSourceIds },
            displayVersion = displayVersion,
        )
    }
}

private fun IOException.toSyncFailure(): SourceCatalogSyncFailure {
    val chain = generateSequence<Throwable>(this) { it.cause }.take(5).toList()
    if (chain.any { it is UnknownHostException }) return SourceCatalogSyncFailure.Offline
    if (chain.any { it is SocketTimeoutException || (it is InterruptedIOException && it.message?.contains("timeout", ignoreCase = true) == true) }) return SourceCatalogSyncFailure.Timeout
    return when ((this as? SourceCatalogRejected)?.reason) {
        SourceCatalogRejectReason.INCOMPATIBLE -> SourceCatalogSyncFailure.IncompatibleCatalog
        SourceCatalogRejectReason.STORAGE -> SourceCatalogSyncFailure.Storage
        SourceCatalogRejectReason.TOO_LARGE, SourceCatalogRejectReason.MALFORMED,
        SourceCatalogRejectReason.INVALID_SOURCES, SourceCatalogRejectReason.ROLLBACK,
        SourceCatalogRejectReason.EQUIVOCATION -> SourceCatalogSyncFailure.InvalidCatalog
        else -> SourceCatalogSyncFailure.Unavailable
    }
}
