package com.example.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.ui.components.LocalCardTweaks
import com.example.ui.components.scaledCardCorners
import com.example.ui.components.pullOutClickable
import com.example.ui.components.rememberProgressPhase
import com.example.ui.glasskit.setSquircle
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility

/** One finite sweep per focus entry. Stroke width never participates in field measurement. */
@Composable
internal fun Modifier.searchCrystalEdge(focused: Boolean, accent: Color, twoRows: Boolean = false): Modifier {
    val access = rememberWenkuAccessibility()
    val radius = LocalCardTweaks.current.cornerRadiusDp
    val shape = remember(radius, twoRows) {
        (if (twoRows) PaperCrystal.Panel else PaperCrystal.Pill).scaledCardCorners(radius)
    }
    val animated = access.decorativeMotion && !access.highContrast
    val blend = animateFloatAsState(
        if (focused) 1f else 0f,
        if (!animated) snap() else if (focused) WenkuMotion.enterSpec() else WenkuMotion.contactSpec(),
        label = "searchFocusInk",
    )
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(focused, animated) {
        if (focused && animated) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(WenkuMotion.PAGE_CLOCK_MS, easing = WenkuMotion.plane))
        } else sweep.snapTo(1f)
    }
    return drawWithCache {
        val inset = 1.dp.toPx()
        if (size.minDimension <= 2 * inset) return@drawWithCache onDrawWithContent { drawContent() }
        val area = Size(size.width - 2 * inset, size.height - 2 * inset)
        val corner = shape.topStart.toPx(area, this)
        val edge = Path().apply { setSquircle(area, corner) }
        val track = PathMeasure().apply { setPath(edge, true) }
        val trace = Path()
        val crystal = PaperCrystal.rim(area)
        val rim = Stroke(.95.dp.toPx())
        val line = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
        val glow = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
        onDrawWithContent {
            drawContent()
            val focus = blend.value.coerceIn(0f, 1f)
            translate(inset, inset) {
                drawPath(edge, crystal, style = rim)
                if (focus > 0f) {
                    if (animated) drawPath(edge, accent, alpha = .11f * focus, style = glow)
                    drawPath(edge, accent, alpha = (if (access.highContrast) 1f else .76f) * focus, style = line)
                }
                val t = sweep.value
                if (animated && t in 0f..1f && t < 1f) {
                    // Travel a little beyond both ends so the tail disappears into the rim.
                    val head = t * 1.19f
                    trace.rewind()
                    if (track.getSegment(
                            (head - .19f).coerceAtLeast(0f) * track.length,
                            head.coerceAtMost(1f) * track.length, trace, true,
                        )
                    ) {
                        drawPath(trace, accent, alpha = .26f, style = glow)
                        drawPath(trace, accent, style = line)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchSourceRoller(
    label: String, open: Boolean, onClick: () -> Unit, modifier: Modifier,
) {
    val reduced = rememberWenkuAccessibility().reduceMotion
    val turn = animateFloatAsState(
        if (open) 180f else 0f, if (reduced) snap() else WenkuMotion.spring(), label = "sourceFold",
    )
    val ink = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val select = tr("选择书源")
    Row(
        modifier.heightIn(min = 48.dp).clip(PaperCrystal.Pill)
            .testTag("library_source")
            .semantics { contentDescription = select }
            .pullOutClickable(role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
    ) {
        AnimatedContent(
            targetState = label,
            modifier = Modifier.weight(1f, fill = false),
            transitionSpec = {
                if (reduced) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                else (slideInVertically(tween(230, easing = WenkuMotion.ease)) { it } + fadeIn(tween(160)))
                    .togetherWith(slideOutVertically(tween(180, easing = WenkuMotion.ease)) { -it } + fadeOut(tween(130)))
            },
            contentAlignment = Alignment.CenterStart, label = "sourceRoller",
        ) { name ->
            Text(name, color = ink, fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        WenkuIcon(WenkuSymbol.Down, size = 16.dp, tint = ink, entrance = false, animated = false,
            modifier = Modifier.graphicsLayer { rotationX = turn.value; cameraDistance = 10f * density })
    }
}

/** The handle retracts into the lens, which grows to a travelling arc, on the same 40dp disc. */
@Composable
internal fun SearchScanButton(searching: Boolean, onClick: () -> Unit) {
    val access = rememberWenkuAccessibility()
    val motion = access.decorativeMotion && LocalWenkuPaneVisible.current
    val morph = animateFloatAsState(
        if (searching) 1f else 0f, if (motion) WenkuMotion.enterSpec() else snap(), label = "searchLens",
    )
    val travelling by remember(morph) { derivedStateOf { morph.value > .001f } }
    val phase = rememberProgressPhase(motion && (searching || travelling), 980)
    val label = tr("搜索")
    val ink = MaterialTheme.colorScheme.onPrimary
    Box(
        Modifier.size(48.dp).testTag("library_submit").clip(CircleShape)
            .semantics {
                contentDescription = label
                if (searching) progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }
            .pullOutClickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
            .drawWithCache {
                val pen = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
                onDrawBehind {
                    val f = morph.value.coerceIn(0f, 1f)
                    val radius = (6.5f + 4f * f).dp.toPx()
                    val shift = 1.6.dp.toPx() * (1f - f)
                    val lens = center - Offset(shift, shift)
                    if (f > 0f) drawCircle(ink, radius, lens, alpha = .2f * f, style = pen)
                    drawArc(ink, -90f + phase.value * 360f, 360f - 254f * f, false,
                        topLeft = lens - Offset(radius, radius), size = Size(2 * radius, 2 * radius), style = pen)
                    if (f < 1f) {
                        val h = .7071f * radius
                        val extension = 4.8.dp.toPx() * (1f - f)
                        drawLine(ink, lens + Offset(h, h), lens + Offset(h + extension, h + extension),
                            strokeWidth = pen.width, cap = StrokeCap.Round, alpha = 1f - f)
                    }
                }
            })
    }
}
