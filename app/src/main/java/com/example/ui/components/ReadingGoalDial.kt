package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.minutesValue
import com.example.i18n.tr
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.MintSecondary
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MinGoal = 15
private const val MaxGoal = 480
private const val Step = 15
private const val Stops = (MaxGoal - MinGoal) / Step
private const val Start = 120f
private const val Sweep = 300f
private const val Degrees = Sweep / Stops

internal fun snapGoal(value: Float): Int =
    (value.coerceIn(MinGoal.toFloat(), MaxGoal.toFloat()) / Step).roundToInt() * Step

private fun angle(vector: Offset): Float =
    Math.toDegrees(atan2(vector.y, vector.x).toDouble()).toFloat()

private fun goalAngle(minutes: Int) = Start + (minutes - MinGoal).coerceIn(0, MaxGoal - MinGoal) * Degrees / Step

/** A 60° dead sector separates the two ends. Accumulate *signed* deltas,
 * not an absolute angle modulo 360, so dragging through 12 or 6 o'clock
 * never wraps an eight-hour goal back to fifteen minutes. */
internal class PolarGoalDrag(private var last: Float, initial: Int) {
    private var sweep = ((last - Start + 720f) % 360f).let {
        when {
            it > 330f -> 0f
            it > Sweep -> Sweep
            else -> it
        }
    }
    private var stop = ((snapGoal(initial.toFloat()) - MinGoal) / Step)
    init {
        // Preserve grab offset when the press is on the existing handle.
        if (abs(stop * Degrees - sweep) < Degrees) sweep = stop * Degrees
    }

    fun move(next: Float): Int {
        if (next.isFinite()) {
            val delta = (next - last + 540f) % 360f - 180f
            last = next
            sweep = (sweep + delta).coerceIn(0f, Sweep)
            val slot = sweep / Degrees
            // A small hysteresis band prevents a noisy pointer buzzing between neighbours.
            if (abs(slot - stop) >= .56f) stop = slot.roundToInt().coerceIn(0, Stops)
        }
        return MinGoal + stop * Step
    }
}

@Composable
internal fun ReadingGoalControl(minutes: Int, averageSeconds: Long, onChange: (Int) -> Unit) {
    val saved = minutes.coerceIn(1, MaxGoal)
    var preview by remember(saved) { mutableIntStateOf(-1) }
    val shown = if (preview > 0) preview else saved
    val description = tr("每日目标")
    val value = minutesValue("$shown")
    val haptics = rememberAppHaptics()
    val commit by rememberUpdatedState(onChange)
    val motion = LocalRenderQuality.current.decorativeEffects && LocalWenkuPaneVisible.current &&
        rememberWenkuAccessibility().decorativeMotion
    val input = Modifier.testTag("daily_goal_dial").semantics {
        contentDescription = description
        stateDescription = value
        progressBarRangeInfo = ProgressBarRangeInfo(shown.coerceAtLeast(MinGoal).toFloat(),
            MinGoal.toFloat()..MaxGoal.toFloat(), Stops - 1)
        setProgress { requested ->
            if (!requested.isFinite()) false else {
                val next = snapGoal(requested)
                if (next != saved) commit(next)
                next != saved
            }
        }
    }.pointerInput(saved, haptics) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
            val origin = Offset(size.width * .5f, size.height * .5f)
            val radius = minOf(origin.x, origin.y)
            val start = down.position - origin
            // Leave the centre and the surrounding card to the statistics list.
            if (radius <= 0f || start.getDistance() !in radius * .57f..radius) return@awaitEachGesture
            val drag = PolarGoalDrag(angle(start), saved)
            val ticks = ChartTicks(saved)
            var acquired = false
            try {
                while (true) {
                    val p = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (p.id != down.id || p.isConsumed) break
                    val arm = p.position - origin
                    if (arm.getDistance() !in radius * .28f..radius * 2.1f) break
                    if (!acquired) {
                        if (!p.pressed) break
                        val delta = p.position - down.position
                        if (delta.getDistance() <= viewConfiguration.touchSlop) continue
                        val tangential = abs(start.x * delta.y - start.y * delta.x)
                        val radial = abs(start.x * delta.x + start.y * delta.y)
                        if (tangential < radial * .65f) break
                        acquired = true
                    }
                    p.consume()
                    val next = drag.move(angle(arm))
                    preview = next
                    if (ticks.accept(next, p.uptimeMillis)) haptics.perform(HapticKind.SELECTION)
                    if (!p.pressed) {
                        if (next != saved) commit(next)
                        break
                    }
                }
            } finally {
                preview = -1
            }
        }
    }

    @Composable fun dial() = GoalRing(shown, averageSeconds, preview > 0, motion, input)
    @Composable fun caption() {
        Text(description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, color = MintPrimary)
    }
    @Composable fun stepper() {
        // Paint the superellipse without clipping the touch path to a custom
        // outline. Use the same 48dp control/semantics as calendar navigation.
        val tint = MaterialTheme.colorScheme.onSurface
        val plate = Modifier.background(tint.copy(alpha = .05f), PaperCrystal.Pill)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AppIconButton(
                Icons.Filled.RemoveCircleOutline, tr("减少目标15分钟"),
                { commit(((saved - 1) / Step * Step).coerceAtLeast(MinGoal)) },
                modifier = plate, tint = tint,
                enabled = saved > MinGoal, wenkuSymbol = WenkuSymbol.RemoveCircle,
            )
            AppIconButton(
                Icons.Filled.AddCircleOutline, tr("增加目标15分钟"),
                { commit(((saved / Step + 1) * Step).coerceAtMost(MaxGoal)) },
                modifier = plate, tint = tint,
                enabled = saved < MaxGoal, wenkuSymbol = WenkuSymbol.AddCircle,
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = com.example.ui.adaptive.rememberWindowPosture().isTablet ||
            maxWidth < 208.dp + with(LocalDensity.current) { 94.sp.toDp() }
        if (maxWidth < 208.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                dial(); caption(); stepper()
            }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            dial()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                caption()
                if (narrow) stepper()
            }
            if (!narrow) stepper()
        }
    }
}

@Composable
private fun GoalRing(minutes: Int, averageSeconds: Long, dragging: Boolean, motion: Boolean, modifier: Modifier) {
    val target = goalAngle(minutes)
    val ratio = (averageSeconds / (minutes * 60f)).coerceIn(0f, 1f)
    val phase = if (motion) animateFloatAsState(target,
        spring(dampingRatio = .9f, stiffness = 1250f), label = "goalStop") else rememberUpdatedState(target)
    val halo = if (motion) animateFloatAsState(if (dragging) 1f else 0f,
        spring(dampingRatio = .82f, stiffness = 560f), label = "goalGrip") else null
    val progress = if (motion) animateFloatAsState(ratio, spring(dampingRatio = .95f, stiffness = 610f),
        label = "goalProgress") else rememberUpdatedState(ratio)
    val ink = MintPrimary
    val secondary = MintSecondary
    val gold = MintGold
    val paper = MaterialTheme.colorScheme.surface
    val ring = remember(ink, secondary, gold, paper, phase, halo, progress) {
        Modifier.drawWithCache {
            val r = size.minDimension * .385f
            val inner = size.minDimension * .283f
            val band = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
            val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            val dialStart = Offset(size.width * .5f - r, size.height * .5f - r)
            val dialSize = Size(r * 2f, r * 2f)
            val ringStart = Offset(size.width * .5f - inner, size.height * .5f - inner)
            val ringSize = Size(inner * 2f, inner * 2f)
            val brush = Brush.sweepGradient(listOf(ink, secondary, ink))
            fun point(degrees: Float, radius: Float): Offset {
                val radians = Math.toRadians(degrees.toDouble())
                return Offset(size.width * .5f + radius * cos(radians).toFloat(),
                    size.height * .5f + radius * sin(radians).toFloat())
            }
            val ticks = List(Stops + 1) { point(Start + Degrees * it, r) }
            onDrawBehind {
                val completed = progress.value.coerceIn(0f, 1f)
                drawCircle(ink.copy(alpha = .12f), inner, style = band)
                if (completed > 0f) drawArc(brush, -90f, completed * 360f, false, ringStart, ringSize, style = band)
                drawArc(ink.copy(alpha = .12f), Start, Sweep, false, dialStart, dialSize, style = line)
                val angle = phase.value.coerceIn(Start, Start + Sweep)
                drawArc(secondary, Start, angle - Start, false, dialStart, dialSize, style = line)
                for (i in ticks.indices) {
                    val hour = (i + 1) % 4 == 0
                    drawCircle(if (hour) ink else ink.copy(alpha = .48f),
                        if (hour) 1.6.dp.toPx() else .85.dp.toPx(), ticks[i])
                }
                val tip = point(angle, r)
                val glow = halo?.value?.coerceIn(0f, 1f) ?: 0f
                drawCircle(ink.copy(alpha = .14f + glow * .12f), (6f + glow * 5f).dp.toPx(), tip)
                drawCircle(paper, 5.dp.toPx(), tip)
                drawCircle(if (completed >= 1f) gold else ink, 3.8.dp.toPx(), tip)
            }
        }
    }
    Box(modifier.size(96.dp).then(ring), contentAlignment = Alignment.Center) {
        Text(if (dragging) "${minutes}m" else "${(progress.value.coerceIn(0f, 1f) * 100).roundToInt()}%",
            modifier = Modifier.clearAndSetSemantics { }, fontWeight = FontWeight.Bold,
            fontSize = 11.sp, color = ink, maxLines = 1)
    }
}
