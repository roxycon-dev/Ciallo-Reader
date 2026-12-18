package com.example.source.js

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Validate a resolved page URL without normalizing its signed path or query. */
internal fun ehentaiHttpsPageAddress(raw: String): String? {
    if (raw.any(Char::isISOControl) || '\\' in raw) return null
    val value = raw.trim().let { if (it.startsWith("//")) "https:" + it else it }
    val url = value.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty() || url.fragment != null)
        return null
    return value
}

/** H@H uses a dedicated image transport/cache; match the actual HTTPS authority. */
internal fun isEhentaiHathImageUrl(value: String): Boolean {
    val url = ehentaiHttpsPageAddress(value)?.toHttpUrlOrNull() ?: return false
    val host = url.host.removeSuffix(".")
    return host == "hath.network" || host.endsWith(".hath.network")
}
