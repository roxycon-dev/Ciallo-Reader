package com.example.source.js

/**
 * A description from a frozen upstream index, not an approved script, installed version,
 * compatibility verdict, download target or permission to run any upstream code.
 */
internal data class VeneraPinnedIndexReference(
    val sourceId: String,
    val upstreamKey: String,
    val upstreamFileName: String,
    val upstreamIndexVersion: String,
    val upstreamCommit: String,
)

/** The first two explicitly scoped manual Venera reference entries. No I/O or publisher. */
internal object VeneraPinnedIndexReferences {
    const val UPSTREAM_REPOSITORY = "venera-app/venera-configs"
    const val UPSTREAM_COMMIT = "a04e05591f7832f7166d6660546613c114d6738a"
    const val UPSTREAM_INDEX_SHA256 = "04f85e10db259bffe4384adaad05f17e576546667df31152e65ae915d4ea33ab"

    val entries: List<VeneraPinnedIndexReference> = java.util.Collections.unmodifiableList(listOf(
        entry("copy_manga", "copy_manga.js", "1.4.3"),
        entry("copy_manga_multi_accounts", "copy_manga_multi_accounts.js", "1.4.1"),
    ))
    private val bySourceId = entries.associateBy(VeneraPinnedIndexReference::sourceId)

    fun forSourceId(sourceId: String): VeneraPinnedIndexReference? = bySourceId[sourceId]

    private fun entry(key: String, filename: String, version: String): VeneraPinnedIndexReference =
        VeneraPinnedIndexReference("js_$key", key, filename, version, UPSTREAM_COMMIT)
}
