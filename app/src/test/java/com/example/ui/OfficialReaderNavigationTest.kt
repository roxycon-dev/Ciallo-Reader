package com.example.ui

import org.junit.Assert.*
import org.junit.Test

class OfficialReaderNavigationTest {
    @Test fun `official handoff retains only the exact chosen HTTPS chapter`() {
        val href = "https://fanqienovel.com/reader/7302710541020037682"
        assertEquals(href, fanqieBrowserChapterUrl(href))
        assertEquals(href, fanqieBrowserChapterUrl(href.replace(".com/", ".com:443/")))
        assertNull(fanqieBrowserChapterUrl(href.replace("/reader/", "/page/")))
        assertNull(fanqieBrowserChapterUrl(href.replace(".com/", ".com.evil.invalid/")))
        assertNull(fanqieBrowserChapterUrl(href.replace("https:", "http:")))
        assertNull(fanqieBrowserChapterUrl(href.replace(".com/", ".com:8443/")))
        assertNull(fanqieBrowserChapterUrl(href.replace(".com/", ".com@different.invalid/")))
        assertNull(fanqieBrowserChapterUrl("$href?source=web"))
        assertNull(fanqieBrowserChapterUrl("$href#text"))
    }

    @Test fun `real world response status is not an unexpected blank window`() {
        assertEquals(OfficialReaderFailure.MISSING, officialReaderHttpFailure(404))
        assertEquals(OfficialReaderFailure.MISSING, officialReaderHttpFailure(410))
        for (code in listOf(401, 403, 451)) {
            assertEquals(OfficialReaderFailure.RESTRICTED, officialReaderHttpFailure(code))
            assertFalse(officialReaderHttpFailure(code).canRetry)
        }
        assertEquals(OfficialReaderFailure.BUSY, officialReaderHttpFailure(429))
        assertFalse(officialReaderHttpFailure(429).canRetry)
        assertEquals(OfficialReaderFailure.SERVER, officialReaderHttpFailure(503))
        assertTrue(officialReaderHttpFailure(503).canRetry)
    }

    @Test fun `failed font or previously viewed chapter cannot overwrite the active chapter state`() {
        val href = "https://fanqienovel.com/reader/7302710541020037682"
        assertTrue(officialReaderErrorApplies(true, href, href))
        assertFalse(officialReaderErrorApplies(false, href, href))
        assertFalse(officialReaderErrorApplies(true, href.replace("682", "683"), href))
        assertFalse(officialReaderErrorApplies(false, "https://fanqienovel.com/font.woff2", href))
    }
}
