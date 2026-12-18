package com.example.source.impl

import okhttp3.HttpUrl

/** App-owned routes only. Repository data may select a key, never expand the authority or route set. */
internal fun wenkuManagedEpubLink(home: HttpUrl, bookId: String, raw: String): HttpUrl {
    require(home.isHttps && home.host == "wenku8.ywy.moe" && home.port == 443 &&
        home.username.isEmpty() && home.password.isEmpty() && home.encodedPath == "/" &&
        home.encodedQuery == null && home.fragment == null) { "Unexpected Wenku8 origin" }
    require(bookId.matches(Regex("[1-9][0-9]{0,8}"))) { "Invalid Wenku8 book identity" }
    for (suffix in listOf("download", "download.epub")) {
        val known = home.newBuilder().addPathSegments("api/books")
            .addPathSegment(bookId).addPathSegment(suffix).build()
        // Compare before parsing upstream bytes: no masking via URL normalization, user info,
        // query, fragment, protocol-relative link, dot segment, slash escape or port alias.
        if (raw == known.toString() || raw == known.encodedPath) return known
    }
    error("Wenku8 did not return an approved direct EPUB link")
}
