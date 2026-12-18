package com.example.source.sync

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** All alternate selectors stay on the built-in media domains and use anonymous secure transfer. */
internal object ManagedBundleMedia {
    private val mediaHosts = mapOf(
        "aimanhua" to setOf("www.alipaypay.com", "mh.iqtao.cn", "dm.iqtao.cn", "manga.iqtao.cn", "i0.wp.com", "i1.wp.com", "i2.wp.com", "i3.wp.com"),
        "bilimanga" to setOf("www.bilimanga.net", "bilimanga.net"),
        "nineteen" to setOf("m.sxchex.com", "www.sxchex.com", "sxchex.com"),
        "pufei" to setOf("www.pufeimh.com", "m.pufeimh.com", "www.guoman.net", "m.guoman.net", "dmw.546457.xyz",
            "s1.325784.xyz", "s2.325784.xyz", "tu.mhttu.cc", "c-nd2-1.6wm.top", "c-nd3-1.6wm.top"),
        "vomic" to setOf("www.vomicmh.com", "api.vomicmh.com", "vomicmh.com"),
        "xipi" to setOf("cover.s3imgs.top", "hip-tx-1.s3imgs.top", "hip-tx-s1.s3imgs.top", "m.hipmh.com"),
        "comick" to setOf("comick.art", "cdn1.comicknew.pictures", "cdn2.comicknew.pictures", "meo.comick.pictures"),
    )

    fun image(sourceKey: String, value: String): String? {
        val url = value.toHttpUrlOrNull() ?: return null
        if (url.host !in mediaHosts[sourceKey].orEmpty() || !ManagedPublicTransfer.validEndpoint(url)) return null
        if (url.host in setOf("i0.wp.com", "i1.wp.com", "i2.wp.com", "i3.wp.com") &&
            url.pathSegments.firstOrNull() != "manga.iqtao.cn") return null
        return ManagedPublicTransfer.imageUrl(url)
    }

    fun token(value: String): Boolean = value.toHttpUrlOrNull()?.let(ManagedPublicTransfer::isRoute) ?: false
}
