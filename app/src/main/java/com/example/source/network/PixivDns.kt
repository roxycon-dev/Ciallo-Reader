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
    fun addressesFor(hostname: String): List<InetAddress>? =
        DirectRouteRegistry.match(hostname)?.takeIf { it.id == "pixiv" }?.edgeAddresses
}
