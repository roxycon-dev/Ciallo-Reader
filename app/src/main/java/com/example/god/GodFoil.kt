package com.example.god

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.PaperCrystal
import kotlin.math.atan2

internal enum class FoilSurface { Jacket, Pedestal, Record, Photograph }

private const val Grooves = 22
private fun grooveRadius(radius: Float, index: Int) = radius * (.345f + index * .029f)

private fun Path.ring(center: Offset, radius: Float, thickness: Float) {
    addOval(Rect(center, radius))
    addOval(Rect(center, (radius - thickness).coerceAtLeast(0f)))
}

/**
 * The band is a fixed, cached shader in local coordinates. Move it under a fixed
 * material mask; no shader, path or animation is created per sensor sample.
 */
internal fun Modifier.godFoil(tilt: GodTilt, surface: FoilSurface, reduceMotion: Boolean): Modifier =
    drawWithCache {
        val w = size.width
        val h = size.height
        if (minOf(w, h) <= 4f) return@drawWithCache onDrawWithContent { drawContent() }
        val center = Offset(w / 2f, h / 2f)
        val radius = size.minDimension / 2f
        val edge = minOf(1.55.dp.toPx(), radius * .36f)
        val plate = surface == FoilSurface.Pedestal
        val mask = Path().apply {
            fillType = PathFillType.EvenOdd
            when (surface) {
                FoilSurface.Record -> ring(center, radius, radius * .695f)
                FoilSurface.Photograph -> addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(4.dp.toPx())))
                else -> {
                    for (inset in listOf(0f, edge)) {
                        val top = CornerRadius((9.dp.toPx() - inset).coerceAtLeast(0f))
                        val bottom = if (plate) CornerRadius.Zero else top
                        addRoundRect(RoundRect(inset, inset, w - inset, h - inset, top, top, bottom, bottom))
                    }
                }
            }
        }
        val grooves = if (surface == FoilSurface.Record) Path().apply {
            fillType = PathFillType.EvenOdd
            val halfLine = minOf(.40.dp.toPx(), radius * .012f)
            repeat(Grooves) { ring(center, grooveRadius(radius, it) + halfLine, 2 * halfLine) }
        } else null
        val span = w + h
        val halfWidth = w * if (surface == FoilSurface.Photograph) .30f else .26f
        val origin = Offset(-halfWidth, -span)
        val bounds = Size(halfWidth * 2f, span * 2f)
        val brass = Color(0xFFCD9442)
        val cream = Color(0xFFFFF5DA)
        val brush = Brush.horizontalGradient(
            0f to brass.copy(alpha = 0f),
            .21f to brass.copy(alpha = .35f),
            .45f to cream.copy(alpha = .92f),
            .51f to Color.White,
            .62f to cream.copy(alpha = .78f),
            .79f to brass.copy(alpha = .24f),
            1f to brass.copy(alpha = 0f),
            startX = -halfWidth, endX = halfWidth
        )
        val intensity = when (surface) {
            FoilSurface.Jacket -> .88f
            FoilSurface.Pedestal -> .96f
            FoilSurface.Record -> .16f
            FoilSurface.Photograph -> .20f
        }
        val normal = -Math.toDegrees(atan2(PaperCrystal.LightX, PaperCrystal.LightY * -1f).toDouble())
            .toFloat()
        fun DrawScope.reflect(path: Path, x: Float, angle: Float, strength: Float) {
            clipPath(path) {
                withTransform({
                    translate(x, center.y)
                    rotate(angle, pivot = Offset.Zero)
                }) {
                    drawRect(brush, origin, bounds, alpha = strength)
                }
            }
        }
        onDrawWithContent {
            drawContent()
            val x = if (reduceMotion) 0f else (tilt.x / 8f).coerceIn(-1f, 1f)
            val y = if (reduceMotion) 0f else (tilt.y / 8f).coerceIn(-1f, 1f)
            // The sleeve hides the left side of a record. Bias its neutral glint to
            // the exposed edge rather than sweeping invisible material behind the cover.
            val phase = if (grooves != null) .79f + .19f * x + .12f * y else .48f + .43f * x + .20f * y
            val position = phase.coerceIn(-.05f, 1.05f) * w
            val angle = normal + 11f * y - 4f * x
            reflect(mask, position, angle, intensity)
            if (grooves != null) reflect(grooves, position, angle, .59f)
        }
    }

@Composable
internal fun GodRecordDisc(modifier: Modifier, tilt: GodTilt, reduceMotion: Boolean) {
    Spacer(modifier.godFoil(tilt, FoilSurface.Record, reduceMotion).drawWithCache {
        val radius = size.minDimension / 2f
        val groove = Stroke(width = minOf(.6.dp.toPx(), radius * .021f))
        val rim = Stroke(width = .75.dp.toPx())
        onDrawBehind {
            drawCircle(Color(0xFF202124), radius)
            repeat(Grooves) { index ->
                drawCircle(
                    Color.White.copy(alpha = if (index % 4 == 0) .115f else .055f),
                    grooveRadius(radius, index), style = groove
                )
            }
            drawCircle(Color(0xFFB89A67), radius * .27f)
            drawCircle(Color(0xFF25231F), radius * .035f)
            drawCircle(Color.White.copy(alpha = .12f), (radius - rim.width / 2f).coerceAtLeast(0f), style = rim)
        }
    })
}
