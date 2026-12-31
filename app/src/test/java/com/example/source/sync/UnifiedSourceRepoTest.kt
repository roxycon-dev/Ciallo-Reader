package com.example.source.sync

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.BookSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.WholeBookNovelSources
import com.example.source.js.JsComicSource
import com.example.source.js.JsSourceKind
import com.example.source.network.DirectRouteRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnifiedSourceRepoTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        WholeBookNovelSources.updateDynamicIds(emptySet())
        UnifiedSourceRepoRegistry.clear()
        DirectRouteRegistry.resetToBuiltIn()
    }

    private fun sha256(text: String): String = UnifiedSourceRepoCodec.sha256Hex(text.toByteArray(Charsets.UTF_8))

    private fun manifestJson(
        revision: Int,
        sourcesJson: String,
        schema: String = UnifiedSourceRepoCodec.SCHEMA_V6,
        minEngine: Int = 6,
    ): ByteArray = """
        {
          "schema": "$schema",
          "revision": $revision,
          "minEngine": $minEngine,
          "sources": [$sourcesJson]
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    @Test
    fun codecValidatesManifestAndRejectsPathTraversalOrBadEngine() {
        val script = "class DemoNovel extends NovelSource { key = 'demo'; }\n"
        val validBytes = manifestJson(
            revision = 3,
            sourcesJson = """
                {
                  "id": "demo_novel",
                  "name": "Demo Novel",
                  "kind": "novel",
                  "runtime": "js",
                  "status": "active",
                  "version": "2.0.0",
                  "script": "sources/demo_novel/script.js",
                  "sha256": "${sha256(script)}",
                  "size": ${script.toByteArray(Charsets.UTF_8).size},
                  "supportsWholeBookEpub": true
                }
            """.trimIndent(),
        )
        val parsed = UnifiedSourceRepoCodec.decode(validBytes)
        assertEquals(3, parsed.revision)
        assertNull(parsed.version)
        assertEquals(1, parsed.sources.size)

        val versionedBytes = """
            {
              "schema": "${UnifiedSourceRepoCodec.SCHEMA_V6}",
              "revision": 24,
              "displayVersion": "2026.12.25.01",
              "minEngine": 6,
              "sources": []
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val versioned = UnifiedSourceRepoCodec.decode(versionedBytes)
        assertEquals(24, versioned.revision)
        assertEquals("2026.12.25.01", versioned.version)
        assertEquals(JsSourceKind.NOVEL, parsed.sources.single().kind)
        assertTrue(UnifiedSourceRepoCodec.isValidScript(script.toByteArray(Charsets.UTF_8), sha256(script), script.toByteArray(Charsets.UTF_8).size))

        // Reject path traversal
        val badPath = manifestJson(
            revision = 1,
            sourcesJson = """
                {
                  "id": "evil",
                  "name": "Evil",
                  "kind": "comic",
                  "runtime": "js",
                  "status": "active",
                  "script": "../evil.js",
                  "sha256": "${sha256(script)}",
                  "size": ${script.toByteArray(Charsets.UTF_8).size}
                }
            """.trimIndent(),
        )
        assertThrows(SourceCatalogSyncException::class.java) { UnifiedSourceRepoCodec.decode(badPath) }

        // Reject incompatible minEngine
        val futureEngine = manifestJson(revision = 1, sourcesJson = "", minEngine = 99)
        val err = assertThrows(SourceCatalogSyncException::class.java) { UnifiedSourceRepoCodec.decode(futureEngine) }
        assertEquals(SourceCatalogSyncFailure.IncompatibleCatalog, err.failure)

        // Reject JS missing ComicSource/NovelSource class
        val badScript = "const x = 1;".toByteArray(Charsets.UTF_8)
        assertFalse(UnifiedSourceRepoCodec.isValidScript(badScript, UnifiedSourceRepoCodec.sha256Hex(badScript), badScript.size))
    }

    @Test
    fun storeCommitsAtomicallyAndRollsBackOnCorruptActiveManifest() {
        val tempRoot = File(context.cacheDir, "unified-store-test-${System.nanoTime()}")
        try {
            val store = UnifiedSourceRepoStore(tempRoot)
            val s1 = "class NovelOne extends NovelSource {}\n"
            val m1Bytes = manifestJson(
                1,
                """{"id":"n1","name":"N1","kind":"novel","runtime":"js","status":"active","script":"sources/n1/script.js","sha256":"${sha256(s1)}","size":${s1.toByteArray().size}}""",
            )
            val m1 = UnifiedSourceRepoCodec.decode(m1Bytes)
            store.commit(m1Bytes, m1, mapOf(sha256(s1) to s1.toByteArray()))
            assertEquals(1, store.loadActive()?.manifest?.revision)

            val s2 = "class NovelTwo extends NovelSource {}\n"
            val m2Bytes = manifestJson(
                2,
                """{"id":"n2","name":"N2","kind":"novel","runtime":"js","status":"active","script":"sources/n2/script.js","sha256":"${sha256(s2)}","size":${s2.toByteArray().size}}""",
            )
            val m2 = UnifiedSourceRepoCodec.decode(m2Bytes)
            store.commit(m2Bytes, m2, mapOf(sha256(s2) to s2.toByteArray()))
            assertEquals(2, store.loadActive()?.manifest?.revision)

            // Corrupt active-manifest.json -> automatic rollback to revision 1!
            File(tempRoot, "active-manifest.json").writeText("{corrupt", Charsets.UTF_8)
            val rolledBack = store.loadActive()
            assertNotNull(rolledBack)
            assertEquals(1, rolledBack?.manifest?.revision)
            assertTrue(rolledBack?.scriptsBySha?.containsKey(sha256(s1)) == true)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun fetcherFailsOverAcrossMirrorsAndReusesCachedBlobs() {
        val script = "class MirrorNovel extends NovelSource {}\n"
        val scriptBytes = script.toByteArray(Charsets.UTF_8)
        val manifest = manifestJson(
            5,
            """{"id":"mn","name":"MN","kind":"novel","runtime":"js","status":"active","script":"sources/mn/script.js","sha256":"${sha256(script)}","size":${scriptBytes.size}}""",
        )
        val calls = mutableListOf<String>()
        val primary = UnifiedSourceRepoFetcher.MIRROR_BASES[0]
        val secondary = UnifiedSourceRepoFetcher.MIRROR_BASES[1]
        val tertiary = UnifiedSourceRepoFetcher.MIRROR_BASES[2]
        val client = Call.Factory { req: Request ->
            val u = req.url.toString()
            val pathUrl = u.substringBefore('?')
            calls += u
            val reply: Pair<Int, ByteArray> = when {
                pathUrl.startsWith("$primary/") -> 503 to "unavailable".toByteArray()
                pathUrl == "$secondary/manifest.json" -> 200 to manifest
                pathUrl == "$secondary/sources/mn/script.js" -> 200 to "tampered".toByteArray()
                pathUrl == "$tertiary/sources/mn/script.js" -> 200 to scriptBytes
                else -> 404 to ByteArray(0)
            }
            okhttp3.Call::class.java
            object : Call {
                override fun request(): Request = req
                override fun execute(): Response = Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(reply.first)
                    .message("fixture").body(reply.second.toResponseBody()).build()
                override fun enqueue(responseCallback: okhttp3.Callback) = error("sync only")
                override fun cancel() = Unit
                override fun isExecuted() = true
                override fun isCanceled() = false
                override fun timeout() = okio.Timeout.NONE
                override fun clone() = this
            }
        }
        val fetcher = UnifiedSourceRepoFetcher(client)
        val fetched = fetcher.fetch { _, _ -> null }
        assertEquals(5, fetched.manifest.revision)
        assertTrue(calls.any { it.startsWith("$primary/") })
        assertTrue(calls.any { it == "$tertiary/sources/mn/script.js" })

        // When cached blob already exists, script.js is not fetched over the network again
        calls.clear()
        val fetchedFromCache = fetcher.fetch { sha, _ -> if (sha == sha256(script)) scriptBytes else null }
        assertEquals(5, fetchedFromCache.manifest.revision)
        assertTrue(calls.none { it.endsWith("/script.js") })
    }

    @Test
    fun fetcherFallsBackWhenFirstManifestHasStaleScriptHashes() {
        val script = "class FreshNovel extends NovelSource {}\n"
        val scriptBytes = script.toByteArray(Charsets.UTF_8)
        val staleManifest = manifestJson(
            4,
            """{"id":"fn","name":"FN","kind":"novel","runtime":"js","status":"active","script":"sources/fn/script.js","sha256":"${"0".repeat(64)}","size":10}""",
        )
        val freshManifest = manifestJson(
            5,
            """{"id":"fn","name":"FN","kind":"novel","runtime":"js","status":"active","script":"sources/fn/script.js","sha256":"${sha256(script)}","size":${scriptBytes.size}}""",
        )
        val client = Call.Factory { req: Request ->
            val pathUrl = req.url.toString().substringBefore('?')
            val reply: Pair<Int, ByteArray> = when {
                pathUrl == "https://roxycon-dev.github.io/Ciallo-Reader-Sources/v6/manifest.json" -> 200 to staleManifest
                pathUrl == "https://fastly.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6/manifest.json" -> 200 to freshManifest
                pathUrl.endsWith("/sources/fn/script.js") -> 200 to scriptBytes
                else -> 404 to ByteArray(0)
            }
            object : Call {
                override fun request(): Request = req
                override fun execute(): Response = Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(reply.first)
                    .message("fixture").body(reply.second.toResponseBody()).build()
                override fun enqueue(responseCallback: okhttp3.Callback) = error("sync only")
                override fun cancel() = Unit
                override fun isExecuted() = true
                override fun isCanceled() = false
                override fun timeout() = okio.Timeout.NONE
                override fun clone() = this
            }
        }
        val fetched = UnifiedSourceRepoFetcher(client).fetch { _, _ -> null }
        assertEquals(5, fetched.manifest.revision)
        assertEquals(scriptBytes.size, fetched.scriptsBySha[sha256(script)]?.size)
    }

    @Test
    fun fetcherDeduplicatesStaleManifestDigestsAndSwitchesToFreshMirror() {
        val script = "class FreshMirrorNovel extends NovelSource {}\n"
        val scriptBytes = script.toByteArray(Charsets.UTF_8)
        val staleManifest = manifestJson(
            3,
            """{"id":"fn","name":"FN","kind":"novel","runtime":"js","status":"active","script":"sources/fn/script.js","sha256":"${"0".repeat(64)}","size":10}""",
        )
        val freshManifest = manifestJson(
            4,
            """{"id":"fn","name":"FN","kind":"novel","runtime":"js","status":"active","script":"sources/fn/script.js","sha256":"${sha256(script)}","size":${scriptBytes.size}}""",
        )
        val calls = mutableListOf<String>()
        val firstMirror = UnifiedSourceRepoFetcher.MIRROR_BASES[0]
        val secondMirror = UnifiedSourceRepoFetcher.MIRROR_BASES[1]
        val thirdMirror = UnifiedSourceRepoFetcher.MIRROR_BASES[2]
        val client = Call.Factory { req: Request ->
            val u = req.url.toString()
            val pathUrl = u.substringBefore('?')
            calls += pathUrl
            val reply: Pair<Int, ByteArray> = when {
                pathUrl == "$firstMirror/manifest.json" -> 200 to staleManifest
                pathUrl == "$secondMirror/manifest.json" -> 200 to staleManifest
                pathUrl == "$thirdMirror/manifest.json" -> 200 to freshManifest
                pathUrl.endsWith("/sources/fn/script.js") -> 200 to scriptBytes
                else -> 404 to ByteArray(0)
            }
            object : Call {
                override fun request(): Request = req
                override fun execute(): Response = Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(reply.first)
                    .message("fixture").body(reply.second.toResponseBody()).build()
                override fun enqueue(responseCallback: okhttp3.Callback) = error("sync only")
                override fun cancel() = Unit
                override fun isExecuted() = true
                override fun isCanceled() = false
                override fun timeout() = okio.Timeout.NONE
                override fun clone() = this
            }
        }
        val fetched = UnifiedSourceRepoFetcher(client).fetch { _, _ -> null }
        assertEquals(4, fetched.manifest.revision)
        // First stale manifest triggered script verification once per mirror, then second identical stale digest skipped script fetches entirely
        val thirdManifestIdx = calls.indexOf("$thirdMirror/manifest.json")
        assertTrue(thirdManifestIdx > 0)
        val callsBeforeFreshManifest = calls.subList(0, thirdManifestIdx)
        assertEquals(UnifiedSourceRepoFetcher.MIRROR_BASES.size, callsBeforeFreshManifest.count { it.endsWith("/sources/fn/script.js") })
        assertEquals(
            UnifiedSourceRepoFetcher.MIRROR_BASES.take(2).map { "$it/manifest.json" },
            callsBeforeFreshManifest.filter { it.endsWith("/manifest.json") },
        )
    }

    @Test
    fun fetcherAppendsCacheBusterToManifestAndFindsNewerMirrorWhenFirstReturnsInstalledRevision() {
        val oldScript = "class OldNovel extends NovelSource {}\n"
        val oldBytes = oldScript.toByteArray(Charsets.UTF_8)
        val oldSha = sha256(oldScript)
        val oldManifestBytes = manifestJson(
            30,
            """{"id":"n1","name":"N1","kind":"novel","runtime":"js","status":"active","script":"sources/n1/script.js","sha256":"$oldSha","size":${oldBytes.size}}""",
        )
        val oldManifest = UnifiedSourceRepoCodec.decode(oldManifestBytes)
        val installed = VerifiedUnifiedRepo(
            manifest = oldManifest,
            scriptsBySha = mapOf(oldSha to oldScript),
            manifestDigest = UnifiedSourceRepoCodec.sha256Hex(oldManifestBytes),
        )

        val newScript = "class NewNovel extends NovelSource { key = 'n1_v2'; }\n"
        val newBytes = newScript.toByteArray(Charsets.UTF_8)
        val newSha = sha256(newScript)
        val newManifestBytes = manifestJson(
            31,
            """{"id":"n1","name":"N1","kind":"novel","runtime":"js","status":"active","script":"sources/n1/script.js","sha256":"$newSha","size":${newBytes.size}}""",
        )

        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val firstMirror = UnifiedSourceRepoFetcher.MIRROR_BASES[0]
        val secondMirror = UnifiedSourceRepoFetcher.MIRROR_BASES[1]
        val client = Call.Factory { req: Request ->
            val u = req.url.toString()
            requestedUrls += u
            val pathUrl = u.substringBefore('?')
            val reply: Pair<Int, ByteArray> = when {
                pathUrl == "$firstMirror/manifest.json" -> 200 to oldManifestBytes
                pathUrl == "$secondMirror/manifest.json" -> 200 to newManifestBytes
                pathUrl == "$secondMirror/sources/n1/script.js" -> 200 to newBytes
                else -> 404 to ByteArray(0)
            }
            object : Call {
                override fun request(): Request = req
                override fun execute(): Response = Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(reply.first)
                    .message("fixture").body(reply.second.toResponseBody()).build()
                override fun enqueue(responseCallback: okhttp3.Callback) = error("sync only")
                override fun cancel() = Unit
                override fun isExecuted() = true
                override fun isCanceled() = false
                override fun timeout() = okio.Timeout.NONE
                override fun clone() = this
            }
        }

        val fetched = UnifiedSourceRepoFetcher(client).fetch(installed = installed) { sha, _ ->
            if (sha == oldSha) oldBytes else null
        }
        assertEquals(31, fetched.manifest.revision)
        assertTrue(fetched.scriptsBySha.containsKey(newSha))
        val manifestRequests = requestedUrls.filter { it.substringBefore('?').endsWith("/manifest.json") }
        assertTrue(manifestRequests.isNotEmpty())
        assertTrue("Expected ?t= cache-buster on manifest requests: $manifestRequests", manifestRequests.all { "?t=" in it })
        assertTrue(manifestRequests.any { it.startsWith("$secondMirror/manifest.json?t=") })
    }

    @Test
    fun liveNetworkEndToEndSyncVerifiesAndMaterializesFromGitHubAndChinaProxy() {
        val enabled = System.getProperty("ciallo.liveRepoTest") == "true" ||
            System.getenv("CIALLO_LIVE_REPO_TEST") == "true"
        Assume.assumeTrue("Set ciallo.liveRepoTest=true or CIALLO_LIVE_REPO_TEST=true to run live sync check", enabled)

        val defaultFetched = UnifiedSourceRepoFetcher().fetch { _, _ -> null }
        assertTrue("Expected revision >= 7, got ${defaultFetched.manifest.revision}", defaultFetched.manifest.revision >= 7)
        val officialEntries = defaultFetched.manifest.sources.associateBy { it.id }
        assertEquals(UnifiedSourceStatus.REMOVED, officialEntries["repo_peppercarrot"]?.status)
        assertEquals(UnifiedSourceRuntime.NATIVE, officialEntries["xbookcn"]?.runtime)
        assertEquals(UnifiedSourceRuntime.NATIVE, officialEntries["alicesw"]?.runtime)
        assertEquals(officialEntries.values.mapNotNull { it.sha256 }.toSet(), defaultFetched.scriptsBySha.keys)

        val proxyFetched = UnifiedSourceRepoFetcher(
            customManifestUrl = {
                "https://gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/v6/manifest.json"
            },
        ).fetch { _, _ -> null }
        assertTrue("Expected proxy revision >= 4, got ${proxyFetched.manifest.revision}", proxyFetched.manifest.revision >= 4)
        val proxyScripts = proxyFetched.manifest.sources.filter { it.runtime == UnifiedSourceRuntime.JS &&
            it.status != UnifiedSourceStatus.REMOVED }
        assertEquals(proxyScripts.mapNotNull { it.sha256 }.toSet(), proxyFetched.scriptsBySha.keys)

        val tempRoot = File(context.cacheDir, "live-unified-store-${System.nanoTime()}")
        try {
            val store = UnifiedSourceRepoStore(tempRoot)
            store.commit(proxyFetched.manifestBytes, proxyFetched.manifest, proxyFetched.scriptsBySha)
            val verified = store.loadActive()
            assertNotNull(verified)
            val snapshot = UnifiedSourceMaterializer.buildSnapshot(context, verified!!)
            assertTrue(snapshot.revision >= 4)
            val expectedIds = proxyFetched.manifest.sources
                .filter { it.status != UnifiedSourceStatus.REMOVED }
                .map { it.id }
                .toSet()
            assertEquals(expectedIds, snapshot.activeSources.map { it.id }.toSet())
            assertEquals(proxyFetched.manifest.sources.size, snapshot.totalEntries)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun sourceManagerRepoPrecedenceOverridesBuiltInsAndProtectsCustomSources() = runBlocking {
        val manager = SourceManager()
        val builtInAlice = fakeSource("alicesw", "BuiltIn Alice")
        val builtInDead = fakeSource("dead_src", "Dead")
        val builtInPaused = fakeSource("paused_src", "Paused")
        val customUser = fakeSource("custom_user", "User Custom")
        val customOverriddenCollision = fakeSource("js_my_import", "User Collision")
        manager.registerSource(builtInAlice)
        manager.registerSource(builtInDead)
        manager.registerSource(builtInPaused)
        manager.registerCustomSource(customUser, "{}")
        manager.registerCustomSource(customOverriddenCollision, "{}")

        val repoAlice = JsComicSource(
            context = context,
            sourceKey = "alicesw",
            name = "Repo Alice v6",
            version = "2.0.0",
            script = "class Alice extends NovelSource {}\n",
            explicitId = "alicesw",
            sourceKind = JsSourceKind.NOVEL,
            supportsWholeBookEpub = true,
            repoManaged = true,
        )
        val collisionAttempt = fakeSource("js_my_import", "Repo Should Not Override User Custom")
        val repoNewNovel = JsComicSource(
            context = context,
            sourceKey = "brand_new",
            name = "Brand New Novel",
            version = "1.0.0",
            script = "class BrandNew extends NovelSource {}\n",
            explicitId = "brand_new",
            sourceKind = JsSourceKind.NOVEL,
            supportsWholeBookEpub = true,
            repoManaged = true,
        )

        manager.installUnifiedRepoSources(
            sources = listOf(repoAlice, repoNewNovel, collisionAttempt),
            pausedIds = setOf("paused_src"),
            removedIds = setOf("dead_src"),
        )
        WholeBookNovelSources.updateDynamicIds(setOf("brand_new"))

        assertSame(repoAlice, manager.getSource("alicesw"))
        assertSame(customOverriddenCollision, manager.getSource("js_my_import"))
        assertNull(manager.getSource("dead_src"))
        assertNotNull(manager.getSource("brand_new"))
        assertTrue(WholeBookNovelSources.contains("brand_new"))

        val availableIds = manager.availableSources.value.map { it.id }.toSet()
        assertTrue("alicesw" in availableIds)
        assertTrue("brand_new" in availableIds)
        assertTrue("custom_user" in availableIds)
        assertFalse("paused_src" in availableIds)
        assertFalse("dead_src" in availableIds)
    }

    @Test
    fun syncsDirectRoutesAtomicallyRollsBackAndActivatesRegistry() = runBlocking {
        val tempRoot = File(context.cacheDir, "unified-routes-test-${System.nanoTime()}")
        try {
            val routes1 = """
                {
                  "schema": "ciallo-direct-routes/v1",
                  "revision": 1,
                  "routes": [
                    {
                      "id": "pixiv",
                      "hosts": ["app-api.pixiv.net"],
                      "edgeIps": ["104.18.10.118"],
                      "mode": "replace",
                      "quicEnabled": true,
                      "verifyCertificates": true
                    }
                  ]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val routes1Sha = UnifiedSourceRepoCodec.sha256Hex(routes1)
            val manifest1 = """
                {
                  "schema": "${UnifiedSourceRepoCodec.SCHEMA_V6}",
                  "revision": 10,
                  "minEngine": 6,
                  "sources": [],
                  "directRoutes": {
                    "path": "direct-routes.json",
                    "revision": 1,
                    "sha256": "$routes1Sha",
                    "size": ${routes1.size}
                  }
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)

            val routes2 = """
                {
                  "schema": "ciallo-direct-routes/v1",
                  "revision": 2,
                  "routes": [
                    {
                      "id": "pixiv",
                      "hosts": ["app-api.pixiv.net"],
                      "edgeIps": ["104.18.10.118", "172.64.145.1"],
                      "mode": "replace",
                      "quicEnabled": true,
                      "verifyCertificates": true
                    },
                    {
                      "id": "hot_test",
                      "hosts": ["hot.example.org"],
                      "edgeIps": ["104.18.42.239"],
                      "mode": "fallback",
                      "quicEnabled": false,
                      "verifyCertificates": true
                    }
                  ]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val routes2Sha = UnifiedSourceRepoCodec.sha256Hex(routes2)
            val manifest2 = """
                {
                  "schema": "${UnifiedSourceRepoCodec.SCHEMA_V6}",
                  "revision": 11,
                  "minEngine": 6,
                  "sources": [],
                  "directRoutes": {
                    "path": "direct-routes.json",
                    "revision": 2,
                    "sha256": "$routes2Sha",
                    "size": ${routes2.size}
                  }
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)

            var activeManifest = manifest1
            var activeRoutes = routes1
            val calls = mutableListOf<String>()
            val client = Call.Factory { req: Request ->
                val pathUrl = req.url.toString().substringBefore('?')
                calls += pathUrl
                val reply = when {
                    pathUrl.endsWith("/manifest.json") -> 200 to activeManifest
                    pathUrl.endsWith("/direct-routes.json") -> 200 to activeRoutes
                    else -> 404 to ByteArray(0)
                }
                object : Call {
                    override fun request(): Request = req
                    override fun execute(): Response = Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(reply.first)
                        .message("fixture").body(reply.second.toResponseBody()).build()
                    override fun enqueue(responseCallback: okhttp3.Callback) = error("sync only")
                    override fun cancel() = Unit
                    override fun isExecuted() = true
                    override fun isCanceled() = false
                    override fun timeout() = okio.Timeout.NONE
                    override fun clone() = this
                }
            }

            val store = UnifiedSourceRepoStore(tempRoot)
            val fetcher = UnifiedSourceRepoFetcher(client)
            val backend = UnifiedSourceRepoBackend(context, store, fetcher)

            val firstRefresh = backend.refresh { true }
            assertNotNull(firstRefresh)
            assertEquals(1, DirectRouteRegistry.activeTable().revision)
            assertNull(DirectRouteRegistry.match("hot.example.org"))

            // Cached blob reuse: second fetch with same manifest does not re-download direct-routes.json
            calls.clear()
            fetcher.fetch(store.loadActive(), store::cachedDirectRoutesBytes, store::cachedBlobBytes)
            assertTrue(calls.none { it.endsWith("/direct-routes.json") })

            // Upgrade to rev 2 activates hot_test immediately
            activeManifest = manifest2
            activeRoutes = routes2
            backend.refresh { true }
            assertEquals(2, DirectRouteRegistry.activeTable().revision)
            assertEquals("hot_test", DirectRouteRegistry.match("hot.example.org")?.id)

            // Corrupt active routes blob -> store rolls back cleanly to revision 1
            File(tempRoot, "blobs/$routes2Sha.routes.json").writeText("{corrupt", Charsets.UTF_8)
            val restored = store.loadActive()
            assertNotNull(restored)
            assertEquals(10, restored!!.manifest.revision)
            assertEquals(1, restored.directRoutes?.revision)
            assertNull(restored.directRoutes?.routes?.firstOrNull { it.id == "hot_test" })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun fakeSource(id: String, name: String): BookSource = object : BookSource {
        override val id: String = id
        override val name: String = name
        override val capabilities = SourceCapabilities(supportOnlineText = true)
        override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = false
    }
}
