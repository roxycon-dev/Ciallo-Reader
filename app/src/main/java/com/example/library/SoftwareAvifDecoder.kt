package com.example.library

import android.graphics.Bitmap
import org.aomedia.avif.android.AvifDecoder

/** Decode the first AVIF frame without using Android's HEIF/MediaCodec implementation. */
internal object SoftwareAvifDecoder {
    fun decode(bytes: ByteArray, maxEdge: Int): Bitmap? {
        val input = AvifContainer.decoderInput(bytes)
        val info = AvifDecoder.Info()
        if (!AvifDecoder.getInfo(input, bytes.size, info)) return null
        val width = info.width
        val height = info.height
        // dav1d allocates source planes before scaling to the destination bitmap.
        // Leave oversized scans to the platform's sampled decode.
        val pixelBudget = minOf(ImageBytes.MAX_AVIF_PIXELS, Runtime.getRuntime().maxMemory() / 16)
        if (width <= 0 || height <= 0 || width.toLong() * height > pixelBudget) return null
        val edge = maxOf(width, height)
        fun scaled(side: Int) = if (maxEdge in 1 until edge) {
            (side.toLong() * maxEdge / edge).toInt().coerceAtLeast(1)
        } else side
        val bitmap = Bitmap.createBitmap(scaled(width), scaled(height), Bitmap.Config.ARGB_8888)
        var success = false
        try {
            if (!AvifDecoder.decode(input, bytes.size, bitmap)) return null
            bitmap.setHasAlpha(info.alphaPresent)
            success = true
            return bitmap
        } finally {
            if (!success) bitmap.recycle()
        }
    }
}
