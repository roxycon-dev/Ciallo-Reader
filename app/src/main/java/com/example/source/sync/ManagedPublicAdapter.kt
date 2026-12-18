package com.example.source.sync

import android.util.JsonReader
import android.util.JsonToken
import com.example.source.BookSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A bounded data-only adapter for openly accessible, publisher-authorized HTML sources.
 * No scripts, APIs requiring authentication, user headers, regex, or redirects.
 */
internal class ManagedPublicAdapter private constructor(
    val origin: HttpUrl,
    val search: Search,
    val detail: Detail?,
    val catalog: Catalog?,
    val reader: Reader?,
    val images: Images?,
    val download: Download?,
    val discover: List<ManagedPublicDiscovery.Feed>,
    private val nativePath: String? = null,
    private val numericId: Boolean = false,
    val jsonList: ManagedJsonList? = null,
) {
    // Native providers retain the identity used by their details, shelf and downloads.
    fun savedBookId(url: HttpUrl): String? {
        val path = url.encodedPath
        val pattern = nativePath ?: return path + (url.encodedQuery?.let { "?$it" }.orEmpty())
        if (url.encodedQuery != null) return null
        val prefix = pattern.substringBefore("{id}")
        val suffix = pattern.substringAfter("{id}")
        if (!path.startsWith(prefix) || !path.endsWith(suffix)) return null
        val value = path.removePrefix(prefix).removeSuffix(suffix)
        if (value.length !in 1..20 || value.any { it !in '0'..'9' }) return null
        return if (numericId) value else path
    }

    data class Search(val path: String, val query: String?, val rows: String, val link: String,
        val title: String, val author: String?, val cover: String?)
    data class Detail(val title: String, val author: String?, val cover: String?, val description: String?)
    data class Catalog(val rows: String?, val link: String?, val title: String?, val singleDocument: Boolean = false)
    data class Reader(val content: String)
    data class Images(val rows: String)
    data class Download(val link: String, val format: String)

    fun requireKind(kind: String) {
        require(when (kind) {
            "novel" -> catalog != null && reader != null && images == null && download == null
            "comic" -> catalog != null && reader == null && images != null && download == null
            "ebook" -> catalog == null && reader == null && images == null && download != null
            else -> false
        }) { "Public adapter operations do not match the source kind" }
    }

    fun createSource(id: String, title: String, kind: String): BookSource =
        createSource(id, title, kind, ManagedPublicHtmlTransport)

    internal fun createSource(id: String, title: String, kind: String, transport: ManagedPublicDocumentTransport): BookSource {
        require(ManagedSourceCatalogDecoder.isRepositorySourceId(id))
        return createCatalogSource(id, title, kind, transport, null)
    }

    internal fun createCatalogSource(id: String, title: String, kind: String, transport: ManagedPublicDocumentTransport,
        approval: DevelopmentPublicApproval?): BookSource {
        require(ManagedSourceCatalogDecoder.isOfficialSourceId(id)) { "Invalid public adapter source ID" }
        requireKind(kind)
        return ManagedPublicAdapterSource(id, title, kind, this, transport, approval)
    }

    companion object {
        private val domain = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""")
        private val deniedTlds = setOf("localhost", "local", "lan", "internal", "test", "invalid",
            "example", "onion", "arpa", "corp", "home")
        private val requestPath = Regex("""/(?:[A-Za-z0-9_~-]+(?:\.[A-Za-z0-9_~-]+)*(?:/|$))*""")
        private val queryParam = Regex("[A-Za-z][A-Za-z0-9_-]{0,31}")
        private val selectorDelimiter = Regex(" *> *| +")
        private val tag = Regex("^[A-Za-z][A-Za-z0-9-]{0,20}")
        private val compound = Regex(
            """(?:[A-Za-z][A-Za-z0-9-]{0,20}(?:[.#][A-Za-z_][A-Za-z0-9_-]{0,31}){0,4}|""" +
                """(?:[.#][A-Za-z_][A-Za-z0-9_-]{0,31}){1,4})(?:\[(?:href|src|data-src)\])?"""
        )
        private val forbiddenTags = setOf("html", "body", "head", "script", "style", "noscript", "iframe",
            "form", "object", "embed", "template")

        internal fun hostAllowed(host: String): Boolean =
            host.length <= 253 && domain.matches(host) && host.substringAfterLast('.') !in deniedTlds

        private enum class Selector { TEXT, SCOPE, ANCHOR, IMAGE }

        private fun String.css(role: Selector = Selector.TEXT): String {
            require(length in 1..120 && this == trim() && all { it in ' '..'~' }) { "Invalid public selector" }
            val chunks = selectorDelimiter.split(this)
            require(chunks.size in 1..6 && chunks.all {
                compound.matches(it) && tag.find(it)?.value?.lowercase() !in forbiddenTags
            }) { "Invalid public selector syntax" }
            require(chunks.dropLast(1).none { '[' in it }) { "Only the final selector may specify an attribute" }
            val last = chunks.last()
            val attribute = last.substringAfter('[', "").substringBefore(']')
            val lastTag = tag.find(last)?.value?.lowercase()
            require(when (role) {
                Selector.TEXT -> attribute.isEmpty()
                Selector.SCOPE -> attribute.isEmpty() && ('.' in last || '#' in last)
                Selector.ANCHOR -> (attribute.isEmpty() || attribute == "href") && (lastTag == null || lastTag == "a")
                Selector.IMAGE -> attribute in setOf("", "src", "data-src") && (lastTag == null || lastTag == "img")
            }) { "Invalid public selector role" }
            require(attribute.isEmpty() || lastTag != null) { "Attribute selector requires an element tag" }
            return this
        }

        internal fun safeFixedPath(path: String): Boolean = path.length in 1..128 && requestPath.matches(path)
        internal fun safeQueryName(query: String): Boolean = queryParam.matches(query)
        internal fun safeScope(selector: String): String = selector.css(Selector.SCOPE)
        internal fun safeAnchor(selector: String): String = selector.css(Selector.ANCHOR)
        internal fun safeText(selector: String): String = selector.css()
        internal fun safeImage(selector: String): String = selector.css(Selector.IMAGE)

        // A directory supplies only listing pages. No request is made to a linked detail
        // URL by this adapter. The original provider consumes the validated ID.
        fun directory(reader: JsonReader): ManagedPublicAdapter {
            var feeds = emptyList<ManagedPublicDiscovery.Feed>()
            var json: ManagedJsonList? = null
            val values = mutableMapOf<String, String>()
            reader.fields { key ->
                when (key) {
                    "jsonList" -> json = ManagedJsonList.decode(reader.strings(ManagedJsonList.keys))
                    "discover" -> feeds = ManagedPublicDiscovery.decode(reader, true)
                    "origin", "bookPath", "bookId" -> values[key] = reader.text()
                    else -> error("Unknown discovery directory field")
                }
            }
            val raw = values.required("origin")
            require(raw.startsWith("https://") && hostAllowed(raw.removePrefix("https://")))
            val pattern = values.required("bookPath")
            require(pattern.split("{id}").size == 2 && safeFixedPath(pattern.replace("{id}", "1")))
            require(values["bookId"] in setOf("path", "number"))
            require(feeds.isNotEmpty() && feeds.all { it.entries != null })
            val first = feeds.first()
            val fields = requireNotNull(first.entries)
            return ManagedPublicAdapter(requireNotNull(raw.toHttpUrlOrNull()),
                Search(first.path, null, fields.rows, fields.link, fields.title, fields.author, fields.cover),
                null, null, null, null, null, feeds, pattern, values["bookId"] == "number", json)
        }

        fun decode(reader: JsonReader, development: Boolean = false): ManagedPublicAdapter {
            var origin: HttpUrl? = null
            var search: Search? = null
            var detail: Detail? = null
            var catalog: Catalog? = null
            var content: Reader? = null
            var images: Images? = null
            var download: Download? = null
            var discover = emptyList<ManagedPublicDiscovery.Feed>()
            var json: ManagedJsonList? = null
            reader.fields { field ->
                when (field) {
                    "origin" -> {
                        val raw = reader.text()
                        require(raw.startsWith("https://") && hostAllowed(raw.removePrefix("https://"))) {
                            "Public adapter origin must be an exact public HTTPS domain"
                        }
                        origin = requireNotNull(raw.toHttpUrlOrNull())
                    }
                    "search" -> search = reader.strings(setOf("path", "query", "rows", "link", "title", "author", "cover", "mode")).let {
                        val path = it.required("path")
                        val mode = it["mode"]
                        val query = if (mode == null) it.required("query") else {
                            require(development && mode == "literal-title" && it["query"] == null)
                            null
                        }
                        require(path.length in 1..128 && requestPath.matches(path) &&
                            (query == null || queryParam.matches(query))) { "Invalid public search request" }
                        Search(path, query, it.required("rows").css(Selector.SCOPE), it.required("link").css(Selector.ANCHOR),
                            it.required("title").css(), it["author"]?.css(), it["cover"]?.css(Selector.IMAGE))
                    }
                    "detail" -> detail = reader.strings(setOf("title", "author", "cover", "description")).let {
                        Detail(it.required("title").css(), it["author"]?.css(), it["cover"]?.css(Selector.IMAGE), it["description"]?.css())
                    }
                    "catalog" -> catalog = reader.strings(setOf("rows", "link", "title", "mode")).let {
                        if ("mode" in it) {
                            require(development && it.keys == setOf("mode") && it["mode"] == "single-document")
                            Catalog(null, null, null, singleDocument = true)
                        } else Catalog(it.required("rows").css(Selector.SCOPE),
                            it.required("link").css(Selector.ANCHOR), it["title"]?.css())
                    }
                    "reader" -> content = Reader(reader.strings(setOf("content")).required("content").css(Selector.SCOPE))
                    "images" -> images = Images(reader.strings(setOf("rows")).required("rows").css(Selector.IMAGE))
                    "download" -> download = reader.strings(setOf("link", "format")).let {
                        val format = it.required("format")
                        require(format in setOf("epub", "txt")) { "Unsupported public ebook format" }
                        Download(it.required("link").css(Selector.ANCHOR), format)
                    }
                    "jsonList" -> json = ManagedJsonList.decode(reader.strings(ManagedJsonList.keys))
                    "discover" -> discover = ManagedPublicDiscovery.decode(reader, development)
                    else -> error("Unknown public adapter field")
                }
            }
            return ManagedPublicAdapter(requireNotNull(origin) { "Missing public adapter origin" },
                requireNotNull(search) { "Missing public adapter search" }, detail, catalog, content, images, download, discover, jsonList = json)
        }

        private inline fun JsonReader.fields(read: (String) -> Unit) {
            require(peek() == JsonToken.BEGIN_OBJECT) { "Expected a public adapter object" }
            beginObject()
            val keys = HashSet<String>()
            while (hasNext()) {
                val key = nextName()
                require(keys.add(key)) { "Duplicate public adapter key" }
                read(key)
            }
            endObject()
        }

        private fun JsonReader.text(): String {
            require(peek() == JsonToken.STRING) { "Public adapter expects text only" }
            return nextString().also { require(it.length in 1..261) { "Invalid public adapter text length" } }
        }

        private fun JsonReader.strings(allowed: Set<String>): Map<String, String> = buildMap {
            fields {
                require(it in allowed) { "Unknown public adapter operation field" }
                put(it, text())
            }
        }

        private fun Map<String, String>.required(key: String): String =
            requireNotNull(get(key)) { "Missing public adapter operation field: " + key }
    }
}
