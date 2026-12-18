package com.example.source.impl

import com.example.source.sync.requireStrictSourceObjectArray
import okhttp3.HttpUrl

private val positiveSfPage = Regex("[1-9][0-9]{0,3}")

/** Only the native anonymous GET pagination endpoint, with its original fixed read-only inputs. */
internal fun isSfPublicLatestRequest(url: HttpUrl): Boolean =
    url.isHttps && url.host == "m.sfacg.com" && url.port == 443 &&
        url.encodedPath == "/API/HTML5.ashx" && url.fragment == null &&
        url.username.isEmpty() && url.password.isEmpty() &&
        url.queryParameterNames == setOf("op", "index", "sign") &&
        url.queryParameterValues("op") == listOf("latest") &&
        url.queryParameterValues("sign") == listOf("false") &&
        url.queryParameterValues("index").singleOrNull()?.let(positiveSfPage::matches) == true

/** Reject HTML, JavaScript wrappers, stray content, lenient tokens and non-object list items. */
internal fun requireSfPublicLatestArray(payload: String): String {
    val json = payload.trim { it == ' ' || it == '\r' || it == '\n' || it == '\t' }
    requireStrictSourceObjectArray(json, maxEntries = 1000)
    return json
}
