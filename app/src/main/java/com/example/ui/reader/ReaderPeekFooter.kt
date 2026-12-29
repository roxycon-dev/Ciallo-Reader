package com.example.ui.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import eu.wewox.pagecurl.page.FlapGeometry
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.example.i18n.tr
import com.example.ui.components.LocalRenderQuality
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlin.math.ceil

/** Two editable rectangles form the thumb's L. Physical handedness never reverses in RTL. */
internal fun oneHandZones(rightHand: Boolean): List<TouchZone> {
    fun zone(id: String, l: Float, t: Float, r: Float, b: Float, tap: TouchAction) =
        TouchZone("oneHand-$id", if (rightHand) l else 1f - r, t,
            if (rightHand) r else 1f - l, b, tap = tap)
    return listOf(
        zone("menu", 0f, 0f, .72f, .74f, TouchAction.CONTROLS),
        zone("back", .72f, 0f, 1f, .32f, TouchAction.PREVIOUS),
        zone("base", 0f, .74f, .72f, 1f, TouchAction.NEXT),
        zone("side", .72f, .32f, 1f, 1f, TouchAction.NEXT),
    )
}

// A rough estimate from the unread fraction, not a measured personal reading speed.
internal fun remainingChapterMinutes(length: Int, progress: Float): Int {
    val read = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    return ceil(length.coerceAtLeast(0).toDouble() * (1.0 - read) / 450.0).toInt()
}

internal fun batteryPercent(intent: Intent?): Int? {
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: return null
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (scale > 0 && level in 0..scale) (level * 100L / scale).toInt() else null
}

@Composable
private fun peekBattery(): Int? {
    val context = LocalContext.current
    var battery by remember(context) { mutableStateOf<Int?>(null) }
    LifecycleStartEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { battery = batteryPercent(intent) }
        }
        val sticky = ContextCompat.registerReceiver(context, receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        battery = batteryPercent(sticky)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return battery
}

private fun Modifier.peekTap(show: (left: Boolean, held: Boolean) -> Unit, release: () -> Unit) =
    semantics(mergeDescendants = true) {
        role = Role.Button
        onClick(label = tr("查看阅读进度")) { show(false, false); true }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val x = down.position.x
            val w = size.width.toFloat()
            if (x !in 0f..w || down.position.y !in 0f..size.height.toFloat()) return@awaitEachGesture
            val left = x < w * .5f
            val corner = minOf(x, w - x) <= minOf(64.dp.toPx(), w * .28f)
            var held = false
            var elapsed = 0L
            try {
                while (true) {
                    val event = if (!corner || held) awaitPointerEvent() else
                        withTimeoutOrNull((140L - elapsed).coerceAtLeast(1L)) { awaitPointerEvent() }
                    if (event == null) {
                        held = true
                        show(left, true)
                        continue
                    }
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed ||
                        (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    elapsed = change.uptimeMillis - down.uptimeMillis
                    if (!change.pressed) {
                        if (change.previousPressed) {
                            change.consume()
                            if (!held && elapsed < viewConfiguration.longPressTimeoutMillis) show(left, false)
                        }
                        break
                    }
                }
            } finally {
                if (held) release()
            }
        }
    }

/** The folio alone participates in measurement; peeking never changes a page break. */
@Composable
internal fun ReaderPeekFooter(
    label: String, ink: Color, enabled: Boolean, chrome: State<Float>,
    chapterIndex: Int, chapterCount: Int, chapterLength: Int, localProgress: () -> Float,
    modifier: Modifier = Modifier, page: NovelPaper? = null,
    chapterComments: (@Composable () -> Unit)? = null,
) {
    val uncovered by remember(chrome) { derivedStateOf { chrome.value <= .01f } }
    val active = enabled && uncovered
    var request by remember(chapterIndex, active) { mutableIntStateOf(0) }
    var left by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val show by rememberUpdatedState<(Boolean, Boolean) -> Unit>({ side, holding ->
        left = side
        held = holding
        request++
    })
    val hide by rememberUpdatedState<() -> Unit>({ request = 0 })
    val current by rememberUpdatedState(localProgress)
    if (request != 0 && !held) LaunchedEffect(request) {
        delay(1_650)
        request = 0
    }
    Box(if (active) Modifier.peekTap({ side, holding -> show(side, holding) }, { hide() }) else Modifier) {
        ReaderFolio(label = label, ink = ink, modifier = modifier,
            progress = { bookReadFraction(chapterIndex, chapterCount, current()) }, chapterComments = chapterComments)
        if (active) {
            val reduced = LocalReduceMotion.current || !LocalRenderQuality.current.enhancedMotion
            val lift = animateFloatAsState(if (request == 0) 0f else 1f,
                if (reduced) snap() else spring(dampingRatio = .79f, stiffness = 840f),
                label = "folio crease")
            val closing by remember(lift) { derivedStateOf { lift.value > .001f } }
            if (request != 0 || closing) {
                Box(Modifier.matchParentSize().wrapContentHeight(Alignment.Bottom, unbounded = true)) {
                    PeekDetails(ink, chapterIndex, chapterCount, chapterLength, current, left, lift, page)
                }
            }
        }
    }
}

/**
 * Reflect the corner triangle about x+y=w+h-lift, exactly 45 degrees. The same
 * reusable normal-offset geometry as a full page turn casts the crease shadow.
 * Only the paper flips; the ink printed on the sheet underneath remains upright.
 */
private fun Modifier.peelCorner(
    left: Boolean, fraction: State<Float>, page: NovelPaper?, ink: Color,
) = drawWithCache {
    val flap = FlapGeometry()
    val paper = page?.base ?: if (ink.luminance() > .45f) Color(0xff1b1916) else Color(0xfffffaf2)
    val under = lerp(paper, ink, .065f)
    val edge = .8.dp.toPx()
    val depth = 3.dp.toPx()
    val w = size.width
    val h = size.height
    val sheen = Brush.linearGradient(
        colors = listOf(ink.copy(alpha = .15f), Color.Transparent, ink.copy(alpha = .11f)),
        start = Offset(w - h, 0f), end = Offset(w, h),
    )
    onDrawWithContent {
        val l = h * fraction.value.coerceIn(0f, 1f)
        if (l < 1f) return@onDrawWithContent
        val bottom = Offset(w - l, h)
        if (!flap.update(Offset(w + h - l, 0f), bottom, w, h, depth)) return@onDrawWithContent
        val side = if (left) -1f else 1f
        val pivot = Offset(w * .5f, 0f)
        withTransform({ scale(side, 1f, pivot) }) {
            clipPath(flap.back) {
                drawRect(under)
                page?.grain?.let { drawRect(it, alpha = page.grainOpacity) }
                withTransform({ scale(side, 1f, pivot) }) { this@onDrawWithContent.drawContent() }
            }
            withTransform({
                scale(-1f, 1f, bottom)
                rotate(-90f, bottom)
            }) {
                drawPath(flap.shadow, Color.Black.copy(alpha = .10f))
                drawPath(flap.back, paper.copy(alpha = .93f))
                clipPath(flap.back) {
                    page?.grain?.let { drawRect(it, alpha = (page.grainOpacity * 1.15f).coerceAtMost(1f)) }
                    drawRect(sheen)
                }
            }
            drawLine(ink.copy(alpha = .26f), bottom, Offset(w, h - l), edge)
        }
    }
}

@Composable
private fun PeekDetails(
    ink: Color, chapterIndex: Int, count: Int, length: Int, progress: () -> Float,
    left: Boolean, lift: State<Float>, page: NovelPaper?,
) {
    val latest by rememberUpdatedState(progress)
    val percent by remember(chapterIndex, count) {
        derivedStateOf { (bookReadFraction(chapterIndex, count, latest()) * 100).toInt() }
    }
    val minutes by remember(length) { derivedStateOf { remainingChapterMinutes(length, latest()) } }
    val battery = peekBattery()?.let { "$it%" } ?: "—"
    Layout(modifier = Modifier.peelCorner(left, lift, page, ink), content = {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = if (left) AbsoluteAlignment.Left else AbsoluteAlignment.Right,
            verticalArrangement = Arrangement.spacedBy(1.dp)) {
            ReaderMinuteClock(ink)
            Text(tr("电量") + " " + battery, color = ink, fontSize = DesignTokens.TypeMicro)
            Text(tr("全书") + " " + percent + "%", color = ink, fontSize = DesignTokens.TypeMicro)
            if (length > 0) {
                Text(
                    formatChapterWordCount(length),
                    color = ink,
                    fontSize = DesignTokens.TypeMicro,
                    style = TextStyle(fontFeatureSettings = READER_FIGURES),
                )
            }
            Text(tr("本章约剩") + " " + minutes + " " + tr("分钟"), color = ink, fontSize = DesignTokens.TypeMicro)
        }
    }) { children, constraints ->
        val width = constraints.maxWidth
        val inset = 11.dp.roundToPx().coerceAtMost(width / 6)
        val text = children.single().measure(Constraints(maxWidth = (width * .66f).toInt()))
        // A rect fits the triangle iff width + height + both insets <= leg.
        val leg = minOf(width, text.width + text.height + 2 * inset + 4.dp.roundToPx())
        layout(width, leg) {
            text.place(if (left) inset else width - inset - text.width, leg - inset - text.height)
        }
    }
}
