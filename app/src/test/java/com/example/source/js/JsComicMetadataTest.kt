package com.example.source.js

import com.example.source.SearchBook
import com.example.source.withComicDetail
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class JsComicMetadataTest {
    @Test fun galleryNumbersAreAvailableEvenBeforeLoadingDetailsAndNeverReplaceTheKey() {
        listOf(
            Triple("js_jm", "JM001234", "001234"),
            Triple("js_jm", "https://example.org/album/1234/name?source=9", "1234"),
            Triple("js_nhentai", "/g/45678/", "45678"),
            Triple("js_ehentai", "1234/abcd012345", "1234"),
            Triple("js_ehentai", "https://example.org/g/4567/secret/?p=5", "4567"),
            Triple("js_wnacg", "/photos-index-aid-391.html", "391"),
            Triple("js_hitomi", "/manga/title-999.html", "999"),
            Triple("js_custom", "12345", "12345"),
        ).forEach { (source, key, expected) ->
            val snapshot = SearchBook(key, source, "作品", "")
            assertEquals(expected, ComicNumber.display(snapshot))
            val detail = JsComicMetadata.book(JSONObject("""{"title":"作品"}"""), source, key)
            assertEquals(expected, detail.comicId)
            assertEquals(key, snapshot.withComicDetail(detail).id)
            assertEquals(expected, ComicNumber.display(snapshot.copy(comicId = key)))
        }
    }

    @Test fun fallbackReadsGalleryMetadataButDoesNotShowOpaqueKeysOrPageNumbers() {
        val key = "title-a3820"
        val detail = JsComicMetadata.book(JSONObject("""{"album_id":1729}"""), "js_jm", key)
        assertEquals("1729", detail.comicId)
        assertEquals(key, detail.id)
        assertNull(ComicNumber.display(detail.copy(comicId = null)))
        assertNull(ComicNumber.extract("js_custom", "https://example.org/book?token=123&page=7"))
        assertEquals("1729", detail.withComicDetail(detail.copy(comicId = "")).comicId)
        assertEquals("native-5", ComicNumber.display(detail.copy(sourceId = "native", comicId = "native-5")))
        val custom = SearchBook("/gallery/00234/", "json_custom", "作品", "")
        assertEquals("00234", ComicNumber.display(custom))
        assertEquals("91", ComicNumber.display(custom.copy(comicId = "91")))
        assertNull(ComicNumber.display(custom.copy(id = "/story/my-title-2025")))
    }

    @Test fun `object author aliases survive the upstream metadata update`() {
        val data = JSONObject("""{"title":"作品","author":{"nick":"甲"},
            "authors":[{"username":"乙"},{"title":"丙"},{"name":"甲","nick":"甲"}],
            "artist":{"nick":"丁"}}""")
        val book = JsComicMetadata.book(data, "goda", "123")
        assertEquals("甲、乙、丙", book.author)
        assertEquals(listOf("丁"), book.comicInfo?.artists)
        assertEquals("作品", book.title)
    }

    @Test fun `subtitle update counts are not authors`() {
        val data = JSONObject("""{"title":"作品","subtitle":"最新第12话","tags":["冒险"]}""")
        assertEquals("", JsComicMetadata.book(data, "source", "id").author)
    }
    @Test fun `named categories preserve true authors artists status and aliases`() {
        val data = JSONObject("""{"title":"作品","description":"第一段<br>第二段","tags":{
            "作者":["甲","乙"],"artist":["丙"],"状态":["已完结"],"别名":["Alias"],"语言":["中文"]}}""")
        val book = JsComicMetadata.book(data, "source", "id")
        assertEquals("甲、乙", book.author)
        assertEquals(listOf("丙"), book.comicInfo?.artists)
        assertEquals("已完结", book.comicInfo?.status)
        assertEquals(listOf("Alias"), book.comicInfo?.alternateTitles)
        assertEquals("中文", book.language)
        assertTrue(book.description.orEmpty().contains("第一段"))
        assertFalse(book.description.orEmpty().contains("<br>"))
    }
}
