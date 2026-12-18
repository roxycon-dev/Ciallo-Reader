package com.example.source.js

import com.example.i18n.tr

import com.example.source.SourceException
import org.json.JSONArray
import org.json.JSONObject

/** Validate adapter contracts; optional gallery chapters may be absent, required lists may not. */
internal object JsSourcePayload {
    fun requiredArray(data: JSONObject?, field: String): JSONArray = data?.opt(field) as? JSONArray
        ?: throw SourceException.ParseError("源站返回的${when (field) { "comics" -> tr("搜索列表"); "images" -> tr("图片列表"); else -> tr("目录") }}格式异常，请更新书源或稍后重试")

    fun chapters(data: JSONObject, field: String = "chapters"): JSONArray {
        if (!data.has(field) || data.isNull(field)) return JSONArray()
        return requiredArray(data, field)
    }

    fun string(data: JSONObject, key: String): String = when (val value = data.opt(key)) {
        is String -> value.trim()
        is Number -> if (key == "id") value.toString() else ""
        else -> ""
    }

    // Only real galleries (not an empty response from an episodic source) can be
    // opened without an episode id. Leave custom adapters' gallery convention intact.
    private val episodic = setOf(
        "copy_manga", "copy_manga_multi_accounts", "picacg", "jm", "comick", "manwaba",
        "goda", "mxs", "manhuaren", "hcomic", "hot_manga", "mycomic",
        "aimanhua", "bilimanga", "nineteen", "pufei", "vomic", "xipi"
    )

    fun requiresCatalogue(key: String): Boolean = key in episodic

    fun pageUrl(raw: String, imported: Boolean): String {
        val url = if (raw.startsWith("//")) "https:$raw" else raw
        val valid = if (imported) ImportedComicSources.mediaUrl(url)
            else com.example.source.DetailLink.valid(url)?.let { url }
        return valid ?: throw SourceException.ParseError(tr("源站图片列表包含缺失或异常的页面，请稍后重试"))
    }

    fun pages(data: JSONObject?, imported: Boolean, field: String = "images"): List<String> {
        val urls = images(data, field)
        // A single rejected image invalidates the chapter. Filtering here shifts page numbers
        // and can turn a partial download into an apparently complete offline book.
        return if (imported) urls.map { pageUrl(it, true) } else urls
    }

    fun images(data: JSONObject?, field: String = "images"): List<String> {
        val array = requiredArray(data, field)
        return (0 until array.length()).map { index ->
            val value = array.opt(index) as? String
            if (value.isNullOrBlank()) throw SourceException.ParseError(tr("源站图片列表包含缺失或异常的页面，请稍后重试"))
            value.trim()
        }
    }
}
