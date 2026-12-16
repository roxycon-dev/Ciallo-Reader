package com.example.ui.wenku

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.roundToInt

/**
 * Reusable projection of the actual bottom boards, shared by the rail and the editor.
 * All coordinates are already in pixels. Only the cast slides away from the light;
 * the narrow contact strip stays on the two visible bottom edges.
 */
internal class ShelfContactShadow {
    private val footprint = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    fun draw(
        canvas: Canvas, palette: ShelfPalette,
        x: Float, y: Float, thickness: Float, skew: Float, dx: Float, dy: Float,
        lift: Float, ink: Float,
    ) {
        if (ink <= 0f) return
        val unit = palette.densityUnit
        val frontY = thickness * skew
        footprint.rewind()
        footprint.moveTo(0f, 0f)
        footprint.lineTo(thickness, frontY)
        footprint.lineTo(thickness + dx, frontY + dy)
        footprint.lineTo(dx, dy)
        footprint.close()
        val saved = canvas.save()
        canvas.translate(x, y)
        paint.color = palette.shadow
        paint.style = Paint.Style.FILL_AND_STROKE
        val ambient = 255f * ink * (1f - .58f * lift)
        // Rounded strokes expand the actual outline by half the stroke width.
        cast(canvas, 4.5f * unit, 2.2f * unit, 4f * unit, ambient * if (palette.isDark) .13f else .055f)
        cast(canvas, 2.5f * unit, 1.4f * unit, 1.8f * unit, ambient * if (palette.isDark) .20f else .085f)

        footprint.rewind()
        footprint.moveTo(0f, 0f)
        footprint.lineTo(thickness, frontY)
        footprint.lineTo(thickness + dx, frontY + dy)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f * unit
        paint.alpha = ((if (palette.isDark) 100f else 58f) * ink * (1f - .85f * lift)).roundToInt()
        canvas.translate(0f, .75f * unit)
        canvas.drawPath(footprint, paint)
        canvas.restoreToCount(saved)
    }

    private fun cast(canvas: Canvas, x: Float, y: Float, spread: Float, opacity: Float) {
        val saved = canvas.save()
        canvas.translate(x, y)
        paint.strokeWidth = 2f * spread
        paint.alpha = opacity.roundToInt()
        canvas.drawPath(footprint, paint)
        canvas.restoreToCount(saved)
    }
}
