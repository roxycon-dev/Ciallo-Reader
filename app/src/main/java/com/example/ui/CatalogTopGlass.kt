package com.example.ui

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.rememberWenkuAccessibility
import com.kashif_e.backdrop.backdrops.LayerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.kashif_e.backdrop.drawPlainBackdrop
import com.kashif_e.backdrop.effects.progressiveBlur

/** The source is only the chapter list. Never record the bar into its own input. */
@Composable
internal fun rememberCatalogStrip(compact: Boolean): LayerBackdrop? {
    val access = rememberWenkuAccessibility()
    if (!compact || Build.VERSION.SDK_INT < 33 || !access.blurEnabled ||
        access.highContrast || access.reduceMotion) return null
    val strip = rememberLayerBackdrop()
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // 48dp toolbar + a blur halo; bounds are recomputed after rotation or inset changes.
    val height = with(LocalDensity.current) { (status + 80.dp).roundToPx() }
    SideEffect {
        strip.captureFromTop = true
        strip.captureStripHeightPx = height
    }
    return strip
}

@Composable
internal fun Modifier.catalogTopGlass(active: Boolean, strip: LayerBackdrop?): Modifier {
    val access = rememberWenkuAccessibility()
    val colors = MaterialTheme.colorScheme
    val opacity = animateFloatAsState(if (active) 1f else 0f,
        tween(if (access.reduceMotion) 0 else 130), label = "catalogTopGlass")
    val tint = colors.surface
    val glass = remember(strip, tint, access.highContrast) {
        if (strip == null) Modifier.background(tint.copy(alpha = if (access.highContrast) 1f else .97f))
        // The sampled blur is an overlay. Mask the original unblurred list first;
        // otherwise the feathered end of the shader exposes sharp duplicate letters
        // directly underneath the title and arrow.
        else Modifier.background(tint).drawPlainBackdrop(
            backdrop = strip,
            shape = { RectangleShape },
            effects = {
                progressiveBlur(11.dp.toPx(), tint, .25f, fadeStart = 1f, fadeEnd = .74f)
            },
            onDrawSurface = { drawRect(tint.copy(alpha = .56f)) },
        )
    }
    // Only the background fades; the back button and title never inherit its alpha.
    return this.graphicsLayer { alpha = opacity.value }.then(glass)
}
