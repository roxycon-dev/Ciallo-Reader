package com.example.library

import com.example.download.downloadSha256
import org.junit.Assert.*
import org.junit.Test

class ComicDownloadPageIdentityTest {
    private val page = "https://fixture.invalid/shared/image.png"
    private val old = downloadSha256("old owned fixture".toByteArray())
    private val replacement = downloadSha256("replacement owned fixture".toByteArray())

    @Test fun samePageAndVersionLabelAreNotEquivalentAcrossDifferentScriptBytes() {
        assertNotEquals(comicDownloadPageIdentity(page, old), comicDownloadPageIdentity(page, replacement))
        assertEquals(comicDownloadPageIdentity(page, old), comicDownloadPageIdentity(page, old))
        assertNotEquals(comicDownloadPageIdentity(page, old), comicDownloadPageIdentity(page + "?page=2", old))
    }

    @Test fun otherSourceStampStillMatchesExistingOfflineCache() {
        assertEquals(downloadSha256(page.toByteArray()), comicDownloadPageIdentity(page, null))
        assertNotEquals(comicDownloadPageIdentity(page, null), comicDownloadPageIdentity(page, old))
    }
}
