package com.example.source.js

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EhentaiImageRoutingTest {
    @Test fun routesOnlyTheActualHathHttpsHost() {
        assertTrue(isEhentaiHathImageUrl("https://hath.network/example.png"))
        assertTrue(isEhentaiHathImageUrl("https://cdn.HATH.network:443/example.png"))
        assertTrue(isEhentaiHathImageUrl("https://cdn.hath.network./example.png"))
    }

    @Test fun keepsLookalikesAndUnusableAuthorityOutOfDedicatedTransport() {
        for (url in listOf(
            "https://hath.network.example.invalid/example.png",
            "https://nothath.network/example.png",
            "https://example.invalid/hath.network/example.png",
            "https://example.invalid/picture?target=hath.network",
            "https://hath.network@example.invalid/example.png",
            "https://user:secret@cdn.hath.network/example.png",
            "http://cdn.hath.network/example.png",
            "//cdn.hath.network/example.png",
            "not a URL"
        )) {
            assertFalse(url, isEhentaiHathImageUrl(url))
        }
    }
}
