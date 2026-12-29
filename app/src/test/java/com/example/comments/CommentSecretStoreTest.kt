package com.example.comments

import com.example.ui.reader.CommentLoginTarget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CommentSecretStoreTest {
    @Test fun mergesCookieHeadersAndRequiresNonEmptyLoginValues() {
        assertEquals(mapOf("x" to "a=b", "empty" to "", "wr_skey" to "last"),
            parseCookieMap("x=a=b; invalid; empty=; wr_skey=first; wr_skey=last"))
        val weread = CommentLoginTarget.WEREAD
        assertNull(weread.loginCookies { "wr_skey=; wr_vid=9" })
        assertNull(weread.loginCookies { "not_wr_skey=token; wr_vid=9" })
        val (web, reader) = weread.cookieUrls
        val cookies = mapOf(web to "wr_skey=first; wr_vid=9", reader to "wr_skey=last; other=1")
        assertEquals("wr_skey=last; wr_vid=9; other=1", weread.loginCookies(cookies::get))
        val qidian = CommentLoginTarget.QIDIAN
        assertNull(qidian.loginCookies { "ywguid=9; ywkey=; qidian_token=; e1=" })
        assertNull(qidian.loginCookies { "ywguid=; ywkey=token" })
        for (name in listOf("ywkey", "qidian_token", "e1")) {
            assertEquals("ywguid=9; $name=token", qidian.loginCookies { "ywguid=9; $name=token" })
        }
        val douban = CommentLoginTarget.DOUBAN
        assertNull(douban.loginCookies { "dbcl2= " })
        assertEquals("dbcl2=token", douban.loginCookies { "dbcl2=token" })
        assertNull(CommentLoginTarget.forProvider("unknown"))
    }

    @Test fun storesScopablePrintableCookieHeadersAndKeepsTheApiKeySeparate() = runBlocking {
        val values = mutableMapOf<String, String>()
        val store = CommentSecretStore(values::get, values::set, { values.remove(it) })
        assertFalse(store.hasCookies("weread"))
        store.saveWeReadApiKey("wrk-example")
        store.saveCookies("weread", " wr_vid=9;\r\n wr_skey=token ")
        store.saveCookies("qidian", "ywguid=1; ywkey=key")
        assertEquals("wr_vid=9; wr_skey=token", store.readCookies("weread"))
        assertEquals("ywguid=1; ywkey=key", values["comment_web_cookies_qidian"])
        assertTrue(store.hasCookies("weread"))
        store.clearCookies("weread")
        assertNull(store.readCookies("weread"))
        assertTrue(store.hasCookies("qidian"))
        assertEquals("wrk-example", store.readWeReadApiKey())
        store.clearWeReadApiKey()
        assertNull(store.readWeReadApiKey())
    }

    @Test fun rejectsInvalidProviderIdsAndCookieCharacters() = runBlocking {
        val store = CommentSecretStore({ null }, { _, _ -> error("Invalid cookie written") }, {})
        for (header in listOf("", " \r\n", "a=中文", "a=\u0000", "a=\tb")) {
            assertTrue(runCatching { store.saveCookies("weread", header) }.exceptionOrNull() is IllegalArgumentException)
        }
        for (id in listOf("", "WeRead", "../weread", "weread-login")) {
            assertTrue(runCatching { store.readCookies(id) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { store.saveCookies(id, "a=b") }.exceptionOrNull() is IllegalArgumentException)
        }
    }
}
