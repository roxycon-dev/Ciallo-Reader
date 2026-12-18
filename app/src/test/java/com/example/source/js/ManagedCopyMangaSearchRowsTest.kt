package com.example.source.js

import com.example.source.sync.ManagedNativeComic
import org.junit.Assert.*
import org.junit.Test

class ManagedCopyMangaSearchRowsTest {
    @Test fun acceptsOnlyTwoSearchRowKeysAndNeverAppliesToTheMultiAccountEdition() {
        assertEquals("list", ManagedNativeComic.decode("js_copy_manga", mapOf("searchRowsKey" to "list")).copyMangaSearchRowsKey)
        assertEquals("items", ManagedNativeComic.decode("js_copy_manga", mapOf("searchRowsKey" to "items")).copyMangaSearchRowsKey)
        for (value in listOf("related", "recommend", "comments", "__proto__", "https://elsewhere.invalid")) {
            assertTrue(runCatching { ManagedNativeComic.decode("js_copy_manga", mapOf("searchRowsKey" to value)) }.isFailure)
        }
        assertTrue(runCatching {
            ManagedNativeComic.decode("js_copy_manga_multi_accounts", mapOf("searchRowsKey" to "list"))
        }.isFailure)
    }

    @Test fun replacesOnlyTheOwnedSearchShapeAndKeepsLegacyOnUnknownOrReplayedBody() {
        val fixture = """
          class Authored {
            category = {
              load() { return { comics: data["results"]["list"].map(parseComic), }; }
            }
            search = {
              load() { return { comics: data["results"]["list"].map(parseComic), }; }
            }
            favorites = {
              load() { return { comics: data["results"]["list"].map(parseComic), }; }
            }
          }
        """.trimIndent()
        val patched = ManagedCopyMangaSearchRows.patch(fixture)
        assertTrue(ManagedCopyMangaSearchRows.supportsOverride(patched))
        assertFalse(ManagedCopyMangaSearchRows.supportsOverride(fixture))
        assertEquals(fixture.substringBefore("search ="), patched.substringBefore("search ="))
        assertEquals(fixture.substringAfter("favorites ="), patched.substringAfter("favorites ="))
        assertEquals(patched, ManagedCopyMangaSearchRows.patch(patched))
        assertEquals(fixture.substringBefore("favorites ="),
            ManagedCopyMangaSearchRows.patch(fixture.substringBefore("favorites =")))
        assertTrue(ManagedCopyMangaSearchRows.isLayoutMismatch("Error: CIALLO_COPY_SEARCH_LAYOUT"))
        assertFalse(ManagedCopyMangaSearchRows.isLayoutMismatch("Invalid status code: 403"))
    }
}
