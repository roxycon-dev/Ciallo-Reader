package com.example.source.sync

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object SourceCatalogRuntime {
    private const val KEY_ID = "stable-rsa-2026-01"
    private const val PUBLIC_SPKI = "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAsmbhBoKMm1rPvTjV9Nu7oyxlmPl6PM6XGJ5mkx1OxdjGGRal8Qlf+HeBUYmIdMsT0ZVERW+pKWlgaxDoT/yiQ0dXlH04jyGeO52IGS3bf8PbNtuUnLxR30qE7LZEg7GT5RgYchCZRY9II75b7zEYQ2OsJDJfuCi4tfHToyRTK+DK8/3O00FHDb5/9NwhjpYwUZ3NQFSUGCedV885zetOrEoRdeVpJm1gS90Li8unzUwI2i7tADztCYPbyAAQxA1duE8rbqMTVw1xJb3KAAoiIDtFN39ZZB1PQmJsM8qhtad6DB/91czUSQK3zW3hxqdwa9XGw1T35SHSKU2RnG69+icGeV2e5PQ8RiEN/a3nXtM0YVf7GdsQ2jCbN7uTSvXcnMik0LJahRxbNmJYfxRnKxX6iYdZpTlPwRY5n/Hd3GOmFQmhBk9km9N2dnnh10SQg8XIyPcRrxDqCFkxWqb35GU+5ed4qI9ny91chd5NSXoQPNh5NFh3LdQ6hjbC5TeBAgMBAAE="

    @Volatile private var controller: SourceCatalogSyncController? = null

    fun get(context: Context): SourceCatalogSyncController = controller ?: synchronized(this) {
        controller ?: create(context.applicationContext).also { controller = it }
    }

    private fun create(context: Context): SourceCatalogSyncController {
        val settings = context.getSharedPreferences("official_source_catalog_sync", Context.MODE_PRIVATE)
        val backend = AppSourceCatalogBackend(context)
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
            wallMillis = System::currentTimeMillis
        )
    }

    private class AppSourceCatalogBackend(context: Context) : SourceCatalogSyncBackend {
        private val store by lazy {
            val key = KeyFactory.getInstance("RSA")
                .generatePublic(X509EncodedKeySpec(Base64.decode(PUBLIC_SPKI, Base64.NO_WRAP)))
            SourceCatalogStore(
                AndroidSourceCatalogStorage(File(context.noBackupFilesDir, "official-source-catalog-v1.json")),
                SourceCatalogVerifier(
                    trustedKeys = mapOf(KEY_ID to key),
                    decodeSources = ManagedSourceCatalogDecoder::decode
                )
            )
        }
        private val fetcher by lazy { GitHubSourceCatalogFetcher() }

        override suspend fun restore(): SourceCatalogStatus? = withContext(Dispatchers.IO) {
            val current = try { store.current() } catch (_: IOException) { null }
            current?.let {
                ManagedSourceCatalogRegistry.install(it.sources)
                SourceCatalogStatus(it.revision, it.sources.sources.size, it.sources.appliedRuleCount)
            }
        }

        override suspend fun refresh(stillRequested: () -> Boolean): SourceCatalogRefresh? =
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
                // Publish the complete, verified and committed snapshot; never persist in source/user settings.
                ManagedSourceCatalogRegistry.install(installed.catalog.sources)
                SourceCatalogRefresh(
                    SourceCatalogStatus(installed.catalog.revision, installed.catalog.sources.sources.size, installed.catalog.sources.appliedRuleCount),
                    installed.changed
                )
            }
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
        SourceCatalogRejectReason.UNTRUSTED_KEY, SourceCatalogRejectReason.BAD_SIGNATURE,
        SourceCatalogRejectReason.INVALID_SOURCES, SourceCatalogRejectReason.ROLLBACK,
        SourceCatalogRejectReason.EQUIVOCATION -> SourceCatalogSyncFailure.InvalidCatalog
        else -> SourceCatalogSyncFailure.Unavailable
    }
}
