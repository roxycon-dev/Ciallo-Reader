package com.example.source.sync

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import java.util.Collections

internal data class ManagedPublicHtml internal constructor(val catalog: String?, val reader: String?)

internal data class ManagedAiManhuaSearch internal constructor(val resultClass: String)

internal data class ManagedSourceEntry internal constructor(
    val id: String,
    val kind: String,
    val title: String,
    val publicHtml: ManagedPublicHtml?,
    val comicSearch: ManagedAiManhuaSearch?,
)

internal class ManagedSourceCatalog internal constructor(entries: List<ManagedSourceEntry>) {
    val sources: List<ManagedSourceEntry> = Collections.unmodifiableList(ArrayList(entries))

    // IDs in a package are references to APK-owned implementations, not factories.
    private val publicHtmlById: Map<String, ManagedPublicHtml> = sources.mapNotNull { entry ->
        entry.publicHtml?.let { entry.id to it }
    }.toMap()

    private val aiManhuaSearch: ManagedAiManhuaSearch? =
        sources.firstOrNull { it.id == "js_aimanhua" }?.comicSearch

    val appliedRuleCount: Int get() = publicHtmlById.size + if (aiManhuaSearch == null) 0 else 1

    fun publicHtml(sourceId: String): ManagedPublicHtml? = publicHtmlById[sourceId]

    fun aiManhuaSearch(): ManagedAiManhuaSearch? = aiManhuaSearch
}

/**
 * Publish a whole already authenticated and atomically persisted catalog, or load it
 * from the last good store. No network access, storage changes or source replacement.
 */
internal object ManagedSourceCatalogRegistry {
    @Volatile private var active: ManagedSourceCatalog? = null

    fun current(): ManagedSourceCatalog? = active

    fun currentPublicHtml(sourceId: String): ManagedPublicHtml? = active?.publicHtml(sourceId)

    fun currentAiManhuaSearch(): ManagedAiManhuaSearch? = active?.aiManhuaSearch()

    fun install(catalog: ManagedSourceCatalog) { active = catalog }
}

/** The outer signed envelope parser owns payload authenticity and replay protection. */
internal object ManagedSourceCatalogDecoder {
    // No Android adapter can be installed by a catalog; only these compiled
    // adapters expose immutable, selector-only, anonymous public HTML hooks.
    val publicHtmlSourceIds: Set<String> =
        Collections.unmodifiableSet(setOf("sudugu", "biquge_co", "dingdian888"))

    private const val MAX_ENTRIES = 128
    private const val MAX_INPUT_CHARS = 256 * 1024
    private val sourceId = Regex("[a-z][a-z0-9_-]{0,63}")
    private val sourceKinds = setOf("novel", "comic", "ebook")
    private val reservedIds = setOf("mock", "local", "all", "novel", "comic", "ebook")

    fun decode(sourcesJson: String): ManagedSourceCatalog {
        require(sourcesJson.length in 1..MAX_INPUT_CHARS) { "Invalid official source list size" }
        return JsonReader(StringReader(sourcesJson)).use { reader ->
            reader.isLenient = false
            reader.beginArray()
            val ids = hashSetOf<String>()
            val list = arrayListOf<ManagedSourceEntry>()
            while (reader.hasNext()) {
                require(list.size < MAX_ENTRIES) { "Too many official source entries" }
                val entry = readEntry(reader)
                require(ids.add(entry.id)) { "Duplicate official source ID" }
                list += entry
            }
            reader.endArray()
            require(list.isNotEmpty() && reader.peek() == JsonToken.END_DOCUMENT) { "Empty or trailing source data" }
            ManagedSourceCatalog(list)
        }
    }

    private fun readEntry(reader: JsonReader): ManagedSourceEntry {
        reader.beginObject()
        val fields = hashSetOf<String>()
        var id: String? = null
        var kind: String? = null
        var title: String? = null
        var publicHtml: ManagedPublicHtml? = null
        var comicSearch: ManagedAiManhuaSearch? = null
        while (reader.hasNext()) {
            val field = reader.nextName()
            require(fields.add(field)) { "Duplicate official source field" }
            when (field) {
                "id" -> id = reader.text()
                "kind" -> kind = reader.text()
                "title" -> title = reader.text()
                "publicHtml" -> publicHtml = readPublicHtml(reader)
                "comicSearch" -> comicSearch = readAiManhuaSearch(reader)
                else -> throw IllegalArgumentException("Unknown official source field")
            }
        }
        reader.endObject()
        require(id != null && sourceId.matches(id) && id !in reservedIds && !id.startsWith("js_import_")) {
            "Invalid official source ID"
        }
        require(kind != null && kind in sourceKinds) { "Invalid official source kind" }
        require(title != null && titleValid(title)) { "Invalid official source title" }
        require((id !in publicHtmlSourceIds || kind == "novel") && (id != "js_aimanhua" || kind == "comic")) {
            "Mismatched official source kind"
        }
        require(publicHtml == null || id in publicHtmlSourceIds) { "No public selector adapter for this source" }
        require(comicSearch == null || id == "js_aimanhua" && kind == "comic") {
            "No public search class adapter for this source"
        }
        return ManagedSourceEntry(id, kind, title, publicHtml, comicSearch)
    }

    private fun readPublicHtml(reader: JsonReader): ManagedPublicHtml {
        reader.beginObject()
        val fields = hashSetOf<String>()
        var catalog: String? = null
        var content: String? = null
        while (reader.hasNext()) {
            val field = reader.nextName()
            require(fields.add(field)) { "Duplicate public selector field" }
            when (field) {
                "catalog" -> catalog = selector(reader.text(), isCatalog = true)
                "reader" -> content = selector(reader.text(), isCatalog = false)
                else -> throw IllegalArgumentException("Unknown public selector field")
            }
        }
        reader.endObject()
        require(catalog != null || content != null) { "Empty public selector object" }
        return ManagedPublicHtml(catalog, content)
    }

    private val aiManhuaSearchResultClass = Regex("(?:search|shelf|result)-[a-z0-9][a-z0-9-]{0,24}")
    private val nonResultsClassFragments = listOf("recommend", "related", "popular", "promo", "featured")
    private val nonResultsClassParts = setOf("ad", "ads", "hot", "rank", "ranking")

    private fun readAiManhuaSearch(reader: JsonReader): ManagedAiManhuaSearch {
        reader.beginObject()
        require(reader.hasNext() && reader.nextName() == "resultClass") { "Expected one public result class" }
        val token = reader.text()
        require(aiManhuaSearchResultClass.matches(token) && nonResultsClassFragments.none { it in token } &&
                token.split('-').none { it in nonResultsClassParts }) {
            "Invalid public result class"
        }
        require(!reader.hasNext()) { "Unexpected public result class field" }
        reader.endObject()
        return ManagedAiManhuaSearch(token)
    }

    private fun JsonReader.text(): String {
        require(peek() == JsonToken.STRING) { "Expected text field" }
        return nextString()
    }

    private fun titleValid(value: String): Boolean {
        if (value.isEmpty() || value != value.trim()) return false
        var index = 0
        var size = 0
        while (index < value.length) {
            val cp = value.codePointAt(index)
            if (++size > 80 || Character.getType(cp) in setOf(
                    Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
                    Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
                )
            ) return false
            index += Character.charCount(cp)
        }
        return true
    }

    private val splitSelector = Regex(" *> *| +")
    private val tag = Regex("^[A-Za-z][A-Za-z0-9-]{0,20}")
    private val compound = Regex(
        """(?:[A-Za-z][A-Za-z0-9-]{0,20}(?:[.#][A-Za-z_][A-Za-z0-9_-]{0,31}){0,4}|""" +
            """(?:[.#][A-Za-z_][A-Za-z0-9_-]{0,31}){1,4})(?:\[href\])?"""
    )
    private val disallowedTags = setOf("html", "body", "head", "script", "style", "noscript",
        "iframe", "form", "object", "embed", "template")

    private fun selector(value: String, isCatalog: Boolean): String {
        require(value.length in 1..120 && value == value.trim() && value.all { it in ' '..'~' }) {
            "Invalid public selector"
        }
        val chain = splitSelector.split(value)
        require(chain.size in 1..6 && chain.all { segment ->
            compound.matches(segment) && tag.find(segment)?.value?.lowercase() !in disallowedTags
        }) { "Invalid public selector chain" }
        val last = chain.last()
        if (isCatalog) {
            require(last.endsWith("[href]") && tag.find(last)?.value == "a" &&
                chain.dropLast(1).none { '[' in it }) { "Catalog selector must end in a[href]" }
        } else {
            require(('#' in last || '.' in last) && chain.none { '[' in it }) { "Reader selector must be scoped" }
        }
        return value
    }
}
