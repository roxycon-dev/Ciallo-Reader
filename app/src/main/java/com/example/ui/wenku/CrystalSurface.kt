package com.example.ui.wenku

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.backdrops.PreBlurredBackdrop
import com.kashif_e.backdrop.drawBackdrop
import com.kashif_e.backdrop.effects.lens
import com.kashif_e.backdrop.effects.vibrancy

/** Paper sits below the UI. Never blend noise over glyphs, a user wallpaper, or the darkroom. */
private val fibers by lazy {
    val side = 192
    val ink = IntArray(side * side)
    val random = java.util.Random(423)
    repeat(side * side / 15) {
        val start = random.nextInt(ink.size)
        val length = random.nextInt(4) + 1
        val step = if (random.nextBoolean()) 1 else side + 1
        val color = ((1 + random.nextInt(3)) shl 24) or 0x2A2418
        repeat(length) { ink[(start + it * step) % ink.size] = color }
    }
    Bitmap.createBitmap(ink, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
}

internal fun paperBaseTexture(
    background: Color,
    wallpaper: Boolean,
    decorative: Boolean,
    highContrast: Boolean
): Modifier = if (background != WenkuTokens.PaperLight || wallpaper || !decorative || highContrast) Modifier
else Modifier.drawWithCache {
    val brush = ShaderBrush(ImageShader(fibers, TileMode.Repeated, TileMode.Repeated))
    onDrawBehind { drawRect(brush) }
}

/**
 * Shared optics for floating controls and cards. A dialog in its own window supplies no source:
 * it must never sample a caller's SurfaceView. The fill is read in draw, not a shader cache key.
 */
@Composable
internal fun rememberCrystalSurface(
    shape: Shape,
    source: Backdrop?,
    tint: Color,
    fallback: Color,
    blur: Dp,
    elevation: Dp = 5.dp,
    lightweight: Boolean = false,
    lensHeight: Dp = 12.dp,
    lensAmount: Dp = 0.dp,
    rimEnabled: Boolean = true
): Modifier {
    val access = rememberWenkuAccessibility()
    if (access.highContrast) {
        val colors = wenkuColors()
        return Modifier.clip(shape).background(colors.panel).border(1.dp, colors.ink, shape)
    }
    if (LocalRenderQuality.current.minimal) return Modifier.clip(shape).background(fallback)
    val radius = with(LocalDensity.current) { blur.toPx() }
    val wallpaper = LocalWallpaperGlass.current?.takeIf { it.source === source && it.radiusPx == radius }
    val sample = if (access.blurEnabled && radius > 0f) wallpaper?.filtered ?: source else null
    val edge = remember(shape, elevation, rimEnabled) {
        val raised = if (elevation > 0.dp) Modifier.shadow(
            elevation, shape, clip = false,
            ambientColor = PaperCrystal.WarmShadow.copy(alpha = .09f),
            spotColor = PaperCrystal.WarmShadow.copy(alpha = .16f)
        ) else Modifier
        if (rimEnabled) raised.crystalRim(shape) else raised
    }
    if (sample == null) return edge.clip(shape).background(fallback)

    val currentTint = rememberUpdatedState(tint)
    val refract = !lightweight && shape is CornerBasedShape && lensAmount > 0.dp && Build.VERSION.SDK_INT >= 33
    val alreadyBlurred = wallpaper != null
    return remember(edge, sample, shape, radius, alreadyBlurred, lightweight, refract, lensHeight, lensAmount) {
        edge.drawBackdrop(
            backdrop = sample,
            shape = { shape },
            effects = {
                if (sample is PreBlurredBackdrop) {
                    // The older bitmap source includes its own color/blur chain and real-time fallback.
                    if (radius > padding) padding = radius
                } else {
                    if (!alreadyBlurred) wenkuGlassBlur(radius)
                    if (!lightweight) vibrancy()
                    if (refract) lens(lensHeight.toPx(), lensAmount.toPx(), depthEffect = true)
                }
            },
            highlight = null,
            shadow = null,
            onDrawSurface = { drawRect(currentTint.value) }
        )
    }
}
