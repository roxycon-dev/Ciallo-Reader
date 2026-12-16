package com.example.ui.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.Paragraph
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.ui.theme.AppFonts
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val READER_FIGURES = "'tnum', 'lnum'"

// A preface counts as a Room chapter. Its following "第1章" must not also say "第 02 章".
private val printedOrdinal = Regex(
    """第[\s　]*[0-9０-９零〇一二两兩三四五六七八九十百千萬万亿億壹贰貳叁參肆伍陆陸柒捌玖拾佰仟]+[\s　]*[章回节節卷话話部篇集]|^\s*(?:chapter|ch\.)\s*(?:\d+|[ivxlcdm]+\b)""",
    RegexOption.IGNORE_CASE,
)
private val frontMatter = setOf("前言", "序", "序言", "序章", "楔子", "引子", "后记", "後記", "尾声", "尾聲", "终章", "終章")

internal fun chapterEyebrow(number: Int, title: String): String {
    if (printedOrdinal.containsMatchIn(title) || title.trim() in frontMatter) return ""
    val padded = number.coerceAtLeast(1).toString().padStart(2, '0')
    return if (AppLocale.language == AppLanguage.EN) "CHAPTER $padded" else "第 $padded 章"
}

/** All dimensions are final pixels. The same object feeds both pagination and rendering. */
internal data class ReaderChapterOpening(
    val title: String,
    val eyebrow: String,
    val titleStyle: TextStyle,
    val eyebrowStyle: TextStyle,
    val topPx: Int,
    val labelPx: Int,
    val gapPx: Int,
    val titlePx: Int,
    val lines: Int,
    val bottomPx: Int,
    val rule: Boolean,
) {
    val reservePx: Int get() = topPx + labelPx + gapPx + titlePx + bottomPx
}

@Composable
internal fun rememberChapterOpening(
    title: String?,
    number: Int,
    widthPx: Int,
    heightPx: Int,
    bodyStyle: TextStyle,
    ink: Color,
    scrolling: Boolean,
    marginVertical: Int = 16,
): ReaderChapterOpening? {
    if (title.isNullOrBlank() || widthPx <= 0) return null
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val eyebrow = chapterEyebrow(number, title)
    return remember(title, eyebrow, widthPx, heightPx, bodyStyle, ink, scrolling, density, resolver, marginVertical) {
        with(density) {
            val titleSize = (bodyStyle.fontSize.value * 1.32f).coerceIn(20f, 44f)
            val titleStyle = TextStyle(
                color = ink, fontSize = titleSize.sp, lineHeight = (titleSize * 1.35f).sp,
                localeList = bodyStyle.localeList,
                fontFamily = AppFonts.Serif, fontWeight = FontWeight.Bold,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            )
            val eyebrowStyle = TextStyle(
                color = ink.copy(alpha = .69f), fontFamily = AppFonts.Default,
                fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 15.sp,
                fontFeatureSettings = READER_FIGURES, letterSpacing = 1.4.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            )
            // Do not turn measured pixels back into sp: that applies density/fontScale twice.
            fun measured(text: String, style: TextStyle, lines: Int): Int = ceil(Paragraph(
                text = text, style = style, maxLines = lines,
                constraints = Constraints(maxWidth = widthPx), density = density,
                fontFamilyResolver = resolver,
            ).height).toInt()
            val minBody = maxOf(80, ceil(bodyStyle.lineHeight.toPx() * 2).toInt(),
                ceil(bodyStyle.fontSize.toPx() * 2.4f).toInt())
            val step = bodyStyle.lineHeight.toPx().roundToInt().coerceAtLeast(1)
            val maxReserve = minOf((heightPx * .4f).toInt(), heightPx - minBody)
            val budget = if (scrolling) Int.MAX_VALUE else maxReserve / step * step
            if (budget <= 0) return@remember null
            var lines = if (scrolling) 4 else 2
            var titlePx = measured(title, titleStyle, lines)
            if (titlePx > budget) {
                lines = 1
                titlePx = measured(title, titleStyle, lines)
            }
            // On very short split windows the permanent running header retains the full title.
            if (titlePx > budget) return@remember null
            var left = budget - titlePx
            val label = if (eyebrow.isEmpty()) 0 else measured(eyebrow, eyebrowStyle, 1)
            val labelPx = if (left >= label + 12.dp.roundToPx()) label else 0
            val gapPx = if (labelPx > 0) 4.dp.roundToPx() else 0
            left -= labelPx + gapPx
            val rule = left >= 20.dp.roundToPx()
            val bottomPx = minOf(left, if (rule) 24.dp.roundToPx() else 8.dp.roundToPx())
            left -= bottomPx
            val outerPadding = marginVertical.coerceIn(8, 40).dp
            val topPx = minOf(left, (28.dp - outerPadding).roundToPx().coerceAtLeast(0))
            val used = topPx + labelPx + gapPx + titlePx + bottomPx
            val extra = if (scrolling) 0 else gridReserve(used, step) - used
            ReaderChapterOpening(title, eyebrow, titleStyle, eyebrowStyle, topPx, labelPx, gapPx,
                titlePx, lines, bottomPx + extra, rule)
        }
    }
}

@Composable
internal fun ChapterOpeningHeader(opening: ReaderChapterOpening) {
    with(LocalDensity.current) {
        Column(Modifier.fillMaxWidth().height(opening.reservePx.toDp()).clipToBounds()) {
            if (opening.topPx > 0) Spacer(Modifier.height(opening.topPx.toDp()))
            if (opening.labelPx > 0) {
                BasicText(opening.eyebrow, modifier = Modifier.height(opening.labelPx.toDp()),
                    style = opening.eyebrowStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(opening.gapPx.toDp()))
            }
            BasicText(opening.title, modifier = Modifier.fillMaxWidth().height(opening.titlePx.toDp()),
                style = opening.titleStyle, maxLines = opening.lines, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.fillMaxWidth().height(opening.bottomPx.toDp()).drawBehind {
                if (!opening.rule) return@drawBehind
                val ink = opening.titleStyle.color.copy(alpha = .64f)
                val y = size.height * .42f
                val end = minOf(28.dp.toPx(), size.width * .72f)
                drawLine(ink, Offset(0f, y), Offset(end, y), .85.dp.toPx())
                val center = Offset(end + 6.dp.toPx(), y)
                val radius = 1.6.dp.toPx()
                rotate(45f, center) {
                    drawRect(ink, center - Offset(radius, radius), Size(2f * radius, 2f * radius))
                }
            })
        }
    }
}
