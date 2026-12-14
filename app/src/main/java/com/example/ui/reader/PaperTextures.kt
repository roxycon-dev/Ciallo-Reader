package com.example.ui.reader

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.abs

/** Static, tileable fibres. Keep the comic renderer and the page curl mesh pixel-compatible. */
internal object PaperTextures {
    private var comicTile: Pair<Int, ImageBitmap>? = null

    @Synchronized
    fun comic(intensity: Int): ImageBitmap {
        val key = intensity.coerceIn(0, 100) / 5
        comicTile?.let { (cached, image) -> if (cached == key) return image }
        return generatePaper(key).also { comicTile = key to it }
    }

    // A neutral overlay, not the opaque sepia comic tile: green/night themes keep their own ink.
    val novel: ImageBitmap by lazy {
        val side = 128
        val random = java.util.Random(20261213L)
        val pixels = IntArray(side * side)
        for (y in 0 until side) {
            var fibre = 0
            for (x in 0 until side) {
                fibre = (fibre * 5 + random.nextInt(81) - 40) / 6
                val v = (204 + fibre * 3 + random.nextInt(65) - 32).coerceIn(96, 255)
                pixels[y * side + x] = (0xff shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private fun generatePaper(key: Int): ImageBitmap {
        val size = 256
        val base = intArrayOf(0xFFF3ECDF.toInt(), 0xFFF1E9DB.toInt())
        val amp = if (key == 0) 0 else 2 + key * 9 / 20
        val pixels = IntArray(size * size)
        val rnd = java.util.Random(20260828L)
        var noise = 0
        for (i in pixels.indices) {
            noise = (noise * 3 + rnd.nextInt()) shr 2
            val n = (noise and 0xFF) - 128
            // 横向纤维：x 相关微扰
            val fiber = ((i % size) % 37 - 18) / 6
            val c = base[if (key == 0) 0 else abs(i / size) % 2]
            val r = (((c shr 16) and 0xFF) + n * amp / 128 + fiber * amp / 24).coerceIn(0, 255)
            val g = (((c shr 8) and 0xFF) + n * amp / 128 + fiber * amp / 26).coerceIn(0, 255)
            val b = ((c and 0xFF) + n * amp / 132 + fiber * amp / 28).coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return bmp.asImageBitmap()
    }
}
