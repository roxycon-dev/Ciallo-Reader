package com.example.ui.reader

import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality

internal val NovelWarmWhite = Color(0xFFF7F5EE)

internal class NovelPaper(
    val base: Color,
    val grain: Brush?,
    val grainOpacity: Float,
    val spineWidth: Float,
    val fallback: Brush?,
    val optical: Brush?,
    val rightEdge: Boolean,
)

internal fun novelGrainOpacity(theme: Int): Float = when (theme) {
    1 -> .045f
    2, 4 -> .035f
    3 -> .02f
    else -> 0f // Preserve explicit pure white, OLED black and unrecognised/custom surfaces.
}

@Composable
internal fun rememberNovelPaper(theme: Int, base: Color, verticalMode: String? = null): NovelPaper {
    val width = with(LocalDensity.current) { 24.dp.toPx() }
    val quality = LocalRenderQuality.current
    val hardware = LocalView.current.isHardwareAccelerated
    val rightEdge = if (verticalMode == null) LocalLayoutDirection.current == LayoutDirection.Rtl
        else verticalMode == "vertical-rl"
    return remember(theme, base, width, quality, hardware, rightEdge) {
        val opacity = if (quality.minimal) 0f else novelGrainOpacity(theme)
        if (opacity == 0f) return@remember NovelPaper(base, null, 0f, width, null, null, rightEdge)
        val tile = ShaderBrush(ImageShader(PaperTextures.novel, TileMode.Repeated, TileMode.Repeated))
        val ink = Color(0xFF2A2418).copy(alpha = .055f)
        val fallback = Brush.horizontalGradient(listOf(ink, ink.copy(alpha = 0f)), endX = width)
        val optical = if (hardware && quality.enhancedMotion && Build.VERSION.SDK_INT >= 33) {
            runCatching { PaperSpineApi33.brush(width) }.getOrNull()
        } else null
        NovelPaper(base, tile, opacity, width, fallback, optical, rightEdge)
    }
}

/** All surface effects are *behind* the page. Never blur the type, pictures or selection. */
internal fun Modifier.novelPaper(paper: NovelPaper): Modifier = drawBehind {
    drawRect(paper.base)
    paper.grain?.let { drawRect(it, alpha = paper.grainOpacity) }
    val spine = if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
        paper.optical ?: paper.fallback
    } else paper.fallback
    if (spine != null) {
        val strip = Size(minOf(size.width, paper.spineWidth), size.height)
        if (paper.rightEdge) scale(-1f, 1f, pivot = Offset(size.width / 2f, 0f)) {
            drawRect(spine, size = strip)
        } else drawRect(spine, size = strip)
    }
}

@RequiresApi(33)
private object PaperSpineApi33 {
    @DoNotInline
    fun brush(width: Float): Brush {
        val shader = android.graphics.RuntimeShader("""
            uniform float widthPx;
            half4 main(float2 coord) {
                float x = clamp(coord.x / widthPx, 0.0, 1.0);
                float valley = 1.0 - smoothstep(0.0, 0.65, x);
                float edge = 1.0 - smoothstep(0.0, 0.23, abs(x - 0.66));
                float fade = 1.0 - smoothstep(0.75, 1.0, x);
                half a = half((0.057 * valley + 0.014 * edge) * fade);
                half3 pigment = mix(half3(0.16, 0.14, 0.09), half3(1.0, 0.98, 0.93), half(edge));
                return half4(pigment * a, a);
            }
        """.trimIndent())
        shader.setFloatUniform("widthPx", width)
        return ShaderBrush(shader)
    }
}
