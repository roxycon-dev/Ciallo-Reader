package com.example.ui

import com.example.library.OnlineNovelChapterState
import com.example.library.OnlineNovelWebsiteFailure
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.source.SourceWebsiteAction
import org.junit.Assert.*
import org.junit.Test

class OnlineNovelOfficialLinkTest {
    @Test fun aliceOffersOnlyTheCurrentFailedChapterAnOfficialWebsiteAction() {
        val work = SearchBook(id = "internal-book-id", sourceId = "alicesw", title = "Fixture", author = "")
        val chapter = ComicChapter(id = "chapter-id", title = "Fixture chapter")
        val action = SourceWebsiteAction("https://alicesw4.homes/books/1234", "Open original site")
        val failed = OnlineNovelChapterState(
            requested = chapter,
            error = "403",
            websiteFailure = OnlineNovelWebsiteFailure(work.id, action),
        )

        assertEquals(action, aliceNovelWebsiteFailureAction(work, chapter, failed))
        assertEquals("403", failed.error)
        assertNull(aliceNovelWebsiteFailureAction(null, chapter, failed))
        assertNull(aliceNovelWebsiteFailureAction(work.copy(id = "another-book"), chapter, failed))
        assertNull(aliceNovelWebsiteFailureAction(work.copy(sourceId = "fanqie"), chapter, failed))
        assertNull(aliceNovelWebsiteFailureAction(work, chapter.copy(id = "another-chapter"), failed))
        assertNull(aliceNovelWebsiteFailureAction(work, chapter.copy(external = true), failed))
        assertNull(aliceNovelWebsiteFailureAction(work, chapter, failed.copy(requested = chapter.copy(external = true))))
        assertNull(aliceNovelWebsiteFailureAction(work, chapter, failed.copy(loading = true)))
        assertNull(aliceNovelWebsiteFailureAction(work, chapter, failed.copy(error = null)))
        assertNull(aliceNovelWebsiteFailureAction(work, chapter, failed.copy(websiteFailure = null)))
        listOf(
            "http://alicesw4.homes/books/1234",
            "https://alicesw4.homes@other.invalid/books/1234",
            "https://mangadex.org/",
            "https://alicesw4.homes/read/1234",
            "https://alicesw4.homes/books/1234?next=other",
        ).forEach {
            val invalid = failed.copy(websiteFailure = OnlineNovelWebsiteFailure(work.id, SourceWebsiteAction(it, action.label)))
            assertNull(aliceNovelWebsiteFailureAction(work, chapter, invalid))
        }
    }

    @Test fun failedFanqieChapterCanHandOffOnlyToItsCanonicalPublisherPage() {
        val id = "7600000000000000002"
        val link = "https://fanqienovel.com/reader/$id"
        assertEquals(link, officialNovelFailureLink("fanqie", link))
        assertNull(officialNovelFailureLink("untrusted", link))
        listOf(
            "http://fanqienovel.com/reader/$id",
            "https://other.invalid/reader/$id",
            "https://fanqienovel.com@other.invalid/reader/$id",
            "https://fanqienovel.com.other.invalid/reader/$id",
            "https://fanqienovel.com/page/$id",
            "$link?redirect=elsewhere",
            "$link#fragment",
        ).forEach { assertNull(officialNovelFailureLink("fanqie", it)) }
    }
}
