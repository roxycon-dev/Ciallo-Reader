package com.example.comments

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class HostFailover(
    providerId: String,
    hosts: List<String>,
    private val cache: CommentCacheStore? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val origins = hosts.map { it.toHttpUrl() }.distinct().also { require(it.isNotEmpty()) }
    private val lock = Mutex()
    private val key = JSONArray(listOf("host", providerId)).toString()
    private var sticky: HttpUrl? = null
    private var expiresAt = 0L
    private var restored = false

    internal fun client(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

    suspend fun <T> tryHosts(fetch: suspend (HttpUrl) -> T): T {
        val lastGood = lock.withLock {
            if (!restored) {
                val saved = cache?.getProviderData(key)
                sticky = origins.firstOrNull { it.toString() == saved?.stringOrNull("host") }
                expiresAt = saved?.optLong("expiresAt") ?: 0
                restored = true
            }
            sticky?.takeIf { now() < expiresAt }
        }
        var failure: IOException? = null
        val failedHosts = mutableListOf<String>()
        for (origin in (listOfNotNull(lastGood) + origins).distinct()) {
            currentCoroutineContext().ensureActive()
            val result = try {
                fetch(origin)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                failedHosts.add(origin.host)
                failure = e
                continue
            }
            lock.withLock {
                if (sticky != origin || now() >= expiresAt) {
                    sticky = origin
                    expiresAt = now() + TTL_MS
                    cache?.putProviderData(key, JSONObject().put("host", origin.toString())
                        .put("expiresAt", expiresAt), TTL_MS)
                }
            }
            return result
        }
        val last = checkNotNull(failure)
        throw IOException("${failedHosts.joinToString(" → ")}: ${last.message.orEmpty()}", last)
    }

    /** Public pages can use absolute links to either mirror. Keep the winning origin. */
    internal fun resolve(active: HttpUrl, href: String): HttpUrl? {
        val linked = active.resolve(href) ?: return null
        if (origins.none { it.host == linked.host && it.port == linked.port }) return null
        return linked.newBuilder().scheme(active.scheme).host(active.host).port(active.port).build()
    }

    private companion object {
        const val TTL_MS = 24 * 60 * 60_000L
    }
}
