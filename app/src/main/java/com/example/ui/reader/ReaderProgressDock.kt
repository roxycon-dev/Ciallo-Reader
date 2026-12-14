package com.example.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.ui.components.LocalRenderQuality
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.wenkuBlockPointer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Read only on opening. No layout-state writes or extra composition on ordinary turns. */
internal class ReaderPageSlot {
    var viewport: LayoutCoordinates? = null
    var body: LayoutCoordinates? = null
    fun bounds(): IntRect? {
        val parent = viewport?.takeIf { it.isAttached } ?: return null
        val page = body?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 } ?: return null
        return IntRect(parent.localPositionOf(page, Offset.Zero).round(), page.size)
    }
}

internal fun scrubberEntryLabel() =
    if (AppLocale.language == AppLanguage.EN) "Browse pages" else "快速翻页"

internal fun previewLabel(position: Float, pages: Int): String {
    val f = position.coerceIn(0f, 1f)
    val value = if (pages > 1) ((pages - 1) * f).roundToInt() + 1 else (f * 100).roundToInt()
    return if (AppLocale.language == AppLanguage.EN) {
        if (pages > 1) "Page $value / $pages" else "Chapter · $value%"
    } else {
        if (pages > 1) "本章第 $value / $pages 页" else "本章 · $value%"
    }
}

/** Lock once to the dominant axis. A seek cannot turn into a carousel halfway through. */
@Composable
internal fun Modifier.openScrubberOnLift(enabled: Boolean, open: () -> Unit): Modifier {
    val latest by rememberUpdatedState(open)
    if (!enabled) return this
    return pointerInput(Unit) {
        val threshold = 32.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || currentEvent.changes.size != 1) return@awaitEachGesture
            var owns = false
            while (true) {
                val p = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (p.id != down.id || p.isConsumed) break
                val delta = p.position - down.position
                if (!owns) {
                    val slop = viewConfiguration.touchSlop
                    if (maxOf(abs(delta.x), abs(delta.y)) <= slop) {
                        if (!p.pressed) break
                        continue
                    }
                    if (-delta.y <= slop || -delta.y < 1.2f * abs(delta.x)) break
                    owns = true
                }
                val up = p.changedToUp()
                p.consume()
                if (!p.pressed) {
                    if (up && -delta.y >= threshold) latest()
                    break
                }
            }
        }
    }
}

/** One physical surface, with fixed touch bounds. Only its painted rim and two layers morph.
 * Preview changes update a single text node, not one transition per integer page. */
@Composable
internal fun ReaderProgressDock(
    preview: String?, paper: Color, outline: Color, ink: Color,
    content: @Composable RowScope.() -> Unit,
) {
    val simple = LocalReduceMotion.current || !LocalRenderQuality.current.enhancedMotion
    val active = preview != null
    val phase = animateFloatAsState(if (active) 1f else 0f,
        if (simple) snap() else spring(.92f, 700f), label = "progress readout")
    var last by remember { mutableStateOf("") }
    if (preview != null) SideEffect { last = preview }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).drawWithCache {
        val rim = Stroke(.65.dp.toPx())
        onDrawBehind {
            val t = phase.value.coerceIn(0f, 1f)
            val side = .5.dp.toPx() + minOf(42.dp.toPx(), size.width * .105f) * t
            val top = .5.dp.toPx() + 4.dp.toPx() * t
            val extent = Size((size.width - 2 * side).coerceAtLeast(1f), (size.height - 2 * top).coerceAtLeast(1f))
            val radius = CornerRadius(extent.height / 2f)
            drawRoundRect(paper, Offset(side, top), extent, radius)
            drawRoundRect(outline, Offset(side, top), extent, radius, style = rim)
        }
    }, contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().padding(horizontal = DesignTokens.SpaceComfortable)
            .graphicsLayer {
                val t = phase.value.coerceIn(0f, 1f)
                alpha = (1f - t * 1.6f).coerceAtLeast(0f)
                scaleX = 1f - t * .15f
                translationY = -5.dp.toPx() * t
            }
            .then(if (active) Modifier.clearAndSetSemantics { }.wenkuBlockPointer() else Modifier),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            content = content)
        val fading by remember(phase) { derivedStateOf { phase.value > .01f } }
        if (active || fading) Text(
            preview ?: last, fontSize = DesignTokens.TypeLabel, color = ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(min = 1.dp)
                .padding(horizontal = 40.dp).testTag("reader-drag-preview")
                .then(if (active) Modifier else Modifier.clearAndSetSemantics { })
                .graphicsLayer {
                    val t = phase.value.coerceIn(0f, 1f)
                    alpha = ((t - .24f) / .76f).coerceIn(0f, 1f)
                    translationY = 7.dp.toPx() * (1f - t)
                })
    }
}
