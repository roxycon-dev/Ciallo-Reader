package com.example.ui

import org.junit.Assert.*
import org.junit.Test

class OnlineNovelOfficialLinkTest {
    @Test fun failedFanqieChapterCanHandOffOnlyToItsCanonicalPublisherPage() {
        val id = "7600000000000000002"
        val link = "https://fanqienovel.com/reader/$id"
        assertEquals(link, officialNovelFailureLink("fanqie", link))
        assertNull(officialNovelFailureLink("untrusted", link))
        listOf(
            "http://fanqienovel.com/reader/$id",
            "https://other.invalid/reader/$id",
            "https://fanqienovel.com@other.invalid/reader/$id",
            "https://fanqienovel.com.other.invalid/reader/$id",
            "https://fanqienovel.com/page/$id",
            "$link?redirect=elsewhere",
            "$link#fragment",
        ).forEach { assertNull(officialNovelFailureLink("fanqie", it)) }
    }
}
