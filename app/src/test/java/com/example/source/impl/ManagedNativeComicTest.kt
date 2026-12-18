package com.example.source.impl

import com.example.source.sync.ManagedNativeComic
import org.junit.Assert.*
import org.junit.Test

class ManagedNativeComicTest {
    @Test fun routesAreRelativeBoundedAndHaveExactSafeIdentityPlaceholders() {
        fun accepts(field: String, value: String) =
            runCatching { ManagedNativeComic.decode("mangadex", mapOf(field to value)) }.isSuccess
        assertTrue(accepts("catalogPath", "/v2/manga/{id}/feed"))
        assertTrue(accepts("searchKey", "text"))
        for (invalid in listOf("https://evil.example/", "//evil.example", "///manga", "/x/..",
            "/x/%2f", "/x?auth=a", "/x#frag", "/x/", "/x/{id}", "/x\\other")) {
            assertFalse(invalid, accepts("searchPath", invalid))
        }
        for (invalid in listOf("/without-id", "/{id}/{id}", "/v2/{anything}", "/prefix-{id}")) {
            assertFalse(invalid, accepts("catalogPath", invalid))
        }
        assertFalse(accepts("searchKey", "limit"))
        assertFalse(accepts("searchKey", "contentRating[]"))
        assertFalse(accepts("searchLimit", "0"))
        assertFalse(accepts("searchLimit", "25"))
        assertFalse(accepts("origin", "api.mangadex.org"))
        val rule = ManagedMangaDexRoutes.DEFAULT
        assertEquals("/manga/book-id", rule.withId(rule.detailPath, "book-id"))
        assertTrue(runCatching { rule.withId(rule.detailPath, "book/../other") }.isFailure)
    }
}
