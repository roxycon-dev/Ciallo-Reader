package com.example.ui.comic

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.reader.TouchAction
import com.example.ui.reader.TouchZone

/** Resolve once above the gesture, layout and renderer pipeline; never persist this projection. */
internal fun ComicReaderConfig.forViewport(wideSpread: Boolean, tablet: Boolean): ComicReaderConfig {
    val actualMode = if (mode == ComicMode.SMART) {
        if (wideSpread && direction != ComicDirection.TTB) ComicMode.DOUBLE else ComicMode.SINGLE
    } else mode
    val grip = tablet && tabletGrip
    val custom = zonesForCurrentMode()
    return copy(
        mode = actualMode,
        fit = if (automaticFit && (wideSpread || actualMode == ComicMode.DOUBLE)) ComicFit.FIT_PAGE else fit,
        gesturePinchClose = gesturePinchClose && !grip,
        gestureEdgeSwipe = gestureEdgeSwipe && !grip,
        touchZones = custom ?: if (grip) comicTabletTouchZones(direction == ComicDirection.RTL) else null,
        touchZoneProfiles = emptyMap(),
    )
}

internal fun comicTabletTouchZones(rtl: Boolean): List<TouchZone> = listOf(
    TouchZone(id = "tablet-left-corner", left = 0f, top = .78f, right = .22f, bottom = 1f, tap = TouchAction.CONTROLS),
    TouchZone(id = "tablet-right-corner", left = .78f, top = .78f, right = 1f, bottom = 1f, tap = TouchAction.CONTROLS),
    TouchZone(id = "tablet-left", left = 0f, top = 0f, right = .22f, bottom = .78f,
        tap = if (rtl) TouchAction.NEXT else TouchAction.PREVIOUS),
    TouchZone(id = "tablet-right", left = .78f, top = 0f, right = 1f, bottom = .78f,
        tap = if (rtl) TouchAction.PREVIOUS else TouchAction.NEXT),
    TouchZone(id = "tablet-centre", left = .22f, top = 0f, right = .78f, bottom = 1f, tap = TouchAction.CONTROLS),
)

internal fun comicStripWidth(width: Dp, height: Dp, landscape: Boolean, percentage: Int): Dp {
    val desired = if (landscape) minOf(720.dp, height * .92f) * (percentage.coerceIn(60, 140) / 100f) else 820.dp
    return minOf(width, desired.coerceAtLeast(1.dp))
}


internal fun ComicReaderConfig.selectMode(mode: ComicMode): ComicReaderConfig =
    if ((mode == ComicMode.SMART || mode == ComicMode.DOUBLE) &&
        this.mode != ComicMode.SMART && this.mode != ComicMode.DOUBLE) {
        copy(mode = mode, automaticFit = true, doubleGapDp = 0f, doubleFirstAlone = true)
    } else copy(mode = mode)


/** Clamp an inspector to its physical pane on book folds: a Rail in RTL still respects the crease. */
internal fun comicPanelRailWidth(width: Dp, maximum: Dp, pane: Dp?): Dp =
    minOf(maximum, width * .58f, pane ?: width).coerceAtLeast(1.dp)


/** The art can choose one physical pane while every pixel remains a valid scroll/tap target. */
internal fun comicStripPadding(width: Dp, art: Dp, hinge: Pair<Dp, Dp>?, rtl: Boolean): Pair<Dp, Dp> {
    val (left, right) = hinge ?: (0.dp to 0.dp)
    val valid = left > 0.dp && right >= left && right < width
    val shownRight = valid && ((width - right) > left || ((width - right) == left && rtl))
    val start = if (shownRight) right else 0.dp
    val end = if (valid && !shownRight) left else width
    val gutter = ((end - start - art) / 2).coerceAtLeast(0.dp)
    return (start + gutter) to (width - end + gutter)
}
