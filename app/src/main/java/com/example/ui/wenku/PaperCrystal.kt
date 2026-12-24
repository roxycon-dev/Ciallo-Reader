package com.example.ui.wenku

import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.glasskit.SquircleShape
import kotlin.math.abs

/** One reading-room light, one set of silhouettes. The spine is physical, not locale-relative. */
internal object PaperCrystal {
    const val LightX = -.22f
    const val LightY = -.78f
    const val LightZ = .72f

    val WarmShadow = Color(0xFF2A2418)
    val WarmWhite = Color(0xFFFFFAEF)
    val Cinema = Color(0xFF0B0B0D)
    val Micro = SquircleShape(CornerSize(6.dp))
    val Small = SquircleShape(CornerSize(10.dp))
    val Control = SquircleShape(CornerSize(12.dp))
    val Inset = SquircleShape(CornerSize(14.dp))
    val Panel = SquircleShape(CornerSize(16.dp))
    val Card = SquircleShape(CornerSize(20.dp))
    val Floating = SquircleShape(CornerSize(28.dp))
    val Pill = SquircleShape(CornerSize(50))
    val Sheet = Floating.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
    val BookShape = AbsoluteRoundedCornerShape(
        topLeft = 2.dp, topRight = 6.dp, bottomRight = 6.dp, bottomLeft = 2.dp
    )

    /** Concentric inner squircle for nested cards/inputs inside a padded parent container. */
    fun concentric(outer: Dp, inset: Dp): SquircleShape =
        when (val r = (outer - inset).coerceAtLeast(6.dp)) {
            6.dp -> Micro
            10.dp -> Small
            12.dp -> Control
            14.dp -> Inset
            16.dp -> Panel
            20.dp -> Card
            else -> SquircleShape(CornerSize(r))
        }

    fun sealShape(size: Dp): SquircleShape {
        val radius = (size * .28f).coerceIn(0.dp, 10.dp)
        return if (radius == 10.dp) Small else SquircleShape(CornerSize(radius))
    }

    fun coverShadow(coverColor: Color?): Color =
        if (coverColor == null || coverColor == Color.Unspecified || coverColor.alpha <= 0f) WarmShadow
        else lerp(WarmShadow, coverColor.copy(alpha = 1f), .10f)

    /** Project the rectangle onto the light axis, keeping its direction stable on a very wide dock. */
    fun rim(size: Size, strength: Float = 1f): Brush {
        val center = Offset(size.width / 2f, size.height / 2f)
        val extent = ((size.width * abs(LightX) + size.height * abs(LightY)) /
            (2f * (LightX * LightX + LightY * LightY))).coerceAtLeast(.5f)
        val direction = Offset(LightX * extent, LightY * extent)
        val gain = strength.coerceIn(0f, 1f)
        return Brush.linearGradient(
            0f to WarmWhite.copy(alpha = LightZ * gain),
            .48f to WarmWhite.copy(alpha = .18f * gain),
            1f to WarmShadow.copy(alpha = .17f * gain),
            start = center + direction,
            end = center - direction
        )
    }
}

/** Cached, inset hairline. Works for generic superellipse paths as well as round rects. */
internal fun Modifier.crystalRim(
    shape: Shape,
    width: Dp = .8.dp,
    strength: Float = 1f
): Modifier = drawWithCache {
    val px = width.toPx().coerceIn(0f, size.minDimension)
    if (px <= 0f || size.minDimension <= px) return@drawWithCache onDrawWithContent { drawContent() }
    val outline = shape.createOutline(Size(size.width - px, size.height - px), layoutDirection, this)
    val rim = PaperCrystal.rim(size, strength)
    val stroke = Stroke(px)
    onDrawWithContent {
        drawContent()
        translate(px / 2f, px / 2f) { drawOutline(outline, rim, style = stroke) }
    }
}
