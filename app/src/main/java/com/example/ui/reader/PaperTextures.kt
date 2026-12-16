package com.example.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Build
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/** Static, tileable fibres. Keep the comic renderer and the page curl mesh pixel-compatible. */
internal object PaperTextures {
    private var comicTile: Pair<Int, ImageBitmap>? = null

    private val paperBitmapCache = object : LruCache<Int, Bitmap>(8) {}

    @Volatile
    private var bleedImageCache: ImageBitmap? = null
    private val bleedBytesCache = object : LruCache<Int, ByteArray>(4) {}

    fun bleedBitmap(context: Context): ImageBitmap? {
        bleedImageCache?.let { return it }
        val bmp = paperBitmap(context, R.drawable.paper_bleed_overlay)?.asImageBitmap() ?: return null
        bleedImageCache = bmp
        return bmp
    }

    fun bleedOverlayBytes(context: Context, dark: Boolean, strength: Int): ByteArray? {
        if (strength <= 0) return null
        val key = (if (dark) 10 else 0) + strength.coerceIn(1, 2)
        bleedBytesCache.get(key)?.let { return it }
        val src = paperBitmap(context, R.drawable.paper_bleed_overlay) ?: return null
        val alpha = if (dark) {
            if (strength == 1) 0.34f else 0.58f
        } else {
            if (strength == 1) 0.040f else 0.068f
        }
        val tint = if (dark) android.graphics.Color.BLACK else 0xFF28221A.toInt()
        val bytes = runCatching {
            val outBmp = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outBmp)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                this.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
                colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
            }
            canvas.drawBitmap(src, 0f, 0f, paint)
            ByteArrayOutputStream().use { stream ->
                outBmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
                outBmp.recycle()
                stream.toByteArray()
            }
        }.getOrNull() ?: return null
        synchronized(bleedBytesCache) {
            bleedBytesCache.get(key)?.let { return it }
            bleedBytesCache.put(key, bytes)
        }
        return bytes
    }

    @DrawableRes
    fun paperDrawableRes(theme: Int): Int? = when (theme) {
        1 -> R.drawable.paper_cotton_ivory
        2 -> R.drawable.paper_parchment_warm
        3 -> R.drawable.paper_charcoal_night
        4 -> R.drawable.paper_sage_green
        6 -> R.drawable.paper_mist_slate
        7 -> R.drawable.paper_indigo_night
        8 -> R.drawable.paper_smooth_white
        else -> null
    }

    fun paperBitmap(context: Context, @DrawableRes resId: Int): Bitmap? {
        paperBitmapCache.get(resId)?.let { return it }
        val decoded = runCatching {
            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(context.resources, resId, opts)
        }.getOrNull() ?: return null
        synchronized(paperBitmapCache) {
            paperBitmapCache.get(resId)?.let { return it }
            paperBitmapCache.put(resId, decoded)
        }
        return decoded
    }

    fun paperRawBytes(context: Context, theme: Int): ByteArray? {
        val resId = paperDrawableRes(theme) ?: return null
        runCatching {
            context.resources.openRawResource(resId).use { return it.readBytes() }
        }
        val bmp = paperBitmap(context, resId) ?: return null
        return runCatching {
            ByteArrayOutputStream().use { out ->
                val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.PNG
                bmp.compress(fmt, 88, out)
                out.toByteArray()
            }
        }.getOrNull()
    }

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
