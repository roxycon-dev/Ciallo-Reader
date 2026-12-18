package com.example.source.impl

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WenkuManagedEpubLinkTest {
    private val home = "https://wenku8.ywy.moe/".toHttpUrl()
    @Test fun onlyTwoSameBookReadOnlyRoutesCanBecomeManagedEpubs() {
        for (suffix in listOf("download", "download.epub")) {
            val target = "https://wenku8.ywy.moe/api/books/117/$suffix".toHttpUrl()
            assertEquals(target, wenkuManagedEpubLink(home, "117", target.toString()))
            assertEquals(target, wenkuManagedEpubLink(home, "117", target.encodedPath))
        }
    }

    @Test fun downloadLinkNeverAcceptsServerAuthorityOrOtherBookIdentity() {
        for (bad in listOf(
            "", " /api/books/117/download", "/api/books/118/download", "api/books/117/download",
            "//wenku8.ywy.moe/api/books/117/download", "/api/books/117/download?access=1",
            "/api/books/117/download.epub#fragment", "/api/books/119/../117/download",
            "/api/books/117/%64ownload", "/api/books/117/download/", "/api/books/117/free",
            "https://reader@wenku8.ywy.moe/api/books/117/download",
            "https://example.org/api/books/117/download", "http://wenku8.ywy.moe/api/books/117/download",
        )) assertTrue(bad, runCatching { wenkuManagedEpubLink(home, "117", bad) }.isFailure)
        assertTrue(runCatching {
            wenkuManagedEpubLink("https://example.org/".toHttpUrl(), "117", "/api/books/117/download")
        }.isFailure)
    }
}
