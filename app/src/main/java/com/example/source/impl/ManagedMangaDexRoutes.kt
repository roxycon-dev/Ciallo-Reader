package com.example.source.impl

/** Two render variants described by the official @Home response schema; not URL fragments from the repository. */
enum class MangaDexImageQuality(val responseKey: String, val pathSegment: String) {
    ORIGINAL("data", "data"),
    DATA_SAVER("dataSaver", "data-saver"),
}

/**
 * Declarative paths inside the built-in, anonymous MangaDex API client only.
 * The host, HTTP method, credentials, browser challenges, media trust and
 * external chapter policy are not part of the repository contract.
 */
data class ManagedMangaDexRoutes(
    val searchPath: String = "/manga",
    val searchKey: String = "title",
    val searchLimit: Int = 12,
    val detailPath: String = "/manga/{id}",
    val catalogPath: String = "/manga/{id}/feed",
    val chapterPath: String = "/chapter/{id}",
    val pagesPath: String = "/at-home/server/{id}",
    val tagsPath: String = "/manga/tag",
    val updatesPath: String = "/chapter",
    val browsePath: String = "/manga",
    val rankingsPath: String = browsePath,
    val categoryPath: String = browsePath,
    val updatesWorkPath: String = browsePath,
    val discoverPageLimit: Int = 30,
    val coverSize: Int = 512,
    val catalogPageLimit: Int = 500,
    val chapterImageQuality: MangaDexImageQuality = MangaDexImageQuality.ORIGINAL,
) {
    init {
        listOf(searchPath, tagsPath, updatesPath, browsePath, rankingsPath, categoryPath, updatesWorkPath).forEach { require(validPath(it, false)) }
        listOf(detailPath, catalogPath, chapterPath, pagesPath).forEach { require(validPath(it, true)) }
        require(searchKey.matches(PARAMETER) && searchKey !in RESERVED_SEARCH_KEYS)
        require(searchLimit in 1..24 && discoverPageLimit in 1..48)
        // The repository must not request tiny pages while walking a long feed.
        require((coverSize == 256 || coverSize == 512) && catalogPageLimit in 50..500)
    }

    fun withId(path: String, id: String): String {
        require(validPath(path, true))
        require(id.matches(RESOURCE_ID))
        return path.replace("{id}", id)
    }

    companion object {
        private val SEGMENT = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,47}")
        private val RESOURCE_ID = Regex("[A-Za-z0-9_-]{1,120}")
        private val PARAMETER = Regex("[a-zA-Z][a-zA-Z0-9_]{0,31}")
        private val RESERVED_SEARCH_KEYS = setOf(
            "limit", "offset", "contentRating", "includes", "order", "hasAvailableChapters",
        )
        val DEFAULT = ManagedMangaDexRoutes()

        private fun validPath(path: String, requiresId: Boolean): Boolean {
            if (!path.startsWith("/") || path.length > 160) return false
            val segments = path.substring(1).split('/')
            return segments.size in 1..8 &&
                segments.count { it == "{id}" } == (if (requiresId) 1 else 0) &&
                segments.all { SEGMENT.matches(it) || it == "{id}" }
        }
    }
}
