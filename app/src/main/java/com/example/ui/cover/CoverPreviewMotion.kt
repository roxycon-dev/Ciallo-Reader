package com.example.ui.cover

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.RESTING_VOLUME_POSE
import com.example.ui.wenku.ShelfVolumeArt
import com.example.ui.wenku.ShelfVolumePose
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.inkOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The stage, touch driver and selector all expose the same live fraction. */
internal class CoverPreviewMotion(initialSpine: Boolean, private val scope: CoroutineScope) {
    private val morph = Animatable(if (initialSpine) 1f else 0f)
    private var job: Job? = null
    private var dragging by mutableStateOf(false)
    private var held by mutableFloatStateOf(0f)

    var targetSpine by mutableStateOf(initialSpine)
        private set
    val isDragging: Boolean get() = dragging
    private val raw: Float get() = if (dragging) held else morph.value
    val fraction: Float get() = raw.coerceIn(0f, 1f)

    // Beyond the endpoints the book compresses a few pixels, never leaving its center
    // or desynchronizing the segmented thumb. The rubber band has diminishing travel.
    val edgeCompression: Float
        get() {
            val position = raw
            val excess = abs(position - position.coerceIn(0f, 1f))
            return 1f - .045f * (excess / (.22f + excess))
        }

    fun beginDrag() {
        held = raw
        dragging = true
        job?.cancel()
    }

    fun dragBy(delta: Float): Boolean {
        if (!dragging) return false
        val side = held >= .5f
        held = (held + delta).coerceIn(-.45f, 1.45f)
        return side != (held >= .5f)
    }

    fun release(velocity: Float) {
        val bounded = velocity.coerceIn(-4.5f, 4.5f)
        val projected = fraction + bounded * .12f
        settle(projected >= .5f, reduce = false, velocity = bounded)
    }

    fun settle(spine: Boolean, reduce: Boolean, velocity: Float? = null) {
        val captured = if (dragging) held else null
        val inheritedVelocity = velocity ?: if (dragging) 0f else morph.velocity
        val to = if (spine) 1f else 0f
        targetSpine = spine
        job?.cancel()
        // The drag remains the source of truth until Animatable has the same frame.
        // In a reversal capture the in-flight velocity before cancelling the old job.
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (reduce) {
                morph.snapTo(to)
                dragging = false
            } else {
                if (captured != null) {
                    morph.snapTo(captured)
                    dragging = false
                }
                morph.animateTo(to, WenkuMotion.spring(visibilityThreshold = .001f), initialVelocity = inheritedVelocity)
            }
        }
    }
}

/** Anchor the silhouette, including the paper's exposed top and spine, not the front alone. */
internal fun coverPreviewPose(
    progress: Float,
    stageWidth: Float,
    stageHeight: Float,
    art: ShelfVolumeArt,
): ShelfVolumePose {
    val m = progress.coerceIn(0f, 1f)
    val depthX = 1f - (1f - RESTING_VOLUME_POSE.depthX) * m
    val depthY = RESTING_VOLUME_POSE.depthY * m
    val skew = RESTING_VOLUME_POSE.skew * m
    val thickness = art.thickness * m
    val dy = art.coverWidth * depthY
    val appearance = ((m - .15f) / .85f).coerceIn(0f, 1f)
    return RESTING_VOLUME_POSE.copy(
        ox = (stageWidth - thickness - art.coverWidth * depthX) * .5f,
        oy = (stageHeight - art.body - thickness * skew - dy) * .5f - art.topInset,
        depthX = depthX,
        depthY = depthY,
        skew = skew,
        thicknessScale = m,
        detail = appearance * appearance * (3f - 2f * appearance),
        radius = 6f * art.unit * (1f - m),
    )
}

/** Local preview shadows only. No changes to the bookshelf's shared painter or frame pacing. */
internal class CoverPreviewShadows(private val art: ShelfVolumeArt, wash: Color) {
    private val shadow = PaperCrystal.coverShadow(wash).toArgb()
    private val shadowSize = art.coverWidth * .67f
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            0f, 0f, shadowSize,
            colorAlpha(shadow, .29f), colorAlpha(shadow, 0f), Shader.TileMode.CLAMP,
        )
    }
    private val floorPath = Path()
    private val floorMatrix = Matrix()
    private val floorGradient = LinearGradient(
        1f, 0f, 0f, 1f, colorAlpha(art.palette.floorInk, .23f),
        colorAlpha(art.palette.floorInk, 0f), Shader.TileMode.CLAMP,
    )
    private val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = floorGradient }
    private val creaseMatrix = Matrix()
    private val creaseValues = FloatArray(9).apply { this[4] = 1f; this[8] = 1f }
    private val creasePath = Path()
    private val creaseWidth = minOf(art.coverWidth * .14f, 9f * art.unit)
    private val creasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, creaseWidth, 0f,
            intArrayOf(colorAlpha(shadow, .22f), colorAlpha(android.graphics.Color.WHITE, .13f),
                colorAlpha(shadow, .18f), colorAlpha(shadow, 0f)),
            floatArrayOf(0f, .26f, .53f, 1f), Shader.TileMode.CLAMP,
        )
    }

    fun drawBehind(canvas: Canvas, pose: ShelfVolumePose, morph: Float) {
        val dx = art.coverWidth * pose.depthX
        val dy = art.coverWidth * pose.depthY
        val thickness = art.thickness * pose.thicknessScale
        val y = pose.oy + art.topInset + art.body
        val flat = 1f - morph
        if (flat > 0f) {
            // Soft warm shadow under the 2D card, not an Android elevation cast into the wallpaper.
            val saved = canvas.save()
            canvas.translate(pose.ox + thickness + dx * .5f, y + dy * .5f + art.unit)
            canvas.scale(pose.depthX, .20f)
            cardPaint.alpha = (255 * flat).roundToInt()
            canvas.drawCircle(0f, 0f, shadowSize, cardPaint)
            canvas.restoreToCount(saved)
        }
        if (morph > 0f) {
            // The bookshelf's six-point ink footprint, using the actual live book base and
            // the same muted palette. The length and opacity grow together with the spine.
            val saved = canvas.save()
            canvas.translate(pose.ox, y)
            val tail = 10f * art.unit * morph
            val frontY = thickness * pose.skew + 1.4f * art.unit * morph
            floorPath.rewind()
            floorPath.moveTo(0f, 0f)
            floorPath.lineTo(thickness, frontY)
            floorPath.lineTo(thickness + dx, frontY + dy)
            floorPath.lineTo(dx, dy)
            floorPath.lineTo(dx - tail, dy + tail)
            floorPath.lineTo(-tail, tail)
            floorPath.close()
            floorMatrix.setScale(dx + thickness + tail, maxOf(tail - dy, 1f))
            floorMatrix.postTranslate(-tail, dy)
            floorGradient.setLocalMatrix(floorMatrix)
            floorPaint.alpha = (255 * morph).roundToInt()
            canvas.drawPath(floorPath, floorPaint)
            canvas.restoreToCount(saved)
        }
    }

    fun drawFlatCrease(canvas: Canvas, pose: ShelfVolumePose, flat: Float) {
        if (flat <= 0f) return
        val thickness = art.thickness * pose.thicknessScale
        creaseValues[0] = pose.depthX
        creaseValues[2] = pose.ox + thickness
        creaseValues[3] = pose.depthY
        creaseValues[5] = pose.oy + art.topInset + thickness * pose.skew
        creaseMatrix.setValues(creaseValues)
        val saved = canvas.save()
        canvas.concat(creaseMatrix)
        creasePath.rewind()
        creasePath.addRoundRect(0f, 0f, art.coverWidth, art.body,
            pose.radius, pose.radius, Path.Direction.CW)
        canvas.clipPath(creasePath)
        creasePaint.alpha = (255 * flat).roundToInt()
        canvas.drawRect(0f, 0f, creaseWidth, art.body, creasePaint)
        canvas.restoreToCount(saved)
    }

    private fun colorAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha * 255).roundToInt() shl 24)
}

/** Vertical preview lettering, revealed continuously with the same spine coordinate matrix. */
internal class CoverPreviewLettering(private val art: ShelfVolumeArt) {
    private val palette = art.palette
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        color = inkOn(art.tint)
        textSize = minOf(palette.codeSize, art.thickness * .69f)
        textAlign = Paint.Align.CENTER
    }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        color = inkOn(art.tint)
        textSize = minOf(palette.titleSize, art.thickness * .63f)
        textAlign = Paint.Align.CENTER
    }
    private val line = title.textSize * 1.13f
    private val lineBaseline = -(title.ascent() + title.descent()) * .5f
    private val numberBaseline = palette.codeLine - (number.ascent() + number.descent()) * .5f
    private val runs = art.runs.map { run ->
        run to if (run.latin) maxOf(line, title.measureText(run.text) + art.unit) else line
    }
    private val matrix = Matrix()
    private val values = FloatArray(9).apply { this[0] = 1f; this[4] = 1f; this[8] = 1f }

    fun draw(canvas: Canvas, pose: ShelfVolumePose) {
        if (pose.detail <= .002f) return
        val spine = art.thickness * pose.thicknessScale
        val available = ((pose.thicknessScale - .38f) / .62f).coerceIn(0f, 1f)
        val alpha = (225f * pose.detail * available).roundToInt()
        if (alpha == 0) return
        values[2] = pose.ox
        values[3] = pose.skew
        values[5] = pose.oy + art.topInset
        matrix.setValues(values)
        val saved = canvas.save()
        canvas.concat(matrix)
        canvas.clipRect(0f, 0f, spine, art.body)
        val centerX = spine * .5f
        number.alpha = alpha
        title.alpha = alpha
        canvas.drawText(art.number, centerX, numberBaseline, number)
        var top = palette.codeLine * 1.8f + palette.gapAfterNumber
        val bottom = art.body - palette.spinePadV
        var truncated = art.truncated
        for ((run, extent) in runs) {
            if (top + extent > bottom - line) {
                truncated = true
                break
            }
            val centerY = top + extent * .5f
            if (run.latin) {
                val rotate = canvas.save()
                canvas.rotate(90f, centerX, centerY)
                canvas.drawText(run.text, centerX, centerY + lineBaseline, title)
                canvas.restoreToCount(rotate)
            } else {
                canvas.drawText(run.text, centerX, centerY + lineBaseline, title)
            }
            top += extent
        }
        if (truncated && top + line <= bottom) {
            canvas.drawText("·", centerX, top + line * .5f + lineBaseline, title)
        }
        canvas.restoreToCount(saved)
    }
}
