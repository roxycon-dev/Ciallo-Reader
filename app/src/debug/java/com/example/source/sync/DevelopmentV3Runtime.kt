package com.example.source.sync

import android.content.Context
import com.example.BuildConfig
import java.io.File
import java.io.IOException
import java.net.Proxy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

/** A separately confirmed development channel; no release or startup subscriber. */
internal class DevelopmentV3Runtime(
    storage: SourceCatalogStorage,
    private val developerBuild: Boolean,
    fetcher: SourceCatalogFetcher,
    transport: ManagedPublicDocumentTransport = ManagedPublicHtmlTransport,
    developmentEngine: Int = 3,
) {
    private val operations = Mutex()
    private val store = SourceCatalogStore(
            storage,
            SourceCatalogVerifier(
                engine = developmentEngine, schema = 3, channel = "development",
                decodeWithApprovals = { rows, approvals ->
                    ManagedSourceCatalogDecoder.decodeV3(rows, approvals, transport, developmentEngine)
                },
                decodeSources = { error("Missing development approval records") },
            ),
            preservesIdentities = { previous, candidate -> candidate.preservesIdsFrom(previous) },
            permitsFallback = { older, candidate -> candidate.permitsDevelopmentFallbackTo(older) },
    )
    private val channelFetcher = fetcher
    private fun makeBackend() = ManagedRuntimeCatalogBackend(store, channelFetcher,
        publish = { ManagedSourceCatalogRegistry.installDevelopment(it) })
    private var backend = makeBackend()

    suspend fun manualSync(userConfirmed: Boolean): SourceCatalogRefresh? =
        if (developerBuild && userConfirmed) operations.withLock { backend.refresh { true } } else null

    suspend fun restore(userConfirmed: Boolean): SourceCatalogStatus? =
        if (developerBuild && userConfirmed) operations.withLock {
            // No authorized cached frame: discard stale in-memory dev routes too.
            backend.restore() ?: run {
                ManagedSourceCatalogRegistry.disableDevelopment()
                backend = makeBackend()
                null
            }
        } else null

    suspend fun disable() {
        if (developerBuild) operations.withLock {
            ManagedSourceCatalogRegistry.disableDevelopment()
            backend = makeBackend()
        }
    }

    companion object {
        @Volatile private var instance: DevelopmentV3Runtime? = null
        fun get(context: Context): DevelopmentV3Runtime = instance ?: synchronized(this) {
            instance ?: DevelopmentV3Runtime(
                AndroidSourceCatalogStorage(File(context.applicationContext.noBackupFilesDir, "development-source-runtime-engine-4.json")),
                BuildConfig.DEBUG,
                DevelopmentV3GitHubFetcher,
                developmentEngine = 4,
            ).also { instance = it }
        }
    }
}

private object DevelopmentV3GitHubFetcher : SourceCatalogFetcher {
    // Home of the reviewed developer channel, not the archive or production directory.
    private const val URL = "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/" +
        "refs/heads/migration/full-source-38/runtime-v3/engine-4/catalog.json"

    private val client = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(28, TimeUnit.SECONDS)
        .build()

    override fun fetch(): ByteArray {
        val req = Request.Builder().url(URL).get()
            .header("Accept", "application/json,text/plain").header("Accept-Encoding", "identity").build()
        return client.newCall(req).execute().use { reply ->
            if (reply.code != 200 || reply.request.url != req.url)
                throw SourceCatalogRejected(SourceCatalogRejectReason.HTTP_STATUS, reply.code)
            if (reply.header("Content-Encoding")?.equals("identity", ignoreCase = true) == false)
                throw IOException("Unexpected development rule encoding")
            val body = reply.body ?: throw IOException("No development rule catalog")
            if (body.contentLength() > SourceCatalogLimits.PAYLOAD) throw SourceCatalogRejected(SourceCatalogRejectReason.TOO_LARGE)
            body.byteStream().use { it.readCatalogBounded(SourceCatalogLimits.PAYLOAD) }
        }
    }
}
