package com.example.source.impl

import android.app.Application
import com.example.source.SourceResult
import com.example.source.sync.ManagedBundleMedia
import com.example.source.sync.ManagedNativeComic
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// The production adapter parses Android org.json; the Android Gradle JVM stubs return null.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ManagedComickSourceTest {
    private fun embedded(id: String, json: String) = """<script id="$id" type="application/json">$json</script>"""
    private val safeBook = """{"id":21,"slug":"fixture","content_rating":"safe","title":"Fixture","login_required":false}"""
    private val media = "https://cdn1.comicknew.pictures/fixture/pages/one.webp"
    private val oldBook = "fixture//Old title"
    private val oldChapter = "$oldBookAbC123//chapter//2.5//en"
    private val routes = ManagedComickRules(
        searchPath = "/published/find", searchKey = "title", searchDocumentId = "results",
        detailPath = "/published/book/{book}", detailDocumentId = "details",
        catalogPath = "/public/catalog/{book}", catalogRowsKey = "chapters",
        pagesPath = "/published/read/{book}/{chapter}", pagesDocumentId = "pages",
        pagesRowsKey = "media",
    )
    private fun chapter(rowExtras: String = "", url: String = media) =
        """{"chapter":{"hid":"AbC123","chap":"2.5","lang":"en","comic":$safeBook,"media":[{"url":"$url"}]$rowExtras}}"""

    @Test fun runsFromSearchThroughChapterMediaIncludingOldSavedIdentifiers() = runBlocking {
        val requests = mutableListOf<HttpUrl>()
        val src = ManagedComickSource(routes) { url, accept ->
            requests += url
            assertEquals("comick.art", url.host)
            when (url.encodedPath) {
                "/published/find" -> {
                    assertEquals("x&y 猫", url.queryParameter("title"))
                    assertEquals("1", url.queryParameter("page"))
                    val restricted = safeBook.replace("fixture", "restricted").replace("false", "true")
                    embedded("results", """{"data":[$safeBook,$restricted]}""")
                }
                "/published/book/fixture" -> embedded("details", safeBook)
                "/public/catalog/fixture" -> {
                    assertEquals("application/json", accept)
                    val page = url.queryParameter("page")!!.toInt()
                    val chapter = if (page == 1) """{"hid":"AbC123","chap":"2.5","lang":"en"}"""
                        else """{"hid":"First","chap":"1","lang":"en"}"""
                    """{"chapters":[$chapter],"pagination":{"last_page":2,"current_page":$page,"total":2}}"""
                }
                "/published/read/fixture/AbC123-chapter-2.5-en" -> embedded("pages", chapter())
                else -> error("Unexpected $url")
            }
        }
        val book = src.search("x&y 猫").getOrNull()!!.single()
        assertEquals("fixture//Fixture", book.id)
        assertEquals(oldBook, src.getDetail(oldBook).getOrNull()!!.id)
        val episodes = src.getChapters(oldBook).getOrNull()!!
        assertEquals(oldChapter, episodes.last().id)
        val pages = src.getChapterImages(oldChapter).getOrNull()!!
        assertTrue(ManagedBundleMedia.token(pages.single()))
        assertEquals(media, pages.single().toHttpUrl().queryParameter("target"))
        assertEquals("https://comick.art/published/book/fixture", src.getShareUrl(oldBook))
        assertEquals(2, requests.count { it.encodedPath == "/public/catalog/fixture" })
    }

    @Test fun updatedDetailPathsKeepTheOldShareIdentityOnTheSameOrigin() = runBlocking {
        val default = ManagedComickSource(ManagedComickRules()) { _, _ -> error("Share must not fetch") }
        val updated = ManagedComickSource(routes) { _, _ -> error("Share must not fetch") }

        assertEquals("https://comick.art/comic/fixture", default.getShareUrl(oldBook))
        assertEquals("https://comick.art/published/book/fixture", updated.getShareUrl(oldBook))
        assertEquals("js_comick", updated.id)
        assertNull(updated.getShareUrl("../invalid//Old title"))
    }

    @Test fun gatesAreNotRetargetedOrBypassed() = runBlocking {
        for (body in listOf(
            chapter(""","is_paid":true"""),
            chapter().replace("fixture", "different"),
            chapter().replace("AbC123", "Different"),
            chapter().replace("safe", "suggestive"),
            chapter(url = "https://127.0.0.1/image.png"),
            chapter(url = "https://cdn1.comicknew.pictures.example/image.webp"),
            chapter(url = "http://cdn1.comicknew.pictures/image.webp"),
        )) {
            val src = ManagedComickSource(routes) { url, _ ->
                if (url.encodedPath.contains("/book/")) embedded("details", safeBook) else embedded("pages", body)
            }
            assertTrue(src.getChapterImages(oldChapter) is SourceResult.Error)
        }
        var calls = 0
        val locked = ManagedComickSource(routes) { _, _ ->
            calls++
            embedded("details", safeBook.replace("false", "true"))
        }
        assertTrue(locked.getChapterImages(oldChapter) is SourceResult.Error)
        assertEquals(1, calls)
    }

    @Test fun rejectsOffsiteOrAmbiguousProfiles() {
        for ((key, value) in listOf(
            "searchPath" to "//elsewhere.invalid",
            "detailPath" to "/comic/{book}/../",
            "catalogPath" to "/v2/{book}/{book}",
            "pagesPath" to "/book/{book}/missing",
            "pagesRowsKey" to "images[0]",
            "pagesDocumentId" to "script#state",
            "auth" to "false",
        )) {
            assertTrue(key, runCatching { ManagedNativeComic.decode("js_comick", mapOf(key to value)) }.isFailure)
        }
        assertNull(ManagedComickSource.fromProfile(ManagedNativeComic.decode("mangadex", mapOf("searchKey" to "query"))))
        assertEquals("js_comick", ManagedComickSource.fromProfile(ManagedNativeComic.decode("js_comick",
            mapOf("pagesPath" to "/works/{book}/reader/{chapter}")))?.id)
    }
}
