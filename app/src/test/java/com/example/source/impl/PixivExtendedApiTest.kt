package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.ComicInfo
import com.example.source.SearchBook
import com.example.ui.pixiv.PixivSearchFilters
import com.example.ui.pixiv.PixivSearchMatch
import com.example.ui.pixiv.PixivSearchOrder
import com.example.ui.pixiv.PixivSearchRange
import com.example.ui.pixiv.PixivSearchTarget
import com.example.ui.pixiv.filterLoadedPixivResults
import com.example.ui.pixiv.loadedPixivTagSuggestions
import com.example.ui.pixiv.parsePixivSearchTarget
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PixivExtendedApiTest {
    @Test fun strictLinksYieldOnlyLocalRouteIdsAndNumbersKeepBothSearchKinds() {
        assertEquals(PixivSearchTarget.Artwork("1234"), parsePixivSearchTarget(" https://www.pixiv.net/en/artworks/1234?ref=feed "))
        assertEquals(PixivSearchTarget.Artist("44"), parsePixivSearchTarget("https://pixiv.net/users/44/"))
        assertEquals(PixivSearchTarget.Artwork("5678"), parsePixivSearchTarget("illust_id=5678"))
        val rejected = listOf(
            "5678", "http://www.pixiv.net/artworks/1", "https://www.pixiv.net.example/artworks/1",
            "https://www.pixiv.net:8443/artworks/1", "https://www.pixiv.net/en/artworks/not-a-number",
            "https://www.pixiv.net/en/artworks/1234/extra", "https://www.pixiv.net/artworks/0",
            "https://www.pixiv.net@other.example/artworks/1",
        )
        rejected.forEach { assertNull(it, parsePixivSearchTarget(it)) }
    }

    @Test fun typedWorkMetadataAndSafeMediaUseSyntheticJson() {
        val json = JSONObject(
            """
            {"id":123,"title":"Pencil","type":"illustration","width":900,"height":500,
             "page_count":1,"total_bookmarks":1700,"total_view":8500,"is_bookmarked":true,"illust_ai_type":2,"x_restrict":0,
             "image_urls":{"large":"https://i.pximg.net/preview.jpg"},
             "meta_single_page":{"original_image_url":"https://i.pximg.net/original.png"},
             "tags":[{"name":"ねこ","translated_name":"cat"}],
             "user":{"id":456,"name":"Artist"}}
            """.trimIndent(),
        )
        val work = requireNotNull(PixivParser.work(json))
        assertEquals(900, work.width)
        assertEquals(500, work.height)
        assertEquals(1, work.pageCount)
        assertEquals(1700, work.bookmarks)
        assertEquals(8500, work.views)
        assertEquals(true, work.bookmarked)
        assertTrue(work.isAi)
        assertFalse(work.restricted)
        assertEquals(listOf(PixivTag("ねこ", "cat")), work.tags)
        assertEquals("https://i.pximg.net/original.png", work.imagePages.single().originalUrl)
        json.remove("x_restrict")
        val unknown = requireNotNull(PixivParser.work(json))
        assertTrue(unknown.restricted)
        assertTrue(unknown.imagePages.isEmpty())
        assertNull(unknown.book.cover)
        assertNotNull(safePixivMediaUrl("https://i.pximg.net/frame.jpg"))
        assertNull(safePixivMediaUrl("http://i.pximg.net/frame.jpg"))
        assertNull(safePixivMediaUrl("https://pximg.net.example/frame.jpg"))
        assertNotNull(PixivApi.safeNextUrl("https://app-api.pixiv.net/v1/illust/ranking?offset=30"))
        assertNull(PixivApi.safeNextUrl("https://example.org/v1/illust/ranking"))
    }

    @Test fun filtersRespectPrivacyAndNeverUseOtherSourcesOrCountUnknownData() {
        val books = listOf(
            book("1", "2026-12-18T11:00:00+08:00", tags = listOf("风景：風景色")),
            book("2", "2026-12-19T11:00:00+08:00", tags = listOf("风景：風景色")),
            book("3", "2026-11-01T11:00:00+08:00", tags = listOf("风景：風景色")),
            book("4", "2026-12-19T11:00:00+08:00", tags = listOf("风景：風景色")),
            book("5", "2026-12-19T11:00:00+08:00", tags = listOf("风景：風景色")),
            book("6", "2026-12-20T11:00:00+08:00", tags = listOf("风景：風景色")),
            book("7", "2026-12-18T11:00:00+08:00", tags = listOf("cat")),
            book("8", "2026-12-19T11:00:00+08:00", tags = listOf("风景：風景色"), sourceId = "unrelated"),
        )
        val metadata = mapOf(
            "1" to work(books[0], 1500),
            "2" to work(books[1], 2000),
            "3" to work(books[2], 9000),
            "4" to work(books[3], 3000, restricted = true),
            "5" to work(books[4], 5000, ai = true),
            "7" to work(books[6], 8000),
        )
        val filters = PixivSearchFilters(
            minBookmarks = 1000, hideAi = true, order = PixivSearchOrder.BOOKMARKS,
            match = PixivSearchMatch.EXACT_TAG, range = PixivSearchRange.WEEK,
        )
        val visible = filterLoadedPixivResults(
            books, "#風景色", filters, PixivMuteState(),
            lookup = metadata::get, nowMillis = 1797742800000L,
        )
        assertEquals(listOf("2", "1"), visible.map { it.id })
        assertEquals(listOf("風景色"), loadedPixivTagSuggestions("風景", visible))
        assertEquals(
            emptyList<SearchBook>(),
            filterLoadedPixivResults(
                books, "#風景色", filters, PixivMuteState(tags = setOf("风景")),
                lookup = metadata::get, nowMillis = 1797742800000L,
            ),
        )
    }

    @Test fun localMuteStorePersistsAndCanUndoWithoutAffectingAnotherSource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("pixiv_mute_test_" + UUID.randomUUID(), Context.MODE_PRIVATE)
        try {
            val first = PixivMuteStore(prefs)
            val pixiv = book("23", "", tags = listOf("风景：風景色"))
            first.muteTag("#風景色")
            first.muteArtist("42")
            first.muteWork("25")
            val restored = PixivMuteStore(prefs)
            assertTrue(restored.state.value.matches(pixiv))
            assertFalse(restored.state.value.matches(pixiv.copy(sourceId = "another")))
            assertTrue(restored.state.value.matches(pixiv.copy(authorId = "42", comicInfo = null)))
            assertTrue(restored.state.value.matches(pixiv.copy(id = "25", comicInfo = null)))
            restored.unmuteTag("風景色")
            restored.unmuteArtist("42")
            restored.unmuteWork("25")
            assertEquals(PixivMuteState(), PixivMuteStore(prefs).state.value)
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test fun oldAccountSnapshotCannotUpdateNewAccountFollowOrBookmark() {
        try {
            PixivStateStore.setSession("101", invalidate = true)
            val previous = PixivStateStore.snapshot()
            assertEquals(previous, PixivStateStore.sessions.value)
            PixivStateStore.rememberFollow(previous, "301", true)
            assertEquals(true, PixivStateStore.follows.value["301"])
            PixivStateStore.setSession("102")
            assertEquals("102", PixivStateStore.sessions.value.ownerId)
            assertTrue(PixivStateStore.sessions.value.generation > previous.generation)
            PixivStateStore.rememberFollow(previous, "301", true)
            PixivStateStore.rememberBookmark(previous, "777", true)
            assertTrue(PixivStateStore.follows.value.isEmpty())
            assertTrue(PixivStateStore.bookmarks.value.isEmpty())
            PixivStateStore.rememberBookmark(PixivStateStore.snapshot(), "777", false)
            assertEquals(false, PixivStateStore.bookmarks.value["777"])
        } finally {
            PixivStateStore.setSession(null, invalidate = true)
        }
    }

    @Test fun rankingDatesCheckLeapDaysAndExpectedFormat() {
        assertTrue(isValidPixivRankingDate("2024-02-29"))
        assertFalse(isValidPixivRankingDate("2025-02-29"))
        assertFalse(isValidPixivRankingDate("2024-2-29"))
    }

    private fun book(id: String, date: String, tags: List<String>, sourceId: String = PIXIV_SOURCE_ID) = SearchBook(
        id = id, sourceId = sourceId, title = "Work " + id, author = "Artist",
        comicInfo = ComicInfo(tags = tags, updatedAt = date),
    )

    private fun work(book: SearchBook, bookmarks: Int, restricted: Boolean = false, ai: Boolean = false) = PixivWork(
        book = book, width = 100, height = 100, pageCount = 1, type = "illust", bookmarks = bookmarks,
        views = null, bookmarked = null, isAi = ai, restricted = restricted, tags = emptyList(), imagePages = emptyList(),
    )
}
