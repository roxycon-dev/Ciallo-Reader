package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Path

/**
 * One common x lattice for every history period. Keep all actual 14-day,
 * 30-day and 12-month knots, not just a uniform grid: a single-day spike must
 * still touch its ticket exactly. The 64 subdivisions also bound the gap for
 * custom series. 115 knots, each with the same pair of cubic control points.
 */
internal object ReadingInkMorph {
    val knots: FloatArray = buildSet {
        for (intervals in intArrayOf(64, 13, 29, 11)) {
            for (i in 0..intervals) add(i.toFloat() / intervals)
        }
    }.sorted().toFloatArray()

    // The controls are y only. x advances linearly along each cubic so an
    // arbitrary running crosshair can use the identical curve with no inversion.
    val size = knots.lastIndex * 3 + 1

    fun resample(series: List<Pair<String, Long>>): FloatArray {
        val points = trendPoints(series, 1f, 1f, 0f)
        if (points.size <= 1) return FloatArray(size) { points.firstOrNull()?.y ?: 1f }
        val slopes = trendTangents(points)
        val controls = FloatArray(size)
        var segment = 0
        for (k in knots.indices) {
            val x = knots[k]
            while (segment < points.lastIndex - 1 && x > points[segment + 1].x) segment++
            val a = points[segment]
            val b = points[segment + 1]
            val width = b.x - a.x
            val t = ((x - a.x) / width).coerceIn(0f, 1f)
            val u = 1f - t
            val left = a.y + slopes[segment] * width / 3f
            val right = b.y - slopes[segment + 1] * width / 3f
            val y = cubic(a.y, left, right, b.y, t)
            val dy = 3f * ((left - a.y) * u * u + 2f * (right - left) * u * t +
                (b.y - right) * t * t) / width
            controls[k * 3] = y
            if (k > 0) controls[k * 3 - 1] = (y - dy * (x - knots[k - 1]) / 3f).coerceIn(0f, 1f)
            if (k < knots.lastIndex) controls[k * 3 + 1] =
                (y + dy * (knots[k + 1] - x) / 3f).coerceIn(0f, 1f)
        }
        return controls
    }

    private fun cubic(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
        val u = 1f - t
        return (a * u * u * u + 3f * b * u * u * t + 3f * c * u * t * t + d * t * t * t).coerceIn(0f, 1f)
    }

    fun ordinate(frame: FloatArray, fraction: Float): Float {
        if (!fraction.isFinite()) return 1f
        val x = fraction.coerceIn(0f, 1f)
        val knot = knots.binarySearch(x)
        if (knot >= 0) return frame[knot * 3]
        val i = -knot - 2
        if (i < 0) return frame[0]
        val t = (x - knots[i]) / (knots[i + 1] - knots[i])
        val j = i * 3
        return cubic(frame[j], frame[j + 1], frame[j + 2], frame[j + 3], t)
    }

    fun interpolate(from: FloatArray, to: FloatArray, t: Float, dst: FloatArray) {
        when {
            t <= 0f -> from.copyInto(dst)
            t >= 1f -> to.copyInto(dst)
            else -> for (i in dst.indices) dst[i] = from[i] + (to[i] - from[i]) * t
        }
    }

    fun trace(frame: FloatArray, line: Path, area: Path, width: Float, pad: Float, baseline: Float) {
        val span = baseline - pad
        line.reset()
        line.moveTo(0f, pad + span * frame[0])
        for (i in 0 until knots.lastIndex) {
            val left = width * knots[i]
            val right = width * knots[i + 1]
            val third = (right - left) / 3f
            val j = i * 3
            line.cubicTo(
                left + third, pad + span * frame[j + 1],
                right - third, pad + span * frame[j + 2],
                right, pad + span * frame[j + 3],
            )
        }
        area.reset()
        area.addPath(line)
        area.lineTo(width, baseline)
        area.lineTo(0f, baseline)
        area.close()
    }
}

/** One finite clock drives both paths. Sample the interrupted cubic controls
 * before replacing either endpoint; rapid week→month→year changes never restart
 * from one of the old datasets. Nothing is allocated in the draw callback. */
internal class TrendInk(initial: FloatArray) {
    private var start = initial
    private var end = initial
    private val clock = Animatable(1f)
    val progress get() = clock.value

    fun frame(out: FloatArray) = ReadingInkMorph.interpolate(start, end, progress, out)

    suspend fun moveTo(next: FloatArray) {
        if (end.contentEquals(next) && progress >= 1f) return
        start = FloatArray(ReadingInkMorph.size).also { frame(it) }
        end = next
        clock.snapTo(0f)
        clock.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
    }
}
