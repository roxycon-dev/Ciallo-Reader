package com.example.ui

import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture

import com.example.i18n.tr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.example.ui.components.paperOverscroll
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.components.CardTweaks
import com.example.ui.components.GlassCard
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.LocalCardTweaks
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.wenku.WenkuContentPanel
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.wenkuPagePart
import com.example.ui.components.CialloCrystalSlider
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CardAppearanceScreen(
    tw: CardTweaks,
    updateCardTweaks: ((CardTweaks) -> CardTweaks) -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val access = rememberWenkuAccessibility()
    val pressPreview = access.decorativeMotion && !access.highContrast
    val autoPreview = pressPreview && LocalRenderQuality.current.decorativeEffects
    val contact = remember { CardPreviewContact() }
    val defaults = remember { CardTweaks() }
    val modified = tw != defaults
    GlassManagementPage(tr("自定义卡片参数"), "APPEARANCE / CARDS", onBack) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            com.example.ui.adaptive.AdaptiveWorkspace(
                modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
                splitAt = if (rememberWindowPosture() == WindowPosture.TABLET_LANDSCAPE) 900.dp else 2000.dp,
                sidebarWidth = 392.dp,
                landscapeOnly = true,
                controls = { _ ->
                    // Preserve card identity, press state and the cached backdrop while dragging.
                    CompositionLocalProvider(
                        LocalCardTweaks provides tw,
                        com.example.ui.wenku.LocalWenkuMainSurface provides true,
                    ) {
                        GlassCard(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)
                                .wenkuPagePart(1).testTag("card_live_preview")
                                .cardOpticsPreview(tw, contact, autoPreview),
                            onClick = if (pressPreview) ({}) else null,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val compact = maxHeight < 270.dp || LocalDensity.current.fontScale > 1.3f
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        WenkuIcon(WenkuSymbol.Layers, size = 20.dp, tint = colors.primary, entrance = false)
                                        Text(tr("实时预览"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (!compact) Text(
                                        if (pressPreview) tr("按住卡片边缘，查看倾斜与压力反馈") else tr("圆角、色调与不透明度即时更新"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                    Text(
                                        "R%.0f · α%.2f · %.1f°".format(java.util.Locale.ROOT, tw.cornerRadiusDp, tw.cardAlpha, tw.tiltMaxDeg),
                                        modifier = Modifier.align(Alignment.End)
                                            .background(colors.primary.copy(alpha = .09f), PaperCrystal.Pill)
                                            .padding(horizontal = 10.dp, vertical = 2.dp),
                                        color = colors.onSurface,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "'tnum','lnum'"),
                                    )
                                }
                            }
                        }
                    }
                },
            ) { split ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    modifier = Modifier.widthIn(max = if (split) 528.dp else 760.dp).fillMaxSize().paperOverscroll(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 24.dp),
                ) {
                    item(key = "finish") {
                        WenkuContentPanel(Modifier.fillMaxWidth().wenkuPagePart(2)) {
                            Text(tr("表面与色调"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(12.dp))
                            CardTweakSlider(
                                label = tr("壁纸玻璃模糊（自定义壁纸＋高或极致画质）"),
                                format = { "${(8f + it * 32f).roundToInt()}dp" },
                                position = (tw.blurRadiusDp - 8f) / 32f,
                                startText = "8dp",
                                endText = "40dp",
                            ) { v -> updateCardTweaks { it.copy(blurRadiusDp = 8f + v * 32f) } }
                            CardTweakSlider(
                                label = tr("卡片圆角"),
                                format = { "${(2f + it * 46f).roundToInt()}dp" },
                                position = (tw.cornerRadiusDp - 2f) / 46f,
                                startText = "2dp",
                                endText = "48dp",
                            ) { v -> updateCardTweaks { it.copy(cornerRadiusDp = 2f + v * 46f) } }
                            CardTweakSlider(
                                label = tr("主题色叠加浓度"),
                                format = { "${(it * 30f).roundToInt()}%" },
                                position = tw.tintMix / 0.3f,
                                startText = "0%",
                                endText = "30%",
                            ) { v -> updateCardTweaks { it.copy(tintMix = v * 0.3f) } }
                            CardTweakSlider(
                                label = tr("卡片不透明度"),
                                format = { "${(40f + it * 60f).roundToInt()}%" },
                                position = (tw.cardAlpha - 0.4f) / 0.6f,
                                startText = "40%",
                                endText = "100%",
                            ) { v -> updateCardTweaks { it.copy(cardAlpha = 0.4f + v * 0.6f) } }
                        }
                    }
                    item(key = "contact") {
                        WenkuContentPanel(Modifier.fillMaxWidth().wenkuPagePart(3)) {
                            Text(tr("倾斜与按压"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(12.dp))
                            CardTweakSlider(
                                label = tr("3D 倾斜最大角度"),
                                onDragging = { contact.drag(CardControl.Tilt, it) },
                                format = { "%.1f°".format(it * it * 15f) },
                                position = kotlin.math.sqrt(tw.tiltMaxDeg / 15f),
                                startText = "0°",
                                endText = "15°",
                            ) { v -> updateCardTweaks { it.copy(tiltMaxDeg = v * v * 15f) } }
                            CardTweakSlider(
                                label = tr("立体透视强度（越大越立体）"),
                                onDragging = { contact.drag(CardControl.Perspective, it) },
                                format = { "${(it * 100f).roundToInt()}%" },
                                position = (12f - tw.cameraDistMult) / 9f,
                                startText = tr("平面"),
                                endText = tr("立体"),
                            ) { v -> updateCardTweaks { it.copy(cameraDistMult = 12f - v * 9f) } }
                            CardTweakSlider(
                                label = tr("压力形变强度"),
                                onDragging = { contact.drag(CardControl.Strength, it) },
                                format = { "${(it * 200f).roundToInt()}%" },
                                position = tw.pressStrength / 2f,
                                startText = "0%",
                                endText = "200%",
                            ) { v -> updateCardTweaks { it.copy(pressStrength = v * 2f) } }
                            CardTweakSlider(
                                label = tr("压力形变半径"),
                                onDragging = { contact.drag(CardControl.Radius, it) },
                                format = { "×%.1f".format(.5f + it * 2f) },
                                position = (tw.pressRadius - 0.5f) / 2.0f,
                                startText = "0.5×",
                                endText = "2.5×",
                            ) { v -> updateCardTweaks { it.copy(pressRadius = 0.5f + v * 2.0f) } }
                        }
                    }
                    item(key = "reset") {
                        val emphasis = animateFloatAsState(
                            if (modified) 1f else .65f,
                            animationSpec = if (access.decorativeMotion) spring(stiffness = 440f) else snap(),
                            label = "resetEmphasis",
                        )
                        WenkuTextButton(
                            tr("恢复默认"),
                            { updateCardTweaks { defaults } },
                            enabled = modified,
                            modifier = Modifier.fillMaxWidth().wenkuPagePart(4).testTag("card_tweaks_reset")
                                .graphicsLayer { alpha = emphasis.value },
                            wenkuSymbol = WenkuSymbol.Refresh
                        )
                    }
                }
            }
        }
    }
    }
}

/** The static readout, drag callout and spoken value share the same unit conversion. */
@Composable
internal fun CardTweakSlider(
    label: String,
    format: (Float) -> String,
    position: Float,
    startText: String,
    endText: String,
    onChange: (Float) -> Unit,
) = CardTweakSlider(label, format, position, startText, endText, null, onChange)

@Composable
private fun CardTweakSlider(
    label: String,
    format: (Float) -> String,
    position: Float,
    startText: String,
    endText: String,
    onDragging: ((Boolean) -> Unit)?,
    onChange: (Float) -> Unit,
) {
    val current = position.coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(label, modifier = Modifier.weight(1f), fontSize = 12.sp,
                lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(format(current), fontSize = 12.sp, lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        CialloCrystalSlider(
            value = current, onValueChange = onChange, onDraggingChange = onDragging,
            contentDescription = label, startLabel = startText, endLabel = endText,
            formatLabel = format,
        )
    }
}
