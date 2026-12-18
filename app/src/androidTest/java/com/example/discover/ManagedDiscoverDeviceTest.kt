package com.example.discover

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.util.AtomicFile
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SearchBook
import com.example.source.SourceManager
import com.example.source.sync.AndroidSourceCatalogStorage
import com.example.source.sync.ManagedPublicDocumentTransport
import com.example.source.sync.ManagedPublicTransfer
import com.example.source.sync.ManagedRuntimeCatalogBackend
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogDecoder
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.SourceCatalogFetcher
import com.example.source.sync.SourceCatalogStore
import com.example.source.sync.SourceCatalogVerifier
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android Discover screen, parser, store, pager and card dispatch. Only site I/O is controlled. */
@RunWith(AndroidJUnit4::class)
class ManagedDiscoverDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val manager = SourceManager()
    private val requests = CopyOnWriteArrayList<HttpUrl>()
    private val clicked = AtomicReference<SearchBook?>(null)
    private val openedDetail = mutableStateOf<SearchBook?>(null)
    private val chapters = mutableStateOf<List<ComicChapter>>(emptyList())
    private val rendered = mutableStateOf<ImageBitmap?>(null)
    private val pictureDigest = AtomicReference<String?>(null)
    private val mediaRequests = CopyOnWriteArrayList<HttpUrl>()
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val id = "repo_fixture_comic"
    private val origin = "catalog-fixtures.example.org"
    private class DetailFromUi(val bookId: String) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<DetailFromUi>
    }
    private val clickedDetailRequests = CopyOnWriteArrayList<Pair<String, HttpUrl>>()
    private val proof = LinkedHashMap<Pair<String, Int>, Triple<String, String, String?>>()

    private fun document(revision: Int) = InstrumentationRegistry.getInstrumentation().context.assets
        .open("catalog-v2-discover-revision-$revision.json").use { it.readBytes() }

    private fun card(layout: String, id: String, title: String) = """
        <div class="row-$layout"><a href="/fixtures/comic/$id"><span class="title">$title</span></a>
        <span class="author">Controlled author</span></div>
    """.trimIndent()

    private fun fixture() = ManagedPublicDocumentTransport { url ->
        assertEquals(origin, url.host)
        assertEquals("https", url.scheme)
        requests += url
        val path = url.encodedPath
        currentCoroutineContext()[DetailFromUi]?.let { click ->
            assertEquals(click.bookId, path)
            clickedDetailRequests += click.bookId to url
        }
        val segments = url.pathSegments
        val html = when (segments.firstOrNull()) {
            "discover" -> {
                val layout = segments[1]
                assertTrue(layout in listOf("old", "new"))
                val word = layout.replaceFirstChar(Char::uppercase)
                when (segments.last()) {
                    "chart" -> {
                        val pageParameter = if (layout == "old") "page" else "p"
                        assertEquals(setOf(pageParameter), url.queryParameterNames)
                        val page = url.queryParameter(pageParameter)
                        if (page == "1") {
                            (1..15).joinToString("") { n -> card(layout, "rank-$n", "$word chart $n") } +
                                """<a class="next" href="?$pageParameter=2">Next</a>"""
                        } else {
                            assertEquals("2", page)
                            card(layout, "rank-16", "$word chart 16")
                        }
                    }
                    "picks" -> card(layout, "recommend", "$word recommendation")
                    "updates" -> card(layout, "update", "$word newest update")
                    "adventure" -> card(layout, "adventure", "$word adventure category")
                    else -> error("Unexpected discover fixture: $path")
                }
            }
            "fixtures" -> when (path) {
                "/fixtures/comic/adventure" ->
                    "<h1>Adventure detail from the selected source</h1><p class='author'>Controlled author</p>" +
                        "<p id='description'>Directly opened from the Discover card.</p>" +
                        "<div class='chapter'><a href='/fixtures/comic/adventure/first'>Read controlled chapter</a></div>"
                "/fixtures/comic/adventure/first" -> """
                    <section class="page"><img src="/fixtures/comic/adventure/approved.png"/>
                    <img src="https://foreign.example.org/refused.png"/></section>
                """.trimIndent()
                else -> {
                    // Production enrich() fetches real same-source metadata for the visible
                    // ranking/recommendation/update cards without a tap. Keep those routes valid,
                    // and separate them from user-opened detail via the coroutine marker.
                    val work = segments.last()
                    require(segments.size == 3 && segments[1] == "comic" &&
                        ((1..16).any { work == "rank-$it" } || work in setOf("recommend", "update"))) {
                        "Unexpected metadata fixture: $path"
                    }
                    "<h1>Metadata for $work</h1><p class='author'>Controlled author</p>"
                }
            }
            else -> error("Unexpected controlled Discover URL: $url")
        }
        Jsoup.parse(html, url.toString())
    }

    @Test fun sameInstalledAppUpdatesDiscoverFeedsAndOpeningUsesTheSelectedSource() {
        val priorCatalog = ManagedSourceCatalogRegistry.current()
        val priorLanguage = AppLocale.language
        val scopeId = "qa-discover-" + UUID.randomUUID()
        val qaContext = object : ContextWrapper(compose.activity) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir() = File(context.cacheDir, scopeId)
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                context.getSharedPreferences("$scopeId-$name", mode)
        }
        val discoverStore = DiscoverStore(qaContext, DiscoverPartition.COMIC)
        val prefs = discoverStore.prefs
        val file = File(context.noBackupFilesDir, scopeId)
        val transport = fixture()
        val next = AtomicReference(document(15))
        val firstPublish = AtomicBoolean(true)
        val storage = SourceCatalogStore(
            AndroidSourceCatalogStorage(file),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = { json ->
                ManagedSourceCatalogDecoder.decodeV2(json, transport)
            }),
            preservesIdentities = { previous, candidate -> candidate.preservesIdsFrom(previous) },
        )
        val backend = ManagedRuntimeCatalogBackend(storage, SourceCatalogFetcher { next.get() }, publish = { snapshot ->
            ManagedSourceCatalogRegistry.install(snapshot)
            // Expose the production ordering: registry first, provider list updated separately.
            if (!firstPublish.getAndSet(false)) kotlinx.coroutines.yield()
            manager.installOfficialCatalogSources(snapshot.publicSources)
        })
        try {
            runBlocking { assertTrue(requireNotNull(backend.refresh { true }).changed) }
            compose.runOnIdle { AppLocale.language = AppLanguage.ZH }
            check(prefs.edit().putString("last_source", id).putString("last_dimension", "RANKING")
                .putString("range_RANKING", "热门").putString("feed_$id", "fixture-rank")
                .putString("category_$id", "").putString("layout", "LIST")
                .putBoolean("cache", true).putBoolean("rest", false).commit())
            compose.setContent {
                MyApplicationTheme {
                    val scope = rememberCoroutineScope()
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalContext provides qaContext) {
                        Surface(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize()) {
                                DiscoverScreen(manager, emptyList(), emptySet(), { _, _ -> },
                                    { book ->
                                        clicked.set(book)
                                        scope.launch {
                                            val provider = manager.getSource(book.sourceId) as ComicSource
                                            openedDetail.value = withContext(DetailFromUi(book.id)) {
                                                provider.getDetail(book.id).getOrNull()
                                            }
                                            chapters.value = requireNotNull(provider.getChapters(book.id).getOrNull())
                                        }
                                    }, {}, {})
                                openedDetail.value?.let { selected ->
                                    Surface {
                                        Column {
                                            Text(selected.title)
                                            for (chapter in chapters.value) TextButton(onClick = {
                                                scope.launch {
                                                    val provider = manager.getSource(selected.sourceId) as ComicSource
                                                    assertEquals(id, provider.id)
                                                    val pages = requireNotNull(provider.getChapterImages(chapter.id).getOrNull())
                                                    rendered.value = withContext(Dispatchers.IO) { decodeControlledPage(pages.single()) }
                                                }
                                            }) { Text(chapter.title) }
                                            rendered.value?.let { Image(it, contentDescription = "Decoded controlled comic page") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val oldSource = manager.getSource(id)
            browseRevision("old", 15)
            showTab(DiscoverDimension.RANKING.label)
            await("Old chart 1")
            compose.onNodeWithTag("discover_content").performScrollToIndex(0)
            val selectedRank = prefs.getString("feed_$id", "")
            val oldCount = requests.count { it.encodedPath.startsWith("/discover/old") }

            next.set(document(16))
            runBlocking { assertTrue(requireNotNull(backend.refresh { true }).changed) }
            assertNotSame(oldSource, manager.getSource(id))
            await("New chart 1")
            assertEquals(selectedRank, prefs.getString("feed_$id", ""))
            browseRevision("new", 16)
            compose.onAllNodesWithText("Old chart 1", useUnmergedTree = true).assertCountEquals(0)
            assertEquals(oldCount, requests.count { it.encodedPath.startsWith("/discover/old") })
            writeProof(before = 15, after = 16)
        } finally {
            compose.runOnIdle { AppLocale.language = priorLanguage }
            // Leave the real Discover preferences and caches alone.
            discoverStore.clearCache()
            context.deleteSharedPreferences("$scopeId-discover_preferences")
            context.deleteSharedPreferences("$scopeId-discover_cache")
            if (priorCatalog != null) ManagedSourceCatalogRegistry.install(priorCatalog)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active")
                active.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as kotlinx.coroutines.flow.MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
            AtomicFile(file).delete()
        }
    }

    private fun showTab(title: String) {
        val tabs = hasAnyAncestor(hasTestTag("discover_dimension_tabs"))
        compose.onNode(tabs and hasText(title)).performScrollTo().assertIsDisplayed().performTouchInput { click() }
    }

    private fun browseRevision(layout: String, revision: Int) {
        val word = layout.replaceFirstChar(Char::uppercase)
        val dir = "/discover/$layout"
        val grid = compose.onNodeWithTag("discover_content")
        await("$word chart 1")
        val pageParam = if (layout == "old") "page" else "p"
        val chartUrl = requestFor("$dir/chart", pageParam to "1")
        observe("discoverRanking", revision, chartUrl, "$word chart 1")
        grid.performScrollToNode(hasText("$word chart 15"))
        val secondPage = requestFor("$dir/chart", pageParam to "2")
        grid.performScrollToNode(hasText("$word chart 16"))
        await("$word chart 16")
        observe("discoverPagination", revision, secondPage, "$word chart 16")
        grid.performScrollToIndex(0)

        showTab(DiscoverDimension.UPDATES.label)
        await("$word newest update")
        observe("discoverUpdates", revision, requestFor("$dir/updates"), "$word newest update")

        showTab("推荐")
        await("$word recommendation")
        observe("discoverRecommendation", revision, requestFor("$dir/picks"), "$word recommendation")

        compose.onAllNodes(hasText("分类") and hasClickAction()).onFirst().assertIsDisplayed().performClick()
        val facets = hasAnyAncestor(hasTestTag("discover_facet_tabs"))
        compose.onNode(facets and hasText("书源分类")).performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.onAllNodes(hasText("冒险") and hasClickAction()).onFirst().assertIsDisplayed().performClick()
        await("$word adventure category")
        observe("discoverCategory", revision, requestFor("$dir/adventure"), "$word adventure category")
        val detailCallsBefore = clickedDetailRequests.size
        compose.onNode(hasText("$word adventure category") and hasClickAction())
            .assertIsDisplayed().performTouchInput { click() }
        val detailTitle = "Adventure detail from the selected source"
        await(detailTitle)
        assertEquals(detailCallsBefore + 1, clickedDetailRequests.size)
        val selection = requireNotNull(clicked.get())
        val detail = requireNotNull(openedDetail.value)
        assertEquals(id, selection.sourceId)
        assertEquals("/fixtures/comic/adventure", selection.id)
        assertEquals(selection.sourceId, detail.sourceId)
        assertEquals(selection.id, detail.id)
        val (requestedId, openedUrl) = clickedDetailRequests.last()
        assertEquals(detail.id, requestedId)
        assertEquals("/fixtures/comic/adventure", openedUrl.encodedPath)
        observe("discoverDetail", revision, openedUrl, "$id|${detail.id}|$detailTitle", detail.id)
        await("Read controlled chapter")
        val readsBefore = mediaRequests.size
        compose.onNodeWithText("Read controlled chapter").assertIsDisplayed().performClick()
        compose.waitUntil(20_000) {
            compose.onAllNodesWithContentDescription("Decoded controlled comic page").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Decoded controlled comic page").assertIsDisplayed()
        assertEquals(readsBefore + 1, mediaRequests.size)
        requestFor("/fixtures/comic/adventure/first")
        observe("discoverRead", revision, mediaRequests.last(),
            "${detail.id}|/fixtures/comic/adventure/first|${pictureDigest.get()}|2x2", detail.id)
        compose.runOnIdle {
            openedDetail.value = null
            chapters.value = emptyList()
            rendered.value = null
            pictureDigest.set(null)
            clicked.set(null)
        }
    }

    private fun decodeControlledPage(value: String): ImageBitmap {
        val route = value.toHttpUrl()
        assertTrue(ManagedPublicTransfer.isRoute(route))
        val target = "https://$origin/fixtures/comic/adventure/approved.png".toHttpUrl()
        assertEquals(target.toString(), route.queryParameter("target"))
        val original = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val color = android.graphics.Color.rgb(18, 71, 167)
        original.eraseColor(color)
        val encoded = ByteArrayOutputStream().use {
            check(original.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        original.recycle()
        val network = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(target, request.url)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            mediaRequests += request.url
            Response.Builder().request(request).code(200).protocol(Protocol.HTTP_1_1).message("Owned image fixture")
                .body(encoded.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val decoderClient = OkHttpClient.Builder().addInterceptor(ManagedPublicTransfer.imageInterceptor { network }).build()
        val bytes = decoderClient.newCall(Request.Builder().url(route)
            .header("Cookie", "local cookie must not leave the App").build())
            .execute().use { requireNotNull(it.body).bytes() }
        assertArrayEquals(encoded, bytes)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        assertEquals(2, bitmap.width)
        assertEquals(2, bitmap.height)
        assertEquals(color, bitmap.getPixel(0, 0))
        pictureDigest.set(MessageDigest.getInstance("SHA-256").digest(bytes).hex())
        return bitmap.asImageBitmap()
    }

    private fun requestFor(path: String, query: Pair<String, String>? = null): HttpUrl {
        fun find() = requests.lastOrNull { url ->
            url.host == origin && url.encodedPath == path &&
                (query == null || url.queryParameter(query.first) == query.second)
        }
        compose.waitUntil(20_000) { find() != null }
        return requireNotNull(find())
    }

    private fun observe(operation: String, revision: Int, url: HttpUrl, result: String, bookId: String? = null) {
        check(proof.put(operation to revision, Triple(url.toString(), result, bookId)) == null)
    }

    private fun writeProof(before: Int, after: Int) {
        val options = InstrumentationRegistry.getArguments()
        if (options.getString("catalogProof") != "true") return
        val sha = MessageDigest.getInstance("SHA-256")
        val apkHash = File(context.applicationInfo.sourceDir).inputStream().buffered().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count == -1) break
                sha.update(bytes, 0, count)
            }
            sha.digest().hex()
        }
        val emulator = android.os.Build.FINGERPRINT.startsWith("generic") || android.os.Build.MODEL.contains("sdk_gphone")
        val origin = if (emulator) "android-emulator-controlled" else "android-device-controlled"
        val folder = File(requireNotNull(context.getExternalFilesDir(null)), "discover-proof-" + UUID.randomUUID())
        check(folder.mkdir())
        val ops = JSONObject()
        for (operation in listOf("discoverCategory", "discoverRanking", "discoverRecommendation", "discoverPagination", "discoverUpdates", "discoverDetail", "discoverRead")) {
            val paths = JSONObject()
            for ((name, revision) in listOf("before" to before, "after" to after)) {
                val (url, data, bookId) = proof.getValue(operation to revision)
                val sample = JSONObject().put("sourceId", id).put("operation", operation).put("revision", revision)
                    .put("origin", origin).put("apkSha256", apkHash).put("outcome", "success")
                    .put("resultDigest", sha.digest(data.toByteArray(Charsets.UTF_8)).hex())
                    .put("request", url).put("bookId", bookId)
                val fileName = "$id-$operation-$revision.json"
                File(folder, fileName).writeText(sample.toString(), Charsets.UTF_8)
                paths.put(name, fileName)
            }
            ops.put(operation, paths)
        }
        val manifest = JSONObject().put("schema", 1).put("sourceId", id).put("apkSha256", apkHash)
            .put("beforeRevision", before).put("afterRevision", after).put("observations", ops)
            .put("catalogBeforeSha256", sha.digest(document(before)).hex())
            .put("catalogAfterSha256", sha.digest(document(after)).hex())
        File(folder, "discover-proof.json").writeText(manifest.toString(), Charsets.UTF_8)
        android.util.Log.i("ManagedDiscoverQA", "Evidence committed to ${folder.name}")
    }

    private fun ByteArray.hex() = joinToString("") { byte -> "%02x".format(byte.toInt() and 255) }

    private fun await(text: String) {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
