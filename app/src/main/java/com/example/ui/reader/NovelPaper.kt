package com.example.ui.reader

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import kotlin.math.floor
import kotlin.math.roundToInt

internal val NovelWarmWhite = Color(0xFFF3F0E9)

internal enum class PaperSpineSide { Auto, Left, Right, None }

internal class NovelPaper(
    val base: Color,
    val grain: Brush?,
    val grainOpacity: Float,
    val spineWidth: Float,
    val fallback: Brush?,
    val optical: Brush?,
    val rightEdge: Boolean,
    val vignette: Brush? = null,
    val tilePeriodPx: Float = 0f,
    val isDark: Boolean = false,
    val textureResId: Int? = null,
    val bleed: ImageBitmap? = null,
    val bleedColor: Color = Color.Transparent,
    val bleedAlpha: Float = 0f,
)

internal fun novelGrainOpacity(theme: Int): Float = when (theme) {
    1 -> .045f
    2, 4, 6, 8 -> .035f
    3, 7 -> .02f
    else -> 0f // Preserve explicit pure white, OLED black and unrecognised/custom surfaces.
}

internal fun paperTextureAlpha(theme: Int, strength: Int): Float {
    if (strength <= 0 || PaperTextures.paperDrawableRes(theme) == null) return 0f
    return if (strength == 1) 0.52f else 1.0f
}

internal fun paperBleedAlpha(theme: Int, isDark: Boolean, strength: Int): Float {
    if (strength <= 0) return 0f
    val supported = PaperTextures.paperDrawableRes(theme) != null || theme == 9
    if (!supported) return 0f
    return if (isDark) {
        if (strength == 1) 0.34f else 0.58f
    } else {
        if (strength == 1) 0.040f else 0.068f
    }
}

private fun paperVignetteBrush(isDark: Boolean): Brush = object : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val cx = size.width * 0.5f
        val cy = size.height * 0.46f
        val r = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.78f
        val edge = if (isDark) Color.Black.copy(alpha = 0.06f).toArgb()
        else Color(0xFF2A2115).copy(alpha = 0.035f).toArgb()
        val clear = android.graphics.Color.TRANSPARENT
        return RadialGradient(
            cx, cy, r,
            intArrayOf(clear, clear, edge),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}

@Composable
internal fun rememberNovelPaper(
    theme: Int,
    base: Color,
    verticalMode: String? = null,
    textureStrength: Int = 2,
    bleedStrength: Int = 2,
): NovelPaper {
    val context = LocalContext.current
    val density = LocalDensity.current
    val width = with(density) { 28.dp.toPx() }
    val quality = LocalRenderQuality.current
    val hardware = LocalView.current.isHardwareAccelerated
    val rightEdge = if (verticalMode == null) LocalLayoutDirection.current == LayoutDirection.Rtl
        else verticalMode == "vertical-rl"
    return remember(context, theme, base, width, density.density, quality, hardware, rightEdge, textureStrength, bleedStrength) {
        val texturedTheme = PaperTextures.paperDrawableRes(theme) != null
        val customTheme = theme == 9
        if (quality.minimal || (!texturedTheme && !customTheme)) {
            return@remember NovelPaper(base, null, 0f, width, null, null, rightEdge)
        }
        val dark = isDarkReaderTheme(theme, base)
        val resId = PaperTextures.paperDrawableRes(theme)
        var grain: Brush? = null
        var grainOpacity = 0f
        var tilePeriodPx = 0f
        if (textureStrength > 0) {
            val bmp = resId?.let { PaperTextures.paperBitmap(context, it) }
            if (bmp != null) {
                val scale = (density.density / 2.6f).coerceIn(0.65f, 1.5f)
                val shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                    setLocalMatrix(Matrix().apply { setScale(scale, scale) })
                }
                grain = ShaderBrush(shader)
                grainOpacity = paperTextureAlpha(theme, textureStrength)
                tilePeriodPx = bmp.height * scale
            } else {
                grain = ShaderBrush(ImageShader(PaperTextures.novel, TileMode.Repeated, TileMode.Repeated))
                val baseGrain = if (customTheme) {
                    if (base.luminance() < 0.25f) 0.015f else 0.03f
                } else novelGrainOpacity(theme)
                grainOpacity = baseGrain * (if (textureStrength == 1) 0.55f else 1f)
                tilePeriodPx = PaperTextures.novel.height.toFloat()
            }
        }
        val bAlpha = paperBleedAlpha(theme, dark, bleedStrength)
        val bImage = if (bAlpha > 0f) PaperTextures.bleedBitmap(context) else null
        val bColor = if (dark) Color.Black else Color(0xFF28221A)
        val ink = if (dark) Color.Black.copy(alpha = .16f) else Color(0xFF2A2418).copy(alpha = .065f)
        val fallback = Brush.horizontalGradient(listOf(ink, ink.copy(alpha = 0f)), endX = width)
        val optical = if (hardware && quality.enhancedMotion && Build.VERSION.SDK_INT >= 33) {
            runCatching { PaperSpineApi33.brush(width, dark) }.getOrNull()
        } else null
        NovelPaper(
            base = base,
            grain = grain,
            grainOpacity = grainOpacity,
            spineWidth = width,
            fallback = fallback,
            optical = optical,
            rightEdge = rightEdge,
            vignette = paperVignetteBrush(dark),
            tilePeriodPx = tilePeriodPx,
            isDark = dark,
            textureResId = resId,
            bleed = bImage,
            bleedColor = bColor,
            bleedAlpha = if (bImage != null) bAlpha else 0f,
        )
    }
}

/** All surface effects are *behind* the page. Never blur the type, pictures or selection. */
internal fun Modifier.novelPaper(
    paper: NovelPaper,
    spineSide: PaperSpineSide = PaperSpineSide.Auto,
    scrollOffsetY: (() -> Float)? = null,
    bleedSeed: Int = 0,
): Modifier = drawBehind {
    drawRect(paper.base)
    val grain = paper.grain
    if (grain != null && paper.grainOpacity > 0f) {
        if (scrollOffsetY != null && paper.tilePeriodPx > 1f) {
            val period = paper.tilePeriodPx
            val shift = ((scrollOffsetY() % period) + period) % period
            clipRect {
                translate(left = 0f, top = -shift) {
                    drawRect(grain, size = Size(size.width, size.height + period), alpha = paper.grainOpacity)
                }
            }
        } else {
            drawRect(grain, alpha = paper.grainOpacity)
        }
    }
    val bleed = paper.bleed
    if (bleed != null && paper.bleedAlpha > 0f) {
        val tint = ColorFilter.tint(paper.bleedColor, BlendMode.SrcIn)
        if (scrollOffsetY != null) {
            val pageH = maxOf(size.height, size.width * 1.9f).coerceAtLeast(1f)
            val scrollY = scrollOffsetY().coerceAtLeast(0f)
            val firstPage = floor(scrollY / pageH).toInt()
            val offsetY = scrollY - firstPage * pageH
            val vScale = maxOf(size.width / bleed.width.coerceAtLeast(1), pageH / bleed.height.coerceAtLeast(1))
            val vDw = (bleed.width * vScale).roundToInt().coerceAtLeast(1)
            val vDh = pageH.roundToInt().coerceAtLeast(1)
            val vDx = ((size.width - vDw) * 0.5f).roundToInt()
            clipRect {
                for (slot in 0..1) {
                    val pageIdx = firstPage + slot
                    val topY = slot * pageH - offsetY
                    val flipX = (pageIdx and 1) == 1
                    val flipY = (pageIdx and 2) != 0
                    translate(left = 0f, top = topY) {
                        scale(
                            scaleX = if (flipX) -1f else 1f,
                            scaleY = if (flipY) -1f else 1f,
                            pivot = Offset(size.width * 0.5f, pageH * 0.5f),
                        ) {
                            drawImage(
                                image = bleed,
                                dstOffset = IntOffset(vDx, 0),
                                dstSize = IntSize(vDw, vDh),
                                alpha = paper.bleedAlpha,
                                colorFilter = tint,
                            )
                        }
                    }
                }
            }
        } else {
            val scaleFactor = maxOf(size.width / bleed.width.coerceAtLeast(1), size.height / bleed.height.coerceAtLeast(1))
            val dw = (bleed.width * scaleFactor).roundToInt().coerceAtLeast(1)
            val dh = (bleed.height * scaleFactor).roundToInt().coerceAtLeast(1)
            val dx = ((size.width - dw) * 0.5f).roundToInt()
            val dy = ((size.height - dh) * 0.5f).roundToInt()
            val flipX = (bleedSeed and 1) == 1
            val flipY = (bleedSeed and 2) != 0
            clipRect {
                scale(
                    scaleX = if (flipX) -1f else 1f,
                    scaleY = if (flipY) -1f else 1f,
                    pivot = Offset(size.width * 0.5f, size.height * 0.5f),
                ) {
                    drawImage(
                        image = bleed,
                        dstOffset = IntOffset(dx, dy),
                        dstSize = IntSize(dw, dh),
                        alpha = paper.bleedAlpha,
                        colorFilter = tint,
                    )
                }
            }
        }
    }
    paper.vignette?.let { drawRect(it) }
    if (spineSide == PaperSpineSide.None) return@drawBehind
    val spine = if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
        paper.optical ?: paper.fallback
    } else paper.fallback
    if (spine != null) {
        val strip = Size(minOf(size.width, paper.spineWidth), size.height)
        val onRight = when (spineSide) {
            PaperSpineSide.Right -> true
            PaperSpineSide.Left -> false
            PaperSpineSide.Auto -> paper.rightEdge
            PaperSpineSide.None -> false
        }
        if (onRight) scale(-1f, 1f, pivot = Offset(size.width / 2f, 0f)) {
            drawRect(spine, size = strip)
        } else drawRect(spine, size = strip)
    }
}

@RequiresApi(33)
private object PaperSpineApi33 {
    @DoNotInline
    fun brush(width: Float, isDark: Boolean): Brush {
        val shader = if (isDark) {
            android.graphics.RuntimeShader("""
                uniform float widthPx;
                half4 main(float2 coord) {
                    float x = clamp(coord.x / widthPx, 0.0, 1.0);
                    float valley = 1.0 - smoothstep(0.0, 0.68, x);
                    float edge = 1.0 - smoothstep(0.0, 0.24, abs(x - 0.68));
                    float fade = 1.0 - smoothstep(0.76, 1.0, x);
                    half a = half((0.16 * valley + 0.008 * edge) * fade);
                    half3 pigment = mix(half3(0.0, 0.0, 0.0), half3(0.45, 0.45, 0.48), half(edge));
                    return half4(pigment * a, a);
                }
            """.trimIndent())
        } else {
            android.graphics.RuntimeShader("""
                uniform float widthPx;
                half4 main(float2 coord) {
                    float x = clamp(coord.x / widthPx, 0.0, 1.0);
                    float valley = 1.0 - smoothstep(0.0, 0.66, x);
                    float edge = 1.0 - smoothstep(0.0, 0.23, abs(x - 0.66));
                    float fade = 1.0 - smoothstep(0.75, 1.0, x);
                    half a = half((0.065 * valley + 0.012 * edge) * fade);
                    half3 pigment = mix(half3(0.16, 0.14, 0.09), half3(1.0, 0.98, 0.93), half(edge));
                    return half4(pigment * a, a);
                }
            """.trimIndent())
        }
        shader.setFloatUniform("widthPx", width)
        return ShaderBrush(shader)
    }
}
