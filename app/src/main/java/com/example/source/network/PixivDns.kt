package com.example.source.network

import java.net.InetAddress

/**
 * Pixiv API, OAuth, account pages and image hosts are served by Cloudflare edges.
 * Resolving those hosts through the local DNS is unreliable on networks where Pixiv
 * domains are polluted or unreachable; connecting to a verified Cloudflare edge address
 * with the original hostname (SNI + certificate verification stay enabled) works
 * directly, matching PixEz's network-enhancement approach without weakening TLS.
 *
 * See PixEz `PixezNetworkSettings` (http3EdgeAddresses / ECH overrides).
 */
internal object PixivDns {
    private val edgeAddresses: List<InetAddress> = listOf(
        "104.18.10.118",
        "104.18.11.118",
        "104.18.42.239",
        "172.64.145.1",
    ).map(::ipv4)

    /** Hosts verified to serve valid Pixiv TLS certificates on the Cloudflare edges above. */
    private val hosts = setOf(
        "app-api.pixiv.net",
        "oauth.secure.pixiv.net",
        "accounts.pixiv.net",
        "i.pximg.net",
        "s.pximg.net",
        "www.pixiv.net",
        "pixiv.net",
    )

    fun addressesFor(hostname: String): List<InetAddress>? =
        if (hostname.trim().trimEnd('.').lowercase() in hosts) edgeAddresses else null

    private fun ipv4(address: String): InetAddress {
        val parts = address.split('.')
        require(parts.size == 4) { "Invalid IPv4 address" }
        return InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray())
    }
}
