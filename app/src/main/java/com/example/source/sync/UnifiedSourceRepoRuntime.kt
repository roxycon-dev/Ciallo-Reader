package com.example.source.sync

import android.content.Context
import android.os.SystemClock
import com.example.data.PreferencesManager
import com.example.source.WholeBookNovelSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object UnifiedSourceRepoRuntime {
    @Volatile
    private var controller: SourceCatalogSyncController? = null

    fun get(context: Context): SourceCatalogSyncController = controller ?: synchronized(this) {
        controller ?: create(context.applicationContext).also { controller = it }
    }

    private fun create(context: Context): SourceCatalogSyncController {
        val settings = context.getSharedPreferences("unified_source_repo_sync_v6", Context.MODE_PRIVATE)
        val prefs = PreferencesManager(context)
        val store = UnifiedSourceRepoStore(context)
        val fetcher = UnifiedSourceRepoFetcher(
            customManifestUrl = { prefs.unifiedSourceRepoUrl.takeIf { it.isNotBlank() } },
        )
        val backend = UnifiedSourceRepoBackend(context, store, fetcher)
        return SourceCatalogSyncController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            backend = backend,
            preferences = object : SourceCatalogSyncPreferences {
                override fun loadAutoSync(): Boolean = settings.getBoolean("auto_sync", true)
                override fun saveAutoSync(enabled: Boolean) {
                    settings.edit().putBoolean("auto_sync", enabled).apply()
                }
                override fun lastCheckedAt(): Long? = settings.getLong("last_check_ms", 0L).takeIf { it > 0L }
                override fun saveLastCheckedAt(value: Long) {
                    settings.edit().putLong("last_check_ms", value).apply()
                }
            },
            elapsedMillis = SystemClock::elapsedRealtime,
            wallMillis = System::currentTimeMillis,
        )
    }
}

internal class UnifiedSourceRepoBackend(
    private val context: Context,
    private val store: UnifiedSourceRepoStore,
    private val fetcher: UnifiedSourceRepoFetcher,
    private val publish: suspend (UnifiedRepoSnapshot) -> Unit = { snapshot ->
        WholeBookNovelSources.updateDynamicIds(snapshot.wholeBookNovelIds)
        if (snapshot.directRoutes != null) {
            com.example.source.network.DirectRouteRegistry.installRemote(snapshot.directRoutes)
        } else {
            com.example.source.network.DirectRouteRegistry.resetToBuiltIn()
        }
        UnifiedSourceRepoRegistry.install(snapshot)
    },
) : SourceCatalogSyncBackend {
    private val operations = Mutex()
    private var activatedDigest: String? = null

    override suspend fun restore(): SourceCatalogStatus? = operations.withLock {
        withContext(Dispatchers.IO) {
            store.loadActive()?.let { activate(it) }
        }
    }

    override suspend fun refresh(stillRequested: () -> Boolean): SourceCatalogRefresh? = operations.withLock {
        val fetched = withContext(Dispatchers.IO) {
            fetcher.fetch(store.loadActive(), store::cachedDirectRoutesBytes, store::cachedBlobBytes)
        }
        currentCoroutineContext().ensureActive()
        if (!stillRequested()) return@withLock null
        val previousDigest = activatedDigest
        val verified = withContext(Dispatchers.IO) {
            store.commit(fetched.manifestBytes, fetched.manifest, fetched.scriptsBySha, fetched.directRoutesBytes)
        }
        val status = activate(verified)
        SourceCatalogRefresh(status, verified.manifestDigest != previousDigest)
    }

    private suspend fun activate(verified: VerifiedUnifiedRepo): SourceCatalogStatus {
        val snapshot = UnifiedSourceMaterializer.buildSnapshot(context, verified)
        publish(snapshot)
        activatedDigest = verified.manifestDigest
        return SourceCatalogStatus(
            revision = snapshot.revision,
            managedSourceCount = snapshot.activeSources.size,
            appliedRuleCount = snapshot.pausedIds.size + snapshot.removedIds.size,
            repositorySourceCount = snapshot.totalEntries,
            displayVersion = snapshot.displayVersion,
        )
    }
}
