package com.example.source.sync

import org.json.JSONObject

/** Data contract between an existing JS transport and the reader. No script evaluation. */
internal class ComicPayloadRules private constructor(private val keys: Map<String, String>) {
    operator fun get(key: String): String = keys.getValue(key)
    val episodic get() = this["catalogMode"] == "episodes"

    fun detail(data: JSONObject): JSONObject {
        val key = this["detailTitle"]
        if (key != "title") data.put("title", data.opt(key) as? String ?: "")
        return data
    }

    companion object {
        private val required = setOf("searchRows", "searchTitle", "detailTitle", "catalogRows",
            "chapterTitle", "catalogMode", "images", "discoverRows", "discoverMore")
        private val field = Regex("[a-zA-Z][a-zA-Z0-9_]{0,39}")
        fun decode(values: Map<String, String>): ComicPayloadRules {
            require(values.keys == required && values["catalogMode"] in setOf("episodes", "gallery"))
            require(values.values.all { field.matches(it) })
            return ComicPayloadRules(values.toMap())
        }
    }
}
