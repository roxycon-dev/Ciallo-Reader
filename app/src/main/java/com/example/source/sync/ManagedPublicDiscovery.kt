package com.example.source.sync

import android.util.JsonReader
import android.util.JsonToken
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverNativeCategory
import com.example.discover.DiscoverQuery
import okhttp3.HttpUrl

/** Opt-in, data-only discovery for anonymous repository HTML adapters. */
internal object ManagedPublicDiscovery {
    data class EntryRules(
        val rows: String,
        val link: String,
        val title: String,
        val author: String?,
        val cover: String?,
    )
    data class Pagination(val query: String?, val maxPages: Int, val next: String?, val localPageSize: Int? = null)
    data class Feed(
        val id: String,
        val label: String,
        val kind: String,
        val range: String?,
        val path: String,
        val pagination: Pagination?,
        val entries: EntryRules?,
        val sortQuery: String? = null,
        val sortValue: String? = null,
    ) {
        fun url(origin: HttpUrl, page: Int): HttpUrl? {
            if (page !in 1..(pagination?.maxPages ?: 1)) return null
            return origin.newBuilder().encodedPath(path.replace("{page}", page.toString())).apply {
                sortQuery?.let { addQueryParameter(it, sortValue) }
                pagination?.query?.let { key -> addQueryParameter(key, page.toString()) }
            }.build()
        }
    }

    private val feedId = Regex("[a-z][a-z0-9_-]{0,47}")
    private val supportedKinds = setOf("updates", "ranking", "category", "recommend")

    fun decode(reader: JsonReader, development: Boolean = false): List<Feed> {
        require(reader.peek() == JsonToken.BEGIN_ARRAY) { "Public discovery expects a feed list" }
        reader.beginArray()
        val feeds = ArrayList<Feed>()
        while (reader.hasNext()) {
            require(feeds.size < 16) { "Too many public discovery feeds" }
            feeds += readFeed(reader, development)
        }
        reader.endArray()
        require(feeds.any { it.kind == "ranking" || it.kind == "updates" }) { "Public discovery requires a default dimension" }
        require(feeds.count { it.kind == "recommend" } <= 1 &&
            feeds.map { it.id }.distinct().size == feeds.size &&
            feeds.filter { it.range != null }.map { it.kind to it.range }.distinct().size == feeds.count { it.range != null }
        ) { "Conflicting public discovery feed" }
        return feeds.toList()
    }

    fun catalog(feeds: List<Feed>): DiscoverCatalog = if (feeds.isEmpty()) DiscoverCatalog() else DiscoverCatalog(
        feeds = feeds.filter { it.kind != "category" }.map { DiscoverFeed(it.id, it.label, it.kind, it.range) },
        categories = feeds.filter { it.kind == "category" }.map { DiscoverNativeCategory(it.id, it.label) },
        explicit = true,
        declared = true,
        capabilities = feeds.mapNotNull { feed -> feed.range?.let { feed.kind to it } }
            .groupBy({ it.first }, { it.second }),
    )

    fun route(feeds: List<Feed>, query: DiscoverQuery): Feed? {
        if (query.cursor != null || !query.status.isNullOrBlank() && query.status !in setOf("all", "全部")) return null
        if (query.categoryId != null) return feeds.firstOrNull { it.kind == "category" && it.id == query.categoryId }
        if (query.categoryIds.isNotEmpty()) {
            return query.categoryIds.firstNotNullOfOrNull { id -> feeds.firstOrNull { it.kind == "category" && it.id == id } }
        }
        if (query.standardCategories.isNotEmpty()) return null
        if (query.feedId != null) return feeds.firstOrNull { it.kind != "category" && it.id == query.feedId }
        val kind = when (query.dimension) {
            DiscoverDimension.RANKING -> "ranking"
            DiscoverDimension.UPDATES -> "updates"
            else -> null
        }
        return feeds.firstOrNull { it.kind == kind && it.range == query.range }
    }

    private fun readFeed(reader: JsonReader, development: Boolean): Feed {
        val strings = HashMap<String, String>()
        var pagination: Pagination? = null
        var entries: EntryRules? = null
        reader.fields {
            when (it) {
                "id", "label", "kind", "range", "path", "sortQuery", "sortValue" -> strings[it] = reader.text()
                "pagination" -> pagination = readPagination(reader, development)
                "entries" -> entries = readEntries(reader)
                else -> throw IllegalArgumentException("Unknown public discovery feed field")
            }
        }
        val id = strings.required("id")
        val label = strings.required("label")
        val kind = strings.required("kind")
        val range = strings["range"]
        val path = strings.required("path")
        require(feedId.matches(id) && label.validLabel() && kind in supportedKinds &&
            ManagedPublicAdapter.safeFixedPath(path.replace("{page}", "1"))) { "Invalid public discovery feed" }
        require(when (kind) {
            "ranking" -> range != null && range in DiscoverDimension.RANKING.ranges
            "updates" -> range != null && range in DiscoverDimension.UPDATES.ranges
            else -> range == null
        }) { "Invalid public discovery range" }
        val pathPaging = pagination != null && pagination.query == null && pagination.localPageSize == null
        require(path.split("{page}").size == if (pathPaging) 2 else 1)
        val sort = strings["sortQuery"]
        val value = strings["sortValue"]
        require((sort == null) == (value == null))
        if (sort != null) require(ManagedPublicAdapter.safeQueryName(sort) &&
            sort != pagination?.query && requireNotNull(value).matches(Regex("[A-Za-z0-9_-]{1,48}")))
        return Feed(id, label, kind, range, path, pagination, entries, sort, value)
    }

    private fun readEntries(reader: JsonReader): EntryRules {
        val values = HashMap<String, String>()
        reader.fields {
            require(it in setOf("rows", "link", "title", "author", "cover")) { "Unknown public discovery row field" }
            values[it] = reader.text()
        }
        return EntryRules(
            ManagedPublicAdapter.safeScope(values.required("rows")),
            ManagedPublicAdapter.safeAnchor(values.required("link")),
            ManagedPublicAdapter.safeText(values.required("title")),
            values["author"]?.let { ManagedPublicAdapter.safeText(it) },
            values["cover"]?.let { ManagedPublicAdapter.safeImage(it) },
        )
    }

    private fun readPagination(reader: JsonReader, development: Boolean): Pagination {
        val values = HashMap<String, String>()
        var maxPages: Int? = null
        var pageSize: Int? = null
        reader.fields {
            when (it) {
                "query", "next", "mode" -> values[it] = reader.text()
                "pageSize" -> {
                    require(development && reader.peek() == JsonToken.NUMBER)
                    pageSize = reader.nextString().takeIf { n -> n.matches(Regex("[1-9][0-9]?")) }
                        ?.toInt()?.takeIf { n -> n in 1..20 } ?: error("Invalid local index page size")
                }
                "maxPages" -> {
                    require(reader.peek() == JsonToken.NUMBER) { "Expected public discovery page maximum" }
                    maxPages = reader.nextString().takeIf { n -> n.length == 1 && n[0] in '2'..'8' }?.toInt()
                        ?: throw IllegalArgumentException("Invalid public discovery page maximum")
                }
                else -> throw IllegalArgumentException("Unknown public discovery pagination field")
            }
        }
        if (values["mode"] == "path") {
            require(values.keys == setOf("mode", "next") && pageSize == null)
            return Pagination(null, requireNotNull(maxPages), ManagedPublicAdapter.safeAnchor(values.required("next")))
        }
        if (values["mode"] != null || pageSize != null) {
            require(development && values.keys == setOf("mode") && values["mode"] == "local" && pageSize != null)
            return Pagination(null, requireNotNull(maxPages), null, pageSize)
        }
        val query = values.required("query")
        require(ManagedPublicAdapter.safeQueryName(query)) { "Invalid public discovery page parameter" }
        return Pagination(query, requireNotNull(maxPages), ManagedPublicAdapter.safeAnchor(values.required("next")))
    }

    private inline fun JsonReader.fields(read: (String) -> Unit) {
        require(peek() == JsonToken.BEGIN_OBJECT) { "Expected a public discovery object" }
        beginObject()
        val seen = HashSet<String>()
        while (hasNext()) {
            val key = nextName()
            require(seen.add(key)) { "Duplicate public discovery key" }
            read(key)
        }
        endObject()
    }

    private fun JsonReader.text(): String {
        require(peek() == JsonToken.STRING) { "Expected public discovery text" }
        return nextString().also { require(it.length in 1..161) { "Invalid public discovery text size" } }
    }

    private fun Map<String, String>.required(key: String): String =
        requireNotNull(get(key)) { "Missing public discovery field: " + key }

    private fun String.validLabel(): Boolean {
        if (this != trim() || isEmpty()) return false
        var index = 0
        var count = 0
        while (index < length) {
            val codePoint = codePointAt(index)
            if (++count > 40 || Character.getType(codePoint) in setOf(Character.CONTROL.toInt(),
                    Character.FORMAT.toInt(), Character.SURROGATE.toInt(), Character.LINE_SEPARATOR.toInt(),
                    Character.PARAGRAPH_SEPARATOR.toInt())
            ) return false
            index += Character.charCount(codePoint)
        }
        return true
    }
}
