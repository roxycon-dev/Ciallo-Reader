package com.example.source.js

/** Fix audited response handling without changing any origin, route, or account behavior. */
internal object HotMangaPublicCompatibility {
    private const val LEGACY_MAX_PAGE =
        "maxPage: (data[\"results\"][\"total\"] - (data[\"results\"][\"total\"] % 21)) / 21 + 1"

    // Same bounded total conversion for normal search, its author option and discover lists.
    private const val PAGE_COUNT = "Math.max(1, Math.ceil((Number.isSafeInteger(Number(data[\"results\"][\"total\"])) ?" +
        " Number(data[\"results\"][\"total\"]) : 0) / pageSize))"

    fun patch(script: String): String {
        val search = script.indexOf("\n    search = {")
        val favorites = if (search >= 0) script.indexOf("\n    favorites = {", search + 1) else -1
        val withSearch = if (favorites > search && search >= 0) {
            val block = script.substring(search, favorites)
            val part = "let res;"
            val author = "if (author && author in this.author_path_word_dict)"
            val authorLimit = "limit=30&offset=${'$'}{(page - 1) * 30}"
            val generalLimit = "limit=20&offset=${'$'}{(page - 1) * 20}"
            if (block.indexOf(LEGACY_MAX_PAGE) >= 0 && block.indexOf(LEGACY_MAX_PAGE) == block.lastIndexOf(LEGACY_MAX_PAGE) &&
                block.indexOf(part) >= 0 && block.indexOf(part) == block.lastIndexOf(part) &&
                author in block && authorLimit in block && generalLimit in block
            ) {
                val changed = block.replace(part, "$part\n            const pageSize = author && author in this.author_path_word_dict ? 30 : 20;")
                    .replace(LEGACY_MAX_PAGE, "maxPage: $PAGE_COUNT")
                script.replaceRange(search, favorites, changed)
            } else script
        } else script

        val withDiscover = patchDiscoverPages(withSearch)
        val detail = withDiscover.indexOf("\n        loadInfo: async (id) => {")
        val episode = if (detail >= 0) withDiscover.indexOf("\n        loadEp: async", detail + 1) else -1
        if (detail < 0 || episode <= detail) return withDiscover
        val body = withDiscover.substring(detail, episode)
        val previous = "if (results[0].status !== 200) {\n                throw `Invalid status code: ${'$'}{res.status}`;"
        val exact = if (previous in body) previous else previous.replace("\n", "\r\n")
        if (body.indexOf(exact) < 0 || body.indexOf(exact) != body.lastIndexOf(exact)) return withDiscover
        return withDiscover.replaceRange(detail, episode, body.replace(exact,
            exact.replace("${'$'}{res.status}", "${'$'}{results[0].status}")))
    }

    private fun patchDiscoverPages(script: String): String {
        val from = script.indexOf("\n    categoryComics = {")
        if (from < 0) return script
        val until = script.indexOf("\n        optionList:", from)
        if (until <= from) return script
        val block = script.substring(from, until)
        val choice = "let category_url;"
        val home = "} else if (Object.keys(HotManga.homepage_param_dict).includes(category)) {"
        val rank = "if (category === \"排行\" || param === \"ranking\") {"
        val limit30 = "limit=30&offset=${'$'}{(page - 1) * 30}"
        val limit20 = "limit=20&offset=${'$'}{(page - 1) * 20}"
        if (rank !in block || !block.hasSingle(choice) || !block.hasSingle(home) ||
            !block.hasSingle(LEGACY_MAX_PAGE) || block.split(limit30).size != 3 || !block.hasSingle(limit20)
        ) return script

        // Limit is already fixed on each existing request. Only mirror its branch for page counts.
        val updated = block.replace(choice, "$choice\n            let pageSize = 30;")
            .replace(home, "$home\n                pageSize = 20;")
            .replace(LEGACY_MAX_PAGE, "maxPage: Math.min($PAGE_COUNT, data[\"results\"][\"list\"].length === 0 ?" +
                " Math.max(1, page - 1) : Number.MAX_SAFE_INTEGER)")
        return script.replaceRange(from, until, updated)
    }

    private fun String.hasSingle(needle: String): Boolean =
        indexOf(needle) >= 0 && indexOf(needle) == lastIndexOf(needle)
}
