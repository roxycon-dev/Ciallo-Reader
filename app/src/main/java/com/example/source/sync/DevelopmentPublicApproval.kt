package com.example.source.sync

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import java.util.Collections
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Independently approved anonymous destinations for one repository source, in the same atomic release. */
internal data class DevelopmentPublicApproval(
    val id: String, val kind: String, val origin: HttpUrl, val license: String,
    val browsePathPrefixes: List<String>, val mediaPathPrefixes: List<String>,
) {
    fun allowsBrowse(url: HttpUrl): Boolean = allows(url, browsePathPrefixes) && url.encodedQuery == null
    fun allowsMedia(url: HttpUrl): Boolean = allows(url, mediaPathPrefixes) && url.encodedQuery == null

    private fun allows(url: HttpUrl, scopes: List<String>): Boolean =
        ManagedPublicTransfer.validEndpoint(url) && url.host == origin.host &&
            allowedPath(url.encodedPath) && scopes.any { url.encodedPath.startsWith(it) }

    fun requireAdapter(adapter: ManagedPublicAdapter) {
        require(adapter.origin.host == origin.host)
        require(allowsBrowse(origin.newBuilder().encodedPath(adapter.search.path).build()))
        require(adapter.search.query == null && adapter.discover.all {
            it.sortQuery == null && allowsBrowse(origin.newBuilder().encodedPath(it.path).build()) &&
                (it.pagination == null || it.pagination.localPageSize != null)
        }) { "Development preview only permits a query-free public index and local pages" }
        require(adapter.download == null && adapter.jsonList == null)
    }

    companion object {
        private val safePath = Regex("""/(?:[A-Za-z0-9_~-]+(?:\.[A-Za-z0-9_~-]+)*(?:/|$))+""")
        private val deniedRouteTokens = setOf(
            "login", "auth", "oauth", "token", "cookie", "private", "purchase", "paywall",
            "captcha", "challenge", "verify", "account", "password", "admin",
        )
        private fun allowedPath(path: String): Boolean = safePath.matches(path) &&
            path.lowercase().split(Regex("[^a-z0-9]+")).none { it in deniedRouteTokens }

        private val idPattern = Regex("""repo_[a-z0-9][a-z0-9_-]{0,58}""")
        private val fields = setOf("id", "kind", "origin", "license", "browsePathPrefixes", "mediaPathPrefixes")
        private const val MAX_APPROVALS = 12

        fun decode(json: String): Map<String, DevelopmentPublicApproval> =
            JsonReader(StringReader(json)).use { reader ->
                reader.isLenient = false
                val result = linkedMapOf<String, DevelopmentPublicApproval>()
                reader.beginArray()
                while (reader.hasNext()) {
                    require(result.size < MAX_APPROVALS)
                    val seen = hashSetOf<String>()
                    val values = hashMapOf<String, String>()
                    val scopes = hashMapOf<String, List<String>>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        require(key in fields && seen.add(key))
                        if (key.endsWith("Prefixes")) {
                            reader.beginArray()
                            val paths = arrayListOf<String>()
                            while (reader.hasNext()) {
                                require(paths.size < 8 && reader.peek() == JsonToken.STRING)
                                val path = reader.nextString()
                                require(path.length in 3..128 && path.endsWith("/") && allowedPath(path) &&
                                    path !in paths)
                                paths += path
                            }
                            reader.endArray()
                            require(paths.isNotEmpty())
                            scopes[key] = Collections.unmodifiableList(paths)
                        } else {
                            require(reader.peek() == JsonToken.STRING)
                            val value = reader.nextString()
                            require(value.length in 1..260 && value == value.trim() && value.none(Char::isISOControl))
                            values[key] = value
                        }
                    }
                    reader.endObject()
                    require(seen == fields)
                    val id = values.getValue("id")
                    val kind = values.getValue("kind")
                    val rawOrigin = values.getValue("origin")
                    val license = values.getValue("license")
                    require(idPattern.matches(id) && kind == "comic" && license.length <= 120 &&
                        rawOrigin.startsWith("https://") &&
                        ManagedPublicAdapter.hostAllowed(rawOrigin.removePrefix("https://").lowercase()) &&
                        rawOrigin == rawOrigin.lowercase())
                    val origin = requireNotNull(rawOrigin.toHttpUrlOrNull())
                    require(ManagedPublicTransfer.validEndpoint(origin) && origin.encodedPath == "/" &&
                        origin.encodedQuery == null)
                    require(result.put(id, DevelopmentPublicApproval(
                        id, kind, origin, license, scopes.getValue("browsePathPrefixes"), scopes.getValue("mediaPathPrefixes"),
                    )) == null)
                }
                reader.endArray()
                require(reader.peek() == JsonToken.END_DOCUMENT)
                Collections.unmodifiableMap(result)
            }
    }
}
