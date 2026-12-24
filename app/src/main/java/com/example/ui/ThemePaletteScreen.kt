package com.example.ui

import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture

import com.example.i18n.tr

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.toSize
import com.example.ui.components.paperOverscroll
import com.example.ui.glasskit.setSquircle
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.crystalRim
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.theme.BasePrimaryColors
import com.example.ui.theme.BaseSecondaryColors
import com.example.ui.wenku.WenkuContentPanel
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuPagePart

private val paletteLabels = listOf("青岚", "暮堇", "松墨", "胭脂", "陶赭")

@Composable
internal fun ThemePaletteScreen(
    primaryIndex: Int,
    secondaryIndex: Int,
    onPrimaryChange: (Int) -> Unit,
    onSecondaryChange: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    GlassManagementPage(com.example.i18n.tr("主题配色方案"), "APPEARANCE / PALETTE", onBack) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            val preview: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WenkuSectionHeader("01", "TONAL PALETTE", tr("实时预览"))
                        Box(Modifier.wenkuPagePart(1)) { ThemePalettePreview(palette, primaryIndex, secondaryIndex) }
                    }
            }
            com.example.ui.adaptive.AdaptiveWorkspace(
                modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
                splitAt = if (rememberWindowPosture() == WindowPosture.TABLET_LANDSCAPE) 900.dp else 2000.dp,
                sidebarWidth = 392.dp,
                landscapeOnly = true,
                controls = { split ->
                    if (split) Box(Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp)) { preview() }
                },
            ) { split ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().paperOverscroll(),
                contentPadding = PaddingValues(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!split) item("preview") { preview() }
                item("primary") {
                    PaletteOptions(
                        "02", "PRIMARY COLOR", com.example.i18n.tr("主色调"), if (com.example.ui.theme.LocalAppDarkTheme.current) com.example.ui.theme.darkPrimaryColors else BasePrimaryColors, primaryIndex,
                        Modifier.wenkuPagePart(2), onPrimaryChange,
                    )
                }
                item("secondary") {
                    PaletteOptions(
                        "03", "ACCENT COLOR", com.example.i18n.tr("强调色"), if (com.example.ui.theme.LocalAppDarkTheme.current) com.example.ui.theme.darkSecondaryColors else BaseSecondaryColors, secondaryIndex,
                        Modifier.wenkuPagePart(3), onSecondaryChange,
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun ThemePalettePreview(colors: ColorScheme, primaryIndex: Int, secondaryIndex: Int) {
    val motion = rememberWenkuAccessibility().decorativeMotion
    val position = animateFloatAsState(
        .18f + .16f * primaryIndex.coerceIn(0, 4),
        animationSpec = if (motion) spring(dampingRatio = .74f, stiffness = 380f) else snap(),
        label = "sampleLiquidPosition",
    )
    val accent = animateFloatAsState(
        .24f + .13f * secondaryIndex.coerceIn(0, 4),
        animationSpec = if (motion) spring(dampingRatio = .82f, stiffness = 360f) else snap(),
        label = "sampleInkAccent",
    )
    fun Modifier.sample(index: Int, color: Color) = testTag("theme_palette_preview_$index")
        .semantics { stateDescription = "#%06X".format(color.toArgb() and 0xFFFFFF) }
    val paper = lerp(colors.surface, colors.primary, .045f)
    Column(
        Modifier.fillMaxWidth().sample(2, paper)
            .clip(PaperCrystal.Panel)
            .background(paper)
            .crystalRim(PaperCrystal.Panel)
            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f), PaperCrystal.Panel)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("Ciallo 阅览室"), style = MaterialTheme.typography.titleMedium, color = colors.onSurface,
                    fontWeight = FontWeight.SemiBold)
                Canvas(Modifier.fillMaxWidth().height(4.dp).sample(1, colors.secondary)) {
                    drawRoundRect(colors.secondary, size = Size(size.width * accent.value, size.height),
                        cornerRadius = CornerRadius(size.height / 2f))
                }
            }
            Box(Modifier.size(width = 52.dp, height = 34.dp).sample(0, colors.primary)
                .background(colors.primary, PaperCrystal.Pill), contentAlignment = Alignment.Center) {
                WenkuIcon(WenkuSymbol.Book, size = 19.dp, tint = colors.onPrimary, entrance = false)
            }
        }
        val primaryName = tr(paletteLabels[primaryIndex.coerceIn(0, paletteLabels.lastIndex)])
        val secondaryName = tr(paletteLabels[secondaryIndex.coerceIn(0, paletteLabels.lastIndex)])
        Text("$primaryName · $secondaryName", style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant, modifier = Modifier.sample(3, colors.onSurfaceVariant))
        Canvas(Modifier.fillMaxWidth().height(18.dp).sample(4, colors.surfaceContainerHighest)) {
            val x = size.width * position.value.coerceIn(.1f, .9f)
            val h = 4.dp.toPx()
            val start = 2.dp.toPx()
            val centerY = center.y
            drawRoundRect(colors.onSurface.copy(alpha = .12f), Offset(0f, centerY - start),
                Size(size.width, h), CornerRadius(start))
            drawRoundRect(colors.primary, Offset(0f, centerY - start), Size(x, h), CornerRadius(start))
            val w = minOf(28.dp.toPx(), size.width * .18f)
            drawRoundRect(colors.primary, Offset(x - w * .5f, 0f), Size(w, size.height),
                CornerRadius(centerY))
            drawCircle(colors.onPrimary, radius = 2.4.dp.toPx(), center = Offset(x, centerY))
        }
    }
}

/** One focus ring per palette, following actual cell geometry, including wrap and RTL. */
@Composable
private fun Modifier.paletteRail(target: Rect?, tint: Color): Modifier {
    val motion = rememberWenkuAccessibility().decorativeMotion
    var current by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(target, motion) {
        val from = current
        if (from != null && target != null && motion && from != target) {
            animate(0f, 1f, animationSpec = spring(dampingRatio = .86f, stiffness = 440f)) { t, _ ->
                current = androidx.compose.ui.geometry.lerp(from, target, t)
            }
        }
        current = target
    }
    return drawWithCache {
        val path = Path()
        val stroke = Stroke(1.8.dp.toPx())
        val inset = stroke.width / 2f
        val radius = 10.dp.toPx()
        onDrawWithContent {
            drawContent()
            val bounds = (if (motion) current ?: target else target) ?: return@onDrawWithContent
            path.setSquircle(Size(bounds.width - stroke.width, bounds.height - stroke.width), radius)
            translate(bounds.left + inset, bounds.top + inset) {
                drawPath(path, tint, style = stroke)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaletteOptions(
    number: String,
    code: String,
    title: String,
    palette: List<Color>,
    selectedIndex: Int,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WenkuSectionHeader(number, code, title)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val bounds = remember { mutableStateMapOf<Int, Rect>() }
            val frame = Modifier.paletteRail(bounds[selectedIndex], MaterialTheme.colorScheme.primary)
            val spacing = 7.dp
            val totalSpacing = spacing * (palette.size - 1)
            // Keep a stable cell width when the selected label gains weight. Fold
            // the row before a localized name has to break in the middle of a word.
            val labels = paletteLabels.map(::tr)
            val style = LocalTextStyle.current.merge(MaterialTheme.typography.labelSmall)
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val cellMin = remember(labels, style, measurer, density) {
                val widest = listOf(FontWeight.Normal, FontWeight.SemiBold).maxOf { weight ->
                    val measuredStyle = style.copy(fontWeight = weight)
                    labels.maxOf { measurer.measure(it, style = measuredStyle).size.width }
                }
                // Two 4dp insets plus rounding at fractional density.
                with(density) { maxOf(48.dp, (widest + 4).toDp() + 8.dp) }
            }
            @Composable
            fun Swatch(index: Int, tileModifier: Modifier) {
                val label = labels[index]
                val origin = com.example.ui.theme.rememberThemeOrigin()
                PaletteSwatch(
                    color = palette[index],
                    label = label,
                    description = "$title · $label",
                    modifier = tileModifier.onPlaced {
                        bounds[index] = Rect(it.positionInParent(), it.size.toSize())
                    }.then(origin.modifier),
                    checked = index == selectedIndex,
                    onClick = { origin.change { onSelect(index) } },
                )
            }
            if (maxWidth >= cellMin * palette.size + totalSpacing) {
                Row(
                    frame.widthIn(max = maxOf(82.dp, cellMin) * palette.size + totalSpacing).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    palette.indices.forEach { Swatch(it, Modifier.weight(1f)) }
                }
            } else {
                FlowRow(
                    modifier = frame,
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    palette.indices.forEach { Swatch(it, Modifier.width(maxOf(56.dp, cellMin))) }
                }
            }
        }
    }
}

@Composable
private fun PaletteSwatch(
    color: Color,
    label: String,
    description: String,
    modifier: Modifier,
    checked: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = !rememberWenkuAccessibility().decorativeMotion
    WenkuGlassSurface(
        modifier = modifier.semantics(mergeDescendants = true) {
            selected = checked
            stateDescription = if (checked) tr("已选中") else tr("未选中")
            contentDescription = description
        },
        shape = PaperCrystal.Small,
        onClick = onClick,
        blur = 0.dp,
        contentPadding = PaddingValues(4.dp),
        role = Role.RadioButton,
    ) {
        Box(
            Modifier.fillMaxWidth().height(42.dp)
                .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f), PaperCrystal.Micro)
                .padding(2.dp).clip(PaperCrystal.Micro),
        ) {
            Row(Modifier.fillMaxSize()) {
                listOf(color, lerp(colors.surface, color, .48f), lerp(colors.surface, color, .22f)).forEach { tone ->
                    Box(Modifier.fillMaxHeight().weight(1f).background(tone))
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = checked,
                modifier = Modifier.align(Alignment.TopEnd),
                enter = if (reduceMotion) EnterTransition.None else fadeIn() + scaleIn(initialScale = .72f),
                exit = if (reduceMotion) ExitTransition.None else fadeOut() + scaleOut(targetScale = .72f),
            ) {
                Box(
                    Modifier.padding(2.dp).size(18.dp).background(colors.surface, PaperCrystal.Pill),
                    contentAlignment = Alignment.Center,
                ) {
                    WenkuIcon(WenkuSymbol.Check, size = 14.dp, tint = colors.onSurface, entrance = false)
                }
            }
        }
        Text(
            label,
            modifier = Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 2.dp),
            textAlign = TextAlign.Center,
            style = LocalTextStyle.current.merge(MaterialTheme.typography.labelSmall),
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
