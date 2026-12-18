package com.example.source.sync
internal class ManagedLegacyComicDefaults private constructor(
    val imageQuality: String? = null,
    val searchSort: String? = null,
) {
    companion object {
        fun decode(id: String, fields: Map<String, String>): ManagedLegacyComicDefaults = when (id) {
            "js_copy_manga_multi_accounts" -> {
                require(fields.keys == setOf("imageQuality"))
                val value = fields.getValue("imageQuality")
                require(value in setOf("800", "1200", "1500"))
                ManagedLegacyComicDefaults(imageQuality = value)
            }
            "js_mycomic" -> {
                require(fields.keys == setOf("searchSort"))
                val value = fields.getValue("searchSort")
                require(value in setOf("-id", "-update", "-views"))
                ManagedLegacyComicDefaults(searchSort = value)
            }
            else -> throw IllegalArgumentException("Legacy defaults unavailable for this source")
        }
    }
}
