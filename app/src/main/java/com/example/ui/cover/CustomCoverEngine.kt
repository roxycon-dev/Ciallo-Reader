package com.example.ui.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.ui.geometry.Rect
import androidx.exifinterface.media.ExifInterface
import com.example.god.GodCoverEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * Only the picker supplies external data. The other factories require an app-validated
 * path, a repeatable local page stream, or an already bounded reader/Coil image.
 * Never resolve an arbitrary file path or a network URL from a picker result.
 */
class CoverSource private constructor(
    internal val canCommit: suspend () -> Boolean = { true },
    internal val read: suspend (Context, Int) -> Bitmap?,
) {
    companion object {
        fun uri(uri: Uri) = CoverSource { context, edge ->
            CustomCoverEngine.picked(context, uri, edge)
        }

        fun file(file: File) = stream { file.inputStream() }

        fun stream(open: () -> InputStream?) = CoverSource { _, edge ->
            CustomCoverEngine.decode(edge, open)
        }

        fun image(load: suspend (maxEdge: Int) -> Bitmap?) = CoverSource { _, edge -> load(edge) }

        // Authorization can change while the user edits an already decoded online page.
        internal fun online(allowed: suspend () -> Boolean, load: suspend (Int) -> Bitmap?) =
            CoverSource(canCommit = { withContext(Dispatchers.IO) { allowed() } }) { _, edge ->
                if (!allowed()) null else load(edge)?.takeIf { allowed() }
            }
    }
}

object CustomCoverEngine {
    const val DECODE_MAX_EDGE = 2048
    const val WIDTH = 720
    const val HEIGHT = 1008
    const val RATIO = 5f / 7f
    const val PAPER = 0xFFFAF6EA.toInt()
    private const val MAX_BYTES = 96L * 1024 * 1024

    /** Power-of-two subsampling, including the *odd* side on the far side of a threshold. */
    internal fun sample(width: Int, height: Int, edge: Int): Int {
        require(width in 1..16384 && height in 1..16384 && width.toLong() * height <= 80_000_000)
        require(edge in 1..DECODE_MAX_EDGE)
        var step = 1
        while (maxOf(width, height) > edge * step) step *= 2
        return step
    }

    suspend fun load(context: Context, source: CoverSource, maxEdge: Int = DECODE_MAX_EDGE): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val edge = maxEdge.coerceIn(1, DECODE_MAX_EDGE)
                val raw = source.read(context, edge) ?: return@withContext null
                ensureActive()
                if (raw.isRecycled) return@withContext null
                sample(raw.width, raw.height, edge)
                val longest = maxOf(raw.width, raw.height)
                val hardware = Build.VERSION.SDK_INT >= 26 && raw.config == Bitmap.Config.HARDWARE
                if (hardware && longest > DECODE_MAX_EDGE) return@withContext null
                val software = if (hardware) raw.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null else raw
                // A warmed reader cache may return a larger bitmap than requested. Never
                // recycle it: it is borrowed, and may still be attached to the reader.
                if (longest <= edge) software else Bitmap.createScaledBitmap(
                    software, scaled(raw.width, edge, longest), scaled(raw.height, edge, longest), true,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }

    private fun scaled(side: Int, edge: Int, longest: Int) =
        (side.toFloat() * edge / longest).roundToInt().coerceAtLeast(1)

    /** Close the current stream on cancellation even while native decode or a pipe read blocks. */
    private suspend fun <T> readStream(
        open: () -> InputStream?,
        signal: CancellationSignal? = null,
        block: (InputStream) -> T,
    ): T = suspendCancellableCoroutine { continuation ->
        val reading = AtomicReference<InputStream?>()
        continuation.invokeOnCancellation {
            Dispatchers.IO.dispatch(continuation.context) {
                runCatching { signal?.cancel() }
                runCatching { reading.getAndSet(null)?.close() }
            }
        }
        continuation.resumeWith(runCatching {
            continuation.context.ensureActive()
            checkNotNull(open()).use { input ->
                reading.set(input)
                try {
                    continuation.context.ensureActive()
                    block(input)
                } finally {
                    reading.set(null)
                }
            }
        })
    }

    /**
     * Read a cloud provider only once. Subsequent bounds, metadata and pixel reads see
     * identical bytes, even if the provider returns a different image on every open.
     */
    internal suspend fun picked(context: Context, uri: Uri, edge: Int): Bitmap? {
        if (uri.scheme != "content") return null
        val signal = CancellationSignal()
        val job = currentCoroutineContext()
        val file = File.createTempFile("crop-", ".part", context.cacheDir)
        try {
            readStream({
                val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                descriptor?.let {
                    try { it.createInputStream() } catch (error: Throwable) { it.close(); throw error }
                }
            }, signal) { input ->
                val buf = ByteArray(32 * 1024)
                file.outputStream().use { output ->
                    var bytes = 0L
                    while (true) {
                        job.ensureActive()
                        val count = input.read(buf)
                        if (count < 0) break
                        bytes += count
                        require(count > 0 && bytes <= MAX_BYTES)
                        output.write(buf, 0, count)
                    }
                }
            }
            return decode(edge) { file.inputStream() }
        } finally {
            file.delete()
        }
    }

    internal suspend fun decode(edge: Int, open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        readStream(open) { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample(bounds.outWidth, bounds.outHeight, edge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val orientation = when (bounds.outMimeType) {
            "image/jpeg", "image/png", "image/webp", "image/heif", "image/heic", "image/avif" ->
                readStream(open) { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
            else -> 1
        }
        // BitmapFactory decodes only the first frame, not an animated Drawable.
        val raw = readStream(open) { BitmapFactory.decodeStream(it, null, options) } ?: return null
        currentCoroutineContext().ensureActive()
        val (turns, mirror) = when (orientation) {
            2 -> 0 to true
            3 -> 2 to false
            4 -> 2 to true
            5 -> 1 to true   // transpose: 90° clockwise, then flip horizontally
            6 -> 1 to false
            7 -> 3 to true   // transverse
            8 -> 3 to false
            else -> return raw
        }
        return transform(raw, turns, mirror).also { if (it !== raw) raw.recycle() }
    }

    internal fun transform(raw: Bitmap, turns: Int, mirror: Boolean): Bitmap {
        if (turns == 0 && !mirror) return raw
        val matrix = Matrix().apply {
            postRotate(turns * 90f)
            if (mirror) postScale(-1f, 1f)
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    /** Render directly from a normalized selection. No second full-size crop for bleed mode. */
    internal suspend fun render(
        image: Bitmap, crop: Rect, surround: Boolean, preview: Boolean = false,
    ): Bitmap = withContext(Dispatchers.Default) {
        require(crop.left >= 0 && crop.top >= 0 && crop.right <= 1 && crop.bottom <= 1 && !crop.isEmpty)
        val w = if (preview) WIDTH / 4 else WIDTH
        val h = if (preview) HEIGHT / 4 else HEIGHT
        val source = RectF(
            image.width * crop.left, image.height * crop.top,
            image.width * crop.right, image.height * crop.bottom,
        )
        val scale = minOf(1f, h * 2f / maxOf(source.width(), source.height()))
        val cutW = if (surround) (source.width() * scale).roundToInt().coerceAtLeast(1) else w
        val cutH = if (surround) (source.height() * scale).roundToInt().coerceAtLeast(1) else h
        val cut = Bitmap.createBitmap(cutW, cutH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(cut)
            if (!surround) canvas.drawColor(PAPER)
            canvas.setMatrix(Matrix().apply {
                setRectToRect(source, RectF(0f, 0f, cutW.toFloat(), cutH.toFloat()), Matrix.ScaleToFit.FILL)
            })
            canvas.drawBitmap(image, null, RectF(0f, 0f, image.width.toFloat(), image.height.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG))
            ensureActive()
            if (!surround) cut else GodCoverEngine.compose(cut, w, h, backgroundPaper = PAPER)
        } finally {
            if (surround) cut.recycle()
        }
    }

    internal suspend fun jpeg(image: Bitmap, crop: Rect, surround: Boolean): ByteArray =
        withContext(Dispatchers.Default) {
            val rendered = render(image, crop, surround)
            try {
                ensureActive()
                val bytes = ByteArrayOutputStream(128 * 1024)
                check(rendered.compress(Bitmap.CompressFormat.JPEG, 90, bytes))
                ensureActive()
                bytes.toByteArray()
            } finally {
                rendered.recycle()
            }
        }
}
