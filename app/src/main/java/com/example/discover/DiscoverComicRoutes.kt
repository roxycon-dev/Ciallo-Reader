package com.example.discover

import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.i18n.tr

/** Keep the source's identity, independent of its translated label or current position. */
internal data class ComicDiscoverChoice(val label: String, val feedId: String?, val range: String?)
internal data class ComicDiscoverTab(
    val dimension: DiscoverDimension?,
    val choices: List<ComicDiscoverChoice>,
    val hasPicks: Boolean = false
) {
    val label: String get() = dimension?.label ?: when {
        hasPicks -> tr("推荐")
        AppLocale.language == AppLanguage.EN -> "Source"
        else -> "原站"
    }
}
internal data class ComicDiscoverMenu(
    val tabs: List<ComicDiscoverTab>,
    val index: Int,
    val choiceIndex: Int
) {
    val active get() = tabs[index]
}

private val DiscoverFeed.tab: DiscoverDimension? get() = when (kind) {
    "updates" -> DiscoverDimension.UPDATES
    "ranking", "clicks", "discussion" -> DiscoverDimension.RANKING
    else -> null
}

/**
 * A single comic source has its own lists. Don't put the site's weekly chart under
 * recommendations, infer every metric from an untyped homepage, or treat a date filter
 * as a separate feed. A null menu keeps the legacy/aggregate and novel navigation.
 */
internal fun comicDiscoverMenu(catalog: DiscoverCatalog?, dimension: DiscoverDimension, range: String,
    feedId: String?, categoryId: String?): ComicDiscoverMenu? {
    if (catalog == null || !catalog.declared || catalog.feeds.isEmpty()) return null
    val selected = when (feedId) {
        "native" -> catalog.feeds.firstOrNull { it.kind != "personal" }
        null -> null
        else -> catalog.feeds.firstOrNull { it.id == feedId || it.legacyId == feedId }
    }
    val tabs = listOf(null, DiscoverDimension.UPDATES, DiscoverDimension.RANKING).mapNotNull { tab ->
        val feeds = catalog.feeds.filter { it.tab == tab }
        val ranges = if (tab == null) emptyList() else tab.ranges.filter { r ->
            r in catalog.ranges(tab) && (catalog.explicit || feeds.isEmpty() ||
                (tab == DiscoverDimension.UPDATES && r != "最新"))
        }
        val options = ranges.map { ComicDiscoverChoice(it, null, it) } +
            feeds.map { ComicDiscoverChoice(it.label, it.id, it.range) }
        if (options.isEmpty() && !(tab == null && categoryId != null)) return@mapNotNull null
        // A home preview and the paginated list can have exactly the same native name.
        val labels = options.groupingBy { it.label }.eachCount()
        val choices = options.map { option ->
            if (labels.getValue(option.label) <= 1 || option.feedId == null) option
            else {
                val home = option.feedId.startsWith("part:")
                val prefix = if (AppLocale.language == AppLanguage.EN) {
                    if (home) "Home" else "Source"
                } else if (home) "首页" else "原站"
                option.copy(label = "$prefix · ${option.label}")
            }
        }.sortedBy { if (tab == DiscoverDimension.UPDATES && it.feedId == null && it.range != "最新") 1 else 0 }
        ComicDiscoverTab(tab, choices, hasPicks = feeds.any { it.kind == "recommend" })
    }
    if (tabs.isEmpty()) return null
    val target = when {
        categoryId != null -> null
        feedId != null -> selected?.tab
        else -> dimension
    }
    val index = tabs.indexOfFirst { it.dimension == target }.coerceAtLeast(0)
    val choiceIndex = tabs[index].choices.indexOfFirst {
        when {
            categoryId != null -> false
            feedId != null -> selected != null && selected.id == it.feedId
            else -> tabs[index].dimension == dimension && it.feedId == null && it.range == range
        }
    }
    return ComicDiscoverMenu(tabs, index, choiceIndex)
}

/**
 * Most pages carry the static directory again. Retain discovered home sections and
 * resolved dynamic genres across those pages. A fresh first page only replaces its
 * own sections; a removed section must not resurrect from an earlier route.
 */
internal fun DiscoverCatalog.withDirectory(previous: DiscoverCatalog?, resolvedGenres: Boolean = false): DiscoverCatalog {
    if (previous == null) return copy(refreshedParts = null)
    val parents = feeds.mapTo(mutableSetOf()) { it.id }
    val retained = previous.feeds.filter { feed ->
        feed.id.startsWith("part:") && refreshedParts?.let { feed.id.startsWith(it) } != true &&
            "explore:" + feed.id.substringAfter(':').substringBefore(':') in parents
    }
    val mergedFeeds = (feeds + retained).distinctBy { it.id }
    val mergedCategories = when {
        resolvedGenres -> categories
        categories.isEmpty() -> previous.categories
        dynamicCategories -> (categories + previous.categories.filter { it.id.startsWith("dynamic:") }).distinctBy { it.id }
        else -> categories
    }
    val caps = capabilities.toMutableMap()
    if (refreshedParts == null) {
        previous.capabilities.forEach { (k, ranges) -> caps[k] = (caps[k].orEmpty() + ranges).distinct() }
    } else retained.forEach { feed ->
        val kind = feed.tab?.name?.lowercase() ?: return@forEach
        val r = feed.range ?: return@forEach
        caps[kind] = (caps[kind].orEmpty() + r).distinct()
    }
    return copy(feeds = mergedFeeds, categories = mergedCategories, dated = dated || previous.dated,
        capabilities = caps, refreshedParts = null)
}
