package com.example.source.impl

import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Exercises the source entry points used by the UI and download worker. No real works or network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MangaDexNativeFlowTest {
    private data class Reply(
        val body: String,
        val code: Int = 200,
        val type: String? = null,
        val headers: Map<String, String> = emptyMap(),
    )
    private val requests = CopyOnWriteArrayList<Request>()

    private fun source(
        managedRoutes: () -> ManagedMangaDexRoutes? = { null },
        reply: (Request) -> Reply,
    ): MangaDexSource {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val response = reply(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(response.code).message("fixture")
                .apply {
                    response.type?.let { header("Content-Type", it) }
                    response.headers.forEach { (name, value) -> header(name, value) }
                }
                .body(response.body.toResponseBody()).build()
        }.build()
        return MangaDexSource(http, managedRoutes = managedRoutes)
    }

    private val book = """{"id":"work","attributes":{"title":{"en":"Studio"},"altTitles":[{},{"zh":"画室"}]},"relationships":[{"type":"author","attributes":{"name":"A"}}]}"""
    private val manifest = """{"baseUrl":"https://images.example/","chapter":{"hash":"abc","data":["01.png","02.png"]}}"""
    private fun chapter(id: String, number: Int, extra: String) =
        """{"id":"$id","attributes":{"chapter":"$number","title":null,$extra},"relationships":[{"type":"manga","id":"work"}]}"""

    @Test fun userSearchToDetailCatalogReaderAndRestartedDownloadUseTheSameHostedChapter() = runBlocking {
        val responder: (Request) -> Reply = { request ->
            val url = request.url
            when (url.encodedPath) {
                "/search" -> Reply("""<div class="unit"><a href="/manga/old" title="Studio">Studio</a></div>""")
                "/manga" -> {
                    assertEquals("画室", url.queryParameter("title"))
                    assertEquals("true", url.queryParameter("hasAvailableChapters"))
                    Reply("""{"data":[$book]}""")
                }
                "/manga/work" -> Reply("""{"data":$book}""")
                "/manga/work/feed" -> {
                    val zh = chapter("zh", 1, """"translatedLanguage":"zh","pages":2""")
                    val en = chapter("en", 1, """"translatedLanguage":"en","pages":2""")
                    val external = chapter("publisher", 2, """"pages":0,"externalUrl":"https://publisher.example/episode/2"""")
                    val removed = chapter("gone", 3, """"isUnavailable":true""")
                    val bad = chapter("bad", 4, """"pages":0,"externalUrl":"javascript:void(0)"""")
                    Reply("""{"data":[$en,$external,$zh,$removed,$bad],"total":5}""")
                }
                "/at-home/server/zh" -> Reply(manifest)
                "/data/abc/01.png" -> {
                    assertNull(request.header("Referer"))
                    assertEquals("bytes=0-63", request.header("Range"))
                    Reply("fixture", 206, "image/png")
                }
                else -> throw AssertionError("Unexpected route: $url")
            }
        }
        val src = source(reply = responder)
        assertTrue(src.capabilities.supportDownload)
        assertTrue(src.getDownloadInfo("mdapi:work") is SourceResult.Error)
        val work = src.search("画室").getOrNull()!!.single()
        assertEquals("mdapi:work", work.id)
        assertEquals("画室", work.title)
        assertEquals(work.title, src.getDetail(work.id).getOrNull()!!.title)
        val chapters = src.getChapters(work.id).getOrNull()!!
        assertEquals(2, chapters.size)
        val hosted = chapters.single { !it.external }
        assertEquals("mdapich:work:zh:1.0", hosted.id)
        assertEquals("第1话", hosted.title)
        assertEquals("https://publisher.example/episode/2", chapters.single { it.external }.externalUrl)
        val pages = src.getChapterImages(hosted.id).getOrNull()!!
        assertEquals(listOf("https://images.example/data/abc/01.png", "https://images.example/data/abc/02.png"), pages)
        val restarted = source(reply = responder)
        assertEquals(pages, restarted.getChapterImages(hosted.id).getOrNull())
        assertEquals(src.getChapterImageHeaders(hosted.id, pages), restarted.getChapterImageHeaders(hosted.id, pages))
        assertFalse(requests.any { it.url.host == "publisher.example" })
    }

    @Test fun oneInstanceUsesPatchedSearchDetailCatalogAndPagesWithoutChangingStoredIds() = runBlocking {
        var managed: ManagedMangaDexRoutes? = null
        val responder: (Request) -> Reply = { request ->
            val url = request.url
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            if (url.encodedPath.startsWith("/v2/")) assertEquals("api.mangadex.org", url.host)
            when (url.encodedPath) {
                "/manga" -> Reply("{}", 404)
                "/v2/work" -> {
                    assertEquals("literal + & query", url.queryParameter("text"))
                    assertEquals("7", url.queryParameter("limit"))
                    assertEquals(listOf("safe", "suggestive"), url.queryParameterValues("contentRating[]"))
                    Reply("""{"data":[$book]}""")
                }
                "/v2/work/work" -> Reply("""{"data":$book}""")
                "/v2/work/work/chapters" -> Reply("""{"data":[${chapter("ep", 1, """"pages":2""")}],"total":1}""")
                "/v2/read/ep" -> Reply(manifest)
                "/data/abc/01.png" -> Reply("fixture", 206, "image/png")
                else -> throw AssertionError("Unexpected route: $url")
            }
        }
        val src = source({ managed }, responder)
        assertTrue(src.search("literal + & query") is SourceResult.Error)
        managed = com.example.source.sync.ManagedNativeComic.decode("mangadex", mapOf(
            "searchPath" to "/v2/work", "searchKey" to "text", "searchLimit" to "7",
            "detailPath" to "/v2/work/{id}", "catalogPath" to "/v2/work/{id}/chapters",
            "pagesPath" to "/v2/read/{id}",
        )).mangaDexRoutes
        val work = src.search("literal + & query").getOrNull()!!.single()
        assertEquals("mdapi:work", work.id)
        assertEquals(work.id, src.getDetail(work.id).getOrNull()!!.id)
        val ep = src.getChapters(work.id).getOrNull()!!.single()
        assertEquals("mdapich:work:ep:1.0", ep.id)
        assertEquals(2, src.getChapterImages(ep.id).getOrNull()!!.size)
        assertEquals(2, src.getChapterImages("mdapich:ep").getOrNull()!!.size)
        managed = null
        assertTrue(src.search("literal + & query") is SourceResult.Error)
    }

    @Test fun shortPagesFollowActualOffsetAndKeepRestartedVolumeNumbers() = runBlocking {
        val src = source { request ->
            val offset = request.url.queryParameter("offset")!!.toInt()
            val row = chapter("v$offset", 1, """"volume":"${offset + 1}","pages":1""")
            Reply("""{"data":[$row],"offset":$offset,"total":2}""")
        }
        val chapters = src.getChapters("mdapi:work").getOrNull()!!
        assertEquals(listOf("1", "2"), chapters.map { it.volume })
        assertEquals(2, chapters.distinctBy { it.id }.size)
        assertEquals(listOf("0", "1"), requests.map { it.url.queryParameter("offset") })
    }

    @Test fun otherLanguagesFillMissingChaptersButNeverReplaceAHostedChineseTranslation() = runBlocking {
        val src = source { request ->
            assertTrue(request.url.queryParameterValues("translatedLanguage[]").isEmpty())
            val first = chapter("ja", 1, """"translatedLanguage":"ja","pages":1""")
            val second = chapter("fr", 2, """"translatedLanguage":"fr","pages":1""")
            val zh = chapter("zh", 1, """"translatedLanguage":"zh","pages":1""")
            Reply("""{"data":[$first,$second,$zh],"total":3}""")
        }
        assertEquals(listOf("mdapich:work:zh:1.0", "mdapich:work:fr:2.0"),
            src.getChapters("mdapi:work").getOrNull()!!.map { it.id })
    }

    @Test fun emptyRepeatedOrWrongWorkCataloguesNeverBecomeDownloadable() = runBlocking {
        val row = chapter("id", 1, """"pages":1""")
        for (payload in listOf("""{"data":[]}""", """{"data":[$row],"total":2}""",
            """{"data":[$row]}""".replace("work", "unrelated"), """{"result":"error"}""")) {
            val src = source { Reply(payload) }
            assertTrue(src.getChapters("mdapi:work") is SourceResult.Error)
        }
        assertEquals(5, requests.size)
    }

    @Test fun malformedManifestsRejectMissingDuplicateOrUnsafePagesBeforeProbe() = runBlocking {
        for (second in listOf("01.png", "../other.png", "")) {
            val src = source { Reply(manifest.replace("02.png", second)) }
            assertTrue(src.getChapterImages("mdapich:work:id:1.0") is SourceResult.Error)
        }
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.url.host == "api.mangadex.org" })
    }

    @Test fun denialsAndHtmlDoNotBecomeImagesOrTriggerAlternateHosts() = runBlocking {
        for (failure in listOf(Reply("denied", 403), Reply("slow down", 429), Reply("<html>verification</html>", 200, "text/html"))) {
            val src = source { if (it.url.host == "images.example") failure else Reply(manifest) }
            assertTrue(src.getChapterImages("mdapich:work:id:1.0") is SourceResult.Error)
        }
        assertEquals(6, requests.size)
        assertTrue(requests.none { it.url.host == "mangadex.live" })
    }

    @Test fun deletedHostedFileRechecksPublisherRestrictionsAndIdentityForBothSavedIdFormats() = runBlocking {
        for (chapterId in listOf("mdapich:work:id:1.0", "mdapich:id")) {
            for (state in listOf(""""externalUrl":"https://publisher.example/read/1"""", """"isUnavailable":true""",
                """"pages":0""")) {
                val src = source { request ->
                    when (request.url.encodedPath) {
                        "/at-home/server/id" -> Reply(manifest)
                        "/data/abc/01.png" -> Reply("missing", 404)
                        "/chapter/id" -> Reply("""{"data":${chapter("id", 1, state)}}""")
                        else -> throw AssertionError("Unexpected recovery")
                    }
                }
                assertTrue(src.getChapterImages(chapterId) is SourceResult.Error)
            }
        }
        assertEquals(6, requests.count { it.url.encodedPath == "/chapter/id" })
        assertTrue(requests.none { it.url.host == "mangadex.live" })
    }

    @Test fun explicitOfficialChallengeOffersTheOriginalWebsiteAndNeverFollowsOrRetries() = runBlocking {
        val work = "391b0423-d847-456f-aff0-8b0cfc03066b"
        val chapter = "423e2eae-a7a2-4a8b-ac03-a8351462d71d"
        val src = source { request ->
            assertEquals("api.mangadex.org", request.url.host)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            assertNull(request.header("Pragma"))
            Reply("", 302, "text/plain", mapOf("Location" to "https://mangadex.org/edge/challenge?return=ignored"))
        }
        fun action(result: SourceResult<*>): String? =
            (((result as SourceResult.Error).exception as com.example.source.SourceException.NetworkError).websiteAction)?.officialHttpsUrl
        assertEquals("https://mangadex.org/", action(src.search("Manga")))
        assertEquals("https://mangadex.org/", action(src.discoverCatalog(true)))
        assertEquals("https://mangadex.org/title/$work", action(src.getDetail("mdapi:$work")))
        assertEquals("https://mangadex.org/title/$work", action(src.getChapters("mdapi:$work")))
        assertEquals("https://mangadex.org/chapter/$chapter", action(src.getChapterImages("mdapich:$work:$chapter:1.0")))
        assertEquals(listOf("/manga", "/manga/tag", "/manga/$work", "/manga/$work/feed", "/at-home/server/$chapter"),
            requests.map { it.url.encodedPath })
    }

    @Test fun unrelatedRedirectsAndBareDenialsDoNotOfferVerificationOrRetry() = runBlocking {
        for (reply in listOf(
            Reply("", 302, headers = mapOf("Location" to "https://mangadex.org.evil.invalid/edge/challenge")),
            Reply("", 302, headers = mapOf("Location" to "https://mangadex.org/somewhere")),
            Reply("", 403),
            Reply("", 429),
        )) {
            val failure = (source { reply }.search("query") as SourceResult.Error).exception as com.example.source.SourceException.NetworkError
            assertNull(failure.websiteAction)
        }
        assertEquals(4, requests.size)
    }

    @Test fun searchDoesNotWaitOnAnOptionalMirrorOrRedirectSiteDenials() = runBlocking {
        for (reply in listOf(Reply("""{"data":[$book]}"""), Reply("denied", 403), Reply("<title>Just a moment</title>"))) {
            val src = source { request ->
                assertEquals("api.mangadex.org", request.url.host)
                reply
            }
            val result = src.search("画室")
            if (reply.body.startsWith("{")) assertEquals(1, result.getOrNull()!!.size)
            else assertTrue(result is SourceResult.Error)
        }
        assertEquals(3, requests.size)
    }

    @Test fun plainHtmlRevalidatesOnlyTheSameApiAndAcceptsMislabeledJson() = runBlocking {
        val src = source { request ->
            assertEquals("api.mangadex.org", request.url.host)
            assertEquals("application/json", request.header("Accept"))
            if (request.header("Cache-Control") == null) Reply("<html><title>MangaDex</title></html>", 200, "text/html")
            else Reply("""{"data":[$book]}""", 200, "text/html")
        }
        assertEquals("画室", src.search("原词").getOrNull()!!.single().title)
        assertEquals(2, requests.size)
        assertEquals(requests[0].url, requests[1].url)
        assertEquals("原词", requests.single { it.header("Cache-Control") == "no-cache" }.url.queryParameter("title"))
    }

    @Test fun validEmptyIsFinalAndRejectedOrMalformedApiResponsesCannotBecomeEmpty() = runBlocking {
        val empty = source { Reply("""{"data":[]}""") }
        assertTrue(empty.search("没有").getOrNull()!!.isEmpty())
        val rejected = listOf(Reply("", 403), Reply("", 429), Reply("", 302),
            Reply("<html><form>captcha</form></html>"), Reply("""{"data":[{}]}"""),
            Reply("""{"result":"error","data":[]}"""))
        rejected.forEach { reply ->
            val src = source { reply }
            assertTrue(src.search("原词") is SourceResult.Error)
        }
        assertEquals(1 + rejected.size, requests.size)
        assertTrue(requests.all { it.url.host == "api.mangadex.org" })
    }

    @Test fun failedTagDirectoryCanRecoverWithoutCachingAnEmptyOrMalformedList() = runBlocking {
        val tag = "391b0423-d847-456f-aff0-8b0cfc03066b"
        val src = source {
            when (requests.size) {
                1 -> Reply("{}", 403)
                2 -> Reply("""{"data":[{"id":"bad","attributes":{"name":{"en":"bad"}}}]}""")
                else -> Reply("""{"data":[{"id":"$tag","attributes":{"name":{"en":"Adventure"}}}]}""")
            }
        }
        assertTrue(src.discoverCatalog(false).getOrNull()!!.dynamicCategories)
        assertTrue(src.discoverCatalog(true) is SourceResult.Error)
        assertEquals("md:tag:$tag", src.discoverCatalog(true).getOrNull()!!.categories.single().id)
        assertFalse(src.discoverCatalog(true).getOrNull()!!.dynamicCategories)
        assertEquals(3, requests.size)
    }

    @Test fun legacyCataloguesUseOnlyTheSelectedWorkAndResolveLazyPages() = runBlocking {
        val src = source { request ->
            when (request.url.encodedPath) {
                "/manga/fixture" -> Reply("""<ul class="chapter-list-item" data-code="EN">
                    <li class="item" data-number="1"><a href="/read/other/en/1">Other</a></li>
                    <li class="item" data-number="1"><a href="/read/fixture/en/1">Chapter</a></li></ul>""")
                "/read/fixture/en/1" -> Reply("""<img src="/logo.png"><img src="/loading" data-src="//images.example/chapter/a.png"><img src="https://images.example/chapter/b.png">""")
                else -> throw AssertionError("Unexpected legacy route")
            }
        }
        val chapter = src.getChapters("fixture").getOrNull()!!.single()
        assertEquals("read/fixture/en/1", chapter.id)
        assertEquals(listOf("https://images.example/chapter/a.png", "https://images.example/chapter/b.png"),
            src.getChapterImages(chapter.id).getOrNull())
    }

    @Test fun malformedDiscoveryRowsAreNotConfirmedEmptyAndEmptyWarningsAreNotErrors() = runBlocking {
        val query = DiscoverQuery(DiscoverDimension.RANKING, "热门")
        assertTrue(source { Reply("""{"data":[{"id":"bad"}]}""") }.discover(query) is SourceResult.Error)
        assertTrue(source { Reply("""{"result":"ok","errors":[],"data":[]}""") }.discover(query)
            .getOrNull()!!.entries.isEmpty())
    }

    @Test fun staleFeedsAndTagsNeverFallBackToAnUnrelatedList() = runBlocking {
        val src = source { throw AssertionError("Unsupported routes must not make a request") }
        val query = DiscoverQuery(DiscoverDimension.UPDATES, "最新")
        for (q in listOf(query.copy(feedId = "md:obsolete"), query.copy(categoryId = "md:tag:stale"),
            query.copy(categoryIds = listOf("another-source:1")), query.copy(page = 335))) {
            assertFalse(src.discover(q).getOrNull()!!.supported)
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun feedAndCategoryApplyTogetherAndRespectTheRequestedSort() = runBlocking {
        val src = source { Reply("""{"data":[$book],"total":1}""") }
        val tag = "391b0423-d847-456f-aff0-8b0cfc03066b"
        val query = DiscoverQuery(DiscoverDimension.UPDATES, "最新", categoryId = "md:tag:$tag")
        for ((feed, order) in mapOf("md:latest" to "latestUploadedChapter", "md:new" to "createdAt", "md:completed" to "followedCount")) {
            val page = src.discover(query.copy(feedId = feed)).getOrNull()!!
            assertEquals("mdapi:work", page.entries.single().book.id)
            val url = requests.last().url
            assertEquals(tag, url.queryParameter("includedTags[]"))
            assertEquals("desc", url.queryParameter("order[$order]"))
            assertEquals(if (feed == "md:completed") "completed" else null, url.queryParameter("status[]"))
        }
    }
}
