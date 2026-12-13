package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

/** A dialog cannot use layer coordinates from the activity's window. */
@Composable
fun DialogLiquidGlass(
    fillMaxSize: Boolean = true,
    content: @Composable () -> Unit
) {
    val glass = if (LocalRenderQuality.current.realtimeGlass) rememberThemedGlassBackdrop() else null
    CompositionLocalProvider(LocalGlassBackdrop provides glass) {
        if (LocalRenderQuality.current.enhancedMotion) {
            Box(if (fillMaxSize) Modifier.fillMaxSize() else Modifier) { content() }
        } else content()
    }
}

/**
 * 液态玻璃按钮兼容入口：统一走 [AppActionButton] Primary 变体
 * （实心渐变 + 液态玻璃高光 + gel-press + 双层阴影）。
 */
@Composable
fun AppLiquidButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    AppActionButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        variant = AppButtonVariant.Primary,
        buttonSize = AppButtonSize.Medium,
        icon = icon,
        enabled = enabled
    )
}
