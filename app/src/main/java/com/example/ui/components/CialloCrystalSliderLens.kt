package com.example.ui.components

import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform

/**
 * Optional under-glaze detail, never the body or outline. An unsupported driver simply
 * leaves the ordinary ceramic thumb in place. Create the shader only on first real drag.
 */
internal class CrystalMicroLens(private val tint: Color, private val style: CrystalSliderVariant, private val d: Float) {
    private var attempted = false
    private var shader: Brush? = null
    private val width = style.pressedWidth * d
    private val height = style.pressedHeight * d

    internal fun brush(): Brush? {
        if (!attempted) {
            attempted = true
            if (Build.VERSION.SDK_INT >= 33) {
                shader = try {
                    CrystalLensApi33.create(tint, width, style.pressedTrack * d, d)
                } catch (_: RuntimeException) { null } catch (_: LinkageError) { null }
            }
        }
        return shader
    }

    fun draw(scope: DrawScope, inkOnRight: Boolean, press: Float) {
        // RuntimeShader is illegal on a bitmap/software Canvas, including a screenshot
        // pass on a normally accelerated screen. Never poison the subsequent GPU draw.
        if (!scope.drawContext.canvas.nativeCanvas.isHardwareAccelerated) return
        val effect = brush() ?: return
        try {
            with(scope) {
                withTransform({
                    if (inkOnRight) scale(-1f, 1f, Offset.Zero)
                }) {
                    drawRect(effect, Offset(-width / 2f, -height / 2f), Size(width, height), alpha = press)
                }
            }
        } catch (_: RuntimeException) {
            shader = null
        } catch (_: LinkageError) {
            shader = null
        }
    }
}

/** Keep the SDK-33 class and its constructor out of the verifier path on old Android. */
@RequiresApi(33)
private object CrystalLensApi33 {
    @DoNotInline
    fun create(tint: Color, width: Float, track: Float, density: Float): Brush {
        val shader = android.graphics.RuntimeShader(
            """
            uniform float3 ink;
            uniform float3 geometry;

            half4 main(float2 p) {
                float halfWidth = geometry.x;
                float halfRail = geometry.y;
                float soft = geometry.z;
                // Analytic inverse map of the straight rail through a cylindrical lens.
                // The refractive lift fades to zero before reaching the ceramic rim.
                float lift = 1.0 - smoothstep(0.0, halfWidth, abs(p.x));
                float railY = abs(p.y) / (1.0 + 0.24 * lift);
                float rail = 1.0 - smoothstep(halfRail - soft, halfRail + soft, railY);
                float coverage = lift * rail * (1.0 - smoothstep(-soft, soft, p.x));
                return half4(half3(ink * coverage), half(coverage));
            }
            """.trimIndent()
        )
        shader.setFloatUniform("ink", tint.red, tint.green, tint.blue)
        shader.setFloatUniform("geometry", width * .46f, track * .5f, density * .5f)
        return ShaderBrush(shader)
    }
}
