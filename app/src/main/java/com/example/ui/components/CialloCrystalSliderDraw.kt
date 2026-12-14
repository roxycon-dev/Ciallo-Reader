package com.example.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Straight tiers share the exact same stops/hit geometry; only MID allocates ceramic brushes. */
internal fun Modifier.crystalDrawing(
    state: CialloSliderState,
    style: CrystalSliderVariant,
    tint: Color,
    dark: Boolean,
    tier: RenderQuality,
): Modifier = drawWithCache {
    val d = density
    val track = CrystalTrack(size.width, d, state.reverse)
    val centerY = size.height / 2f
    val ink = when {
        dark && tint.luminance() < .25f -> lerp(tint, Color(0xFF9BDAC8), .68f)
        !dark && tint.luminance() > .32f -> lerp(tint, Color(0xFF214C43), .7f)
        else -> tint
    }.copy(alpha = 1f)
    val inactive = if (dark) Color(0x42F4F3EF) else Color(0x282B3430)
    val groove = if (dark) Color(0x66060908) else Color(0x45362E23)
    val lip = if (dark) Color(0x47FFFFFF) else Color(0xB0FFFFFF)
    val ceramic = tier == RenderQuality.MID
    val active = if (!ceramic) null else Brush.horizontalGradient(
        listOf(lerp(ink, Color.Black, .12f), ink, lerp(ink, Color.White, .10f)),
        startX = track.inset, endX = track.inset + track.length
    )
    val marker = if (dark) Color(0xA8FFFFFF) else Color(0x8A27312F)
    val markerOnInk = if (ink.luminance() > .4f) Color(0xC21D332E) else Color(0xDDFFFFFF)
    val enabledAlpha = if (state.enabled) 1f else .55f
    val paint = if (ceramic) CrystalPaint(
        d, style, ink, dark, enabledAlpha, min(centerY, style.visualHeight * d / 2f), track.inset
    ) else null
    val simple = if (ceramic) null else FlatCapsule(d, style, ink, dark, enabledAlpha, track.inset,
        shadow = tier == RenderQuality.LOW)
    val anchor = state.scale.anchorFraction
    val markers = if (ceramic) state.scale.markerCount else 0
    val x0 = track.inset
    val x1 = x0 + track.length
    val ticks = FloatArray(markers) { index -> x0 + track.length * index / (markers - 1) }
    val fineTicks = state.scale.steps <= 16
    val railAlpha = if (state.enabled) 1f else .48f

    onDrawBehind {
        // This is the only physics dependency; brushes above survive every display frame.
        state.frameTick
        if (size.width < 2f || size.height < 2f) return@onDrawBehind
        val first = state.startLens
        val last = state.endLens
        val p = if (tier.minimal) 0f else max(first.press, last?.press ?: 0f)
        val thickness = (style.track + (style.pressedTrack - style.track) * p) * d
        val radius = thickness * .5f
        val start = track.x(first.position)
        val end = track.x(last?.position ?: anchor ?: 0f)
        val lo = min(start, end)
        val hi = max(start, end)
        val top = centerY - radius + d * .375f
        val bottom = centerY + radius - d * .375f

        drawLine(inactive, Offset(x0, centerY), Offset(x1, centerY), thickness, StrokeCap.Round, alpha = railAlpha)
        if (active != null) {
            drawLine(groove, Offset(x0, top), Offset(x1, top), .75f * d, StrokeCap.Round, alpha = railAlpha)
            drawLine(lip, Offset(x0, bottom), Offset(x1, bottom), .75f * d, StrokeCap.Round, alpha = railAlpha)
            if (hi - lo > .1f) {
                drawLine(active, Offset(lo, centerY), Offset(hi, centerY), thickness, StrokeCap.Round, alpha = railAlpha)
                drawLine(Color.White, Offset(lo, top), Offset(hi, top), .75f * d, StrokeCap.Round, alpha = .37f * railAlpha)
            }
        } else if (hi - lo > .1f) {
            drawLine(ink, Offset(lo, centerY), Offset(hi, centerY), thickness, StrokeCap.Round, alpha = railAlpha)
        }
        for (x in ticks) {
            val y = centerY
            if (fineTicks) {
                val pulse = when {
                    abs(start - x) <= d -> first.pulse
                    last != null && abs(end - x) <= d -> last.pulse
                    else -> 0f
                }
                drawCircle(if (x in lo..hi) markerOnInk else marker, d * (1f + .65f * pulse),
                    Offset(x, y), alpha = railAlpha)
            } else {
                val color = if (x in lo..hi) markerOnInk else marker
                drawLine(color, Offset(x, y - radius), Offset(x, y + radius),
                    d, StrokeCap.Round, alpha = .29f * railAlpha)
            }
        }
        if (anchor != null) {
            val ax = track.x(anchor)
            val ay = centerY
            drawLine(ink, Offset(ax, ay - 6f * d), Offset(ax, ay + 6f * d),
                1.5f * d, StrokeCap.Round, alpha = .76f * railAlpha)
        }
        // Keep the active/focused thumb legible when range endpoints overlap.
        val firstOnTop = state.dragging == 0 || (state.dragging < 0 && state.focused == 0)
        fun handle(lens: CrystalLens, x: Float, index: Int) {
            val focused = state.focused == index
            if (paint != null) paint.draw(this, lens, x, centerY, focused)
            else simple!!.draw(this, lens, x, centerY, focused)
        }
        if (last != null && firstOnTop) handle(last, end, 1)
        handle(first, start, 0)
        if (last != null && !firstOnTop) handle(last, end, 1)
    }
}

/** MINIMAL snaps to solid shapes. LOW adds a single contact shadow, never a velocity warp. */
private class FlatCapsule(
    val d: Float, val style: CrystalSliderVariant, val ink: Color, dark: Boolean,
    val alpha: Float, val inset: Float, val shadow: Boolean,
) {
    private val contact = if (dark) Color(0x76000000) else Color(0x40262119)
    private val focus = Stroke(1.5f * d)

    fun draw(scope: DrawScope, lens: CrystalLens, x: Float, y: Float, focused: Boolean) = with(scope) {
        val p = if (shadow) lens.press else 0f
        val w = min((style.width + (style.pressedWidth - style.width) * p) * d, 2f * inset - d)
        val h = min((style.height + (style.pressedHeight - style.height) * p) * d, size.height - d)
        if (w <= 0f || h <= 0f) return@with
        val corner = CornerRadius(min(w, h) * .5f)
        val origin = Offset(x - w * .5f, y - h * .5f)
        if (focused) {
            val pad = 3f * d
            drawRoundRect(ink, origin - Offset(pad, pad), Size(w + 2f * pad, h + 2f * pad),
                CornerRadius(corner.x + pad), style = focus)
        }
        if (shadow) drawRoundRect(contact, origin + Offset(0f, 1.5f * d), Size(w, h), corner, alpha = alpha)
        drawRoundRect(ink, origin, Size(w, h), corner, alpha = alpha)
    }
}

private class CrystalPaint(
    val d: Float,
    val style: CrystalSliderVariant,
    val ink: Color,
    dark: Boolean,
    val alpha: Float,
    val halfHeight: Float,
    val inset: Float,
) {
    private val radius = style.width * .85f * d
    private val shadow = if (dark) Color(0xFF020808) else Color(0xFF2A2418)
    private val ambient = Brush.radialGradient(
        listOf(shadow.copy(alpha = .31f), shadow.copy(alpha = .12f), shadow.copy(alpha = 0f)),
        center = Offset.Zero, radius = radius
    )
    private val contact = Brush.radialGradient(
        listOf(shadow.copy(alpha = .52f), shadow.copy(alpha = .20f), shadow.copy(alpha = 0f)),
        center = Offset.Zero, radius = radius
    )
    private val ceramic = Brush.verticalGradient(
        listOf(
            if (dark) Color(0xFFF5F8F7) else Color.White,
            if (dark) Color(0xFFDCE4E2) else lerp(Color.White, ink, .07f)
        ),
        startY = -style.height * d * .5f, endY = style.height * d * .5f
    )
    private val bevel = Brush.verticalGradient(
        listOf(Color.White, Color(0x80FFFFFF), Color(0x33FFFFFF)),
        startY = -style.height * d * .5f, endY = style.height * d * .5f
    )
    private val outline = if (dark) Color(0xBD263632) else Color(0xB8394E48)
    private val border = Stroke(.85f * d)
    private val inner = Stroke(1.25f * d)
    private val focus = Stroke(1.5f * d)
    private val axis = if (ink.luminance() > .24f) lerp(ink, Color(0xFF133931), .76f) else ink

    private fun DrawScope.shadow(brush: Brush, x: Float, y: Float, rx: Float, ry: Float) {
        if (rx <= 0f || ry <= 0f) return
        withTransform({
            translate(x, y)
            scale(rx / radius, ry / radius, Offset.Zero)
        }) { drawCircle(brush, radius, Offset.Zero, alpha = alpha) }
    }

    fun draw(scope: DrawScope, lens: CrystalLens, x: Float, y: Float, focused: Boolean) = with(scope) {
        val p = lens.press
        val direction = lens.pull.direction * (1f - lens.edge)
        val sx = 1f + .21f * abs(direction) - .12f * lens.edge
        val sy = 1f - .05f * lens.stretch + .10f * lens.edge
        val w = min((style.width + p * (style.pressedWidth - style.width)) * d * sx, 2f * inset - d)
        val h = min((style.height + p * (style.pressedHeight - style.height)) * d * sy, 2f * halfHeight - d)
        if (w <= 0f || h <= 0f) return@with
        val rx = w / 2f
        val ry = h / 2f
        val drop = 2.25f * d
        val free = min(y, size.height - y).coerceAtMost(halfHeight)
        val lead = direction * min(w * .085f, (inset - rx - d).coerceAtLeast(0f))
        shadow(ambient, x - lead, y + drop, min(w * .85f, inset - abs(lead)), min(h * .77f, free - drop))
        shadow(contact, x, y + ry * .82f, min(w * .58f, inset), min(h * .36f, free - ry * .82f))
        withTransform({
            translate(x, y)
            if (direction != 0f) rotate(direction * 7f, Offset.Zero)
        }) {
            // The ceramic stretches ahead of the pin, which stays at the actual touch coordinate.
            val topLeft = Offset(lead - rx, -ry)
            val body = Size(w, h)
            val curve = CornerRadius(min(rx, ry))
            if (focused) {
                val pad = 3f * d
                drawRoundRect(ink, Offset(lead - rx - pad, -ry - pad), Size(w + pad * 2f, h + pad * 2f),
                    CornerRadius(curve.x + pad), style = focus)
            }
            drawRoundRect(ceramic, topLeft, body, curve, alpha = (1f - .16f * p) * alpha)
            drawRoundRect(outline, topLeft, body, curve, alpha = alpha, style = border)
            val pad = 1.15f * d
            if (rx > pad && ry > pad) {
                drawRoundRect(bevel, Offset(lead - rx + pad, -ry + pad), Size(w - pad * 2f, h - pad * 2f),
                    CornerRadius(curve.x - pad), alpha = alpha, style = inner)
                drawRoundRect(Color.White, Offset(lead - rx * .67f, -ry * .76f), Size(w * .67f, h * .31f),
                    CornerRadius(h * .16f), alpha = .40f * alpha)
            }
            drawRoundRect(axis, Offset(-d, -h * .22f), Size(2f * d, h * .44f), CornerRadius(d), alpha = alpha)
        }
    }
}
