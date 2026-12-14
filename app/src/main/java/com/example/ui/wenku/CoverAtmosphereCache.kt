package com.example.ui.wenku

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A bounded cache of colors, not artwork or URLs. Like Coil, never retain the caller's
 * Bitmap. Replacing a file or redrawing a mutable page invalidates the sampled value.
 */
internal object CoverAtmosphereCache {
    private const val CAPACITY = 96
    private data class Key(val source: Int, val identity: Int, val generation: Int, val edge: Boolean)
    private val colors = object : LinkedHashMap<Key, Int>(CAPACITY, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Int>?) = size > CAPACITY
    }

    internal val size get() = synchronized(colors) { colors.size }

    /** Call off the main thread. A recycled or fully transparent image is not a cache entry. */
    fun sample(source: String, image: Bitmap, edge: Boolean = false): Int? {
        if (image.isRecycled) return null
        val key = Key(source.hashCode(), System.identityHashCode(image), image.generationId, edge)
        synchronized(colors) { colors[key] }?.let { return it }
        val color = try {
            // Hardware bitmaps do not support getPixel. Avoid a full readback of a manga
            // page; owners can pass a small decoded thumbnail, or use their normal tint.
            if (Build.VERSION.SDK_INT >= 26 && image.config == Bitmap.Config.HARDWARE) {
                if (image.width.toLong() * image.height > 640L * 1000L) return null
                val software = image.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                try { extract(software, edge) } finally { software.recycle() }
            } else extract(image, edge)
        } catch (_: IllegalStateException) {
            null // A thumbnail may be released by its owner while the screen is changing.
        } catch (_: IllegalArgumentException) { null } ?: return null
        if (image.isRecycled || image.generationId != key.generation) return null
        synchronized(colors) { colors[key] = color }
        return color
    }

    /** Preserve the original 3-D spine convention: only the leftmost 16% contributes. */
    fun spine(bitmap: ImageBitmap): Int =
        sample("spine", bitmap.asAndroidBitmap(), edge = true) ?: android.graphics.Color.DKGRAY

    private fun extract(image: Bitmap, edge: Boolean): Int? {
        val sampledWidth = if (edge) (image.width * .16f).toInt().coerceAtLeast(1) else image.width
        val columns = minOf(sampledWidth, if (edge) 6 else 14)
        val rows = minOf(image.height, 24)
        var sum = 0L
        var red = 0L
        var green = 0L
        var blue = 0L
        for (j in 0 until rows) {
            val y = ((j + .5f) * image.height / rows).toInt().coerceAtMost(image.height - 1)
            for (i in 0 until columns) {
                val x = ((i + .5f) * sampledWidth / columns).toInt().coerceAtMost(sampledWidth - 1)
                val pixel = image.getPixel(x, y)
                val alpha = pixel ushr 24
                if (alpha < 48) continue
                val r = pixel ushr 16 and 255
                val g = pixel ushr 8 and 255
                val b = pixel and 255
                // Keep monochrome art neutral but don't let white margins drown out an
                // illustrated cover. Equal channel weights preserve a flat color exactly.
                val chroma = maxOf(r, g, b) - minOf(r, g, b)
                val weight = alpha * (if (edge) 1 else 40 + chroma * 2)
                red += r * weight
                green += g * weight
                blue += b * weight
                sum += weight
            }
        }
        if (sum == 0L) return null
        return android.graphics.Color.rgb((red / sum).toInt(), (green / sum).toInt(), (blue / sum).toInt())
    }
}

/** A retained lazy-list slot immediately drops its previous book's tint before sampling. */
@Composable
internal fun rememberCoverAtmosphere(key: String, bitmap: Bitmap?, fallback: Color): Color {
    if (bitmap == null || bitmap.isRecycled) return fallback
    val generation = bitmap.generationId
    var sampled by remember(key, bitmap, generation) { mutableStateOf<Int?>(null) }
    LaunchedEffect(key, bitmap, generation) {
        sampled = withContext(Dispatchers.Default) { CoverAtmosphereCache.sample(key, bitmap) }
    }
    return sampled?.let { Color(it) } ?: fallback
}
