package com.example.data.listening

import java.util.Locale

private val scriptLocales = listOf(Locale.JAPANESE, Locale.KOREAN, Locale.CHINESE, Locale.ENGLISH)

private fun scriptCounts(texts: Sequence<String>, maxSpeakable: Int): Pair<IntArray, Int> {
    val counts = IntArray(scriptLocales.size)
    var speakable = 0
    var letters = 0
    for (text in texts) {
        var index = 0
        while (index < text.length && speakable < maxSpeakable) {
            val code = text.codePointAt(index)
            index += Character.charCount(code)
            if (Character.isLetterOrDigit(code)) speakable++
            if (!Character.isLetter(code)) continue
            letters++
            when (Character.UnicodeScript.of(code)) {
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> counts[0]++
                Character.UnicodeScript.HANGUL -> counts[1]++
                Character.UnicodeScript.HAN -> counts[2]++
                Character.UnicodeScript.LATIN -> counts[3]++
                else -> Unit
            }
        }
        if (speakable >= maxSpeakable) break
    }
    return counts to letters
}

internal fun chapterLocale(texts: Sequence<String>, default: Locale = Locale.getDefault()): Locale {
    val (counts, _) = scriptCounts(texts, 4000)
    val cjk = counts[0] + counts[1] + counts[2]
    if (cjk >= counts[3]) {
        if (counts[0] >= 4 && counts[0] * 12 >= cjk && counts[0] >= counts[1]) return Locale.JAPANESE
        if (counts[1] >= 4 && counts[1] * 12 >= cjk) return Locale.KOREAN
        if (counts[2] > 0) return Locale.CHINESE
    }
    return Locale.ENGLISH.takeIf { counts[3] > 0 } ?: default
}

internal fun segmentLocale(text: String, chapterLocale: Locale): Locale {
    val (counts, letters) = scriptCounts(sequenceOf(text), Int.MAX_VALUE)
    val dominant = counts.indices.maxBy { counts[it] }
    if (letters < 12 || counts[dominant].toLong() * 5 < letters.toLong() * 3) return chapterLocale
    if (dominant == 2 && (chapterLocale == Locale.JAPANESE || chapterLocale == Locale.KOREAN)) return chapterLocale
    return scriptLocales[dominant]
}
