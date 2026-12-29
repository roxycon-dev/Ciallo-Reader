package com.example.comments

import org.junit.Assert.*
import org.junit.Test

class CommentLoginSpecTest {
    @Test fun qidianRejectsGuestsAndRequiresAsciiIdentityAndAuthCookie() {
        val spec = CommentLoginSpec.QIDIAN
        for (id in listOf("", "0", "１２", "abc")) {
            assertFalse(spec.isLoggedIn(mapOf("ywguid" to id, "ywkey" to "ticket")))
        }
        assertFalse(spec.isLoggedIn(mapOf("ywguid" to "123")))
        for (name in listOf("ywkey", "qidian_token", "e1")) {
            assertTrue(spec.isLoggedIn(mapOf("ywguid" to "123", name to "ticket")))
        }
    }

    @Test fun qidianPrefersPrimaryCookiesAndSettlesOnlyOnTheQidianDomain() {
        val spec = CommentLoginSpec.QIDIAN
        val values = mapOf(
            "https://m.qidian.com/" to "ywguid=21; ywkey=primary",
            "https://passport.yuewen.com/" to "ywguid=0; ywkey=passport; ticket=1",
        )
        assertEquals("ywguid=21; ywkey=primary; ticket=1", spec.loginCookies(values::get))
        assertTrue(spec.canSettle("qidian.com"))
        assertTrue(spec.canSettle("m.QIDIAN.com"))
        assertFalse(spec.canSettle("passport.yuewen.com"))
        assertFalse(spec.canSettle("passport.qidian.com"))
        assertFalse(spec.canSettle("notqidian.com"))
        assertFalse(spec.canSettle("qidian.com.example.org"))
        assertFalse(spec.canSettle(null))
    }

    @Test fun wereadAndDoubanRequireTheirSessionCookies() {
        val weread = CommentLoginSpec.WEREAD
        assertTrue(weread.isLoggedIn(mapOf("wr_vid" to "42", "wr_skey" to "key")))
        assertFalse(weread.isLoggedIn(mapOf("wr_vid" to "0", "wr_skey" to "key")))
        assertFalse(weread.isLoggedIn(mapOf("wr_vid" to "42")))
        assertTrue(weread.canSettle("i.weread.qq.com"))
        val douban = CommentLoginSpec.DOUBAN
        assertTrue(douban.isLoggedIn(mapOf("dbcl2" to "secret")))
        assertFalse(douban.isLoggedIn(mapOf("dbcl2" to " ")))
        assertTrue(douban.canSettle("m.douban.com"))
    }
}
