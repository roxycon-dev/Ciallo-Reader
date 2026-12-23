package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.impl.AliceSwDiscover
import com.example.source.SourceResult
import com.example.source.impl.AliceSwAuthStore
import com.example.source.impl.AliceSwSource
import com.example.source.impl.aliceSwNativeHeatQuery
import com.example.source.impl.aliceSwUsesNativeHeat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

/** Two source-repository compiler outputs, actual sync backend and actual anonymous BookSource methods. */
@RunWith(AndroidJUnit4::class)
class ManagedAlicePublicBatchETest {
    @Test fun aliceSwPublicSearch() {
        runBlocking {
            val requests = ConcurrentLinkedQueue<String>()
            val source = anonymousSource(requests)
            withInstalledProfiles(BatchEProof.Surface.CORE) { phase ->
                val before = phase == "old"
                val row = source.search(QUERY).successful().single()
                assertEquals(if (before) "101" else "102", row.id)
                assertEquals(if (before) "Paper boats at dawn" else "Wind chimes at dusk", row.title)
                assertEquals("Fixture author $phase", row.author)
                assertEquals("alicesw", row.sourceId)
                assertNull(row.cover)
                assertNull(row.downloadUrl)
                assertNull(row.description)
                val count = requests.size
                assertTrue(source.search("refuse fixture") is SourceResult.Error)
                assertEquals(count + 1, requests.size)
                mapOf("search" to "${row.id}|${row.title}|${row.author}")
            }
            assertEquals(4, requests.size)
            assertTrue(requests.all { it.startsWith("/api/v1/search?") })
        }
    }

    @Test fun aliceSwPublicDiscover() {
        runBlocking {
            val requests = ConcurrentLinkedQueue<String>()
            val source = anonymousSource(requests)
            withInstalledProfiles(BatchEProof.Surface.DISCOVER_MODEL) { phase ->
                val category = if (phase == "old") "10" else "20"
                val id = if (phase == "old") 100 else 200
                val catalog = source.discoverCatalog(resolveDynamic = true).successful()
                val actual = catalog.categories.single()
                assertEquals("cat:$category", actual.id)
                assertEquals(setOf("hot", "favorites", "latest"), catalog.feeds.map { it.id }.toSet())

                val q = DiscoverQuery(DiscoverDimension.RANKING, "收藏", categoryId = actual.id)
                val first = source.discover(q).successful()
                val categoryBook = first.entries.single().book
                assertEquals((id + 1).toString(), categoryBook.id)
                assertEquals("$phase owned category page 1", categoryBook.title)
                assertTrue(first.hasMore)
                val cursor = requireNotNull(first.nextCursor)
                assertEquals("https://www.alicesw.homes/api/v1/books?category_id=$category&page_size=20&page=2", cursor)
                val second = source.discover(q.copy(page = 2, offset = 1, cursor = cursor)).successful()
                val pagination = second.entries.single()
                assertEquals((id + 2).toString(), pagination.book.id)
                assertEquals(1, pagination.nativeOrder)
                assertFalse(second.hasMore)

                val ranked = source.discover(DiscoverQuery(DiscoverDimension.RANKING, "收藏", feedId = "favorites")).successful()
                val recent = source.discover(DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "latest")).successful()
                val favorites = ranked.entries.single().book
                val latest = recent.entries.single().book
                assertEquals((id + 3).toString(), favorites.id)
                assertEquals((id + 4).toString(), latest.id)
                assertNull(favorites.downloadUrl)
                assertNull(latest.cover)

                // Check native route selection only. No access-controlled handler is constructed
                // or executed; no heat-list result is counted as a passed repository operation.
                val count = requests.size
                val heat = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "hot", page = 2, cursor = cursor)
                assertTrue(aliceSwUsesNativeHeat(heat))
                assertFalse(aliceSwUsesNativeHeat(q))
                val route = requireNotNull(AliceSwDiscover.route("https://alicesw4.homes", aliceSwNativeHeatQuery(heat)))
                assertEquals("https://alicesw4.homes/search?page=2", route.url)
                assertFalse(route.json)
                assertTrue(source.discover(q.copy(page = 2, cursor = "https://outside.example.org/api/v1/books")) is SourceResult.Error)
                assertEquals(count, requests.size)

                mapOf(
                    "discoverCategory" to "${actual.id}|${actual.label}|${categoryBook.id}|${categoryBook.title}",
                    "discoverRanking" to "${favorites.id}|${favorites.title}",
                    "discoverUpdates" to "${latest.id}|${latest.title}",
                    "discoverPagination" to "${pagination.nativeOrder}|${pagination.book.id}|${pagination.book.title}",
                )
            }
            assertEquals(10, requests.size)
        }
    }

    private suspend fun withInstalledProfiles(surface: BatchEProof.Surface,
        exercise: suspend (String) -> Map<String, String>) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val previous = ManagedSourceCatalogRegistry.current()
        val f = File(app.noBackupFilesDir, "batch-e-alice-catalog-${UUID.randomUUID()}")
        fun resource(file: String) = instrumentation.context.assets.open(file).use { it.readBytes() }
        fun rows(b: ByteArray): Map<String, String> {
            val array = JSONObject(b.toString(Charsets.UTF_8)).getJSONArray("sources")
            return (0 until array.length()).map { array.getJSONObject(it) }
                .associate { it.getString("id") to it.toString() }
        }
        val retained = rows(resource("catalog-v2-batch-d-revision-52.json"))
            .filterKeys { it !in setOf("alicesw", "xyuzhaiwu") }
        val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(f), verifier) { a, b -> b.preservesIdsFrom(a) }
        val bytes = AtomicReference(ByteArray(0))
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { bytes.get() })
        try {
            assertNull(backend.restore())
            val proof = listOf(63 to "old", 64 to "new").map { (revision, phase) ->
                val expected = resource("catalog-v2-batch-e-revision-$revision.json")
                assertEquals(retained, rows(expected).filterKeys { it !in setOf("alicesw", "xyuzhaiwu") })
                bytes.set(expected)
                val update = checkNotNull(backend.refresh { true })
                assertTrue(update.changed)
                assertEquals(revision, update.installed.revision)
                val active = checkNotNull(store.current())
                assertArrayEquals(expected, active.document)
                checkNotNull(ManagedSourceCatalogRegistry.currentNativeNovel("alicesw"))
                active.document to exercise(phase)
            }
            assertEquals(proof[0].second.keys, proof[1].second.keys)
            for (operation in proof[0].second.keys) {
                assertNotEquals(proof[0].second.getValue(operation), proof[1].second.getValue(operation))
            }
            for ((actual, observed) in proof) {
                for ((operation, value) in observed) BatchEProof.observed("alicesw", surface, operation, actual, value)
            }
        } finally {
            if (previous != null) ManagedSourceCatalogRegistry.install(previous)
            else {
                val field = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (field.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
            AtomicFile(f).delete()
        }
    }

    private fun anonymousSource(seen: ConcurrentLinkedQueue<String>): AliceSwSource {
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val u = r.url
            assertEquals("GET", r.method)
            assertTrue(u.isHttps && u.port == 443 && u.host == "www.alicesw.homes")
            assertNull(r.header("Cookie"))
            assertNull(r.header("Authorization"))
            assertNull(r.header("Referer"))
            seen += u.encodedPath + (u.encodedQuery?.let { "?$it" } ?: "")
            if (u.encodedPath == "/api/v1/search" && u.queryParameter("q") == "refuse fixture") {
                return@addInterceptor response(r, 403, """{"error":"Access is not permitted"}""")
            }
            val body = when (u.encodedPath) {
                "/api/v1/categories" -> JSONObject()
                    .put("sections_old", categories("10", "Paper crafts"))
                    .put("sections_new", categories("20", "Quiet countryside"))
                "/api/v1/books" -> {
                    assertEquals("20", u.queryParameter("page_size"))
                    val category = checkNotNull(u.queryParameter("category_id"))
                    assertTrue(category in setOf("10", "20"))
                    val page = u.queryParameter("page")?.toInt() ?: 1
                    assertTrue(page in 1..2)
                    envelope("category page $page", page, 2, page)
                }
                "/api/v1/search" -> {
                    assertEquals("20", u.queryParameter("page_size"))
                    when (u.queryParameter("sort")) {
                        "favorites" -> envelope("favorites", 1, 1, 3)
                        "latest" -> envelope("recent", 1, 1, 4)
                        else -> {
                            assertEquals(QUERY, u.queryParameter("q"))
                            JSONObject().put("data", JSONObject()
                                .put("matches_old", JSONArray().put(row("101", "old", "Paper boats at dawn"))
                                    .put(row("199", "old", "Withheld sample").put("restricted", true)))
                                .put("matches_new", JSONArray().put(row("102", "new", "Wind chimes at dusk"))
                                    .put(row("298", "new", "Non-public sample").put("private", true))))
                        }
                    }
                }
                else -> error("No external or protected metadata endpoint is permitted in the fixture")
            }
            response(r, 200, body.toString())
        }.build()
        return AliceSwSource(
            context = ApplicationProvider.getApplicationContext<Application>(),
            client = transport,
            authStore = object : AliceSwAuthStore {
                override fun read(key: String): String? = error("Anonymous App path tried to read reader authorization")
                override fun write(key: String, value: String): Unit = error("Anonymous App path tried to write reader authorization")
                override fun remove(key: String): Unit = error("Anonymous App path tried to remove reader authorization")
            },
        )
    }

    private fun <T> SourceResult<T>.successful(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString())
    }

    private fun response(r: Request, code: Int, body: String) = Response.Builder()
        .request(r).protocol(Protocol.HTTP_1_1).code(code).message("Owned metadata")
        .body(body.toResponseBody("application/json; charset=utf-8".toMediaType())).build()

    private fun categories(id: String, name: String) = JSONArray()
        .put(JSONObject().put("id", id).put("name", name))
        .put(JSONObject().put("id", "999").put("name", "Non-public section").put("private", true))

    private fun envelope(label: String, page: Int, pages: Int, rowId: Int) = JSONObject().put("data", JSONObject()
        .put("page", page).put("total_pages", pages)
        .put("rows_old", JSONArray().put(row((100 + rowId).toString(), "old", "old owned $label")))
        .put("rows_new", JSONArray().put(row((200 + rowId).toString(), "new", "new owned $label"))))

    private fun row(id: String, phase: String, label: String) = JSONObject().put("id", id)
        .put("caption_$phase", label).put("creator_$phase", "Fixture author $phase")
        .put("author", "Fixture author $phase")

    private companion object { const val QUERY = "Owned metadata work & notebook" }
}
