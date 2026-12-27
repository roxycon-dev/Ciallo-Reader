package com.example.source.impl

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [33])
class PixivNovelSourceTest {
    @Test fun seriesAndImages() = runBlocking {
        val source = PixivNovelSource(api = { path ->
            when {
                path.startsWith("/v2/novel/detail") -> JSONObject("""{"novel":{"id":12,"title":"two","series":{"id":8}}}""")
                path.startsWith("/v2/novel/series") -> JSONObject("""{"novels":[{"id":11,"title":"one"}],"next_url":"https://app-api.pixiv.net/v2/novel/series?series_id=8&last_order=1"}""")
                else -> JSONObject("""{"novels":[{"id":12,"title":"two"}]}""")
            }
        }, html = { """<script>Object.defineProperty(window, 'pixiv', {value: {"novel":{"text":"[chapter:Hello]abc[uploadedimage:1][newpage]def[pixivimage:9-2]","images":{"1":{"urls":{"original":"https://i.pximg.net/a.jpg"}}},"illusts":{"9-2":{"illust":{"images":{"medium":"https://i.pximg.net/b.jpg"}}}}}}});</script>""" })
        assertEquals(listOf("11", "12"), source.getChapters("12").getOrNull()?.map { it.id })
        assertEquals("pixiv_novel", source.search("test").getOrNull()?.single()?.sourceId)
        val content = requireNotNull(source.getChapterContent("12").getOrNull())
        assertTrue(content.blocks.first().isHeading)
        assertEquals("Hello\n\nabc\n\ndef", content.text)
        assertEquals(listOf("https://i.pximg.net/a.jpg", "https://i.pximg.net/b.jpg"), content.blocks.mapNotNull { it.imageUrl })
    }

    @Test fun aliceRetainsIllustrationsInOrder() {
        val content = AliceSwParser.chapterFromApi(JSONObject("""{"data":{"content":"before<img src='/api/v1/media/a'>after<img src='https://other.invalid/a'>"}}"""),
            null, null, "https://example.org")
        assertEquals("before\n\nafter", content.text)
        assertEquals("https://example.org/api/v1/media/a", content.blocks[1].imageUrl)
        assertEquals(3, content.blocks.size)
    }
}
