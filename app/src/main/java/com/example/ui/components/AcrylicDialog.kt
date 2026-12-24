package com.example.ui.components

import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberCrystalSurface
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.ui.adaptive.adaptiveDialogWidth
import com.example.ui.adaptive.adaptiveSheetWidth
import com.example.ui.wenku.wenkuTabTitle
import com.example.ui.wenku.wenkuPagePart

/** Allows an action button to finish the same exit as back/outside dismissal. */
val LocalOverlayClose = compositionLocalOf<((() -> Unit) -> Unit)> { { action -> action() } }

@Composable
private fun overlayDismiss(visibility: MutableTransitionState<Boolean>, onDismiss: () -> Unit): ((() -> Unit) -> Unit) {
    return rememberPaperClose(visibility, onDismiss)
}

/** 亚克力面板：主题 tint、单向暖白边与暖炭阴影；无左上角镜面光束或聚光。 */
@Composable
fun Modifier.acrylicPanel(
    shape: Shape = PaperCrystal.Floating,
    surfaceAlpha: Float = 0.50f,
    containerColor: Color = MaterialTheme.colorScheme.surface
): Modifier {
    // A Dialog owns a different window. The window supplies the blur; do not re-sample the
    // underlying Compose scene (it may contain the reader's GLSurfaceView).
    val surface = containerColor.copy(alpha = surfaceAlpha.coerceIn(.92f, 1f))
    return then(rememberCrystalSurface(
        shape = shape, source = null, tint = surface, fallback = surface,
        blur = 0.dp, elevation = 10.dp
    ))
}

/** 统一亚克力弹窗：径向遮罩 + 玻璃面板 + 主题一致的按钮区。 */
@Composable
fun AcrylicDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = PaperCrystal.Floating,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    confirmButton: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    dismissEnabled: Boolean = true
) {
    val activity = LocalContext.current as? Activity
    val blurPx = with(LocalDensity.current) { 18.dp.toPx() }
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = overlayDismiss(visibility, onDismissRequest)
    val forward = rememberPaperHandoff(visibility, onDismissRequest)
    PullOutDialog(
        animateContent = false, lifecycleState = visibility,
        onDismissRequest = { if (dismissEnabled) close {} },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = dismissEnabled)
    ) {
        CompositionLocalProvider(LocalOverlayClose provides close, LocalPaperHandoff provides forward,
            LocalContentColor provides contentColorFor(containerColor)) { DialogLiquidGlass {
            GlassDialogWindowEffect(activity = activity, blurRadiusPx = blurPx)
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ScrimEntrance(visibility = visibility) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (LocalRenderQuality.current.minimal) Modifier.background(Color.Black.copy(alpha = PullOutConfig.SCRIM)) else Modifier.radialGlassScrim())
                            .pullOutClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { if (dismissEnabled) close {} }
                            )
                    )
                }
                DialogEntrance(modifier = Modifier.safeDrawingPadding(), visibility = visibility) {
                Column(
                    modifier = modifier
                        .adaptiveDialogWidth(0.86f)
                        .acrylicPanel(shape = shape, containerColor = containerColor)
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp)
                ) {
                    if (title != null) Box(Modifier.wenkuTabTitle(0)) {
                        androidx.compose.material3.ProvideTextStyle(
                            MaterialTheme.typography.titleMedium.copy(
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        ) { title() }
                    }
                    if (title != null && text != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    if (text != null) Box(Modifier.wenkuPagePart(1)) {
                        androidx.compose.material3.ProvideTextStyle(
                            MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) { text() }
                    }
                    if (confirmButton != null || dismissButton != null) {
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().wenkuPagePart(2),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CompositionLocalProvider(LocalPaperButtonAction provides close) { dismissButton?.invoke() }
                            if (dismissButton != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            CompositionLocalProvider(LocalPaperButtonAction provides close) { confirmButton?.invoke() }
                        }
                    }
                }
                }
            }
        } }
    }
}

/** 底部悬浮亚克力面板（下载中心等）：Dialog + decorView 实时模糊 + 径向遮罩。 */
@Composable
fun AcrylicBottomOverlay(
    onDismissRequest: () -> Unit,
    shape: Shape = PaperCrystal.Sheet,
    dismissOnBackgroundClick: Boolean = true,
    fitAvailableHeight: Boolean = false,
    decoratePanel: Boolean = true,
    uniformScrim: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val activity = LocalContext.current as? Activity
    val blurPx = with(LocalDensity.current) { 18.dp.toPx() }
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = overlayDismiss(visibility, onDismissRequest)
    val forward = rememberPaperHandoff(visibility, onDismissRequest)
    PullOutDialog(
        animateContent = false, lifecycleState = visibility,
        onDismissRequest = { close {} },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = !fitAvailableHeight)
    ) {
        CompositionLocalProvider(LocalOverlayClose provides close, LocalPaperHandoff provides forward) { DialogLiquidGlass {
            GlassDialogWindowEffect(activity = activity, blurRadiusPx = blurPx)
            BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()
                .then(if (fitAvailableHeight) Modifier.padding(bottom = 16.dp) else Modifier)) {
                ScrimEntrance(visibility = visibility) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (uniformScrim || LocalRenderQuality.current.minimal) Modifier.background(Color.Black.copy(alpha = PullOutConfig.SCRIM)) else Modifier.radialGlassScrim())
                            .pullOutClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { if (dismissOnBackgroundClick) close {} }
                            )
                    )
                }
                val sheetHeight = maxHeight * .9f
                BottomSheetEntrance(modifier = Modifier.align(Alignment.BottomCenter), visibility = visibility) {
                Column(
                    modifier = Modifier
                        .adaptiveSheetWidth()
                        .then(if (fitAvailableHeight) Modifier.height(sheetHeight) else Modifier)
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                        .then(if (decoratePanel) Modifier.acrylicPanel(shape = shape, surfaceAlpha = 0.40f) else Modifier)
                        .then(if (fitAvailableHeight) Modifier else Modifier.navigationBarsPadding())
                ) {
                    content()
                }
                }
            }
        } }
    }
}
