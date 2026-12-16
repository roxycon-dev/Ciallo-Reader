package com.example.ui.reader

/** Display conversion is deliberately width-preserving: UTF-16 anchors in the stored book,
 * highlights, TTS, search and hyperlinks do not change. Never convert archive/file names. */
internal fun convertReaderChinese(text: String, mode: Int): String {
    if (text.isEmpty()) return text
    val table = when (mode) {
        1 -> simplified
        2 -> traditional
        else -> return text
    }
    return table.convert(text)
}

private val simplified by lazy { ChineseTable(ReaderChineseTables.TSSingles, ReaderChineseTables.TSPairs) }
private val traditional by lazy { ChineseTable(ReaderChineseTables.STSingles, ReaderChineseTables.STPairs) }

private class ChineseTable(singles: String, private val pairs: String) {
    private val characters = CharArray(65536)
    // Cache the range of second letters for each first letter. No per-character
    // substring, boxed map lookup, Android API dependency or additional I/O.
    private val ranges = IntArray(65536)

    init {
        for (i in singles.indices step 2) characters[singles[i].code] = singles[i + 1]
        var first = 0
        while (first < pairs.length) {
            val key = pairs[first]
            var end = first + 4
            while (end < pairs.length && pairs[end] == key) end += 4
            ranges[key.code] = (first shl 16) or end
            first = end
        }
    }

    private fun pairIndex(range: Int, next: Char): Int {
        var low = range ushr 16
        var high = range and 0xffff
        while (low < high) {
            val mid = ((low + high) ushr 1) and -4
            val candidate = pairs[mid + 1]
            when {
                candidate < next -> low = mid + 4
                candidate > next -> high = mid
                else -> return mid
            }
        }
        return -1
    }

    fun convert(text: String): String {
        var result: CharArray? = null
        var i = 0
        var imageTokens = true
        while (i < text.length) {
            val ch = text[i]
            if (ch == '[' && imageTokens && text.startsWith("[IMG:", i)) {
                val end = text.indexOf(']', i + 5)
                if (end >= 0) {
                    i = end + 1
                    continue
                }
                imageTokens = false // unclosed literal token; do not scan the suffix again
            }
            val range = ranges[ch.code]
            if (range != 0 && i + 1 < text.length) {
                val at = pairIndex(range, text[i + 1])
                if (at >= 0) {
                    if (result == null) result = text.toCharArray()
                    result[i] = pairs[at + 2]
                    result[i + 1] = pairs[at + 3]
                    i += 2
                    continue
                }
            }
            val replacement = characters[ch.code]
            if (replacement.code != 0) {
                if (result == null) result = text.toCharArray()
                result[i] = replacement
            }
            i++
        }
        return result?.concatToString() ?: text
    }
}
