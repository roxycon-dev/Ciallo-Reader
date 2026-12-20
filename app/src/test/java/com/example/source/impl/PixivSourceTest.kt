package com.example.source.impl

import com.example.discover.DiscoverDimension
import com.example.discover.comicDiscoverMenu
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PixivSourceTest {
    private val multiPage = JSONObject(
        """
        {
          "id": 125547965, "title": "测试作品", "type": "manga",
          "image_urls": {
            "square_medium": "https://i.pximg.net/c/360x360_70/img-master/img/2024/12/26/01/27/47/125547965_p0_square1200.jpg",
            "medium": "https://i.pximg.net/c/540x540_70/img-master/img/2024/12/26/01/27/47/125547965_p0_master1200.jpg",
            "large": "https://i.pximg.net/c/600x1200_90/img-master/img/2024/12/26/01/27/47/125547965_p0_master1200.jpg"
          },
          "caption": "<br />简介 链接",
          "user": {
            "id": 4004637, "name": "画师甲", "account": "abc",
            "profile_image_urls": {"medium": "https://i.pximg.net/user-profile/img/avatar.jpg"},
            "is_followed": true
          },
          "tags": [
            {"name": "漫画", "translated_name": "漫画"},
            {"name": "ブルーアーカイブ", "translated_name": "碧蓝档案"},
            {"name": "original", "translated_name": null}
          ],
          "create_date": "2024-12-26T01:27:47+09:00", "page_count": 2,
          "meta_single_page": {},
          "meta_pages": [
            {"image_urls": {"original": "https://i.pximg.net/img-original/img/2024/12/26/01/27/47/125547965_p0.jpg", "large": "https://i.pximg.net/c/600x1200_90/img-master/img/2024/12/26/01/27/47/125547965_p0_master1200.jpg"}},
            {"image_urls": {"original": "https://i.pximg.net/img-original/img/2024/12/26/01/27/47/125547965_p1.png"}}
          ]
        }
        """.trimIndent()
    )

    @Test fun searchBookMapsPixivIllustFieldsAndTags() {
        val book = PixivParser.searchBook(multiPage)!!
        assertEquals("125547965", book.id)
        assertEquals(PIXIV_SOURCE_ID, book.sourceId)
        assertEquals("测试作品", book.title)
        assertEquals("画师甲", book.author)
        assertEquals("4004637", book.authorId)
        assertEquals(true, book.authorFollowed)
        assertTrue(book.cover.orEmpty().contains("p0_master1200"))
        assertEquals("简介 链接", book.description)
        assertEquals(listOf("漫画", "碧蓝档案：ブルーアーカイブ", "original"), book.comicInfo?.tags)
        assertEquals(listOf("画师甲（ID: 4004637）"), book.comicInfo?.artists)
        assertTrue(book.comicInfo?.artists.orEmpty().none { it == book.author })
    }

    @Test fun pageUrlsUseOriginalQualityForMultiPageAndStillPreviewForUgoira() {
        assertEquals(
            listOf(
                "https://i.pximg.net/img-original/img/2024/12/26/01/27/47/125547965_p0.jpg",
                "https://i.pximg.net/img-original/img/2024/12/26/01/27/47/125547965_p1.png",
            ),
            PixivParser.pageUrls(multiPage),
        )
        val single = JSONObject(
            """{"id":1,"title":"单页","type":"illust","image_urls":{"large":"https://i.pximg.net/c/large.jpg"},
               "meta_single_page":{"original_image_url":"https://i.pximg.net/img-original/img/a.jpg"},"meta_pages":[]}"""
        )
        assertEquals(listOf("https://i.pximg.net/img-original/img/a.jpg"), PixivParser.pageUrls(single))
        val ugoira = JSONObject(
            """{"id":2,"title":"动图","type":"ugoira","image_urls":{"large":"https://i.pximg.net/c/still.jpg"},
               "meta_single_page":{},"meta_pages":[{"image_urls":{"original":"https://i.pximg.net/zip.zip"}}]}"""
        )
        assertEquals(listOf("https://i.pximg.net/c/still.jpg"), PixivParser.pageUrls(ugoira))
    }

    @Test fun numericArtistIdBecomesAnArtistCardWithAvatarAndFollowState() {
        val user = JSONObject(
            """{"id":4004637,"name":"画师甲","account":"abc",
                "profile_image_urls":{"px_170x170":"https://i.pximg.net/user-profile/img/170.jpg"},"is_followed":false}"""
        )
        val card = PixivParser.artistCard(user, false)!!
        assertEquals("pixiv-user:4004637", card.id)
        assertTrue(isPixivArtistBook(card))
        assertEquals("4004637", pixivArtistUserId(card))
        assertEquals("画师甲", card.title)
        assertTrue(card.author.contains("4004637"))
        assertEquals("https://i.pximg.net/user-profile/img/170.jpg", card.cover)
        assertEquals(false, card.authorFollowed)
        assertNull(pixivArtistUserId(PixivParser.searchBook(multiPage)!!))
        assertFalse(isPixivArtistBook(PixivParser.searchBook(multiPage)!!))
    }

    @Test fun nextUrlOnlyAcceptsOfficialHttpsApiHost() {
        assertNotNull(PixivApi.safeNextUrl("https://app-api.pixiv.net/v1/illust/ranking?mode=day&offset=30"))
        assertNull(PixivApi.safeNextUrl("http://app-api.pixiv.net/v1/illust/ranking"))
        assertNull(PixivApi.safeNextUrl("https://app-api.pixiv.net.evil.example/v1/illust/ranking"))
        assertNull(PixivApi.safeNextUrl("https://evil.example/v1/illust/ranking"))
        assertNull(PixivApi.safeNextUrl("https://user:pass@app-api.pixiv.net/v1/x"))
        assertNull(PixivApi.safeNextUrl("https://app-api.pixiv.net:8443/v1/x"))
        assertNull(PixivApi.safeNextUrl(""))
    }

    @Test fun imageHeadersAddPixivRefererAndMobileUaOnlyForPximgHosts() = runBlocking {
        val source = PixivSource()
        val owned = "https://i.pximg.net/img-original/img/2024/12/26/01/27/47/125547965_p0.jpg"
        val lookalike = "https://i.pximg.net.evil.example/img.jpg"
        val headers = source.getChapterImageHeaders("125547965", listOf(owned, lookalike))
        assertEquals(PIXIV_REFERER, headers.getValue(owned)["Referer"])
        assertEquals(PIXIV_IMAGE_UA, headers.getValue(owned)["User-Agent"])
        assertEquals(PIXIV_REFERER, headers.getValue(lookalike)["Referer"])
        assertNull(headers.getValue(lookalike)["User-Agent"])
        assertEquals(PIXIV_IMAGE_UA, source.getCoverHeaders(owned)["User-Agent"])
    }

    @Test fun discoverCatalogDeclaresFollowUpdatesPicksAndRankings() = runBlocking {
        val source = PixivSource()
        val catalog = (source.discoverCatalog(false) as SourceResult.Success).data
        assertTrue(catalog.declared)
        assertTrue(catalog.dynamicCategories)
        val follow = catalog.feeds.first { it.id == "px:follow" }
        assertEquals("updates", follow.kind)
        assertEquals(4, catalog.feeds.count { it.kind == "recommend" })
        assertTrue(catalog.feeds.any { it.id == "px:bookmarks:public" })
        assertTrue(catalog.feeds.any { it.id == "px:bookmarks:private" })
        assertTrue(catalog.feeds.any { it.kind == "ranking" && it.id == "px:rank:day" })
        val menu = comicDiscoverMenu(catalog, DiscoverDimension.UPDATES, "最新", null, null)!!
        val updatesTab = menu.tabs.first { it.dimension == DiscoverDimension.UPDATES }
        assertEquals(listOf("px:follow"), updatesTab.choices.map { it.feedId })
        val rankingTab = menu.tabs.first { it.dimension == DiscoverDimension.RANKING }
        assertTrue(rankingTab.choices.any { it.feedId == "px:rank:week" })
        assertTrue(menu.tabs.first().hasPicks)
    }

    @Test fun discoverRequiresLoginWithManagementNotice() = runBlocking {
        val source = PixivSource()
        val result = source.discover(com.example.discover.DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "px:follow"))
        assertTrue(result is SourceResult.Error)
        assertEquals(com.example.i18n.tr("该源需要登录：请在书源管理中登录"), (result as SourceResult.Error).exception.message)
    }
}
