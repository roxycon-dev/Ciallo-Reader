package com.example.ui.reader.listening

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class ListeningChrome(
    val surface: Color, val content: Color, val contentMuted: Color, val hairline: Color,
    val accent: Color, val band: Color, val sentenceBand: Color,
    val shadow: Color, val elevation: Dp, val innerHighlight: Color?,
)

fun listeningChrome(paper: Color, ink: Color, accent: Color): ListeningChrome {
    val luminance = paper.luminance()
    val light = luminance > .45f
    val oled = luminance <= .02f
    val max = maxOf(paper.red, paper.green, paper.blue)
    val min = minOf(paper.red, paper.green, paper.blue)
    val chroma = max - min
    val saturation = if (max > 0) chroma / max else 0f
    val hue = if (chroma == 0f) 0f else (60 * when (max) {
        paper.red -> (paper.green - paper.blue) / chroma
        paper.green -> (paper.blue - paper.red) / chroma + 2
        else -> (paper.red - paper.green) / chroma + 4
    } + 360) % 360
    val eyeCare = light && hue in 70f..170f && saturation > .08f
    val parchment = light && hue in 25f..55f && saturation > .08f
    val gold = Color(0xFFF0A93B)
    val band = when {
        eyeCare -> Color(0xFFE9C46A).copy(alpha = .28f)
        parchment -> Color(0xFFE8A03A).copy(alpha = .26f)
        light -> lerp(accent, gold, .55f).copy(alpha = .24f)
        else -> lerp(accent, gold, .5f).copy(alpha = if (oled) .16f else .20f)
    }
    val content = if (light) lerp(paper, Color.White, .6f) else ink.copy(alpha = if (oled) .92f else .94f)
    return ListeningChrome(
        surface = when {
            oled -> Color(0xFF151413)
            light -> lerp(ink, paper, .12f).copy(alpha = .94f)
            else -> lerp(paper, ink, .16f).copy(alpha = .95f)
        },
        content = content, contentMuted = content.copy(alpha = .62f),
        hairline = if (light) Color.White.copy(alpha = .10f) else ink.copy(alpha = if (oled) .16f else .14f),
        accent = accent, band = band, sentenceBand = band.copy(alpha = band.alpha * .30f),
        shadow = when {
            parchment -> Color(0xFF3A2A1A).copy(alpha = .25f)
            light -> lerp(ink, Color.Black, .4f).copy(alpha = .28f)
            else -> Color.Black.copy(alpha = .5f)
        },
        elevation = when {
            oled -> 0.dp
            eyeCare -> 5.dp
            light -> 6.dp
            else -> 3.dp
        },
        innerHighlight = ink.copy(alpha = .08f).takeIf { oled },
    )
}
