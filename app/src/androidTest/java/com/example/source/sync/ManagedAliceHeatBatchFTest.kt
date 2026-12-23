package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverQuery
import com.example.source.impl.AliceSwDiscover
import com.example.source.impl.AliceSwManagedPublicHeat
import com.example.source.impl.AliceSwParser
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

/** Actual compiled F catalogues drive only the new public HTML heat-list operation. */
@RunWith(AndroidJUnit4::class)
class ManagedAliceHeatBatchFTest {
    @Test fun aliceSwPublicHeat() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val test = InstrumentationRegistry.getInstrumentation()
            fun asset(name: String) = test.context.assets.open(name).use { it.readBytes() }
            val previous = ManagedSourceCatalogRegistry.current()
            val location = File(context.noBackupFilesDir, "batch-f-alice-heat-${UUID.randomUUID()}")
            val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
            val store = SourceCatalogStore(AndroidSourceCatalogStorage(location), verifier) { before, later -> later.preservesIdsFrom(before) }
            val wire = AtomicReference(ByteArray(0))
            val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { wire.get() })
            val calls = ConcurrentLinkedQueue<String>()
            val fault = AtomicReference<String?>(null)
            val heat = AliceSwManagedPublicHeat(fixture(calls, fault))
            val selection = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = AliceSwDiscover.FEED_HOT)
            val priorRows = rows(asset("catalog-v2-batch-e-revision-64.json"))
            try {
                assertNull(backend.restore())
                val observed = listOf(81 to "old", 82 to "new").map { (rev, phase) ->
                    val intended = asset("catalog-v2-batch-f-revision-$rev.json")
                    assertEquals(expectedDigests.getValue(rev), sha256(intended).hexLower())
                    val newRows = rows(intended)
                    val allowed = checkNotNull(priorRows["alicesw"])
                    val expectedAlpha = JSONObject(allowed).apply {
                        getJSONObject("nativeNovel").put("discoverHeatCardClass", "board-card-$phase")
                    }
                    val actualAlpha = JSONObject(checkNotNull(newRows["alicesw"]))
                    assertEquals(fields(expectedAlpha), fields(actualAlpha))
                    assertEquals(priorRows - "alicesw", newRows - "alicesw")
                    val differences = (priorRows.keys + newRows.keys).filter { priorRows[it] != newRows[it] }
                    assertEquals(listOf("alicesw"), differences)

                    wire.set(intended)
                    val activation = checkNotNull(backend.refresh { true })
                    assertTrue(activation.changed)
                    assertEquals(rev, activation.installed.revision)
                    val active = checkNotNull(store.current()).document
                    assertArrayEquals(intended, active)
                    val profile = checkNotNull(ManagedSourceCatalogRegistry.currentNativeNovel("alicesw"))
                    assertEquals("board-card-$phase", profile["discoverHeatCardClass"])

                    val first = heat.discover(selection, profile)
                    assertTrue(first.hasMore)
                    val firstCard = first.entries.single()
                    assertCard(firstCard, phase, 1)
                    val cursor = checkNotNull(first.nextCursor)
                    assertEquals("$HOME/search?page=2", cursor)
                    val next = heat.discover(selection.copy(page = 2, offset = 1, cursor = cursor), profile)
                    val secondCard = next.entries.single()
                    assertCard(secondCard, phase, 2)
                    assertFalse(next.hasMore)
                    assertNull(next.nextCursor)
                    active to mapOf(
                        "discoverHeatRanking" to semantics(firstCard, "$HOME/search"),
                        "discoverHeatPagination" to semantics(secondCard, cursor),
                    )
                }
                assertEquals(listOf("/search", "/search?page=2", "/search", "/search?page=2"), calls.toList())
                val profile = checkNotNull(ManagedSourceCatalogRegistry.currentNativeNovel("alicesw"))
                for (failure in listOf("unauthenticated", "blocked", "redirect", "age-gate", "explicit-restriction", "malformed-list", "unrecognized-next")) {
                    val before = calls.size
                    fault.set(failure)
                    assertTrue(failure, runCatching { heat.discover(selection, profile) }.isFailure)
                    assertEquals(before + 1, calls.size)
                }
                fault.set(null)
                val before = calls.size
                val invalidCursors = listOf("$HOME/search?page=3", "$HOME/search?page=2&extra=1",
                    "https://outside.example.org/search?page=2", "$HOME/books/0832")
                for (cursor in invalidCursors) {
                    assertTrue(cursor, runCatching { heat.discover(selection.copy(page = 2, cursor = cursor), profile) }.isFailure)
                }
                assertFalse(heat.discover(selection.copy(includeAdult = false), profile).supported)
                assertEquals(before, calls.size)

                for (invalid in listOf(".board-card", "board-card a", "board-card,aside", "recommend", "private-list")) {
                    assertTrue(invalid, runCatching {
                        ManagedNativeNovel.decode("alicesw", mapOf("discoverHeatCardClass" to invalid))
                    }.isFailure)
                }
                assertTrue(runCatching {
                    ManagedNativeNovel.decode("quanben", mapOf("discoverHeatCardClass" to "board-card"))
                }.isFailure)
                val actions = observed.first().second.keys
                for (action in actions) assertNotEquals(observed[0].second.getValue(action), observed[1].second.getValue(action))
                for ((actual, evidence) in observed) {
                    for ((op, content) in evidence) {
                        BatchFProof.observed("alicesw", BatchFProof.Surface.DISCOVER_MODEL, op, actual, content)
                    }
                }
            } finally {
                if (previous != null) ManagedSourceCatalogRegistry.install(previous)
                else {
                    val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active").apply { isAccessible = true }
                    @Suppress("UNCHECKED_CAST")
                    (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
                }
                AtomicFile(location).delete()
            }
        }
    }

    @Test fun mappedHeatIgnoresCardsOutsidePublishedGridBeforeAndAfterStreamPlacement() = runBlocking {
        val selection = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = AliceSwDiscover.FEED_HOT)
        val rules = ManagedNativeNovel.decode("alicesw", mapOf("discoverHeatCardClass" to "book-feature", "discoverHeatIdKey" to "id"))
        val frame = JSONArray().put(1).put(
            """5:[null,null,null,{"initial":{"results":{"data":[{"id":1234,"book_no":9214}]}}}]"""
        )
        fun card(publicNo: String, title: String) =
            """<article class="book-feature"><a class="book-feature__link" href="/books/$publicNo"><h3 class="book-feature__title">$title</h3></a></article>"""
        val document = """
            <main><template id="B:4"></template></main>
            ${card("9213", "Other visible shelf")}
            <div id="S:4" hidden>
                <section class="catalog-page">
                    <div class="book-feature-grid">${card("9214", "Only public heat item")}</div>
                </section>
                ${card("9215", "Other streamed shelf")}
            </div>
            <script>self.__next_f.push($frame)</script>
        """.trimIndent()
        var placement = """<script>${'$'}RC("B:4","S:4")</script>"""
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("$HOME/search", request.url.toString())
            assertEquals("GET", request.method)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            response(request, 200, document + placement)
        }.build()
        val heat = AliceSwManagedPublicHeat(transport)
        val observed = heat.discover(selection, rules).entries.single().book
        assertEquals("1234", observed.id)
        assertEquals("Only public heat item", observed.title)

        placement = ""
        assertTrue(runCatching { heat.discover(selection, rules) }.isFailure)
    }

    private fun assertCard(card: DiscoverEntry, phase: String, page: Int) {
        val legacy = AliceSwParser.booksFromHtml(ownedCard(phase, page), "alicesw", HOME).single()
        assertEquals(bookNo(phase, page), legacy.id)
        assertEquals(legacy.id, card.book.id)
        assertEquals(visibleTitle(phase, page), card.book.title)
        assertEquals(page, card.rank)
        assertEquals(page - 1, card.nativeOrder)
        assertNull(card.book.cover)
        assertNull(card.book.description)
        assertNull(card.book.downloadUrl)
    }

    private fun semantics(entry: DiscoverEntry, route: String) =
        "$route|${entry.rank}|${entry.nativeOrder}|${entry.book.id}|${entry.book.title}"

    private fun fixture(calls: ConcurrentLinkedQueue<String>, fault: AtomicReference<String?>) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            assertTrue(url.isHttps && url.host == "www.alicesw.homes" && url.port == 443)
            assertEquals("GET", request.method)
            assertEquals("/search", url.encodedPath)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            assertNull(request.header("Referer"))
            val page = when (url.encodedQuery) {
                null -> 1
                "page=2" -> 2
                else -> error("Unexpected fixture query")
            }
            calls += if (page == 1) "/search" else "/search?page=2"
            when (fault.get()) {
                "unauthenticated" -> response(request, 401, "<p>Unavailable</p>")
                "blocked" -> response(request, 403, "<p>Unavailable</p>")
                "redirect" -> response(request, 302, "<p>Moved</p>").newBuilder()
                    .header("Location", "https://outside.example.org/search").build()
                "age-gate" -> response(request, 200, "<div class='age-verification'>Unavailable</div>" + pageHtml(page))
                "explicit-restriction" -> response(request, 200, "<div role='alert'>Access denied</div>" + pageHtml(page))
                "malformed-list" -> response(request, 200, "<div>Nothing matching the contract</div>")
                "unrecognized-next" -> response(request, 200, pageHtml(page, "https://outside.example.org/search?page=2"))
                else -> response(request, 200, pageHtml(page))
            }
        }.build()

    private fun pageHtml(page: Int, next: String = "/search?page=2"): String = listOf("old", "new").joinToString("") { p ->
        ownedCard(p, page) +
            """<aside class="recommendations">${ownedCard(p, page).replace(bookNo(p, page), "6900")}</aside>
                <article class="book-feature board-card-$p" hidden><a class="book-feature__link" href="/books/6901">
                <h3 class="book-feature__title">Do not include hidden item</h3></a></article>
                <article class="book-feature board-card-$p"><a class="book-feature__link" href="https://outside.example.org/books/6902">
                <h3 class="book-feature__title">Do not include foreign item</h3></a></article>
                <article class="book-feature board-card-$p"><a class="book-feature__link" href="/books/6903?q=extra">
                <h3 class="book-feature__title">Do not include query-backed item</h3></a></article>
                <article class="book-feature board-card-$p" style="opacity:0 !important">
                <a class="book-feature__link" href="/books/6904">
                <h3 class="book-feature__title">Do not include invisible item</h3></a></article>"""
    } + if (page == 1) """<a href="$next" rel="next">下一页</a>""" else ""

    private fun ownedCard(phase: String, page: Int): String =
        """<article class="book-feature board-card-$phase"><a class="book-feature__link" href="/books/${bookNo(phase, page)}">
            <h3 class="book-feature__title">${visibleTitle(phase, page)}</h3></a></article>"""
    private fun bookNo(phase: String, page: Int) = if (phase == "old") "0081$page" else "0082$page"
    private fun visibleTitle(phase: String, page: Int) = "$phase original origami notes $page"
    private fun response(request: Request, status: Int, body: String) = Response.Builder()
        .request(request).code(status).protocol(Protocol.HTTP_1_1).message("Authored heat-list fixture")
        .body(body.toResponseBody("text/html; charset=utf-8".toMediaType())).build()

    private fun rows(bytes: ByteArray): Map<String, String> {
        val items = JSONObject(bytes.toString(Charsets.UTF_8)).getJSONArray("sources")
        return (0 until items.length()).map(items::getJSONObject).associate { it.getString("id") to it.toString() }
    }

    private fun fields(value: JSONObject): Map<String, Any> = value.keys().asSequence().associateWith { key ->
        when (val item = value.get(key)) {
            is JSONObject -> fields(item)
            else -> item
        }
    }

    private companion object {
        const val HOME = "https://www.alicesw.homes"
        val expectedDigests = mapOf(
            81 to "5ecfcb59a9ac0e4ef4019fa33e4e36da613c5e872cbf56767be8d7b69bfb2a8d",
            82 to "8bde636e1efe915a8213d607b58d431883aa2006ef4c95044fde8d62c00312cd",
        )
    }
}
