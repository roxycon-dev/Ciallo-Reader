package com.example.comments

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WeReadNuxtParserTest {
    @Test fun mapsIifeParametersAndExtractsPublicBookData() {
        val data = requireNotNull(WeReadNuxtParser.parseState(publicWeReadDetail)).getJSONArray("data").getJSONObject(0)
        val bookmark = data.getJSONObject("bestBookMarks").getJSONArray("items").getJSONObject(0)
        assertEquals("深夜下起了雨", bookmark.getString("markText"))
        assertEquals(52, bookmark.getInt("totalCount"))
        val reviews = data.getJSONObject("reviewData")
        assertEquals(106215, reviews.getInt("reviewsCnt"))
        assertEquals("长评", reviews.getJSONArray("reviews").getJSONObject(0)
            .getJSONObject("review").getJSONObject("review").getString("content"))
    }

    @Test fun decodesJsEscapesAndStaticNullWithoutExecutingCode() {
        val html = """<script>window.__NUXT__=(function(a,b,c,d){return {text:a,copy:a,flags:[b,c,d]}}
            ('\u96e8\x21\n\t\'\\\"\/',true,null,void 0));</script>"""
        val state = requireNotNull(WeReadNuxtParser.parseState(html))
        assertEquals("雨!\n\t'\\\"/", state.getString("text"))
        assertEquals(state.getString("text"), state.getString("copy"))
        val flags = state.getJSONArray("flags")
        assertTrue(flags.getBoolean(0))
        assertTrue(flags.isNull(1))
        assertTrue(flags.isNull(2))
    }

    @Test fun malformedAndOverlyNestedStatesReturnNull() {
        val nested = "[".repeat(130) + "0" + "]".repeat(130)
        for (payload in listOf("{data:[1", "{data 'missing colon'}", "{data:fetch('example')}",
            "{data:'invalid \\uZZZZ'}", "{data:$nested}", "(function(a){return {data:a}}())")) {
            assertNull(payload, WeReadNuxtParser.parseState("<script>window.__NUXT__=$payload;</script>"))
        }
        assertNull(WeReadNuxtParser.parseState("<html />"))
    }
}
