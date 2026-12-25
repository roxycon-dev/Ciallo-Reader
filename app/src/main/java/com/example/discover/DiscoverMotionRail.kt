package com.example.discover

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.glasskit.setSquircle
import com.example.ui.theme.glassTitleColor
import com.example.ui.wenku.PaperCrystal
import kotlinx.coroutines.flow.first
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuPlaneDrag
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.min

internal enum class DiscoverRail { Partition, Dimension, Sort, Status, Facet }

/** Suspend at rest. Sample the live drag (including spring release) once per frame, never in measure. */
@Composable
private fun rememberRailTravel(phase: State<Float>, enabled: Boolean): State<RailTravel> {
    val travel = remember(phase, enabled) { mutableStateOf(RailTravel()) }
    LaunchedEffect(phase, enabled) {
        if (!enabled) return@LaunchedEffect
        var previous = phase.value
        while (true) {
            snapshotFlow { phase.value }.first { it.isFinite() && it != previous }
            var time = 0L
            do {
                val now = withFrameNanos { it }
                val slot = phase.value.takeIf(Float::isFinite) ?: previous
                val dt = if (time == 0L) 1f / 60f else (now - time) * 1e-9f
                travel.value = travel.value.step(slot - previous, dt)
                previous = slot
                time = now
            } while (travel.value.moving)
        }
    }
    return travel
}

/**
 * The partition indicator is shared by both retained panes. Dimension swipes have a
 * single catalogue and own their spring; never configure a speculative source query.
 */
@Composable
internal fun <T : Any> rememberDiscoverRailPhase(
    drag: WenkuPlaneDrag<T>,
    selected: Int,
    ownsRelease: Boolean,
): State<Float> {
    val reduced = rememberWenkuAccessibility().reduceMotion
    val clock = remember(drag) { Animatable(selected.toFloat()) }
    val track = drag.track
    LaunchedEffect(selected, reduced, drag, track) {
        val safeSelected = selected.coerceIn(0, (drag.items.lastIndex).coerceAtLeast(0))
        if (reduced || track != null) {
            clock.snapTo(safeSelected.toFloat())
            if (ownsRelease && track != null) {
                if (reduced || safeSelected !in drag.items.indices) drag.clear()
                else drag.settle(track, drag.items[safeSelected])
            }
        } else clock.animateTo(safeSelected.toFloat(), WenkuMotion.spring())
    }
    return remember(drag, clock) { derivedStateOf { drag.track?.slot ?: clock.value } }
}

internal data class DiscoverMark(val center: Float, val width: Float)

/** Widths are actual layout pixels (localized names, large text and live source counts). */
internal inline fun discoverMark(
    count: Int, position: Float, gap: Float, total: Float, rtl: Boolean,
    widthAt: (Int) -> Float,
): DiscoverMark {
    if (count <= 0 || !position.isFinite()) return DiscoverMark(0f, 0f)
    val slot = position.coerceIn(0f, count - 1f)
    val lo = slot.toInt()
    var start = 0f
    for (i in 0 until lo) start += widthAt(i) + gap
    val a = widthAt(lo)
    val b = widthAt(min(lo + 1, count - 1))
    val progress = slot - lo
    val center = start + a / 2f + progress * ((a + b) / 2f + gap)
    return DiscoverMark(if (rtl) total - center else center, a + (b - a) * progress)
}

/** A single moving mark, drawn in content coordinates underneath real, scrollable tabs. */
@Composable
internal fun DiscoverMotionRail(
    rail: DiscoverRail,
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    externalPhase: State<Float>? = null,
    onSelect: (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val latestOnSelect = androidx.compose.runtime.rememberUpdatedState(onSelect)
    val colors = MaterialTheme.colorScheme
    val access = rememberWenkuAccessibility()
    val reduced = access.reduceMotion || access.highContrast
    val title = rail == DiscoverRail.Partition
    val underline = rail == DiscoverRail.Dimension
    val sort = rail == DiscoverRail.Sort
    val scrollable = title || underline || rail == DiscoverRail.Facet
    val inactive = if (title) glassTitleColor() else colors.onSurfaceVariant
    val active = if (title) colors.onPrimaryContainer else discoverAccentText()
    val tint = when (rail) {
        DiscoverRail.Partition -> colors.primaryContainer
        DiscoverRail.Dimension -> colors.primary
        DiscoverRail.Sort, DiscoverRail.Facet -> colors.primary.copy(alpha = .16f)
        DiscoverRail.Status -> colors.surface
    }
    val phase = externalPhase ?: animateFloatAsState(
        selected.toFloat(), if (reduced) snap() else WenkuMotion.spring(), label = "discoverRail"
    )
    val travel = rememberRailTravel(phase,
        !reduced && access.decorativeMotion && LocalRenderQuality.current.decorativeEffects)
    val scroll = rememberScrollState()
    val gap = if (underline || sort) 6.dp else 0.dp
    val widths = remember(labels) { List(labels.size) { mutableIntStateOf(0) } }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val text = when (rail) {
        DiscoverRail.Partition -> MaterialTheme.typography.labelLarge
        DiscoverRail.Dimension -> MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp)
        DiscoverRail.Sort, DiscoverRail.Facet -> MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp)
        DiscoverRail.Status -> MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
    }
    if (scrollable) {
        // The swipe may select a label outside the compact viewport. Reveal only what is
        // needed; ordinary horizontal scrolling of the strip is not a navigation event.
        LaunchedEffect(selected, widths, scroll.viewportSize, scroll.maxValue, density, reduced) {
            if (selected !in labels.indices || scroll.viewportSize <= 0 || scroll.maxValue <= 0) return@LaunchedEffect
            val gapPx = with(density) { gap.roundToPx() }
            val left = (0 until selected).sumOf { widths[it].intValue + gapPx }
            val right = left + widths[selected].intValue
            val next = when {
                left < scroll.value -> left
                right > scroll.value + scroll.viewportSize -> right - scroll.viewportSize
                else -> return@LaunchedEffect
            }
            if (reduced) scroll.scrollTo(next) else scroll.animateScrollTo(next)
        }
    }
    Row(
        modifier.selectableGroup()
            .then(if (scrollable) Modifier.horizontalScroll(scroll, enabled = scroll.maxValue > 0) else Modifier)
            .drawWithCache {
                val path = Path()
                val stroke = Stroke(.8.dp.toPx())
                val rim = PaperCrystal.rim(Size(64.dp.toPx(), 32.dp.toPx()), .86f)
                val glint = Brush.horizontalGradient(
                    listOf(Color.Transparent, PaperCrystal.WarmWhite, Color.Transparent),
                    -10.dp.toPx(), 10.dp.toPx(),
                )
                val gapPx = gap.roundToPx().toFloat()
                val baseHeight = if (underline) 3.dp.toPx() else
                    maxOf(32.dp.toPx(), text.fontSize.toPx() * 1.35f + 8.dp.toPx()).coerceAtMost(size.height)
                val rtl = layoutDirection == LayoutDirection.Rtl
                onDrawBehind {
                    if (selected !in labels.indices || widths.any { it.intValue <= 0 }) return@onDrawBehind
                    val slot = if (reduced) selected.toFloat() else phase.value
                    if (!slot.isFinite()) return@onDrawBehind
                    val mark = discoverMark(labels.size, slot, gapPx, size.width, rtl) {
                        widths[it].intValue.toFloat()
                    }
                    val width = if (underline) min(24.dp.toPx(), mark.width) else mark.width - 2.dp.toPx()
                    if (width <= 0f || baseHeight <= 0f) return@onDrawBehind
                    val velocity = travel.value
                    val lens = elasticDiscoverMark(mark.center, width, baseHeight, size.width,
                        velocity, rtl, underline, slot)
                    val h = lens.height
                    val y = if (underline) size.height - h else (size.height - h) / 2f
                    // Same cubic superellipse and warm grazing light as PaperCrystal.Pill.crystalRim,
                    // but the Path is reused as both edges change; no second layout or modifier chain.
                    translate(lens.left, y) {
                        path.setSquircle(Size(lens.width, h), h / 2f)
                        drawPath(path, tint)
                        if (underline) {
                            val glow = ((lens.width / width - 1f) * .64f).coerceIn(0f, .85f)
                            if (glow > 0f) {
                                val c = lens.width * (.5f + velocity.lead * (if (rtl) -.28f else .28f))
                                translate(c, 0f) {
                                    drawRect(glint, Offset(-9.dp.toPx(), 0f), Size(18.dp.toPx(), h), alpha = glow)
                                }
                            }
                        } else if (!access.highContrast) {
                            drawPath(path, rim, style = stroke)
                        }
                    }
                }
            },
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val checked = index == selected
            val ink by animateColorAsState(if (checked) active else inactive, tween(if (reduced) 0 else 160),
                label = "discoverRailInk")
            Box(
                Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
                    .onSizeChanged { widths[index].intValue = it.width }
                    .discoverPressSelect(checked) { latestOnSelect.value(index) },
                contentAlignment = Alignment.Center,
            ) {
                val content = when (rail) {
                    DiscoverRail.Partition -> Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    DiscoverRail.Dimension -> Modifier
                    DiscoverRail.Sort -> Modifier.border(.5.dp, colors.outline.copy(alpha = .34f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                    DiscoverRail.Facet, DiscoverRail.Status -> Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                }
                Text(label, content, style = text, color = ink, fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false)
            }
        }
    }
}
