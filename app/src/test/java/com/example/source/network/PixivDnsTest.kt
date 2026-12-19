package com.example.source.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixivDnsTest {
    @Test fun pixivHostsUseVerifiedCloudflareEdges() {
        for (host in listOf(
            "app-api.pixiv.net", "oauth.secure.pixiv.net", "accounts.pixiv.net",
            "i.pximg.net", "s.pximg.net", "www.pixiv.net", "pixiv.net",
        )) {
            val addresses = PixivDns.addressesFor(host)
            assertTrue("Missing edge addresses for $host", addresses != null && addresses.size == 4)
            assertTrue(addresses!!.any { it.hostAddress == "104.18.10.118" })
            assertTrue(addresses.all { it.address.size == 4 })
        }
        assertEquals(
            listOf("104.18.10.118", "104.18.11.118", "104.18.42.239", "172.64.145.1"),
            PixivDns.addressesFor("  APP-API.PIXIV.NET. ")!!.map { it.hostAddress },
        )
    }

    @Test fun unrelatedHostsAreNotOverridden() {
        assertNull(PixivDns.addressesFor("example.com"))
        assertNull(PixivDns.addressesFor("pixiv.net.evil.example"))
        assertNull(PixivDns.addressesFor("notpixiv.net"))
    }

    @Test fun networkDnsReturnsPinnedPixivAddresses() {
        val dns = NetworkDns.dns(NetworkSettings(dohEnabled = true))
        val addresses = dns.lookup("i.pximg.net")
        assertEquals("104.18.10.118", addresses.first().hostAddress)
        assertEquals(4, addresses.size)
    }
}
