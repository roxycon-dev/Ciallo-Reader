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
        assertEquals(1, parsed.sources.size)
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
        val client = Call.Factory { req: Request ->
            val u = req.url.toString()
            calls += u
            val reply: Pair<Int, ByteArray> = when {
                u.startsWith("https://fastly.jsdelivr.net/") -> 503 to "unavailable".toByteArray()
                u.startsWith("https://cdn.jsdelivr.net/") && u.endsWith("/manifest.json") -> 200 to manifest
                u.startsWith("https://cdn.jsdelivr.net/") && u.endsWith("/script.js") -> 200 to "tampered".toByteArray()
                u.startsWith("https://gcore.jsdelivr.net/") && u.endsWith("/script.js") -> 200 to scriptBytes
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
        assertTrue(calls.any { it.startsWith("https://fastly.jsdelivr.net/") })
        assertTrue(calls.any { it.contains("gcore.jsdelivr.net") && it.endsWith("/script.js") })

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
            val u = req.url.toString()
            val reply: Pair<Int, ByteArray> = when {
                u == "https://roxycon-dev.github.io/Ciallo-Reader-Sources/v6/manifest.json" -> 200 to staleManifest
                u == "https://fastly.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/v6/manifest.json" -> 200 to freshManifest
                u.endsWith("/sources/fn/script.js") -> 200 to scriptBytes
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
        val client = Call.Factory { req: Request ->
            val u = req.url.toString()
            calls += u
            val reply: Pair<Int, ByteArray> = when {
                u == "https://roxycon-dev.github.io/Ciallo-Reader-Sources/v6/manifest.json" -> 200 to staleManifest
                u == "https://gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/v6/manifest.json" -> 200 to staleManifest
                u == "https://hk.gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/v6/manifest.json" -> 200 to freshManifest
                u.endsWith("/sources/fn/script.js") -> 200 to scriptBytes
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
        // First stale manifest triggered script verification once per mirror (9), then second identical stale digest skipped script fetches entirely (still 9, not 18)
        val hkManifestIdx = calls.indexOf("https://hk.gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/v6/manifest.json")
        assertTrue(hkManifestIdx > 0)
        val callsBeforeFreshManifest = calls.subList(0, hkManifestIdx)
        assertEquals(UnifiedSourceRepoFetcher.MIRROR_BASES.size, callsBeforeFreshManifest.count { it.endsWith("/sources/fn/script.js") })
        assertEquals(
            UnifiedSourceRepoFetcher.MIRROR_BASES.take(3).map { "$it/manifest.json" },
            callsBeforeFreshManifest.filter { it.endsWith("/manifest.json") },
        )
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
            assertEquals(proxyScripts.map { it.id }.toSet(), snapshot.activeSources.map { it.id }.toSet())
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
