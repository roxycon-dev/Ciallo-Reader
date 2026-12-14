package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol

@Composable
internal fun CialloSegmentedSelector(
    options: List<LiquidSegmentOption>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
    fontSp: Float = 12f,
) {
    if (options.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val quality = LocalRenderQuality.current
    val mode = when {
        LocalReduceMotion.current || quality.minimal -> SegmentMotion.Snap
        quality == RenderQuality.LOW -> SegmentMotion.Critical
        else -> SegmentMotion.Elastic
    }
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ids = options.map { it.id }
    val labels = options.map { it.copy(label = tr(it.label)) }
    val control = remember(ids, rtl, density) { SegmentControl(ids, rtl, selected, mode) }
    val art = remember(control, quality, colors) { SegmentArtwork(control, quality, colors) }
    val haptics = if (quality.decorativeEffects) rememberAppHaptics() else null
    val submission = control.submission
    SideEffect {
        control.select = onSelect
        control.tick = haptics?.let { feedback -> { feedback.perform(HapticKind.SELECTION) } }
        control.bind(selected, mode, submission)
    }
    LaunchedEffect(control) { control.frames() }

    BoxWithConstraints(modifier.fillMaxWidth().height(height).selectableGroup()
        .segmentInput(control).then(art.background())) {
        // Only the draw modifiers observe frame state. Measure once per label/width, not per
        // physics step. Scale type uniformly, then ellipsize; never squeeze glyphs on one axis.
        val slot = (maxWidth - 7.dp) / labels.size
        val style = MaterialTheme.typography.labelMedium.copy(fontSize = fontSp.sp, fontWeight = FontWeight.SemiBold)
        val badgeStyle = style.copy(fontSize = (fontSp * .87f).sp, fontFeatureSettings = "'tnum','lnum'")
        val measurer = rememberTextMeasurer()
        val styles = remember(labels, style, badgeStyle, measurer, slot, density) {
            labels.map { option ->
                val left = if (option.favorite) 16.dp else 0.dp
                val badge = if (option.badge <= 0) 0 else
                    measurer.measure(option.badge.toString(), badgeStyle, maxLines = 1).size.width
                val available = with(density) { (slot - left - 8.dp).toPx() } - badge
                val natural = measurer.measure(option.label, style, maxLines = 1, softWrap = false).size.width
                val ratio = (available / natural.coerceAtLeast(1)).coerceIn(.84f, 1f)
                style.copy(fontSize = (fontSp * ratio).sp)
            }
        }
        for (active in listOf(false, true)) {
            val tint = if (active) colors.primary else colors.onSurfaceVariant
            val row = Modifier.fillMaxSize().then(art.labels(active)).padding(horizontal = 3.5.dp)
            Row(if (active) row.clearAndSetSemantics {} else row) {
                labels.forEachIndexed { index, option ->
                    val base = Modifier.weight(1f).fillMaxHeight()
                    val cell = if (active) {
                        if (!quality.enhancedMotion) base else base.drawWithContent {
                            scale(1.03f, pivot = center) { this@drawWithContent.drawContent() }
                        }
                    } else {
                        base.segmentKeys(control, index)
                            .selectable(selected = selected == option.id, role = Role.RadioButton,
                                indication = null, interactionSource = null, onClick = { control.choose(option.id) })
                            .semantics { if (option.badge > 0) stateDescription = option.badge.toString() + " 项" }
                    }
                    Box(cell.padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                        SegmentLabel(option, styles[index], badgeStyle, tint, active)
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentLabel(
    option: LiquidSegmentOption, style: TextStyle, badgeStyle: TextStyle, tint: Color, overlay: Boolean,
) {
    val glyph = if (overlay) Modifier.clearAndSetSemantics {} else Modifier
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (option.favorite) {
            WenkuIcon(WenkuSymbol.FavoriteHeart, Modifier.padding(end = 2.dp).clearAndSetSemantics {},
                size = 14.dp, tint = tint, active = true, animated = false, entrance = false)
        }
        Text(option.label, modifier = glyph.weight(1f, fill = false), color = tint, style = style,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        if (option.badge > 0) {
            Text(option.badge.toString(), modifier = glyph.padding(start = 3.dp),
                style = badgeStyle, color = tint, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}
