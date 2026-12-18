package com.example.source.sync

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.nodes.Document

/** Public JSON list projection. Text and links are data, never parsed as markup. */
internal class ManagedJsonList private constructor(private val fields: Map<String, String>) {
    fun applies(discovery: Boolean) = fields["use"] == "both" ||
        fields["use"] == if (discovery) "discover" else "search"

    private fun JSONObject.read(path: String?): Any? =
        path?.split('.')?.fold<String, Any?>(this) { node, key -> (node as? JSONObject)?.opt(key) }

    fun parse(body: String, origin: HttpUrl): Document {
        // Limit recursive parser depth before creating the object tree.
        JsonReader(StringReader(body)).use { reader ->
            var depth = 0
            var tokens = 0
            while (reader.peek() != JsonToken.END_DOCUMENT) {
                require(++tokens <= 48000)
                when (reader.peek()) {
                    JsonToken.BEGIN_ARRAY -> { reader.beginArray(); depth++ }
                    JsonToken.BEGIN_OBJECT -> { reader.beginObject(); depth++ }
                    JsonToken.NAME -> reader.nextName()
                    JsonToken.END_ARRAY -> { reader.endArray(); depth-- }
                    JsonToken.END_OBJECT -> { reader.endObject(); depth-- }
                    else -> reader.skipValue()
                }
                require(depth in 0..24)
            }
        }
        val data = try { JSONObject(body) } catch (bad: JSONException) {
            throw IllegalArgumentException("Invalid public list", bad)
        }
        val rows = data.read(fields["rows"]) as? JSONArray ?: errorList()
        val doc = Document.createShell(origin.toString())
        for (i in 0 until minOf(100, rows.length())) {
            val item = rows.optJSONObject(i) ?: continue
            val title = item.read(fields["title"]) as? String ?: continue
            val pattern = fields["path"]
            val href = if (pattern != null) {
                val id = item.read(fields["id"])?.toString() ?: continue
                if (!identifier.matches(id)) continue
                pattern.replace("{id}", id)
            } else (item.read(fields["link"]) as? String ?: continue)
            val card = doc.body().appendElement("div").addClass("entry")
            card.appendElement("a").attr("href", href).text(title)
            (item.read(fields["author"]) as? String)?.let { card.appendElement("span").addClass("author").text(it) }
            (item.read(fields["cover"]) as? String)?.let { card.appendElement("img").attr("src", it) }
        }
        if (rows.length() > 0 && doc.body().childrenSize() == 0) errorList()
        (data.read(fields["next"]) as? String)?.let { doc.body().appendElement("a").addClass("next").attr("href", it) }
        return doc
    }

    private fun errorList(): Nothing = throw IllegalArgumentException("Missing public list fields")

    companion object {
        val keys = setOf("use", "rows", "title", "author", "cover", "link", "path", "id", "next")
        private val identifier = Regex("[a-zA-Z0-9_-]{1,96}")
        private val jsonPath = Regex("[a-zA-Z_][a-zA-Z0-9_]{0,47}([.][a-zA-Z_][a-zA-Z0-9_]{0,47}){0,5}")
        fun decode(fields: Map<String, String>): ManagedJsonList {
            require(fields.keys.all { it in keys } && "title" in fields && "rows" in fields)
            require(fields["use"] in setOf("search", "discover", "both"))
            require(("link" in fields) != ("path" in fields) && ("id" in fields) == ("path" in fields))
            fields["path"]?.let {
                require(it.split("{id}").size == 2 && ManagedPublicAdapter.safeFixedPath(it.replace("{id}", "1")))
            }
            require(fields.all { (key, value) -> key == "path" || jsonPath.matches(value) })
            return ManagedJsonList(fields.toMap())
        }
    }
}
