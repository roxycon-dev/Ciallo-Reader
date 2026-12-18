package com.example.ui

import org.junit.Assert.*
import org.junit.Test

class FanqieOfficialReaderTest {
    private val canonical = "https://fanqienovel.com/reader/7600000000000000001"

    @Test fun `official fallback only for failed native Fanqie chapter`() {
        assertEquals(canonical, fanqieOfficialReaderUrl("fanqie", canonical, true))
        assertNull(fanqieOfficialReaderUrl("fanqie", canonical, false))
        assertNull(fanqieOfficialReaderUrl("ihuaben", canonical, true))
        assertNull(fanqieOfficialReaderUrl("fanqie", null, true))
    }

    @Test fun `main frame restricted to canonical chapter route and exact host`() {
        for (url in listOf("$canonical?q=1", "$canonical#part", "https://fanqienovel.com/page/7600000000000000001",
            "https://fanqienovel.com.evil.test/reader/7600000000000000001", canonical.replace("https:", "http:"),
            canonical.replace(".com/", ".com:444/"), canonical.replace("fanqienovel.com", "guest@fanqienovel.com"),
            canonical.replace("/reader/", "/%72eader/"))) {
            assertFalse(url, fanqieOfficialWebRequestAllowed(url, true))
        }
        assertTrue(fanqieOfficialWebRequestAllowed("https://fanqienovel.com/favicon.ico", false))
        assertFalse(fanqieOfficialWebRequestAllowed("https://external.example/basic.js", false))
        assertFalse(fanqieOfficialWebRequestAllowed("file:///tmp/book", false))
    }

    @Test fun `verified assets cannot become navigation targets or permit unsafe paths`() {
        val script = "https://lf-fe.fqnovelstatic.com/obj/novel-fanqie-fe/toutiao/muye/static/reader.js"
        val font = "https://lf3-awef.bytetos.com/obj/awesome-font/c/fixture.woff2"
        assertEquals("application/javascript", fanqieStaticAssetType(script, false, "GET"))
        assertEquals("text/css", fanqieStaticAssetType(script.replace(".js", ".css"), false, "HEAD"))
        assertEquals("font/woff2", fanqieStaticAssetType(font, false, "GET"))
        assertEquals("font/otf", fanqieStaticAssetType(font.replace("lf3-", "lf6-").replace(".woff2", ".otf"), false, "GET"))
        assertNull(fanqieStaticAssetType(font, false, "POST"))
        assertNull(fanqieStaticAssetType(font, true, "GET"))
        listOf(font.replace(".com/", ".com.evil.test/"), font.replace(".com/", ".com:444/"),
            font.replace("https://", "http://"), font.replace("lf3-", "abc@lf3-"),
            font.replace("/c/", "/c/../"), font.replace("/c/", "/c/%2e%2e/"),
            font.replace(".woff2", ".js"), font.replace("/awesome-font/", "/analytics/"),
            script.replace("/muye/", "/telemetry/")).forEach {
            assertNull(it, fanqieStaticAssetType(it, false, "GET"))
        }
    }

    @Test fun `static asset replies reject redirects and content type mismatches`() {
        assertTrue(fanqieStaticAssetResponseAllowed("text/css", 200, "text/css; charset=UTF-8"))
        assertTrue(fanqieStaticAssetResponseAllowed("application/javascript", 200, "text/javascript"))
        assertTrue(fanqieStaticAssetResponseAllowed("font/woff2", 200, "font/woff2"))
        assertFalse(fanqieStaticAssetResponseAllowed("font/woff2", 302, "font/woff2"))
        assertFalse(fanqieStaticAssetResponseAllowed("font/woff2", 200, "text/html"))
        assertFalse(fanqieStaticAssetResponseAllowed("font/woff2", 200, null))
    }
}
