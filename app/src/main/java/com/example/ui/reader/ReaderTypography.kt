package com.example.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppFonts
import kotlin.math.ceil

// Keep the same measure for the fallback layout, the visible page and its cylinder replica.
internal val ReaderColumnWidth = 540.dp

/** Android 14+ can scale sp non-linearly. Keep actual baselines safely apart in pixels. */
internal fun minimumReaderLineHeight(size: Float, density: Density): Float = with(density) {
    val physical = (size.sp.toPx() * 1.25f).toSp().value
    maxOf(20f, ceil(maxOf(physical, size * 1.25f) - .0001f))
}

internal fun readerLineHeight(size: Float, multiplier: Float, density: Density): Float =
    maxOf(size * multiplier.coerceIn(1.35f, 2.4f), minimumReaderLineHeight(size, density))

/** Inspect a bounded sample, never the device locale: a Japanese UI can still be reading Chinese. */
internal fun readerLocaleTag(text: String, conversion: Int = 0): String {
    var traditional = 0
    var simplified = 0
    var kana = 0
    for (i in 0 until minOf(text.length, 2048)) {
        val c = text[i]
        when {
            c in 'ぁ'..'ゖ' || c in 'ァ'..'ヺ' || c in 'ｦ'..'ﾝ' -> if (++kana >= 2) return "ja-JP"
            c in "這個們來裡為說時過開關無還後嗎見聽東書長氣頭會風國學門臺體愛龍發麼點隻對麼輕聲從與處讓話實樣讀閱簡轉換顯顏車動邊曉經給應該錯紅雲網黃麗雙歲萬達" -> traditional++
            c in "这个们来里为说时过开关无还后吗见听东书长气头会风国学门台体爱龙发么点只对么轻声从与处让话实样读阅简转换显颜车动边晓经给应该错红云网黄丽双岁万达" -> simplified++
        }
    }
    return when {
        conversion == 1 -> "zh-CN"
        conversion == 2 || traditional > simplified -> "zh-TW"
        else -> "zh-CN"
    }
}

internal fun readerBodyStyle(
    base: TextStyle, family: FontFamily, size: Float, leading: Float, ink: Color,
    darkPaper: Boolean, sdk: Int,
    fontWeightValue: Int = 400,
    letterSpacingEm: Float = .02f,
    textAlignJustify: Boolean = true,
    localeTag: String = "zh-CN",
    hasChws: Boolean = family == AppFonts.ReadingSerif && sdk >= 26,
): TextStyle {
    val weight = fontWeightValue.coerceIn(300, 600) - if (darkPaper) 35 else 0
    return base.copy(
        fontSize = size.sp,
        lineHeight = leading.sp,
        fontFamily = family,
        letterSpacing = letterSpacingEm.coerceIn(-.02f, .15f).em,
        textAlign = if (textAlignJustify) TextAlign.Justify else TextAlign.Start,
        lineBreak = LineBreak.Paragraph.copy(strictness = LineBreak.Strictness.Strict),
        hyphens = Hyphens.Auto,
        localeList = LocaleList(localeTag),
        fontFeatureSettings = if (hasChws) "'chws' 1" else null,
        fontWeight = FontWeight(weight.coerceAtLeast(300)),
        color = ink.copy(alpha = .92f),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
}

private const val CLREQ_MARKS = "，。！？：；、‘’“”「」『』（）《》〈〉【】〔〕…—"
private fun Int.isHan() = this in 0x3400..0x4DBF || this in 0x4E00..0x9FFF ||
    this in 0xF900..0xFAFF || this in 0x20000..0x323AF
private fun Int.isLatinOrDigit() = this in 48..57 || this in 65..90 || this in 97..122

/** Tracking only: no synthetic spaces, no change to source offsets or selection boundaries. */
internal fun AnnotatedString.Builder.addReaderMicroSpacing(
    text: String, style: TextStyle, cjkLatinAutoSpace: Boolean = true,
) {
    if (text.length < 2) return
    val fallback = style.fontFeatureSettings?.contains("chws") != true
    if (!fallback && !cjkLatinAutoSpace) return
    val tracking = if (style.letterSpacing.isEm) style.letterSpacing.value else 0f
    var tighten: SpanStyle? = null
    var loosen: SpanStyle? = null
    var i = 0
    var left = text.codePointAt(0)
    while (true) {
        val next = i + Character.charCount(left)
        if (next >= text.length) break
        val right = text.codePointAt(next)
        when {
            cjkLatinAutoSpace && ((left.isHan() && right.isLatinOrDigit()) ||
                (right.isHan() && left.isLatinOrDigit())) -> {
                val span = loosen ?: SpanStyle(letterSpacing = (tracking + .2f).em).also { loosen = it }
                addStyle(span, i, next)
            }
            fallback && text[i] in CLREQ_MARKS && text[next] in CLREQ_MARKS -> {
                val span = tighten ?: SpanStyle(letterSpacing = (tracking - .12f).em).also { tighten = it }
                addStyle(span, i, next)
            }
        }
        i = next
        left = right
    }
}

/** A whole number of measured baseline steps. The header never steals reserved body lines. */
internal fun gridReserve(pixels: Int, step: Int): Int {
    val pitch = step.coerceAtLeast(1).toLong()
    return (((pixels.coerceAtLeast(0) + pitch - 1L) / pitch) * pitch)
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}
