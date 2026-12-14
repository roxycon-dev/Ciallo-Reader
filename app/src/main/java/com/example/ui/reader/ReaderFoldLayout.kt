package com.example.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.FoldPosture
import kotlin.math.ceil
import kotlin.math.floor

/** Dimensions in the physical safe area, independent of locale and of the current turn animation. */
@Immutable
internal data class ReaderSpread(
    val leftEnd: Int, val rightStart: Int, val leafWidth: Int, val paired: Boolean = true,
)

@Immutable
internal data class ReaderDesk(val topHeight: Int, val bottomHeight: Int)

@Immutable
internal data class ReaderFoldLayout(val spread: ReaderSpread? = null, val desk: ReaderDesk? = null) {
    companion object { val Single = ReaderFoldLayout() }
}

/** The persisted coordinate is still a character. Only the visible window and the turn stride change. */
@Immutable
internal data class ReaderLeafWindow(val first: Int, val last: Int, val stride: Int) {
    val next: Int get() = first + stride
    val previous: Int get() = first - stride
    fun count(leaves: Int) = (leaves + stride - 1) / stride
    fun firstOf(index: Int) = index.coerceAtLeast(0) / stride * stride
}

internal fun readerLeaves(anchor: Int, count: Int, paired: Boolean): ReaderLeafWindow {
    val stride = if (paired) 2 else 1
    val end = (count - 1).coerceAtLeast(0)
    val first = anchor.coerceIn(0, end) / stride * stride
    return ReaderLeafWindow(first, (first + stride - 1).coerceAtMost(end), stride)
}

internal fun readerFoldLayout(
    posture: FoldPosture,
    viewport: Rect,
    horizontalPages: Boolean,
    safeLeft: Int,
    safeRight: Int,
    gap: Int,
    minLeaf: Int,
    minReading: Int,
    minControls: Int,
    planarSpread: Boolean = false,
    maxLeaf: Int = Int.MAX_VALUE,
    honorSinglePane: Boolean = false,
): ReaderFoldLayout {
    val horizontal = posture.tabletopGutter(viewport)
    if (horizontal != null) {
        val top = floor(horizontal.top).toInt() - gap
        val bottom = floor(viewport.height - horizontal.bottom).toInt() - gap
        if (top >= minReading && bottom >= minControls) return ReaderFoldLayout(desk = ReaderDesk(top, bottom))
    }
    if (!horizontalPages && !honorSinglePane) return ReaderFoldLayout.Single
    val available = viewport.width.toInt() - safeLeft - safeRight
    val gutter = posture.bookGutter(viewport)
    if (gutter == null) {
        // Only an ordinary rectangular window can invent a spine. A stale or
        // unrepresentable physical hinge is never replaced with a fake center.
        if (!horizontalPages || !planarSpread || posture.hinge != null) return ReaderFoldLayout.Single
        val spine = available / 2
        val leftEnd = spine - gap
        val rightStart = spine + gap
        val width = minOf(leftEnd, available - rightStart, maxLeaf)
        if (width < minLeaf) return ReaderFoldLayout.Single
        return ReaderFoldLayout(spread = ReaderSpread(leftEnd, rightStart, width))
    }
    val leftEnd = floor(gutter.left).toInt() - safeLeft - gap
    val rightStart = ceil(gutter.right).toInt() - safeLeft + gap
    if (!horizontalPages) {
        // Letterbox the leaf into the larger physical pane; no text runs across the hinge.
        val rightWidth = available - rightStart
        val paneStart = if (rightWidth > leftEnd) rightStart else 0
        val paneWidth = maxOf(leftEnd, rightWidth)
        val width = minOf(paneWidth, maxLeaf)
        if (width < minLeaf) return ReaderFoldLayout.Single
        val end = paneStart + (paneWidth + width) / 2
        return ReaderFoldLayout(spread = ReaderSpread(end, rightStart, width, paired = false))
    }
    // Typeset both leaves with exactly the same measure, even with an offset hinge or side cutout.
    val width = minOf(leftEnd, available - rightStart)
    if (width < minLeaf) return ReaderFoldLayout.Single
    return ReaderFoldLayout(spread = ReaderSpread(leftEnd, rightStart, width))
}

@Composable
internal fun rememberReaderFoldLayout(
    posture: FoldPosture, width: Int, height: Int, horizontalPages: Boolean, margin: Int,
    columns: ReaderColumns = ReaderColumns.Auto,
): ReaderFoldLayout {

    val view = LocalView.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    // Keyboard height is transient. It may hide the console, never the physical fold.
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val left = safe.getLeft(density, direction)
    val right = safe.getRight(density, direction)
    val top = safe.getTop(density)
    val bottom = safe.getBottom(density)
    val planar = with(density) {
        readerWantsPlanarSpread(columns, width.toDp().value, height.toDp().value)
    }
    return remember(view, posture, width, height, horizontalPages, density, left, right, top, bottom, margin, columns, planar) {
        // The route fills the host. Unlike boundsInWindow during a page animation, the owner's
        // location is stable while a predictive-back card is translated or tilted.
        val origin = IntArray(2).also(view::getLocationInWindow)
        val x = origin[0] + (view.width - width).coerceAtLeast(0) / 2f
        val y = origin[1].toFloat()
        with(density) {
            readerFoldLayout(
                posture, Rect(x, y, x + width, y + height), horizontalPages && columns != ReaderColumns.Single, left, right,
                gap = 5.dp.roundToPx(), minLeaf = maxOf(180, 100 + 2 * margin).dp.roundToPx(),
                minReading = top + 148.dp.roundToPx(), minControls = bottom + 110.dp.roundToPx(),
                planarSpread = planar, maxLeaf = 600.dp.roundToPx(), honorSinglePane = true
            )
        }
    }
}

@Composable
internal fun tabletopKeyboardVisible(ime: WindowInsets = WindowInsets.ime): Boolean {
    val density = LocalDensity.current
    val nav = WindowInsets.navigationBars
    return remember(ime, nav, density) {
        derivedStateOf { ime.getBottom(density) > nav.getBottom(density) }
    }.value
}

/** The top pane consumes no screen-bottom navigation bar. The lower console owns that inset. */
@Composable
internal fun BoxScope.ReaderTopPane(
    desk: ReaderDesk?, content: @Composable BoxScope.() -> Unit,
) {
    if (desk == null) {
        Box(Modifier.align(Alignment.TopCenter).fillMaxSize(), content = content)
        return
    }
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .height(with(LocalDensity.current) { desk.topHeight.toDp() })
            .consumeWindowInsets(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom))
            .clipToBounds(),
        content = content
    )
}

/**
 * An odd final page leaves real blank paper on the right. Positions use place(), not
 * placeRelative(): neither an RTL system locale nor a one-sided cutout may move the crease.
 */
@Composable
internal fun ReaderLeaves(spread: ReaderSpread?, ink: Color, content: @Composable (Int) -> Unit) {
    if (spread == null) {
        content(0)
        return
    }
    Layout(
        content = {
            Box(Modifier.fillMaxSize().clipToBounds()) { content(0) }
            if (spread.paired) Box(Modifier.fillMaxSize().clipToBounds()) { content(1) }
        },
        modifier = Modifier.fillMaxSize().clipToBounds().drawWithCache {
            val left = spread.leftEnd.toFloat()
            val right = spread.rightStart.toFloat()
            val span = minOf(16.dp.toPx(), spread.leafWidth * .1f)
            val tint = ink.copy(alpha = .11f)
            val clear = ink.copy(alpha = 0f)
            val insideLeft = Brush.horizontalGradient(listOf(clear, tint), left - span, left)
            val insideRight = Brush.horizontalGradient(listOf(tint, clear), right, right + span)
            onDrawWithContent {
                drawContent()
                if (spread.paired) {
                    drawRect(insideLeft, Offset(left - span, 0f), Size(span, size.height))
                    drawRect(insideRight, Offset(right, 0f), Size(span, size.height))
                }
            }
        }
    ) { measurables, constraints ->
        val width = spread.leafWidth.coerceAtMost(constraints.maxWidth)
        val leaf = Constraints.fixed(width, constraints.maxHeight)
        val left = measurables[0].measure(leaf)
        val right = measurables.getOrNull(1)?.measure(leaf)
        layout(constraints.maxWidth, constraints.maxHeight) {
            left.place(spread.leftEnd - width, 0)
            right?.place(spread.rightStart, 0)
        }
    }
}
