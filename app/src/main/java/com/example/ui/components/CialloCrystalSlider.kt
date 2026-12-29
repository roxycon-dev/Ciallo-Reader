package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.example.i18n.tr
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import kotlin.math.roundToInt

/**
 * Controlled, API-24-safe slider shared by all quality settings. [reverse] is physical
 * (e.g. right-to-left manga), never inferred from a localized label. Supplying [rangeEnd]
 * selects two independent, non-crossing handles. [steps] excludes both endpoints.
 * Supply [onValueChangeCancelled] for a preview that must roll back on interruption;
 * preferences keep finishing a published value by default.
 */
@Composable
fun CialloCrystalSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    reverse: Boolean = false,
    rangeEnd: Float? = null,
    minGap: Float = 0f,
    onRangeChange: ((Float, Float) -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    onDraggingChange: ((Boolean) -> Unit)? = null,
    variant: CrystalSliderVariant = CrystalSliderVariant.Standard,
    anchorValue: Float? = null,
    startLabel: String? = null,
    endLabel: String? = null,
    contentDescription: String? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    onValueChangeCancelled: (() -> Unit)? = null,
    showThumbCallout: Boolean = true,
    formatLabel: (Float) -> String = { it.roundToInt().toString() },
    thumbCalloutMaxWidth: Dp = Dp.Unspecified,
) {
    val ranged = rangeEnd != null
    val style = if (ranged) CrystalSliderVariant.Range else variant
    val scale = remember(valueRange.start, valueRange.endInclusive, steps, ranged, minGap, anchorValue) {
        CrystalScale(valueRange, steps, ranged, minGap, anchorValue)
    }
    val first = scale.snap(value).coerceAtMost(scale.upperStart(scale.high))
    val last = if (rangeEnd == null) scale.high else scale.snap(rangeEnd).coerceAtLeast(scale.lowerEnd(first))
    val interactive = enabled && scale.usable && (!ranged || onRangeChange != null)
    val density = LocalDensity.current.density
    val state = remember(scale, reverse, interactive, style, density) {
        CialloSliderState(scale, reverse, interactive, first, last)
    }
    val quality = LocalRenderQuality.current
    val reduce = LocalReduceMotion.current
    val tier = sliderTier(quality, reduce)
    val haptics = rememberAppHaptics()
    SideEffect {
        state.onChange = onValueChange
        state.onRangeChange = onRangeChange
        state.onDragging = onDraggingChange
        state.onFinished = onValueChangeFinished
        state.onCancelled = onValueChangeCancelled
        state.onTick = { haptics.perform(HapticKind.SELECTION) }
        state.bind(first, last, reduce, tier)
    }
    LaunchedEffect(state) { state.runFrames() }

    // Dark reader sheets can be presented over a light application theme.
    val foreground = LocalContentColor.current
    val dark = if (foreground == Color.Unspecified) MaterialTheme.colorScheme.surface.luminance() < .45f
        else foreground.luminance() > .5f
    val ink = if (tint == Color.Unspecified) MaterialTheme.colorScheme.primary else tint
    val contact = state.dragging
    val row = modifier.fillMaxWidth().height(48.dp)
    val accessible = if (ranged) row else row.crystalActions(
        state, 0, first, last, contentDescription, formatLabel(first)
    )
    Row(accessible, verticalAlignment = Alignment.CenterVertically) {
        val swapLabels = reverse != (androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl)
        EndpointLabel(if (swapLabels) endLabel else startLabel, alignEnd = false)
        // Changing quality replaces only the artwork, never the active pointer owner.
        val input = remember(state) { Modifier.crystalInput(state) }
        val artwork = remember(state, style, ink, dark, tier) {
            when (tier) {
                RenderQuality.HIGH, RenderQuality.MAX -> Modifier.graphicsLayer { clip = false }
                    .liquidBendingSlider(state, ink, dark, rim = tier == RenderQuality.MAX)
                RenderQuality.MID, RenderQuality.LOW, RenderQuality.MINIMAL ->
                    Modifier.crystalDrawing(state, style, ink, dark, tier)
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().then(input).then(artwork)) {
            if (ranged) {
                RangeTargets(state, first, last, contentDescription, formatLabel, Modifier.matchParentSize())
            }
            if (showThumbCallout && contact >= 0 && interactive) ThumbCallout(state, contact, formatLabel, thumbCalloutMaxWidth)
        }
        EndpointLabel(if (swapLabels) startLabel else endLabel, alignEnd = true)
    }
}

@Composable
private fun EndpointLabel(label: String?, alignEnd: Boolean) {
    if (label.isNullOrEmpty()) return
    Text(
        text = label,
        modifier = Modifier.widthIn(min = 40.dp, max = 66.dp),
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "'tnum','lnum'"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = if (alignEnd) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun Modifier.crystalActions(
    state: CialloSliderState, thumb: Int, value: Float, other: Float,
    description: String?, formatted: String,
): Modifier {
    val bounds = state.scale.allowed(thumb, other)
    return semantics(mergeDescendants = true) {
        if (!description.isNullOrEmpty()) contentDescription = description
        stateDescription = formatted
        progressBarRangeInfo = ProgressBarRangeInfo(value, bounds, state.scale.intermediateStops(bounds))
        if (!state.enabled) disabled()
        else setProgress { state.commit(thumb, it) }
    }.onFocusChanged {
        if (it.isFocused) state.focused = thumb
        else if (state.focused == thumb) state.focused = -1
    }.onKeyEvent { event ->
        if (!state.enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val current = state.value(thumb)
        val requested = when (event.key) {
            Key.DirectionLeft -> state.scale.increment(current, if (state.reverse) 1 else -1)
            Key.DirectionRight -> state.scale.increment(current, if (state.reverse) -1 else 1)
            Key.DirectionUp -> state.scale.increment(current, 1)
            Key.DirectionDown -> state.scale.increment(current, -1)
            Key.MoveHome -> state.bounds(thumb).start
            Key.MoveEnd -> state.bounds(thumb).endInclusive
            else -> return@onKeyEvent false
        }
        state.commit(thumb, requested)
        true
    }.focusable(state.enabled)
}

@Composable
private fun RangeTargets(
    state: CialloSliderState, first: Float, last: Float, description: String?,
    formatLabel: (Float) -> String, modifier: Modifier,
) {
    val prefix = if (description.isNullOrBlank()) "" else "$description "
    Layout(modifier = modifier, content = {
        Spacer(Modifier.crystalActions(state, 0, first, last, prefix + tr("起点"), formatLabel(first)))
        Spacer(Modifier.crystalActions(state, 1, last, first, prefix + tr("终点"), formatLabel(last)))
    }) { children, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val target = 48.dp.roundToPx().coerceAtMost(width)
        val bounds = Constraints.fixed(target, height)
        val start = children[0].measure(bounds)
        val end = children[1].measure(bounds)
        val track = CrystalTrack(width.toFloat(), density, state.reverse)
        fun location(value: Float) =
            (track.x(state.scale.fraction(value)).roundToInt() - target / 2).coerceIn(0, width - target)
        layout(width, height) {
            start.place(location(first), 0)
            end.place(location(last), 0)
        }
    }
}

internal fun sliderTier(quality: RenderQuality, reduceMotion: Boolean): RenderQuality =
    if (reduceMotion && quality.enhancedMotion) RenderQuality.MID else quality

/** The Android popup observes position reads; moving the thumb doesn't recompose its text. */
internal class ThumbCalloutPositionProvider(
    val state: CialloSliderState, val thumb: Int, val density: Float,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        state.frameTick
        val track = CrystalTrack(anchorBounds.width.toFloat(), density, state.reverse)
        val center = anchorBounds.left + track.x(state.lens(thumb).position)
        val left = (center - popupContentSize.width / 2f).roundToInt()
        val gap = (2f * density).roundToInt()
        // Match the glass centre (including the other handle's tail), not the raw finger.
        val bend = (state.bendAtThumb(thumb, track.length / density) * density).roundToInt()
        val above = anchorBounds.top + bend - gap - popupContentSize.height
        val below = anchorBounds.bottom + bend + gap
        val top = if (above >= 0) above else below
        return IntOffset(
            left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            top.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))
        )
    }
}

@Composable
private fun ThumbCallout(state: CialloSliderState, thumb: Int, format: (Float) -> String, maxWidth: Dp) {
    val density = LocalDensity.current.density
    val position = remember(state, thumb, density) { ThumbCalloutPositionProvider(state, thumb, density) }
    val palette = MaterialTheme.colorScheme
    Popup(
        popupPositionProvider = position,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Text(
            format(state.preview),
            Modifier.clearAndSetSemantics { }
                .then(if (maxWidth != Dp.Unspecified) Modifier.widthIn(max = maxWidth) else Modifier)
                .background(palette.primary, CircleShape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            color = palette.onPrimary,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "'tnum','lnum'"),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
