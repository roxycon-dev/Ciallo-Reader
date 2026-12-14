package com.example.ui.wenku

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.example.ui.glasskit.SquircleShape
import kotlin.math.roundToInt

private val cardCorners by lazy {
    Array(57) { halfDp -> SquircleShape(CornerSize((halfDp * .5f).dp)) }
}

internal fun backFraction(value: Float): Float = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

/**
 * Reading and comics use the same root transform. The direction is physical, not locale-relative.
 * Read the moving values inside the graphics layer; never record a SurfaceView into a bitmap.
 */
internal fun Modifier.predictiveCard(
    progress: () -> Float,
    direction: () -> Float = { 1f },
    keepWallpaperScale: Boolean = false,
): Modifier = graphicsLayer {
    val p = backFraction(progress())
    val signed = if (direction() < 0f) -p else p
    // A wallpaper and its real-time blur share pixel-space coordinates.
    // In that mode NavHost owns the translation, and we only curl the outline.
    scaleX = if (keepWallpaperScale) 1f else 1f - .13f * p
    scaleY = scaleX
    translationX = if (keepWallpaperScale) 0f else minOf(size.width * .045f, 24.dp.toPx()) * signed
    rotationZ = if (keepWallpaperScale) 0f else .95f * signed
    shape = if (p == 0f) RectangleShape else cardCorners[(56f * p).roundToInt()]
    clip = p > 0f
}
