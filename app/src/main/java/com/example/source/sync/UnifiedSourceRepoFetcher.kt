package com.example.source.sync

import com.example.BuildConfig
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
    val directRoutesBytes: ByteArray? = null,
)

/**
 * Fetches `v6/manifest.json` and referenced JS blobs across GitHub & jsDelivr mirrors
 * with strict size bounds and SHA-256 verification.
 */
internal class UnifiedSourceRepoFetcher(
    private val client: Call.Factory = defaultClient(),
    private val customManifestUrl: () -> String? = { null },
    private val manifestCacheBuster: () -> String? = { (System.currentTimeMillis() / 1000L).toString() },
) {
    fun fetch(
        installed: VerifiedUnifiedRepo? = null,
        cachedDirectRoutesProvider: (sha256: String, expectedSize: Int) -> ByteArray? = { _, _ -> null },
        cachedBlobProvider: (sha256: String, expectedSize: Int) -> ByteArray?,
    ): FetchedUnifiedRepo {
        val custom = customManifestUrl()?.trim().orEmpty().takeIf {
            it.startsWith("https://") || it.startsWith("http://")
        }
        val baseCandidates = buildBaseCandidates(custom)
        var lastFailure: SourceCatalogSyncFailure = SourceCatalogSyncFailure.Unavailable
        val failedManifestDigests = HashSet<String>()
        for ((index, manifestBase) in baseCandidates.withIndex()) {
            var manifestDigest: String? = null
            try {
                val manifestBytes = getBytes(manifestUrl(manifestBase), UnifiedSourceRepoCodec.MAX_MANIFEST_BYTES)
                manifestDigest = UnifiedSourceRepoCodec.sha256Hex(manifestBytes)
                if (manifestDigest in failedManifestDigests) {
                    continue
                }
                val manifest = UnifiedSourceRepoCodec.decode(manifestBytes)
                if (custom == null && installed != null &&
                    (manifest.revision < installed.manifest.revision ||
                        (manifest.revision == installed.manifest.revision && manifestDigest != installed.manifestDigest))
                ) continue
                if (custom == null && installed?.manifest?.directRoutes != null && manifest.directRoutes != null &&
                    manifest.directRoutes.revision < installed.manifest.directRoutes.revision
                ) continue
                if (custom == null && installed != null &&
                    manifest.revision == installed.manifest.revision &&
                    manifestDigest == installed.manifestDigest
                ) {
                    val peers = baseCandidates.drop(index + 1).take(3)
                    val newerCandidates = probeNewerManifests(
                        peers = peers,
                        installed = installed,
                        failedManifestDigests = failedManifestDigests,
                    )
                    for (candidate in newerCandidates) {
                        try {
                            return materialize(
                                manifestBase = candidate.base,
                                baseCandidates = baseCandidates,
                                manifestBytes = candidate.bytes,
                                manifest = candidate.manifest,
                                cachedDirectRoutesProvider = cachedDirectRoutesProvider,
                                cachedBlobProvider = cachedBlobProvider,
                            )
                        } catch (e: SourceCatalogSyncException) {
                            if (e.failure == SourceCatalogSyncFailure.InvalidCatalog) {
                                failedManifestDigests += candidate.digest
                            }
                            lastFailure = e.failure
                        }
                    }
                }
                return materialize(
                    manifestBase = manifestBase,
                    baseCandidates = baseCandidates,
                    manifestBytes = manifestBytes,
                    manifest = manifest,
                    cachedDirectRoutesProvider = cachedDirectRoutesProvider,
                    cachedBlobProvider = cachedBlobProvider,
                )
            } catch (e: SourceCatalogSyncException) {
                if (manifestDigest != null && e.failure == SourceCatalogSyncFailure.InvalidCatalog) {
                    failedManifestDigests += manifestDigest
                }
                lastFailure = e.failure
            }
        }
        throw SourceCatalogSyncException(lastFailure)
    }

    private data class ManifestCandidate(
        val base: String,
        val bytes: ByteArray,
        val digest: String,
        val manifest: UnifiedSourceRepoManifest,
    )

    private fun probeNewerManifests(
        peers: List<String>,
        installed: VerifiedUnifiedRepo,
        failedManifestDigests: Set<String>,
    ): List<ManifestCandidate> {
        if (peers.isEmpty()) return emptyList()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(peers.size)
        val completion = java.util.concurrent.ExecutorCompletionService<ManifestCandidate?>(pool)
        val newer = ArrayList<ManifestCandidate>()
        try {
            for (peerBase in peers) {
                completion.submit {
                    try {
                        val bytes = getBytes(manifestUrl(peerBase), UnifiedSourceRepoCodec.MAX_MANIFEST_BYTES)
                        val digest = UnifiedSourceRepoCodec.sha256Hex(bytes)
                        if (digest in failedManifestDigests) return@submit null
                        val parsed = UnifiedSourceRepoCodec.decode(bytes)
                        if (parsed.revision <= installed.manifest.revision) return@submit null
                        if (installed.manifest.directRoutes != null && parsed.directRoutes != null &&
                            parsed.directRoutes.revision < installed.manifest.directRoutes.revision
                        ) return@submit null
                        ManifestCandidate(peerBase, bytes, digest, parsed)
                    } catch (_: SourceCatalogSyncException) {
                        null
                    }
                }
            }
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(3_500L)
            repeat(peers.size) {
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) return@repeat
                val future = try {
                    completion.poll(remainingNanos, TimeUnit.NANOSECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@repeat
                } ?: return@repeat
                val candidate = try {
                    future.get()
                } catch (_: Exception) {
                    null
                }
                if (candidate != null) newer += candidate
            }
        } finally {
            pool.shutdownNow()
        }
        return newer.sortedByDescending { it.manifest.revision }
    }

    private fun materialize(
        manifestBase: String,
        baseCandidates: List<String>,
        manifestBytes: ByteArray,
        manifest: UnifiedSourceRepoManifest,
        cachedDirectRoutesProvider: (sha256: String, expectedSize: Int) -> ByteArray?,
        cachedBlobProvider: (sha256: String, expectedSize: Int) -> ByteArray?,
    ): FetchedUnifiedRepo {
        val orderedBases = listOf(manifestBase) + baseCandidates.filterNot { it == manifestBase }
        val scripts = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val toDownload = LinkedHashMap<String, Pair<String, Int>>()
        for (entry in manifest.sources) {
            if (entry.runtime != UnifiedSourceRuntime.JS || entry.status == UnifiedSourceStatus.REMOVED) continue
            val sha = entry.sha256 ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            if (scripts.containsKey(sha) || toDownload.containsKey(sha)) continue
            val cached = cachedBlobProvider(sha, entry.size)
            if (cached != null) {
                scripts[sha] = cached
                continue
            }
            val relPath = entry.scriptPath ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            toDownload[sha] = relPath to entry.size
        }
        if (toDownload.size <= 1) {
            for ((sha, meta) in toDownload) {
                scripts[sha] = fetchVerifiedScript(orderedBases, meta.first, sha, meta.second)
            }
        } else {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(6, toDownload.size))
            try {
                val futures = toDownload.entries.map { (sha, meta) ->
                    sha to pool.submit<ByteArray> {
                        fetchVerifiedScript(orderedBases, meta.first, sha, meta.second)
                    }
                }
                for ((sha, future) in futures) {
                    try {
                        scripts[sha] = future.get()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        throw (e.cause as? SourceCatalogSyncException)
                            ?: SourceCatalogSyncException(SourceCatalogSyncFailure.Unavailable)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw SourceCatalogSyncException(SourceCatalogSyncFailure.Offline)
                    }
                }
            } finally {
                pool.shutdownNow()
            }
        }
        val directRoutesBytes = manifest.directRoutes?.let { ref ->
            val cached = cachedDirectRoutesProvider(ref.sha256, ref.size)
            if (cached != null && UnifiedSourceRepoCodec.isValidDirectRoutes(cached, ref) != null) {
                cached
            } else {
                fetchVerifiedDirectRoutes(orderedBases, ref)
            }
        }
        return FetchedUnifiedRepo(manifestBytes, manifest, scripts, directRoutesBytes)
    }

    private fun manifestUrl(base: String): String {
        val raw = "$base/manifest.json"
        val token = manifestCacheBuster()?.trim()?.takeIf { it.isNotEmpty() } ?: return raw
        val sep = if ('?' in raw) '&' else '?'
        return "${raw}${sep}t=$token"
    }

    private fun buildBaseCandidates(customManifest: String?): List<String> {
        val custom = customManifest?.removeSuffix("/manifest.json")?.trimEnd('/')
        return if (custom != null) {
            listOf(custom) + MIRROR_BASES
        } else {
            MIRROR_BASES
        }.distinct()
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

    private fun fetchVerifiedDirectRoutes(
        baseCandidates: List<String>,
        ref: UnifiedDirectRoutesRef,
    ): ByteArray {
        val cleanRel = ref.path.trimStart('/')
        var lastFailure: SourceCatalogSyncFailure = SourceCatalogSyncFailure.Unavailable
        for (base in baseCandidates) {
            val url = "$base/$cleanRel"
            try {
                val bytes = getBytes(url, com.example.source.network.DirectRouteCodec.MAX_BYTES)
                if (UnifiedSourceRepoCodec.isValidDirectRoutes(bytes, ref) == null) {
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
            .header("User-Agent", "CialloReader/${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/json, application/javascript, text/plain")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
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
        } catch (e: IOException) {
            val failure = if (e.cause is SocketTimeoutException) SourceCatalogSyncFailure.Timeout
            else SourceCatalogSyncFailure.Offline
            throw SourceCatalogSyncException(failure)
        }
    }

    companion object {
        // 国内免 VPN 直连可达的高速镜像优先，海外直连作兜底
        val MIRROR_BASES = listOf(
            "https://gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/v6",
            "https://roxycon-dev.github.io/Ciallo-Reader-Sources/v6",
            "https://hk.gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/v6",
            "https://cdn.jsdmirror.com/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://cdn.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://testingcf.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://fastly.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://jsd.onmicrosoft.cn/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://gcore.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6",
            "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/refs/heads/main/v6",
        )

        private fun defaultClient(): OkHttpClient = SharedHttpTransport.builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .followRedirects(true)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
