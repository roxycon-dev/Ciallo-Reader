package com.example.ui.comic

import androidx.compose.ui.geometry.Rect
import kotlin.math.max

/**
 * XY-cut on a tiny processed scan. Coordinates are normalized to its displayed slice,
 * not to the source file. Never invent a tour for a splash page, text page, one panel,
 * blank image, or uncertain cut: leave ordinary double-tap zoom intact instead.
 */
internal fun projectComicPanels(width: Int, height: Int, argb: IntArray, rtl: Boolean): List<Rect> {
    if (width !in 24..256 || height !in 24..256 || argb.size != width * height) return emptyList()
    val stride = width + 1
    val integral = IntArray(stride * (height + 1))
    for (y in 0 until height) {
        var row = 0
        for (x in 0 until width) {
            val p = argb[y * width + x]
            if ((p ushr 24) >= 96 && minOf((p ushr 16) and 255, (p ushr 8) and 255, p and 255) < 222) row++
            integral[(y + 1) * stride + x + 1] = row + integral[y * stride + x + 1]
        }
    }
    fun ink(l: Int, t: Int, r: Int, b: Int) =
        integral[b * stride + r] - integral[b * stride + l] -
            integral[t * stride + r] + integral[t * stride + l]
    val minW = max(8, width / 10)
    val minH = max(8, height / 10)
    val minArea = width * height / 35
    val out = mutableListOf<Rect>()
    fun partition(left: Int, top: Int, right: Int, bottom: Int, depth: Int): Boolean {
        var l = left
        var r = right
        var t = top
        var b = bottom
        fun blankRow(y: Int) = ink(l, y, r, y + 1) <= (r - l) / 120
        fun blankColumn(x: Int) = ink(x, t, x + 1, b) <= (b - t) / 120
        while (l < r && blankColumn(l)) l++
        while (r > l && blankColumn(r - 1)) r--
        while (t < b && blankRow(t)) t++
        while (b > t && blankRow(b - 1)) b--
        val w = r - l
        val h = b - t
        val area = w * h
        if (w < minW || h < minH || area < minArea || out.size >= 16) return false

        // Read rows top-down even for RTL; reverse the columns within each row.
        if (depth < 6) {
            for (axis in 0..1) {
                val rows = axis == 0
                val start = if (rows) t else l
                val end = if (rows) b else r
                val minimum = if (rows) minH else minW
                val minGutter = max(2, (end - start) / 110)
                var gapStart = start
                var gapEnd = start
                var run = start
                for (i in start until end) {
                    if (if (rows) blankRow(i) else blankColumn(i)) continue
                    if (run - start >= minimum && end - i >= minimum &&
                        i - run >= minGutter && i - run > gapEnd - gapStart) {
                        gapStart = run
                        gapEnd = i
                    }
                    run = i + 1
                }
                if (gapEnd <= gapStart) continue
                val count = out.size
                val valid = when {
                    rows -> partition(l, t, r, gapStart, depth + 1) && partition(l, gapEnd, r, b, depth + 1)
                    rtl -> partition(gapEnd, t, r, b, depth + 1) && partition(l, t, gapStart, b, depth + 1)
                    else -> partition(l, t, gapStart, b, depth + 1) && partition(gapEnd, t, r, b, depth + 1)
                }
                if (valid) return true
                while (out.size > count) out.removeAt(out.lastIndex)
            }
        }
        val solid = ink(l, t, r, b) * 100 >= area * 36
        if (!solid) {
            // A sparse line drawing needs real frame edges, not just scattered lettering.
            val edges = listOf(
                (t until t + 3).any { ink(l, it, r, it + 1) * 4 >= w * 3 },
                (b - 3 until b).any { ink(l, it, r, it + 1) * 4 >= w * 3 },
                (l until l + 3).any { ink(it, t, it + 1, b) * 4 >= h * 3 },
                (r - 3 until r).any { ink(it, t, it + 1, b) * 4 >= h * 3 },
            )
            if (edges.count { it } < 3) return false
        }
        out += Rect(l.toFloat() / width, t.toFloat() / height, r.toFloat() / width, b.toFloat() / height)
        return true
    }
    return if (partition(0, 0, width, height, 0) && out.size in 2..16) out else emptyList()
}
