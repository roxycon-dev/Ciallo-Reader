package com.example.ui.shelf

import android.content.Context
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import kotlin.math.roundToInt

/** Physical target size, including headroom for the shelf tilt, lift and cover transition. */
internal data class ShelfCoverPixels(val width: Int, val height: Int) {
    companion object {
        fun forDisplay(width: Float, height: Float, distant: Boolean = false): ShelfCoverPixels {
            val w = width.coerceAtLeast(1f)
            val h = height.coerceAtLeast(1f)
            val factor = if (distant) minOf(1f, 208f / w, 360f / h)
                else minOf(1.35f, 640f / w, 1000f / h)
            return ShelfCoverPixels((w * factor).roundToInt().coerceAtLeast(1),
                (h * factor).roundToInt().coerceAtLeast(1))
        }
    }

    fun request(context: Context, model: Any, crossfade: Boolean = false): ImageRequest =
        ImageRequest.Builder(context)
            .data(model)
            .size(width, height)
            .scale(Scale.FILL)
            .precision(Precision.EXACT)
            // Both the flight snapshots and 3D canvas need a software drawable.
            .allowHardware(false)
            .allowRgb565(false)
            .crossfade(crossfade)
            .build()
}
