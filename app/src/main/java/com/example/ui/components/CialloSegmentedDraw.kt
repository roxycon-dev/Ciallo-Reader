package com.example.ui.components

import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import com.example.ui.glasskit.setSquircle
import kotlin.math.min

/** Parent and both label rows share one path. No scene or glyph texture is recorded. */
internal class SegmentArtwork(
    private val control: SegmentControl,
    private val quality: RenderQuality,
    private val colors: ColorScheme,
) {
    private var cached: PaperRail? = null
    private fun DrawScope.rail(): PaperRail {
        val existing = cached
        val rail = if (existing != null && existing.size == size && existing.d == density) existing
            else PaperRail(size, density, control.ids.size, quality, colors).also { cached = it }
        rail.update(control.frame, control.model)
        return rail
    }

    fun background(): Modifier = Modifier.drawWithContent {
        val art = rail()
        art.draw(this, control.model)
        drawContent()
        art.focus(this, control.focused)
    }

    fun labels(selected: Boolean): Modifier = Modifier.drawWithContent {
        val art = rail()
        if (control.model.presence == 0f) {
            if (!selected) drawContent()
        } else {
            // The silhouette cuts through the glyphs themselves. Never paint an enlarged
            // foreground on top of a smaller glyph: that would leave a second dark contour.
            clipPath(art.crystal, if (selected) ClipOp.Intersect else ClipOp.Difference) {
                this@drawWithContent.drawContent()
            }
        }
    }
}

/** Brushes and paths survive drag frames. Only MAX on an actual hardware canvas attempts AGSL. */
private class PaperRail(
    val size: Size, val d: Float, val count: Int, val tier: RenderQuality, val colors: ColorScheme,
) {
    private val shape = SegmentGeometry(size.width, size.height, d, count)
    private val groove = Path().apply { setSquircle(size, shape.outerRadius) }
    val crystal = Path()
    private val inner = Path()
    private val focusRing = Path()
    private var lastFrame = -1L
    private val minimal = tier == RenderQuality.MINIMAL
    private val rich = tier == RenderQuality.HIGH || tier == RenderQuality.MAX
    private val dark = colors.surface.luminance() < .45f
    private val ink = colors.onSurfaceVariant
    private val track = if (minimal) colors.surfaceVariant
        else lerp(colors.surface, ink, if (dark) .16f else .10f)
    private val plain = when (tier) {
        RenderQuality.MINIMAL -> lerp(colors.surface, colors.primary, .18f)
        RenderQuality.LOW -> lerp(colors.surface, colors.primary, .035f)
        else -> lerp(colors.surface, colors.primary, .055f)
    }
    private val focusStroke = Stroke(1.75f * d)
    private val rimStroke = Stroke(.85f * d)
    private val lipStroke = Stroke(.75f * d)
    private val innerShadow = if (!minimal) Brush.verticalGradient(
        listOf(Color.Black.copy(alpha = if (rich) .17f else .07f), Color.Transparent),
        endY = if (rich) 1.5f * d else d,
    ) else null
    private val lip = if (rich) Brush.verticalGradient(
        listOf(Color.Transparent, Color(0xFFFFF8EB).copy(alpha = if (dark) .23f else .95f)),
        startY = size.height * .65f, endY = size.height,
    ) else null
    private val ceramic = if (rich) Brush.verticalGradient(
        if (dark) listOf(lerp(colors.surface, Color.White, .17f), lerp(colors.surface, colors.primary, .065f))
        else listOf(Color(0xFFFFFEFB), lerp(colors.surface, colors.primary, .055f)),
        startY = shape.gap, endY = size.height - shape.gap,
    ) else null
    private val bevel = if (rich) Brush.verticalGradient(
        listOf(Color(0xFFFFF9EC), Color(0x55F9F7F1), Color(0xA9FFF9EC)),
        startY = shape.gap, endY = size.height - shape.gap,
    ) else null
    private val glowRadius = min(size.width, size.height * 1.7f).coerceAtLeast(1f)
    private val glow = if (rich) Brush.radialGradient(
        listOf(colors.primary.copy(alpha = .17f), colors.primary.copy(alpha = 0f)),
        center = Offset.Zero, radius = glowRadius,
    ) else null
    private val optic = if (tier == RenderQuality.MAX && Build.VERSION.SDK_INT >= 33) SegmentedRim() else null

    fun update(frame: Long, model: SegmentDynamics) {
        if (lastFrame == frame) return
        lastFrame = frame
        shape.update(model)
        crystal.setSquircle(Size(shape.w, shape.h), shape.innerRadius)
        crystal.translate(Offset(shape.left, shape.top))
        if (rich) {
            val pad = 1.15f * d
            inner.setSquircle(Size(shape.w - 2f * pad, shape.h - 2f * pad), shape.innerRadius - pad)
            inner.translate(Offset(shape.left + pad, shape.top + pad))
        }
    }

    fun draw(scope: DrawScope, model: SegmentDynamics) = with(scope) {
        val alpha = model.presence
        val cy = size.height * .5f
        drawPath(groove, track)
        if (innerShadow != null) drawPath(groove, innerShadow)
        if (lip != null) drawPath(groove, lip, style = lipStroke)
        if (!minimal) for (index in 1 until count) {
            val weight = shape.divider(index, alpha)
            if (weight <= 0f) continue
            val x = shape.gap + shape.slot * index
            val half = size.height * .18f * weight
            drawLine(ink, Offset(x, cy - half), Offset(x, cy + half), .75f * d, alpha = .36f * weight)
        }
        if (alpha <= 0f || shape.w <= 0f || shape.h <= 0f) return@with
        if (ceramic == null) {
            drawPath(crystal, plain, alpha = alpha)
            return@with
        }
        val press = model.press
        val tilt = model.tilt(shape.slot / d)
        // Two physically separate contact shadows, no platform elevation or blur layer.
        clipPath(groove) {
            translate(-tilt * d, (2.25f - .7f * press) * d) {
                drawPath(crystal, Color.Black, alpha = .075f * alpha)
            }
            translate(top = .95f * d) { drawPath(crystal, Color.Black, alpha = .13f * alpha) }
        }
        drawPath(crystal, ceramic, alpha = alpha)
        clipPath(crystal) {
            if (press > 0f && glow != null) {
                translate((shape.left + shape.right) * .5f + .15f * shape.w * tilt, cy) {
                    drawCircle(glow, glowRadius, Offset.Zero, alpha = press * alpha)
                }
            }
            optic?.draw(this, shape, tilt, alpha)
        }
        drawPath(crystal, if (dark) Color(0x88798789) else Color(0x80A2A4A8), alpha, style = rimStroke)
        if (bevel != null) drawPath(inner, bevel, alpha, style = lipStroke)
    }

    fun focus(scope: DrawScope, slot: Int) = with(scope) {
        if (slot !in 0 until count) return@with
        focusRing.setSquircle(Size(shape.slot, shape.restHeight), shape.innerRadius)
        focusRing.translate(Offset(shape.gap + shape.slot * slot, shape.gap))
        drawPath(focusRing, colors.primary, style = focusStroke)
    }
}

/** The fallback is the completed HIGH surface. A software capture never poisons future GPU draws. */
internal class SegmentedRim {
    private var attempted = false
    private var effect: SegmentedOptic? = null

    fun draw(scope: DrawScope, shape: SegmentGeometry, tilt: Float, alpha: Float) {
        if (Build.VERSION.SDK_INT < 33 || !scope.drawContext.canvas.nativeCanvas.isHardwareAccelerated) return
        try {
            if (!attempted) {
                attempted = true
                effect = SegmentedRimApi33.create()
            }
            effect?.draw(scope, shape, tilt, alpha)
        } catch (_: RuntimeException) {
            effect = null
        } catch (_: LinkageError) {
            effect = null
        }
    }
}

internal fun interface SegmentedOptic {
    fun draw(scope: DrawScope, shape: SegmentGeometry, tilt: Float, alpha: Float)
}

@RequiresApi(33)
internal object SegmentedRimApi33 {
    @DoNotInline
    fun create(): SegmentedOptic {
        val shader = android.graphics.RuntimeShader(
            """
            uniform float2 halfSize;
            uniform float radius, tilt;
            // L^2.65 approximates the .28-control cubic used by Path.setSquircle.
            float distanceToGlass(float2 p) {
                float2 q = abs(p) - halfSize + radius;
                float2 u = max(q, 0.0) / radius;
                float corner = pow(pow(u.x, 2.65) + pow(u.y, 2.65), 1.0 / 2.65);
                return radius * (corner - 1.0) + min(max(q.x, q.y), 0.0);
            }
            half4 main(float2 pixel) {
                float2 p = pixel - halfSize;
                float edge = distanceToGlass(p);
                float band = min(halfSize.x, halfSize.y) * .25;
                if (edge > 0.0 || edge <= -band) return half4(0.0);
                float2 delta = float2(.45, 0.0);
                float2 n = normalize(float2(
                    distanceToGlass(p + delta.xy) - distanceToGlass(p - delta.xy),
                    distanceToGlass(p + delta.yx) - distanceToGlass(p - delta.yx)
                ) + .00001);
                float t = clamp(1.0 + edge / band, 0.0, 1.0);
                float3 normal = normalize(float3(n * t, sqrt(max(0.0, 1.0 - t*t))));
                float3 ray = refract(float3(0.0, 0.0, -1.0), normal, .70);
                float3 light = normalize(float3(-.46 + .78 * tilt, -.72, .78));
                float glint = pow(max(0.0, dot(normal, light)), 11.0);
                float caustic = pow(max(0.0, dot(ray.xy, float2(.36, -.92))), 2.0);
                float3 prism = mix(float3(.66, .85, 1.0), float3(1.0, .91, .73), .5 + .5 * n.x);
                float a = smoothstep(0.0, .58, t) * (.075 + .72 * glint + .40 * caustic);
                return half4(half3(mix(prism, float3(1.0), glint) * a), half(a));
            }
            """.trimIndent()
        )
        val brush = ShaderBrush(shader)
        return SegmentedOptic { scope, shape, tilt, alpha ->
            shader.setFloatUniform("halfSize", shape.w * .5f, shape.h * .5f)
            shader.setFloatUniform("radius", min(shape.innerRadius, min(shape.w, shape.h) * .5f).coerceAtLeast(.1f))
            shader.setFloatUniform("tilt", tilt)
            with(scope) {
                translate(shape.left, shape.top) {
                    drawRect(brush, Offset.Zero, Size(shape.w, shape.h), alpha = alpha)
                }
            }
        }
    }
}
