package com.example.ui.comic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.example.ui.wenku.LocalFoldPosture
import kotlin.math.abs
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

internal data class ComicBookViewport(val observer: Modifier = Modifier, val gutter: Rect? = null)
private val FlatViewport = ComicBookViewport()

/** Ignore clipped pager cells in transit: their sliding edge is not a moving hinge. */
@Composable
internal fun rememberComicBookViewport(double: Boolean): ComicBookViewport {
    val posture = LocalFoldPosture.current
    if (!double || !posture.isBook || posture.hinge == null) return FlatViewport
    var gutter by remember(posture) { mutableStateOf<Rect?>(null) }
    val observer = remember(posture) {
        Modifier.onGloballyPositioned { coordinates ->
            val view = coordinates.boundsInWindow()
            if (abs(view.width - coordinates.size.width) < 1f && abs(view.height - coordinates.size.height) < 1f) {
                gutter = posture.bookGutter(view)
            }
        }
    }
    return ComicBookViewport(observer, gutter)
}

/** Physical left & right pages, regardless of UI locale or which page is read first. */
internal data class ComicBookRects(val left: Rect, val right: Rect) {
    val bounds: Rect get() = Rect(left.left, left.top, right.right, right.bottom)
    fun inReadingOrder(rtl: Boolean): List<Rect> =
        if (rtl) listOf(right, left) else listOf(left, right)
}

/**
 * Fit the two paper aspect ratios as a single equal-height spread. Do not shrink each
 * page independently into a half viewport: a narrower scan would end up on a step.
 * A physical hinge overrides horizontal shifting so no writing sits under the hinge.
 */
internal fun comicBookRects(
    left: Size?, right: Size?, viewport: Size, config: ComicReaderConfig, density: Float,
    gutter: Rect? = null,
): ComicBookRects? {
    fun Size?.usable() = this?.takeIf { it.width.isFinite() && it.height.isFinite() &&
        it.width > 0f && it.height > 0f }
    val l = left.usable() ?: right.usable() ?: return null
    val r = right.usable() ?: l
    if (viewport.usable() == null || !density.isFinite() || density <= 0f) return null
    val w = viewport.width
    val h = viewport.height
    val crease = gutter?.takeIf { it.isFinite && it.width >= 0f && it.left > 0f &&
        it.right < w && it.top <= 1f && it.bottom >= h - 1f }
    val requestedGap = config.doubleGapDp.coerceIn(0f, 40f) * density
    val gap = if (crease == null) min(requestedGap, (w - 2f).coerceAtLeast(0f))
        else max(crease.width, min(requestedGap, min(crease.center.x, w - crease.center.x) * 1.95f))
    val width = (w - gap).coerceAtLeast(1f)
    val leftAspect = l.width / l.height
    val rightAspect = r.width / r.height
    val naturalHeight = max(l.height, r.height)
    val fullAspect = leftAspect + rightAspect
    val size = fittedSize(Size(naturalHeight * fullAspect, naturalHeight), Size(width, h), config.fit,
        config.customFitScale, config.customFitBase)
    val stretch = config.fit == ComicFit.STRETCH ||
        (config.fit == ComicFit.CUSTOM && config.customFitBase == ComicFit.STRETCH)
    val leftEdge: Float
    val rightEdge: Float
    val commonHeight: Float
    val leftWidth: Float
    val rightWidth: Float
    if (crease == null) {
        commonHeight = size.height
        leftWidth = if (stretch) size.width * .5f else size.width * (leftAspect / fullAspect)
        rightWidth = size.width - leftWidth
        leftEdge = (w - size.width - gap) / 2f + leftWidth + config.doubleShiftXDp * density
        rightEdge = leftEdge + gap
    } else {
        leftEdge = crease.center.x - gap * .5f
        rightEdge = crease.center.x + gap * .5f
        commonHeight = if (stretch) size.height else
            minOf(size.height, leftEdge / leftAspect, (w - rightEdge) / rightAspect)
        leftWidth = if (stretch) leftEdge else commonHeight * leftAspect
        rightWidth = if (stretch) w - rightEdge else commonHeight * rightAspect
    }
    if (commonHeight <= 0f || !commonHeight.isFinite() || leftWidth <= 0f || rightWidth <= 0f) return null
    val top = when (config.doubleAlign) {
        ComicDoubleAlign.TOP -> 0f
        ComicDoubleAlign.CENTER -> (h - commonHeight) * .5f
        ComicDoubleAlign.BOTTOM -> h - commonHeight
    } + config.doubleShiftYDp * density
    return ComicBookRects(
        Rect(leftEdge - leftWidth, top, leftEdge, top + commonHeight),
        Rect(rightEdge, top, rightEdge + rightWidth, top + commonHeight),
    )
}

/** Place by physical edges, rounding the shared seam only once. The parent clips overflow. */
internal fun Modifier.comicPageFrame(rect: Rect): Modifier = layout { measurable, constraints ->
    val x = rect.left.roundToInt()
    val y = rect.top.roundToInt()
    val width = (rect.right.roundToInt() - x).coerceAtLeast(1)
    val height = (rect.bottom.roundToInt() - y).coerceAtLeast(1)
    val child = measurable.measure(Constraints.fitPrioritizingWidth(width, width, height, height))
    layout(constraints.maxWidth, constraints.maxHeight) { child.place(x, y) }
}

/** A shared 16 dp crease; nothing is painted in empty space or on top of a hardware hinge. */
internal fun Modifier.comicBookSpine(rects: ComicBookRects?, enabled: Boolean): Modifier {
    if (!enabled || rects == null || rects.right.left - rects.left.right > .01f) return this
    return drawWithCache {
        val half = minOf(8.dp.toPx(), rects.left.width, rects.right.width)
        val seam = rects.left.right
        val from = Offset(seam - half, rects.left.top)
        val strip = Size(half * 2, rects.left.height)
        val shade = Brush.horizontalGradient(
            0f to Color.Transparent,
            .24f to Color(0x13FFF3D9),
            .44f to Color(0x47241509),
            .50f to Color(0x75211508),
            .58f to Color(0x44241509),
            .81f to Color(0x0FFFF3D9),
            1f to Color.Transparent,
            startX = seam - half, endX = seam + half,
        )
        onDrawWithContent {
            drawContent()
            drawRect(shade, from, strip)
        }
    }
}
