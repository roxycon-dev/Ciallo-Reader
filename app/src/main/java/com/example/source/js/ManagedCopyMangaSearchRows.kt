package com.example.source.js

/** A bounded field in the already fetched, existing public search response. */
internal object ManagedCopyMangaSearchRows {
    const val SOURCE_ID = "js_copy_manga"
    const val FIELD = "searchRowsKey"
    const val DEFAULT = "list"
    const val PROPERTY = "__cialloCopySearchRowsKey"
    private const val ERROR = "CIALLO_COPY_SEARCH_LAYOUT"
    private val begin = Regex("""(?m)^\s*search\s*=\s*\{""")
    private val end = Regex("""(?m)^\s*favorites\s*=\s*\{""")
    private const val original = """comics: data["results"]["list"].map(parseComic),"""
    private val adapted = """
        comics: (() => {
            const key = this.$PROPERTY === "items" ? "items" : "list";
            const rows = data?.results?.[key];
            if (!Array.isArray(rows)) throw "$ERROR";
            return rows.map(parseComic);
        })(),
    """.trimIndent()

    fun decode(fields: Map<String, String>): String {
        require(fields.keys == setOf(FIELD)) { "Invalid CopyManga search rule" }
        return fields.getValue(FIELD).also { require(it == DEFAULT || it == "items") }
    }

    fun patch(script: String): String {
        val start = begin.findAll(script).singleOrNull()?.range?.first ?: return script
        val stop = end.findAll(script).singleOrNull()?.range?.first ?: return script
        if (stop <= start) return script
        val search = script.substring(start, stop)
        if (search.indexOf(original) < 0 || search.indexOf(original) != search.lastIndexOf(original)) return script
        return script.replaceRange(start, stop, search.replace(original, adapted))
    }

    fun supportsOverride(script: String): Boolean = script.contains(adapted)
    fun isLayoutMismatch(error: String): Boolean =
        error.lineSequence().first().trim().removePrefix("Error: ").trim() == ERROR
}
