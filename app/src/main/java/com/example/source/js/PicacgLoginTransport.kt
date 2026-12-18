package com.example.source.js

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** Preserve the configured sign-in origin. Never replay the credentials on a redirect. */
internal object PicacgLoginTransport {
    fun isLoginRequest(sourceKey: String, method: String, url: String): Boolean =
        sourceKey == "picacg" && method == "POST" &&
            url.toHttpUrlOrNull()?.encodedPath?.trimEnd('/')?.endsWith("/auth/sign-in") == true

    fun requireSecureUrl(url: String) {
        val target = url.toHttpUrl()
        require(target.isHttps && target.username.isEmpty() && target.password.isEmpty())
    }

    fun noRedirectClient(client: OkHttpClient): OkHttpClient =
        client.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()

    fun isRedirectStatus(status: Int): Boolean = status in 300..399
}
