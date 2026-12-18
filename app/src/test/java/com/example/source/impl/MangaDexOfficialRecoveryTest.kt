package com.example.source.impl

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class MangaDexOfficialRecoveryTest {
    private val api = "https://api.mangadex.org/manga".toHttpUrl()

    @Test fun onlyAnOfficialExactChallengeRedirectIsRecognized() {
        assertTrue(MangaDexOfficialRecovery.recognized(api, 302, "https://mangadex.org/edge/challenge", null))
        assertTrue(MangaDexOfficialRecovery.recognized(api, 307, "/edge/challenge", null))
        for (location in listOf(
            "https://mangadex.org.example/edge/challenge", "http://mangadex.org/edge/challenge",
            "https://mangadex.org:8443/edge/challenge", "https://username@mangadex.org/edge/challenge",
            "https://mangadex.org/not-a-challenge", "https://mangadex.org/edge/challenge/unrelated",
        )) assertFalse(location, MangaDexOfficialRecovery.recognized(api, 302, location, null))
        assertFalse(MangaDexOfficialRecovery.recognized(api, 403, "/edge/challenge", null))
        assertFalse(MangaDexOfficialRecovery.recognized(api, 429, null, null))
    }

    @Test fun mitigationHeaderOnlyCountsOnTheOfficialApiHost() {
        assertTrue(MangaDexOfficialRecovery.recognized(api, 403, null, "Challenge"))
        assertFalse(MangaDexOfficialRecovery.recognized(
            "https://manga.example/manga".toHttpUrl(), 403, null, "challenge",
        ))
    }

    @Test fun generatedBrowserDestinationCannotIncludeAnArbitraryUrl() {
        val work = "391b0423-d847-456f-aff0-8b0cfc03066b"
        val chapter = "423e2eae-a7a2-4a8b-ac03-a8351462d71d"
        assertEquals("https://mangadex.org/", MangaDexOfficialRecovery.destination("//malicious.example"))
        assertEquals("https://mangadex.org/title/$work", MangaDexOfficialRecovery.destination(work, "../elsewhere"))
        assertEquals("https://mangadex.org/chapter/$chapter", MangaDexOfficialRecovery.destination(work, chapter))
    }
}
