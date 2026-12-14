package me.trishiraj.shadowglow

import android.os.Build
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.ceil
import kotlin.math.floor
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.roundToInt

/** Geometry belongs to one draw cache; a new window size or density recreates it. */
internal class RoundRectGlowDrawCache(
    private val width: Float,
    private val height: Float,
    private val spread: Float,
    private val offsetX: Float,
    private val offsetY: Float,
    private val cornerRadius: Float,
    private val color: Color,
    private val alpha: Float,
) {
    private val path = Path()
    private val bounds = RectF()
    private val gpu = HardwareGlow()
    private var previousLeft = Float.NaN
    private var previousTop = Float.NaN
    private var previousRight = Float.NaN
    private var previousBottom = Float.NaN
    private var signature = ""
    private var previousSigma = Int.MIN_VALUE
    private var shadow: ResolvedBlurredShadow? = null

    fun draw(scope: DrawScope, parallaxX: Float, parallaxY: Float, sigma: Float) {
        // Preserve the original order of Float operations, including translation.
        val totalOffsetX = offsetX + parallaxX
        val totalOffsetY = offsetY + parallaxY
        val left = -spread + totalOffsetX
        val top = -spread + totalOffsetY
        val right = width + spread + totalOffsetX
        val bottom = height + spread + totalOffsetY
        if (right <= left || bottom <= top) return
        val changed = left != previousLeft || top != previousTop || right != previousRight || bottom != previousBottom
        if (changed) {
            previousLeft = left; previousTop = top; previousRight = right; previousBottom = bottom
            val radius = cornerRadius.coerceIn(0f, (right - left) / 2f)
            path.rewind()
            path.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW)
            @Suppress("DEPRECATION")
            path.computeBounds(bounds, true)
            gpu.pathChanged()
            // A hardware draw can succeed before the next software fallback.
            shadow = null
            previousSigma = Int.MIN_VALUE
            signature = "RR|${((right - left) * 2f).roundToInt()}|${((bottom - top) * 2f).roundToInt()}|${(radius * 2f).roundToInt()}"
        }
        if (sigma.isNaN() || sigma < 0f) { shadow = null; previousSigma = Int.MIN_VALUE; return }
        // resolveBlurredShadow uses only this quantized sigma thereafter. Reusing
        // the resolved wrapper within the same bucket cannot alter a single pixel.
        if (gpu.draw(scope, path, bounds, color.copy(alpha = color.alpha * alpha), sigma, 0f)) return
        val sigmaKey = (sigma * 2f).roundToInt()
        if (changed || sigmaKey != previousSigma) {
            previousSigma = sigmaKey
            shadow = resolveBlurredShadow(path, bounds, signature, color, sigma, 0f, 0f, 0f, Fill,
                alpha = alpha, bucket = ShadowCacheBucket.ANIMATED)
        }
        shadow?.let { with(scope) { drawResolvedBlurredShadow(it) } }
    }
}

/** Keep the full outline and PathMeasure; only the moving segment is rewritten. */
internal class GlowTrailDrawCache(
    outline: Outline,
    strokeWidth: Float,
    private val sigma: Float,
    private val alpha: Float,
    trailFraction: Float,
) {
    private val fullPath = outline.toAndroidPath()
    private val measure = PathMeasure(fullPath, false)
    private val length = measure.length
    private val segmentLength = length * trailFraction.coerceIn(.01f, 1f)
    private val segment = Path()
    private var previousStart = Float.NaN
    private val bounds = RectF()
    private val stroke = Stroke(strokeWidth)
    private val gpu = HardwareGlow()

    fun draw(scope: DrawScope, progress: Float, color: Color) {
        if (length <= 0f) return
        val start = (progress * length) % length
        if (start != previousStart) {
            previousStart = start
            val end = start + segmentLength
            segment.rewind()
            if (end <= length) {
                measure.getSegment(start, end, segment, true)
            } else {
                measure.getSegment(start, length, segment, true)
                measure.getSegment(0f, end - length, segment, true)
            }
            @Suppress("DEPRECATION")
            segment.computeBounds(bounds, true)
            gpu.pathChanged()
        }
        if (gpu.draw(scope, segment, bounds, color.copy(alpha = alpha), sigma, stroke.width)) return
        val resolved = resolveBlurredShadow(segment, bounds, "TRAIL", color.copy(alpha = alpha), sigma,
            0f, 0f, stroke.width, stroke, useCache = false, bucket = ShadowCacheBucket.ANIMATED) ?: return
        with(scope) { drawResolvedBlurredShadow(resolved) }
    }
}

/** HWUI filters the actual outline, including custom shapes and wraparound segments.
 * Never record the surrounding content into the blurred node. Software canvases, old
 * Android and failed effects retain the deterministic CPU fallback. */
private class HardwareGlow {
    private var renderer: RenderGlow? = null
    private var failed = false
    private var pathRevision = 0L

    // A moving path may keep exactly the same integer bounds.
    fun pathChanged() { pathRevision++ }

    fun draw(scope: DrawScope, path: Path, bounds: RectF, color: Color, sigma: Float, width: Float): Boolean {
        if (Build.VERSION.SDK_INT < 31 || failed || !sigma.isFinite() || sigma <= 0f) return false
        val canvas = scope.drawContext.canvas.nativeCanvas
        if (!canvas.isHardwareAccelerated) return false
        return try {
            val gpu = renderer ?: RenderGlow().also { renderer = it }
            gpu.draw(canvas, path, bounds, color.toArgb(), sigma, width, pathRevision)
        } catch (_: RuntimeException) {
            failed = true
            renderer = null
            false
        }
    }
}

@RequiresApi(31)
private class RenderGlow {
    private val node = RenderNode("Ciallo glow")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val recordingKey = GlowRecordingKey()
    private var lastRadius = -1

    // Only immutable, input-free blur effects are shared. Geometry, paint and display
    // lists remain private to their owners. Keep API 31 types inside this guarded class.
    private companion object {
        val effects = android.util.LruCache<Int, RenderEffect>(64)
    }

    fun draw(canvas: android.graphics.Canvas, path: Path, bounds: RectF, argb: Int, sigma: Float,
             width: Float, pathRevision: Long): Boolean {
        // Same half-pixel sigma buckets as the software cache; DECAL prevents smearing edges.
        val bucket = (sigma * 2).roundToInt().coerceAtLeast(1)
        val pad = ceil(3f * sigma + width / 2f).toInt() + 1
        val left = floor(bounds.left).toInt() - pad
        val top = floor(bounds.top).toInt() - pad
        val right = ceil(bounds.right).toInt() + pad
        val bottom = ceil(bounds.bottom).toInt() + pad
        if (right - left !in 1..canvas.maximumBitmapWidth || bottom - top !in 1..canvas.maximumBitmapHeight) return false
        if (bucket != lastRadius) {
            val radius = bucket / 2f
            val effect = effects.get(bucket)
                ?: RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL).also { effects.put(bucket, it) }
            node.setRenderEffect(effect)
            lastRadius = bucket
        }
        val moved = node.setPosition(left, top, right, bottom)
        if (recordingKey.matches(pathRevision, argb, width, moved, node.hasDisplayList())) {
            canvas.drawRenderNode(node)
            return true
        }
        paint.color = argb
        paint.style = if (width > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = width
        val recording = node.beginRecording()
        try {
            recording.translate(-left.toFloat(), -top.toFloat())
            recording.drawPath(path, paint)
        } finally {
            node.endRecording()
        }
        recordingKey.recorded(pathRevision, argb, width)
        canvas.drawRenderNode(node)
        return true
    }
}

/** No per-frame key allocations. Blur is a node property, not a recorded paint operation. */
internal class GlowRecordingKey {
    private var recordedPath = Long.MIN_VALUE
    private var recordedArgb = 0
    private var recordedWidth = Float.NaN

    fun matches(path: Long, argb: Int, width: Float, moved: Boolean, available: Boolean): Boolean =
        available && !moved && path == recordedPath && argb == recordedArgb && width == recordedWidth

    fun recorded(path: Long, argb: Int, width: Float) {
        recordedPath = path
        recordedArgb = argb
        recordedWidth = width
    }
}
