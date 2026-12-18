package com.example.ui.reader

import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil

/**
 * 统计章节正文的可见字数（过滤内联插图占位符、空白符与控制/格式字符），
 * 与国内主流网文阅读器（起点、微信读书、开源阅读）的字数统计口径一致。
 */
internal fun countChapterWords(raw: String): Int {
    if (raw.isEmpty()) return 0
    val plain = NovelInlineImages.stripTokens(raw)
    var count = 0
    for (i in 0 until plain.length) {
        val ch = plain[i]
        if (ch.isWhitespace()) continue
        val type = Character.getType(ch)
        if (type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()) continue
        count++
    }
    return count
}

internal fun formatChapterWordCount(count: Int, includePrefix: Boolean = true): String {
    if (count <= 0) return ""
    val formatted = NumberFormat.getIntegerInstance(Locale.US).format(count)
    return if (AppLocale.language == AppLanguage.EN) {
        if (includePrefix) "Ch · $formatted chars" else "$formatted chars"
    } else {
        if (includePrefix) "本章 $formatted 字" else "$formatted 字"
    }
}

internal fun estimatedChapterMinutes(count: Int): Int =
    ceil(count.coerceAtLeast(1) / 450.0).toInt().coerceAtLeast(1)
