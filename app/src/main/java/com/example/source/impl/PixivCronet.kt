package com.example.source.impl

import android.content.Context
import com.example.source.network.DirectCronetTransport
import com.example.source.network.DirectRouteInterceptor
import com.example.source.network.DirectRouteRegistry
import okhttp3.Interceptor
import java.io.IOException

/**
 * Compatibility facade delegating to [DirectCronetTransport] for Pixiv routes.
 */
internal object PixivCronet {
    data class Result(val status: Int, val headers: List<Pair<String, String>>, val body: ByteArray, val protocol: String)

    fun init(context: Context) {
        DirectCronetTransport.init(context)
    }

    fun isAvailable(): Boolean = DirectCronetTransport.isAvailable()

    @Throws(IOException::class)
    fun execute(url: String, method: String, headers: List<Pair<String, String>>, body: ByteArray?): Result {
        val route = DirectRouteRegistry.match("app-api.pixiv.net")
            ?: throw IOException("Pixiv direct route is not configured")
        val res = DirectCronetTransport.execute(route, url, method, headers, body)
        return Result(res.status, res.headers, res.body, res.protocol)
    }
}

/** Compatibility facade delegating to [DirectRouteInterceptor]. */
internal object PixivCronetInterceptor : Interceptor by DirectRouteInterceptor
