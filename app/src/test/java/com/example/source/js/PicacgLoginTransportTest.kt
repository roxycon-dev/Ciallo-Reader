package com.example.source.js

import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class PicacgLoginTransportTest {
    @Test fun signInKeepsTheConfiguredHttpsEndpointAndRejectsCredentialUrlDowngrades() {
        for (url in listOf("https://picaapi.picacomic.com/auth/sign-in",
            "https://fixture.example.org:8443/api/auth/sign-in/")) {
            assertTrue(PicacgLoginTransport.isLoginRequest("picacg", "POST", url))
            PicacgLoginTransport.requireSecureUrl(url)
            assertFalse(PicacgLoginTransport.isLoginRequest("mycomic", "POST", url))
            assertFalse(PicacgLoginTransport.isLoginRequest("picacg", "GET", url))
        }
        assertFalse(PicacgLoginTransport.isLoginRequest("picacg", "POST",
            "https://picaapi.picacomic.com/comics/advanced-search"))
        assertFalse(PicacgLoginTransport.isLoginRequest("picacg", "POST",
            "https://picaapi.picacomic.com/other?next=/auth/sign-in"))
        for (url in listOf("http://picaapi.picacomic.com/auth/sign-in",
            "https://user@picaapi.picacomic.com/auth/sign-in")) {
            assertTrue(PicacgLoginTransport.isLoginRequest("picacg", "POST", url))
            assertThrows(IllegalArgumentException::class.java) { PicacgLoginTransport.requireSecureUrl(url) }
        }
    }

    @Test fun signInDisablesAllRedirectsAndRetriesWithoutChangingNormalTraffic() {
        val normal = OkHttpClient.Builder().build()
        val login = PicacgLoginTransport.noRedirectClient(normal)
        assertFalse(login.followRedirects)
        assertFalse(login.followSslRedirects)
        assertFalse(login.retryOnConnectionFailure)
        assertTrue(normal.followRedirects)
        assertTrue(normal.followSslRedirects)
        assertTrue(normal.retryOnConnectionFailure)
        for (status in listOf(301, 302, 303, 307, 308))
            assertTrue(PicacgLoginTransport.isRedirectStatus(status))
        for (status in listOf(200, 401, 403, 429, 500))
            assertFalse(PicacgLoginTransport.isRedirectStatus(status))
    }
}
