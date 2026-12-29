package com.example.data.listening

import org.json.JSONObject

internal data class EdgeBoundary(val offsetTicks: Long, val durationTicks: Long, val text: String) {
    val offsetMs: Int get() = (offsetTicks / 10_000).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
}

internal data class EdgeResult(val bytes: ByteArray, val boundaries: List<EdgeBoundary>)

internal object EdgeMetadataParser {
    fun parse(frameBody: String): List<EdgeBoundary> = runCatching {
        val items = JSONObject(frameBody).optJSONArray("Metadata") ?: return emptyList()
        buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                if (item.optString("Type") != "WordBoundary") continue
                val data = item.optJSONObject("Data") ?: continue
                val text = data.optJSONObject("text")?.optString("Text").orEmpty()
                val offset = data.optLong("Offset", -1)
                if (text.isNotEmpty() && offset >= 0) add(EdgeBoundary(offset, data.optLong("Duration"), text))
            }
        }
    }.getOrDefault(emptyList())
}

internal fun edgeTextOffsets(text: String, start: Int = 0, end: Int = text.length): List<Int> =
    (start until end).filter { index ->
        val char = text[index]
        when {
            char.isHighSurrogate() -> index + 1 < end && text[index + 1].isLowSurrogate()
            char.isLowSurrogate() -> index > start && text[index - 1].isHighSurrogate()
            char == '\u007F' || char == '\uFFFE' || char == '\uFFFF' -> false
            else -> char >= ' ' || char == '\n' || char == '\t'
        }
    }

internal fun edgeText(text: String): String = buildString {
    edgeTextOffsets(text).forEach { append(text[it]) }
}
