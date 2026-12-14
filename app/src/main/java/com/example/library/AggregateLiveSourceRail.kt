package com.example.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.discover.discoverMark
import com.example.i18n.tr
import com.example.ui.components.SourceAvatar
import com.example.ui.components.pullOutSelectable
import com.example.ui.components.rememberProgressPhase
import com.example.ui.glasskit.setSquircle
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuCountUp
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.roundToInt

/** Scroll distances use logical start (also in RTL); draw coordinates are mirrored by discoverMark. */
internal fun sourceRevealOffset(start: Int, width: Int, current: Int, viewport: Int, max: Int): Int {
    if (viewport <= 0 || width <= 0 || max <= 0) return current.coerceIn(0, max.coerceAtLeast(0))
    return when {
        start < current || width >= viewport -> start
        start + width > current + viewport -> start + width - viewport
        else -> current
    }.coerceIn(0, max)
}

/**
 * Results are promoted by hit order while language variants are still arriving. The seals
 * keep their original positions so a hit cannot switch the destination under a fingertip.
 * Both directions of the link therefore use source IDs rather than transient list indices.
 */
@Composable
internal fun AggregateLiveSourceRail(
    groups: List<LibraryUiState.AggregateGroup>,
    activeGroupIdx: Int,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (groups.isEmpty()) return
    val byId = remember(groups) { groups.associateBy { it.sourceId } }
    val ids = remember(byId.keys) { byId.keys.toList() }
    val selected = groups.getOrNull(activeGroupIdx)?.let { ids.indexOf(it.sourceId) } ?: -1
    val access = rememberWenkuAccessibility()
    val reduced = access.reduceMotion || access.highContrast
    val phase = animateFloatAsState(
        selected.coerceAtLeast(0).toFloat(), if (reduced) snap() else WenkuMotion.spring(), label = "sourceRail",
    )
    // All in-flight sources share this drawing clock, regardless of source count.
    val scan = rememberProgressPhase(
        access.decorativeMotion && LocalWenkuPaneVisible.current && groups.any { it.loading }, 1160,
    )
    val scroll = rememberScrollState()
    val widths = remember(ids) { List(ids.size) { mutableIntStateOf(0) } }
    val gap = 6.dp
    val gapPx = with(LocalDensity.current) { gap.roundToPx() }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(selected, widths, gapPx, scroll.maxValue, scroll.viewportSize, reduced) {
        if (selected !in ids.indices || widths.any { it.intValue <= 0 }) return@LaunchedEffect
        val left = (0 until selected).sumOf { widths[it].intValue + gapPx }
        val next = sourceRevealOffset(
            left, widths[selected].intValue, scroll.value, scroll.viewportSize, scroll.maxValue,
        )
        if (next != scroll.value) {
            if (reduced) scroll.scrollTo(next) else scroll.animateScrollTo(next, WenkuMotion.spring())
        }
    }
    Row(
        modifier.testTag("aggregate_live_rail").selectableGroup().horizontalScroll(scroll)
            .drawWithCache {
                val edge = Path()
                val line = Stroke(if (access.highContrast) 2.dp.toPx() else 1.dp.toPx())
                val pad = 1.dp.toPx()
                val inset = 3.dp.toPx()
                onDrawBehind {
                    if (selected !in ids.indices || widths.any { it.intValue <= 0 }) return@onDrawBehind
                    val mark = discoverMark(
                        ids.size, phase.value, gapPx.toFloat(), size.width, layoutDirection == LayoutDirection.Rtl,
                    ) { widths[it].intValue.toFloat() }
                    val rect = Size(mark.width - 2f * pad, size.height - 2f * inset)
                    edge.setSquircle(rect, rect.minDimension / 2f)
                    translate(mark.center - rect.width * .5f, inset) {
                        drawPath(edge, colors.primaryContainer, alpha = if (access.highContrast) 1f else .78f)
                        drawPath(edge, colors.primary, alpha = if (access.highContrast) 1f else .65f, style = line)
                    }
                }
            },
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ids.forEachIndexed { slot, id ->
            key(id) {
                AggregateSourceChip(
                    byId.getValue(id), scan, selected == slot,
                    Modifier.onSizeChanged { widths[slot].intValue = it.width },
                    onSelect = { onJump(id) },
                )
            }
        }
    }
}

@Composable
private fun AggregateSourceChip(
    group: LibraryUiState.AggregateGroup, scan: State<Float>, selected: Boolean,
    modifier: Modifier, onSelect: () -> Unit,
) {
    val access = rememberWenkuAccessibility()
    val colors = MaterialTheme.colorScheme
    val count = group.books.size
    val hit = count > 0
    val empty = !hit && !group.loading
    val hue = if (selected) colors.onPrimaryContainer else colors.onSurface
    val ink = animateColorAsState(
        if (empty && !access.highContrast) colors.onSurfaceVariant else hue,
        if (access.reduceMotion) snap() else tween(180, easing = WenkuMotion.ease), label = "sourceInk",
    )
    val intensity = animateFloatAsState(
        if (empty && !access.highContrast) .65f else 1f,
        if (access.reduceMotion) snap() else WenkuMotion.enterSpec(), label = "sourceWash",
    )
    val arrival = animateFloatAsState(
        if (hit) 1f else 0f,
        if (access.reduceMotion) snap() else WenkuMotion.enterSpec(), label = "sourceHit",
    )
    val status = when {
        group.loading && hit -> "$count · ${tr("加载中")}"
        group.loading -> tr("加载中")
        hit -> count.toString()
        group.error.isNullOrBlank() -> tr("无结果")
        else -> aggregateErrorLabel(group.error)
    }
    Row(
        modifier.heightIn(min = 48.dp).testTag("aggregate_source_" + group.sourceId)
            .clip(PaperCrystal.Pill)
            .semantics { stateDescription = status }
            .pullOutSelectable(selected, interactionSource = null, indication = null,
                role = Role.Tab, onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).drawWithCache {
                val pen = Stroke(1.55.dp.toPx(), cap = StrokeCap.Round)
                val bounds = Size(size.width - pen.width, size.height - pen.width)
                val origin = Offset(pen.width / 2f, pen.width / 2f)
                onDrawBehind {
                    val f = arrival.value.coerceIn(0f, 1f)
                    if (group.loading || f > 0f) {
                        drawCircle(colors.primary, bounds.minDimension / 2f, alpha = .18f, style = pen)
                        val start = if (group.loading) scan.value * 360f else 0f
                        drawArc(colors.primary, start - 90f, 88f + 272f * f, false,
                            topLeft = origin, size = bounds, style = pen)
                        // A first hit may precede completion of the other language queries.
                        if (group.loading && hit) drawArc(colors.onPrimaryContainer, start - 90f, 54f,
                            false, topLeft = origin, size = bounds, style = pen)
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            SourceAvatar(group.sourceId, group.sourceName, size = 22.dp,
                modifier = Modifier.graphicsLayer { alpha = intensity.value }.quietSeal(empty && !access.highContrast))
        }
        Text(group.sourceName, Modifier.widthIn(max = 98.dp), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold, color = ink.value, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val digits = WenkuCountUp(
            count.toFloat(), continueFromCurrent = true,
            format = { it.roundToInt().coerceIn(0, count).toString() },
        )
        val type = MaterialTheme.typography.labelMedium.copy(
            fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold,
        )
        // Reserve the final width before counting; updates do not tug the active frame mid-roll.
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text("8".repeat(maxOf(2, count.toString().length)), style = type, maxLines = 1,
                color = androidx.compose.ui.graphics.Color.Transparent)
            Text(if (hit) digits else if (empty) "0" else "··", style = type, maxLines = 1,
                color = if (hit && !selected) colors.primary else ink.value,
                modifier = Modifier.graphicsLayer {
                    translationY = if (hit) size.height * .38f * (1f - arrival.value) else 0f
                })
        }
    }
}

/** Desaturate the cloth itself, not the source text. The filter is cached on the 22dp seal. */
private fun Modifier.quietSeal(quiet: Boolean): Modifier = if (!quiet) this else drawWithCache {
    val paint = Paint().apply {
        colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.08f) })
    }
    val bounds = Rect(Offset.Zero, size)
    onDrawWithContent {
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, paint)
        try { drawContent() } finally { canvas.restore() }
    }
}
