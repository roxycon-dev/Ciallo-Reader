package com.example.ui.reader

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.ui.components.LocalOverlayClose
import com.example.ui.components.overlayTouchShield
import com.example.ui.design.DesignTokens
import com.example.ui.wenku.LocalViewportSheetHandle
import com.example.ui.wenku.LocalViewportSheetSurface
import com.example.ui.wenku.WenkuSheetHost
import com.example.ui.wenku.SheetEdge
import com.example.ui.wenku.rememberReaderPanelEdge
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import com.kashif_e.backdrop.backdrops.LayerBackdrop
import com.kashif_e.backdrop.drawPlainBackdrop
import com.kashif_e.backdrop.effects.blur
import com.kashif_e.backdrop.effects.progressiveBlur

/** A transparent window retains focus isolation; the shared sheet owns all motion and back. */
@Composable
internal fun ReadingSettingsPanel(
    themeColor: Color,
    contentColor: Color,
    backdrop: LayerBackdrop?,
    onDismiss: () -> Unit,
    content: @Composable (close: () -> Unit) -> Unit,
) {
    var closing by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val panelEdge = rememberReaderPanelEdge()
    val wide = panelEdge == SheetEdge.End
    val tabletPortrait = rememberWindowPosture() == WindowPosture.TABLET_PORTRAIT
    Dialog(
        onDismissRequest = { closing = true },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            dismissOnClickOutside = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        WenkuSheetHost(
            visible = true, anchorBounds = null, onDismiss = onDismiss, viewportContent = true,
            panelEdge = panelEdge, grabber = false, dismissRequested = closing, scrimAlpha = 0f,
        ) {
            val close = LocalOverlayClose.current
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
                val shape = RoundedCornerShape(DesignTokens.RadiusOverlay)
                // Lift the whole phone sheet, not just its top edge. Keep a live sample
                // above it and let the existing independent controls scroll below the header.
                val compact = maxHeight < 460.dp
                val scaled = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
                val lift = when {
                    wide || compact -> 0.dp
                    tabletPortrait -> minOf(80.dp, maxHeight * .09f)
                    // A full-height dialog can extend below the apparent viewport on
                    // cutout devices. Leave room for the bottom controls and thumb.
                    else -> minOf(116.dp, maxHeight * .15f)
                }
                val cap = maxHeight * when {
                    wide -> .94f
                    compact -> .84f
                    scaled -> .69f
                    tabletPortrait -> .56f
                    else -> .59f
                }
                val width = if (wide) minOf(400.dp, maxWidth * .65f) else if (tabletPortrait) 600.dp else 560.dp
                val glass = if (backdrop == null) Modifier else Modifier.drawPlainBackdrop(
                    backdrop = backdrop, shape = { shape },
                    effects = {
                        // Fade down into the glass, never blur above the panel into the sample text.
                        if (Build.VERSION.SDK_INT >= 33) progressiveBlur(
                            blurRadius = 18.dp.toPx(), tintColor = themeColor, tintIntensity = .18f,
                            fadeStart = 0f, fadeEnd = .22f,
                        ) else blur(16.dp.toPx())
                    },
                )
                Column(
                    Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
                        .padding(bottom = lift).widthIn(max = width).fillMaxWidth().heightIn(max = cap)
                        .then(LocalViewportSheetSurface.current).testTag("reading-settings-panel")
                        .shadow(8.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = .08f),
                            spotColor = Color.Black.copy(alpha = .10f))
                        .clip(shape).then(glass)
                        .background(Brush.verticalGradient(listOf(
                            // Narrow inspectors sit directly on dense printed text. Keep the
                            // material translucent without readable glyphs behind the controls.
                            themeColor.copy(alpha = if (wide) .965f else if (backdrop != null) .78f else .97f),
                            themeColor.copy(alpha = if (wide) .99f else if (backdrop != null) .91f else 1f),
                        )))
                        .border(.8.dp, contentColor.copy(alpha = .14f), shape)
                        // The rail already owns taps; consuming UP here would cancel horizontal dismiss.
                        .then(if (wide) Modifier else Modifier.overlayTouchShield()),
                ) {
                    Box(Modifier.fillMaxWidth().height(28.dp).then(LocalViewportSheetHandle.current)
                        .testTag("reading-settings-handle"), contentAlignment = Alignment.Center) {
                        Spacer(Modifier.width(40.dp).height(4.dp)
                            .background(contentColor.copy(alpha = .34f), RoundedCornerShape(2.dp)))
                    }
                    CompositionLocalProvider(
                        LocalHapticFeedback provides haptic,
                        LocalContentColor provides contentColor,
                        LocalReadingGlass provides ReadingGlassStyle(backdrop, themeColor, contentColor),
                    ) { content { close {} } }
                }
            }
        }
    }
}
