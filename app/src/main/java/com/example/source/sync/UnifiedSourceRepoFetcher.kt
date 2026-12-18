package com.example.source.sync

import com.example.source.SharedHttpTransport
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class FetchedUnifiedRepo(
    val manifestBytes: ByteArray,
    val manifest: UnifiedSourceRepoManifest,
    val scriptsBySha: Map<String, ByteArray>,
)

/**
 * Fetches `v6/manifest.json` and referenced JS blobs across GitHub & jsDelivr mirrors
 * with strict size bounds and SHA-256 verification.
 */
internal class UnifiedSourceRepoFetcher(
    private val client: Call.Factory = defaultClient(),
    private val customManifestUrl: () -> String? = { null },
) {
    fun fetch(
        cachedBlobProvider: (sha256: String, expectedSize: Int) -> ByteArray?,
    ): FetchedUnifiedRepo {
        val baseCandidates = buildBaseCandidates()
        val (winningBase, manifestBytes, manifest) = fetchManifest(baseCandidates)
        val orderedBases = listOf(winningBase) + baseCandidates.filterNot { it == winningBase }
        val scripts = HashMap<String, ByteArray>()
        for (entry in manifest.sources) {
            if (entry.runtime != UnifiedSourceRuntime.JS || entry.status == UnifiedSourceStatus.REMOVED) continue
            val sha = entry.sha256 ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            if (scripts.containsKey(sha)) continue
            val cached = cachedBlobProvider(sha, entry.size)
            if (cached != null) {
                scripts[sha] = cached
                continue
            }
            val relPath = entry.scriptPath ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            scripts[sha] = fetchVerifiedScript(orderedBases, relPath, sha, entry.size)
        }
        return FetchedUnifiedRepo(manifestBytes, manifest, scripts)
    }

    private fun buildBaseCandidates(): List<String> {
        val custom = customManifestUrl()?.trim().orEmpty()
            .takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?.removeSuffix("/manifest.json")
            ?.trimEnd('/')
        return if (custom != null) {
            listOf(custom) + MIRROR_BASES
        } else {
            MIRROR_BASES
        }.distinct()
    }

    private fun fetchManifest(baseCandidates: List<String>): Triple<String, ByteArray, UnifiedSourceRepoManifest> {
        var lastFailure: SourceCatalogSyncFailure = SourceCatalogSyncFailure.Unavailable
        for (base in baseCandidates) {
            val url = "$base/manifest.json"
            try {
                val bytes = getBytes(url, UnifiedSourceRepoCodec.MAX_MANIFEST_BYTES)
                val manifest = UnifiedSourceRepoCodec.decode(bytes)
                return Triple(base, bytes, manifest)
            } catch (e: SourceCatalogSyncException) {
                lastFailure = e.failure
            }
        }
        throw SourceCatalogSyncException(lastFailure)
    }

    private fun fetchVerifiedScript(
        baseCandidates: List<String>,
        relativePath: String,
        expectedSha256: String,
        expectedSize: Int,
    ): ByteArray {
        val cleanRel = relativePath.trimStart('/')
        var lastFailure: SourceCatalogSyncFailure = SourceCatalogSyncFailure.Unavailable
        for (base in baseCandidates) {
            val url = "$base/$cleanRel"
            try {
                val bytes = getBytes(url, UnifiedSourceRepoCodec.MAX_SCRIPT_BYTES)
                if (!UnifiedSourceRepoCodec.isValidScript(bytes, expectedSha256, expectedSize)) {
                    lastFailure = SourceCatalogSyncFailure.InvalidCatalog
                    continue
                }
                return bytes
            } catch (e: SourceCatalogSyncException) {
                lastFailure = e.failure
            }
        }
        throw SourceCatalogSyncException(lastFailure)
    }

    private fun getBytes(url: String, maxBytes: Int): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json, application/javascript, text/plain")
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code != 200) {
                    throw SourceCatalogSyncException(SourceCatalogSyncFailure.Unavailable)
                }
                val body = response.body ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.Unavailable)
                if (body.contentLength() > maxBytes) {
                    throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
                }
                return body.byteStream().use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) {
                            throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
                        }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
            }
        } catch (e: SourceCatalogSyncException) {
            throw e
        } catch (e: InterruptedIOException) {
            val failure = if (e is SocketTimeoutException) SourceCatalogSyncFailure.Timeout
            else SourceCatalogSyncFailure.Offline
            throw SourceCatalogSyncException(failure)
        } catch (e: UnknownHostException) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.Offline)
        } catch (_: IOException) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.Offline)
        }
    }

    companion object {
        val MIRROR_BASES = listOf(
            "https://fastly.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://cdn.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://gcore.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/refs/heads/main/v6",
        )

        private fun defaultClient(): OkHttpClient = SharedHttpTransport.builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .followRedirects(true)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
