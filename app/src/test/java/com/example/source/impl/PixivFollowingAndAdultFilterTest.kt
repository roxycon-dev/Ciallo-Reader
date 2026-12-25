package com.example.source.impl

import com.example.source.SearchBook
import com.example.ui.pixiv.PixivSearchFilters
import com.example.ui.pixiv.filterLoadedPixivResults
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PixivFollowingAndAdultFilterTest {

    @Test
    fun artistProfileRespectsAllowRestrictedForPreviewCovers() {
        val payload = JSONObject().apply {
            put("user", JSONObject().apply {
                put("id", "12345")
                put("name", "TestArtist")
                put("is_followed", true)
            })
            put("illusts", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "9001")
                    put("x_restrict", 1)
                    put("image_urls", JSONObject().put("square_medium", "https://i.pximg.net/c/360x360/img-master/9001.jpg"))
                })
                put(JSONObject().apply {
                    put("id", "9002")
                    put("x_restrict", 0)
                    put("image_urls", JSONObject().put("square_medium", "https://i.pximg.net/c/360x360/img-master/9002.jpg"))
                })
            })
        }

        val all = PixivParser.artistProfile(payload, allowRestricted = true)!!
        assertEquals(listOf("https://i.pximg.net/c/360x360/img-master/9001.jpg", "https://i.pximg.net/c/360x360/img-master/9002.jpg"), all.previewCovers)
        assertEquals(listOf("9001", "9002"), all.previewIllustIds)

        val safeOnly = PixivParser.artistProfile(payload, allowRestricted = false)!!
        assertEquals(listOf("https://i.pximg.net/c/360x360/img-master/9002.jpg"), safeOnly.previewCovers)
        assertEquals(listOf("9002"), safeOnly.previewIllustIds)
    }

    @Test
    fun filterLoadedPixivResultsIncludesAdultWorksWhenAllowRestrictedTrue() {
        val r18Book = SearchBook("101", PIXIV_SOURCE_ID, "R18 Work", "Artist", "https://i.pximg.net/a.jpg", comicId = "101")
        val safeBook = SearchBook("102", PIXIV_SOURCE_ID, "Safe Work", "Artist", "https://i.pximg.net/b.jpg", comicId = "102")
        val works = mapOf(
            "101" to PixivWork(r18Book, 800, 1200, 1, "illust", 50, 500, true, false, true, emptyList(), emptyList()),
            "102" to PixivWork(safeBook, 800, 1200, 1, "illust", 20, 200, false, false, false, emptyList(), emptyList()),
        )

        val all = filterLoadedPixivResults(
            books = listOf(r18Book, safeBook),
            query = "",
            policy = PixivSearchFilters(),
            mutes = PixivMuteState(),
            lookup = { works[it] },
            allowRestricted = true,
        )
        assertEquals(listOf("101", "102"), all.map { it.id })

        val filtered = filterLoadedPixivResults(
            books = listOf(r18Book, safeBook),
            query = "",
            policy = PixivSearchFilters(),
            mutes = PixivMuteState(),
            lookup = { works[it] },
            allowRestricted = false,
        )
        assertEquals(listOf("102"), filtered.map { it.id })
        assertTrue(filtered.none { it.id == "101" })
    }
}
