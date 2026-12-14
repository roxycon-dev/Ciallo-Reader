package com.example.ui.components

import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/** Screen-space dp and seconds. Horizontal values and stops still belong to CrystalScale. */
internal object LiquidBendConfig {
    const val SAMPLES = 96
    const val TRACK = 6f
    const val MAX_BEND_UP = 18f
    const val MAX_BEND_DOWN = 16f
    const val BEND_RESPONSE = 1.6f
    const val TAIL = .045f
    const val RADIUS = 14f
    const val PRESS_RADIUS = 3.5f
    const val LENS = 1.6f
    const val BEND_K = 260f
    const val BEND_D = 9f
    const val PRESS_RATE = 14f
    const val MAX_DT = .033f
}

internal fun bendForY(dyDp: Float): Float {
    if (dyDp.isNaN()) return 0f
    val limit = if (dyDp < 0f) LiquidBendConfig.MAX_BEND_UP else LiquidBendConfig.MAX_BEND_DOWN
    return limit * tanh(dyDp / (limit * LiquidBendConfig.BEND_RESPONSE))
}

private fun gaussian(distance: Float, width: Float): Float {
    val t = distance / width
    return exp(-t * t)
}

/**
 * One independent vertical string per handle. Drag speed is already in physical screen
 * coordinates; only the horizontal spring's fractional velocity needs RTL mirroring.
 * Neither the bend nor the extra area of the lens participates in hit testing.
 */
internal class LiquidBendAxis(private val lens: CrystalLens, private val reverse: Boolean) {
    private val cfg = LiquidBendConfig
    private var held = false
    private var impulse = 0f
    var bendTarget = 0f
        private set
    var bend = 0f
        private set
    var velocity = 0f
        private set
    var press = 0f
        private set
    var pulse = 0f
        private set

    fun follow(dyDp: Float, speedDp: Float) {
        held = true
        bendTarget = bendForY(dyDp)
        // Keep a final impulse across UP at the very same position. A reversal, however,
        // changes the trailing side immediately, not after an averaged velocity crosses 0.
        if (speedDp.isFinite() && speedDp != 0f) impulse = speedDp.coerceIn(-1800f, 1800f)
    }

    fun tick() { pulse = 1f }

    fun release() {
        held = false
        bendTarget = 0f
    }

    fun clear() {
        release()
        bend = 0f
        velocity = 0f
        impulse = 0f
        press = 0f
        pulse = 0f
    }

    fun advance(seconds: Float): Boolean {
        val dt = seconds.coerceIn(.001f, cfg.MAX_DT)
        val h = dt * .5f
        val contact = if (held) 1f else 0f
        val gain = 1f - exp(-cfg.PRESS_RATE * h)
        repeat(2) {
            press += (contact - press) * gain
            val desired = bendTarget * press
            velocity += ((desired - bend) * cfg.BEND_K - cfg.BEND_D * velocity) * h
            bend += velocity * h
        }
        pulse = (pulse - dt / .33f).coerceAtLeast(0f)
        impulse *= exp(-14f * dt)
        if (abs(impulse) < 1f) impulse = 0f
        if (abs(press - contact) > .002f || abs(velocity) > .02f ||
            abs(bend - bendTarget) > .02f || impulse != 0f || pulse > 0f
        ) return true
        press = contact
        bend = bendTarget
        velocity = 0f
        return false
    }

    fun x(length: Float) = length * if (reverse) 1f - lens.position else lens.position
    fun vx(length: Float) = if (impulse != 0f) impulse else lens.velocity * length * if (reverse) -1f else 1f
    val vy get() = velocity * 3.5f + bend * 24f
    fun tailCenter(length: Float) = x(length) - vx(length) * cfg.TAIL
    fun thicknessGain(length: Float) = 4.5f * (abs(vx(length)) / 900f).coerceIn(0f, 1f) + 3f * press
    fun offset(at: Float, length: Float) = bend * gaussian(at - tailCenter(length), length * .28f)
}

/** One immutable-in-draw snapshot per handle. The base and both lenses replay identical paths. */
private class BendPoint(val axis: LiquidBendAxis, val length: Float) {
    var x = 0f
    var tail = 0f
    var gain = 0f
    var angle = 0f
    var radius = 0f
    var rx = 0f
    var ry = 0f

    fun update() {
        x = axis.x(length)
        tail = axis.tailCenter(length)
        gain = axis.thicknessGain(length)
        val vx = axis.vx(length)
        val vy = axis.vy
        val speed = hypot(vx, vy)
        val stretch = (speed / 1400f).coerceIn(0f, .45f)
        angle = if (speed > 1f) atan2(vy, vx) * (180f / PI.toFloat()) else 0f
        radius = LiquidBendConfig.RADIUS + LiquidBendConfig.PRESS_RADIUS * axis.press
        rx = radius * (1f + stretch)
        ry = radius * (1f - .45f * stretch)
    }

    fun offset(at: Float) = if (axis.bend == 0f) 0f else axis.bend * gaussian(at - tail, length * .28f)
    fun bulge(at: Float) = if (gain == 0f) 0f else gain * gaussian(at - x, 34f)
}

/** Local coordinates are dp, with (0, 0) at the leftmost point on the unbent track. */
internal fun Modifier.liquidBendingSlider(
    state: CialloSliderState, tint: Color, dark: Boolean, rim: Boolean,
): Modifier = drawWithCache {
    val d = density
    val track = CrystalTrack(size.width, d, state.reverse)
    val centre = size.height * .5f
    val art = LiquidBendDrawing(state, track.length / d, tint.copy(alpha = 1f), dark, rim)
    onDrawBehind {
        state.frameTick
        if (size.width < 2f || size.height < 2f) return@onDrawBehind
        withTransform({
            translate(track.inset, centre)
            scale(d, d, Offset.Zero)
        }) { art.draw(this) }
    }
}

internal class LiquidBendDrawing(
    private val state: CialloSliderState, private val length: Float,
    private val ink: Color, private val dark: Boolean, rim: Boolean,
) {
    private val cfg = LiquidBendConfig
    private val first = BendPoint(state.startBend, length)
    private val last = state.endBend?.let { BendPoint(it, length) }
    private val anchor = state.scale.anchorFraction?.let { length * if (state.reverse) 1f - it else it }
    private val origin = anchor ?: if (state.reverse) length else 0f
    private val rail = Path()
    private val liquid = Path()
    private val clip = Path()
    private val sampleY = FloatArray(cfg.SAMPLES + 1)
    private val halfWidth = FloatArray(cfg.SAMPLES + 1)
    private val ticks = state.scale.markerCount
    private val spacing = length / (ticks - 1).coerceAtLeast(1)
    private val tickY = FloatArray(ticks)
    private val tickRadius = FloatArray(ticks)
    private var lo = 0f
    private var hi = 0f

    private val alpha = if (state.enabled) 1f else .55f
    private val groove = if (dark) Color(0x29FFFFFF) else Color(0x1A000000)
    private val marker = if (dark) Color(0x66FFFFFF) else Color(0x55000000)
    private val whiteRim = if (dark) Color(0xB3FFFFFF) else Color(0xF2FFFFFF)
    private val railStroke = Stroke(cfg.TRACK, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val outerStroke = Stroke(1f)
    private val innerStroke = Stroke(1.6f)
    private val arcStroke = Stroke(2.2f, cap = StrokeCap.Round)
    private val focusStroke = Stroke(1.5f)
    private val glass = Paint().apply {
        isAntiAlias = true
        color = if (dark) Color(0x24FFFFFF) else lerp(Color.White, ink, .06f)
        this.alpha *= this@LiquidBendDrawing.alpha
    }
    private val tint = Brush.radialGradient(
        listOf(ink.copy(alpha = .38f), ink.copy(alpha = 0f)), Offset(0f, 1f), 1.4f
    )
    private val light = Brush.radialGradient(
        listOf(Color(0xE6FFFFFF), Color(0x00FFFFFF)), Offset(-.35f, -.5f), .85f
    )
    private val optic = if (rim && Build.VERSION.SDK_INT >= 33) LiquidDropletRim(ink) else null

    internal fun y(x: Float) = first.offset(x) + (last?.offset(x) ?: 0f)
    internal fun liquidWidth(x: Float) = cfg.TRACK + first.bulge(x) + (last?.bulge(x) ?: 0f)

    internal fun buildGeometry() {
        first.update()
        last?.update()
        val other = last?.x ?: origin
        lo = min(first.x, other)
        hi = max(first.x, other)
        rail.rewind()
        liquid.rewind()
        for (j in 0..cfg.SAMPLES) {
            val fraction = j.toFloat() / cfg.SAMPLES
            val x = length * fraction
            if (j == 0) rail.moveTo(x, y(x)) else rail.lineTo(x, y(x))
            val filled = lo + (hi - lo) * fraction
            sampleY[j] = y(filled)
            halfWidth[j] = liquidWidth(filled) * .5f
            val top = sampleY[j] - halfWidth[j]
            if (j == 0) liquid.moveTo(filled, top) else liquid.lineTo(filled, top)
        }
        for (j in cfg.SAMPLES downTo 0) {
            liquid.lineTo(lo + (hi - lo) * (j.toFloat() / cfg.SAMPLES), sampleY[j] + halfWidth[j])
        }
        liquid.close()
        for (j in 0 until ticks) {
            val x = spacing * j
            var pulse = if (abs(first.x - x) < .5f * spacing) first.axis.pulse else 0f
            if (last != null && abs(last.x - x) < .5f * spacing) pulse = max(pulse, last.axis.pulse)
            tickY[j] = y(x)
            tickRadius[j] = 2.4f + if (pulse > 0f) 3f * sin(pulse * PI.toFloat()) else 0f
        }
    }

    private fun DrawScope.base() {
        drawPath(rail, groove, alpha, style = railStroke)
        drawPath(liquid, ink, alpha)
        drawCircle(ink, halfWidth[0], Offset(lo, sampleY[0]), alpha)
        drawCircle(ink, halfWidth[cfg.SAMPLES], Offset(hi, sampleY[cfg.SAMPLES]), alpha)
        for (j in 0 until ticks) {
            val x = j * spacing
            drawCircle(if (x in lo..hi) Color(0xE6FFFFFF) else marker, tickRadius[j], Offset(x, tickY[j]), alpha)
        }
        if (anchor != null) {
            val ay = y(anchor)
            drawLine(ink, Offset(anchor, ay - 6f), Offset(anchor, ay + 6f), 1.5f,
                StrokeCap.Round, alpha = .76f * alpha)
        }
    }

    fun draw(scope: DrawScope) = with(scope) {
        buildGeometry()
        base()
        val firstAbove = state.dragging == 0 || (state.dragging < 0 && state.focused == 0)
        if (last != null && firstAbove) droplet(last, state.focused == 1)
        droplet(first, state.focused == 0)
        if (last != null && !firstAbove) droplet(last, state.focused == 1)
    }

    private fun DrawScope.droplet(point: BendPoint, focused: Boolean) {
        val x = point.x
        val cy = y(x)
        val p = point.axis.press
        val radius = point.radius
        val rx = point.rx
        val ry = point.ry
        val angle = point.angle
        val centre = Offset(x, cy)
        val oval = Rect(-rx, -ry, rx, ry)
        if (p > 0f) drawCircle(ink, radius + 8f, centre, .16f * p * alpha)
        withTransform({
            translate(x, cy)
            rotate(angle, Offset.Zero)
        }) {
            if (focused) {
                drawOval(ink, Offset(-rx - 4f, -ry - 4f), Size(2f * rx + 8f, 2f * ry + 8f), style = focusStroke)
            }
            val canvas = drawContext.canvas
            // Native shadow layers support hardware paths from P. Earlier HWUI gets a
            // single contact oval, not a bitmap fallback for the whole slider.
            if (Build.VERSION.SDK_INT >= 28 || !canvas.nativeCanvas.isHardwareAccelerated) {
                val shade = if (p > .02f) ink.copy(alpha = .22f + .18f * p) else Color(0x38000000)
                val paint = glass.asFrameworkPaint()
                paint.setShadowLayer(10f + 8f * p, 0f, 3f + 2f * p, shade.toArgb())
                canvas.drawOval(oval, glass)
                paint.clearShadowLayer()
            } else {
                drawOval(if (p > .02f) ink.copy(alpha = .16f) else Color(0x18000000),
                    Offset(-rx, 2f - ry), oval.size, alpha)
                canvas.drawOval(oval, glass)
            }
            clip.rewind()
            clip.addOval(oval)
            clipPath(clip) {
                // Only the aperture rotates. Invert its rotation before re-projecting the
                // actual rail, liquid ends, anchor and stops, never a magnified screenshot.
                withTransform({ rotate(-angle, Offset.Zero) }) {
                    withTransform({
                        scale(cfg.LENS, cfg.LENS, Offset.Zero)
                        translate(-x, -cy)
                    }) { base() }
                    withTransform({ scale(radius, radius, Offset.Zero) }) {
                        drawRect(tint, Offset(-1.5f, -1.5f), Size(3f, 3f), alpha)
                        drawRect(light, Offset(-1.5f, -1.5f), Size(3f, 3f), alpha)
                    }
                }
                optic?.draw(this, rx, ry, alpha)
            }
            drawOval(whiteRim, oval.topLeft, oval.size, alpha, style = innerStroke)
            drawOval(ink, Offset(-rx - .9f, -ry - .9f), Size(2f * rx + 1.8f, 2f * ry + 1.8f),
                .45f * alpha, style = outerStroke)
        }
        val spec = max(2f, min(rx, ry) - 4f)
        drawArc(Color.White, 194.4f, 61.2f, false, Offset(x - spec, cy - spec),
            Size(2f * spec, 2f * spec), alpha, style = arcStroke)
        drawCircle(Color.White, 1.6f, Offset(x + spec * .5f, cy + spec * .46f), alpha)
    }
}

/**
 * The 1.6× optical readout is always vector-drawn. On a MAX hardware pass alone, layer
 * a transparent annulus over it. A software screenshot must not poison a later GPU pass.
 */
internal class LiquidDropletRim(private val ink: Color) {
    private var attempted = false
    private var shader: Brush? = null

    internal fun brush(): Brush? {
        if (!attempted && Build.VERSION.SDK_INT >= 33) {
            attempted = true
            shader = try {
                LiquidDropletRimApi33.create(ink)
            } catch (_: RuntimeException) { null } catch (_: LinkageError) { null }
        }
        return shader
    }

    fun draw(scope: DrawScope, rx: Float, ry: Float, alpha: Float) {
        if (!scope.drawContext.canvas.nativeCanvas.isHardwareAccelerated) return
        val effect = brush() ?: return
        try {
            with(scope) {
                withTransform({ scale(rx, ry, Offset.Zero) }) {
                    drawRect(effect, Offset(-1f, -1f), Size(2f, 2f), alpha)
                }
            }
        } catch (_: RuntimeException) {
            shader = null
        } catch (_: LinkageError) {
            shader = null
        }
    }
}

/** No RuntimeShader types escape this API boundary, even after R8 optimizations. */
@RequiresApi(33)
private object LiquidDropletRimApi33 {
    @DoNotInline
    fun create(ink: Color): Brush {
        val shader = android.graphics.RuntimeShader(
            """
            uniform float3 ink;

            // Refract a narrow studio-light strip at slightly different indices for RGB.
            float glint(float2 p, float3 normal, float eta) {
                float3 ray = refract(float3(0.0, 0.0, -1.0), normal, eta);
                float2 sampleAt = p + 0.42 * ray.xy;
                float band = dot(sampleAt, float2(0.64, 0.768)) + 0.61;
                return 1.0 - smoothstep(0.0, 0.096, abs(band));
            }

            half4 main(float2 p) {
                float r = length(p);
                if (r <= 0.72 || r >= 1.0) return half4(0.0);
                float3 n = float3(p, sqrt(max(0.0, 1.0 - r * r)));
                float edge = smoothstep(0.72, 0.83, r) * (1.0 - smoothstep(0.965, 1.0, r));
                float3 light = float3(glint(p, n, 0.758), glint(p, n, 0.752), glint(p, n, 0.746));
                float spec = pow(max(0.0, dot(n, normalize(float3(-0.52, -0.66, 0.52)))), 28.0);
                float fresnel = pow(1.0 - n.z, 2.0);
                float a = edge * (0.09 + 0.28 * fresnel + 0.36 * spec + 0.18 * light.g);
                float3 rgb = mix(ink, float3(1.0), clamp(0.18 + 0.8 * spec + 0.62 * light, 0.0, 1.0));
                return half4(half3(rgb * a), half(a));
            }
            """.trimIndent()
        )
        shader.setFloatUniform("ink", ink.red, ink.green, ink.blue)
        return ShaderBrush(shader)
    }
}
