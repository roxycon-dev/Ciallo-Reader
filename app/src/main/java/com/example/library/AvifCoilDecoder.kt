package com.example.library

import android.graphics.drawable.BitmapDrawable
import android.os.Build
import coil.ImageLoader
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.pxOrElse
import kotlin.math.max

/**
 * Coil decoder fallback for AVIF images (including large/tiled `mif1`/`msf1` containers).
 * Only intercepts streams whose header matches [ImageBytes.isAvif]; all other formats fall
 * straight through to Coil's default fast decoders.
 */
internal class AvifCoilDecoderFactory : Decoder.Factory {
    override fun create(
        result: SourceResult,
        options: Options,
        imageLoader: ImageLoader,
    ): Decoder? {
        if (Build.VERSION.SDK_INT < 28) return null
        val peek = result.source.source().peek()
        if (!peek.request(12)) return null
        peek.request(64)
        val headerSize = minOf(peek.buffer.size, 64L).toInt()
        val header = peek.buffer.readByteArray(headerSize.toLong())
        if (!ImageBytes.isAvif(header)) return null
        return AvifCoilDecoder(result, options)
    }
}

private class AvifCoilDecoder(
    private val result: SourceResult,
    private val options: Options,
) : Decoder {
    override suspend fun decode(): DecodeResult {
        val bytes = result.source.source().readByteArray()
        val requestedW = options.size.width.pxOrElse { 0 }
        val requestedH = options.size.height.pxOrElse { 0 }
        val maxEdge = max(requestedW, requestedH).takeIf { it > 0 } ?: 2800
        val bmp = ImageBytes.decodeAvifBitmap(
            bytes = bytes,
            maxEdge = maxEdge,
            requireSoftware = Build.VERSION.SDK_INT < 26 || options.config != android.graphics.Bitmap.Config.HARDWARE,
        ) ?: throw java.io.IOException("Failed to decode AVIF image (${bytes.size} bytes)")
        return DecodeResult(
            drawable = BitmapDrawable(options.context.resources, bmp),
            isSampled = requestedW > 0 || requestedH > 0,
        )
    }
}
