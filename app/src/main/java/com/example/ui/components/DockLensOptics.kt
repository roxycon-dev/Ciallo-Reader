package com.example.ui.components

import android.graphics.RenderEffect
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.drawPlainBackdrop
import com.kashif_e.backdrop.effects.effect
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Uniform polar samples of |x/a|^4 + |y/b|^4 = 1. Reuse the unit profile on
// every platform, including software screenshots and devices without RenderEffect.
private val unitContour = FloatArray(2 * 96).apply {
    for (i in indices step 2) {
        val angle = Math.PI * i / 96
        val x = cos(angle)
        val y = sin(angle)
        val radius = sqrt(sqrt(x * x * x * x + y * y * y * y))
        this[i] = (.5 + .5 * x / radius).toFloat()
        this[i + 1] = (.5 + .5 * y / radius).toFloat()
    }
}

internal fun Path.setDockLens(size: Size) {
    rewind()
    moveTo(unitContour[0] * size.width, unitContour[1] * size.height)
    for (i in 2 until unitContour.size step 2) {
        lineTo(unitContour[i] * size.width, unitContour[i + 1] * size.height)
    }
    close()
}

/**
 * The distance and normal come from the same quartic as the Canvas fallback.
 * Project onto the contour, then refine the closest point along its tangent.
 * No per-frame bitmap SDF generation, readback or full-window capture.
 */
internal const val DOCK_LENS_SHADER = """
uniform shader content;
uniform float2 size;
uniform float depth;
uniform float bend;

float quartic(float2 q) {
    float2 s = q * q;
    return dot(s, s);
}

half4 main(float2 coord) {
    float2 r = max(size * .5, float2(.5));
    float2 p = coord - r;
    float level = quartic(p / r);
    if (level > 1.0) return half4(0.0);
    if (level < .04) return content.eval(coord);
    float2 q = p / sqrt(sqrt(level));
    for (int i = 0; i < 3; ++i) {
        float2 u = q / r;
        float2 normal = normalize(u * u * u / r);
        float2 delta = q - p;
        q -= delta - normal * dot(delta, normal);
        q /= sqrt(sqrt(max(.0001, quartic(q / r))));
    }
    float2 u = q / r;
    float2 normal = normalize(u * u * u / r);
    float sd = -length(q - p);
    float edge = clamp(1.0 + sd / depth, 0.0, 1.0);
    float lens = 1.0 - sqrt(max(0.0, 1.0 - edge * edge));
    float2 ray = clamp(coord - normal * bend * lens, float2(.5), size - .5);
    half4 glass = content.eval(ray);
    float glint = dot(normal, normalize(float2(-.22, -.78)));
    glass.rgb *= 1.0 + lens * (.23 * max(glint, 0.0) + .10 * max(-glint, 0.0));
    return glass;
}
"""

internal fun dockLensOptics(backdrop: Backdrop?): Modifier {
    if (backdrop == null || Build.VERSION.SDK_INT < 33) return Modifier
    // Capture only the moving lens rectangle. The dock underneath remains blurred,
    // so a thin refracted layer cannot put sharp text behind the navigation labels.
    return Modifier.graphicsLayer { alpha = .22f }
        .drawPlainBackdrop(backdrop, shape = { RectangleShape }, effects = {
            if (size.width > 0f && size.height > 0f && Build.VERSION.SDK_INT >= 33) {
                val shader = obtainRuntimeShader("CialloDockQuartic", DOCK_LENS_SHADER)
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("depth", 8.dp.toPx().coerceAtMost(size.minDimension * .42f))
                shader.setFloatUniform("bend", 6.dp.toPx().coerceAtMost(size.minDimension * .32f))
                effect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
            }
        })
}
