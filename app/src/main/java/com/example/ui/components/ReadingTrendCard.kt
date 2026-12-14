package com.example.ui.components

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import kotlin.math.roundToInt
import com.example.i18n.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.example.ui.wenku.WenkuCountUp
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.onClick
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.rememberWenkuAccessibility
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ReadingSession
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import java.util.Calendar

/** Keep period switches reachable on a 320dp phone and at large type sizes.
 * A horizontal chart label must never squeeze its adjacent controls to zero. */
@Composable
internal fun ReadingPatternHeader(
    title: String, subtitle: String? = null, icon: WenkuSymbol,
    options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit, tag: String,
) {
    val english = com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN
    val density = LocalDensity.current
    val headingWidth = with(density) { (if (english) 154.sp else 104.sp).toDp() + 54.dp }
    val switchWidth = with(density) {
        maxOf(50.dp, (if (english) 68.sp else 38.sp).toDp()) * options.size
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < headingWidth + switchWidth
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = androidx.compose.foundation.shape.CircleShape,
                    color = MintPrimary.copy(alpha = .12f), modifier = Modifier.size(36.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        WenkuIcon(icon, size = 20.dp, tint = MintPrimary, entrance = false)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (subtitle != null) Text(subtitle, fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!stack) SegmentedPillSelector(options, selected, onSelect, Modifier.width(switchWidth).testTag(tag))
            }
            if (stack) {
                Spacer(Modifier.height(6.dp))
                SegmentedPillSelector(options, selected, onSelect, Modifier.fillMaxWidth().testTag(tag))
            }
        }
    }
}

/**
 * 阅读趋势：单调插值曲线+面积图（周/月/年三档）+ 高峰时段分布（24 小时条形）。
 * 图表用 Canvas 手绘，不引入额外依赖。
 */
@Composable
fun ReadingTrendCard(
    dailyTotals: Map<String, Long>,
    sessions: List<ReadingSession>,
    modifier: Modifier = Modifier
) {
    val tablet = com.example.ui.adaptive.rememberWindowPosture().isTablet
    val chartHeight = if (tablet) 180.dp else 150.dp
    var tab by remember { mutableIntStateOf(0) } // 0=周 1=月 2=年
    // Keep the cursor's relative position across unequal period lengths.
    var position by remember { mutableFloatStateOf(-1f) }
    var selectedHour by remember { mutableIntStateOf(-1) }
    val today = rememberTodayCalendar()

    val series = remember(dailyTotals, tab, today) {
        val to = today.clone() as Calendar
        when (tab) {
            0 -> {
                val from = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -13) }
                dailySeries(dailyTotals, from, to)
            }
            1 -> {
                val from = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -29) }
                dailySeries(dailyTotals, from, to)
            }
            else -> monthlySeries(dailyTotals, 12, today)
        }
    }
    val selectedPoint = if (position < 0f || series.isEmpty()) -1
        else (position * series.lastIndex).roundToInt().coerceIn(series.indices)
    val cursor = rememberChartCursor(selectedPoint, series.size)
    val axisWidth = remember { mutableIntStateOf(0) }
    val english = com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN
    val seriesLabel = if (english) listOf("14 days", "30 days", "12 months")[tab]
        else listOf("近14天", "近30天", "近12个月")[tab]

    val peakFrom = remember(today) { (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -29) } }
    val peak = remember(sessions, today) { peakHourTotals(sessions, peakFrom, today) }
    val peakMaxHour = peak.indices.maxByOrNull { peak[it] }
    val peakTotal = peak.sum()

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            ReadingPatternHeader(
                title = tr("阅读趋势"), subtitle = tr("时长走势与高峰时段"), icon = WenkuSymbol.ChartTrend,
                options = listOf(0 to tr("周"), 1 to tr("月"), 2 to tr("年")), selected = tab,
                onSelect = { tab = it }, tag = "reading_trend_period",
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row {
                Text(if (english) "Reading · $seriesLabel" else "阅读时长 · $seriesLabel", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = (if (english) "Peak " else "峰值 ") + formatShortDuration(series.maxOfOrNull { it.second } ?: 0),
                    fontSize = 11.sp,
                    color = MintPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))

            val maxSeconds = series.maxOfOrNull { it.second } ?: 0L
            val point = series.getOrNull(selectedPoint)
            ChartReadout(point, MaterialTheme.colorScheme.primary, cursor, "trend_ticket", axisWidth)
            Row(Modifier.fillMaxWidth()) {
                // Stable x origin while the peak changes between seconds and hours.
                Column(Modifier.width(with(LocalDensity.current) { 51.sp.toDp() + 8.dp })
                    .height(chartHeight).onSizeChanged { axisWidth.intValue = it.width }.padding(end = 8.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.SpaceBetween) {
                    if (maxSeconds > 0L) {
                        AxisLabel(formatShortDuration(maxSeconds))
                        AxisLabel(formatShortDuration(maxSeconds / 2))
                        AxisLabel("0")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth().height(chartHeight)) {
                        TrendLineChart(series, selectedPoint,
                            { position = it.toFloat() / series.lastIndex.coerceAtLeast(1) },
                            Modifier.fillMaxSize().testTag("reading_trend_scrub"), cursor)
                        if (maxSeconds <= 0L) {
                            Text(tr("还没有阅读时长——去读一页，让曲线开始生长"),
                                fontFamily = com.example.ui.theme.AppFonts.Serif,
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center))
                        }
                    }
                    if (series.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            listOf(0, series.size / 2, series.lastIndex).forEach { index ->
                                val date = series[index].first
                                AxisLabel(if (tab == 2) date else date.takeLast(5).replace('-', '/'))
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("阅读高峰时段"), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(modifier = Modifier.weight(1f))
                if (peakTotal > 0 && peakMaxHour != null) {
                    Text(
                        text = (if (english) "" else "高峰 ") + "${peakMaxHour}:00 – ${peakMaxHour + 1}:00",
                        fontSize = 11.sp,
                        color = MintGold,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (peakTotal > 0) {
                ChartReadout(peak.getOrNull(selectedHour)?.let {
                    "$selectedHour:00 – ${selectedHour + 1}:00" to it
                }, MaterialTheme.colorScheme.tertiary,
                    rememberChartCursor(selectedHour, peak.size, bars = true), "hours_ticket")
                PeakHoursBars(
                    peak = peak,
                    selectedHour = selectedHour,
                    onSelectHour = { selectedHour = it },
                    modifier = Modifier.fillMaxWidth().height(if (tablet) 96.dp else 72.dp).testTag("reading_hour_scrub")
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("0", "6", "12", "18", "24 h").forEach { AxisLabel(it) }
                }
            } else {
                Text(
                    text = tr("暂无时段数据（更新后开始记录每次阅读的起止时间）"),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }
    }
}

private fun chartDuration(seconds: Long): String =
    String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)

@Composable
private fun AxisLabel(value: String) {
    Text(value, fontSize = 10.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun rememberChartCursor(index: Int, count: Int, bars: Boolean = false): State<Float> {
    val x = when {
        index !in 0 until count || count == 1 -> .5f
        bars -> (index + .5f) / count
        else -> index.toFloat() / (count - 1)
    }
    return if (index >= 0 && chartMotionEnabled()) {
        animateFloatAsState(x, spring(dampingRatio = .92f, stiffness = 720f, visibilityThreshold = .0001f),
            label = "chartCursor")
    } else rememberUpdatedState(x)
}

internal fun chartTicketLeft(fraction: Float, width: Int, axis: Int, ticket: Int): Int {
    val left = axis.coerceIn(0, width.coerceAtLeast(0))
    val x = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else .5f
    return (left + (width - left) * x - ticket * .5f).roundToInt().coerceIn(0, (width - ticket).coerceAtLeast(0))
}

@Composable
private fun ChartReadout(
    point: Pair<String, Long>?, ink: Color, cursor: State<Float>, tag: String, axis: IntState? = null,
) {
    val animated = chartMotionEnabled()
    val style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "'tnum','lnum'")
    val density = LocalDensity.current
    // A year label is shorter than a date. Reserve identical ticket bounds and
    // room for a 3-digit monthly hour count so clamping at an edge never jumps.
    val measure = rememberTextMeasurer()
    val widths = remember(measure, style, density, tag) {
        val key = if (axis == null) "00:00 – 00:00" else "0000-00-00"
        with(density) {
            fun width(text: String) = measure.measure(text, style = style).size.width.toDp() + 22.dp
            width("$key · 000:00:00") to maxOf(width("$key ·"), width("000:00:00"))
        }
    }
    // Read the spring in placement, not composition; at large font sizes use
    // two lines rather than spanning the full plot and losing cursor movement.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val lines = if (maxWidth < widths.first + 16.dp) 2 else 1
        val ticketWidth = if (lines == 1) widths.first else widths.second
        val reserved = maxOf(28.dp, with(density) { style.lineHeight.toDp() * lines + 8.dp })
        if (point == null) {
            Spacer(Modifier.height(reserved))
        } else {
            val seconds = point.second.coerceAtLeast(0L)
            val duration = if (!animated) chartDuration(seconds) else WenkuCountUp(
                value = seconds.toFloat(), durationMillis = 220, continueFromCurrent = true,
                format = { v -> chartDuration(if (v == seconds.toFloat()) seconds else v.toLong().coerceAtLeast(0L)) },
            )
            Text("${point.first} · $duration", color = ink, style = style,
                textAlign = TextAlign.Center, modifier = Modifier.layout { measurable, constraints ->
                    val child = measurable.measure(constraints)
                    val h = maxOf(child.height, reserved.roundToPx()).coerceAtMost(constraints.maxHeight)
                    layout(constraints.maxWidth, h) {
                        val x = chartTicketLeft(cursor.value, constraints.maxWidth, axis?.intValue ?: 0, child.width)
                        child.place(x, (h - child.height) / 2)
                    }
                }.width(ticketWidth).testTag(tag).background(ink.copy(alpha = .1f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

internal fun chartSlot(x: Float, width: Int, count: Int, bars: Boolean): Int {
    if (width <= 0 || count <= 1 || !x.isFinite()) return 0
    val fraction = (x / width).coerceIn(0f, 1f)
    return if (bars) (fraction * count).toInt().coerceAtMost(count - 1)
    else (fraction * (count - 1)).roundToInt()
}

/** Only a genuine slot change earns a tick; a fast swipe does not run the motor
 * on every pointer sample. A touch always updates the readout, even during cooldown. */
internal class ChartTicks(private var slot: Int) {
    private var last: Long? = null

    fun sync(value: Int) { slot = value }

    fun accept(value: Int, nowMs: Long): Boolean {
        if (value == slot) return false
        slot = value
        if (last?.let { nowMs - it < 42L } == true) return false
        last = nowMs
        return true
    }
}

@Composable
private fun Modifier.chartScrub(
    count: Int, bars: Boolean, selected: Int, description: String,
    select: (Int) -> Unit
): Modifier {
    if (count == 0) return this
    val haptics = rememberAppHaptics()
    val ticks = remember(count, bars) { ChartTicks(selected) }
    SideEffect { ticks.sync(selected) }
    val latest by rememberUpdatedState { value: Int ->
        if (ticks.accept(value, android.os.SystemClock.uptimeMillis())) {
            haptics.perform(HapticKind.SELECTION)
        }
        select(value)
    }
    if (count == 1) return semantics {
        stateDescription = description
        onClick { latest(0); true }
    }.pointerInput(Unit) { detectTapGestures { latest(0) } }
    return semantics {
        stateDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(selected.coerceAtLeast(0).toFloat(), 0f..(count - 1f), count - 2)
        setProgress { value ->
            if (!value.isFinite()) false else {
                latest(value.roundToInt().coerceIn(0, count - 1))
                true
            }
        }
    }.pointerInput(count, bars) {
        detectTapGestures { latest(chartSlot(it.x, size.width, count, bars)) }
    }.pointerInput(count, bars) {
        // Wait for horizontal slop; vertical gestures belong to the Statistics list.
        detectHorizontalDragGestures(
            onDragStart = { latest(chartSlot(it.x, size.width, count, bars)) },
            onHorizontalDrag = { change, _ -> latest(chartSlot(change.position.x, size.width, count, bars)) }
        )
    }
}

@Composable
private fun chartMotionEnabled(): Boolean =
    !LocalReduceMotion.current && LocalWenkuPaneVisible.current &&
        LocalRenderQuality.current > RenderQuality.LOW &&
        rememberWenkuAccessibility().decorativeMotion

/** Geometry is computed for the immutable Room projection and measured viewport,
 * never for a moving finger, selection pulse or animation frame. */
internal fun trendPoints(
    series: List<Pair<String, Long>>, width: Float, height: Float, padding: Float,
): List<Offset> {
    if (series.isEmpty() || width <= 0f || height <= 0f) return emptyList()
    val inset = padding.coerceIn(0f, height / 2f)
    val maximum = series.maxOf { it.second }.coerceAtLeast(1L)
    val span = height - 2 * inset
    return series.mapIndexed { i, point ->
        val x = if (series.size == 1) width / 2f else width * (i.toFloat() / series.lastIndex)
        val ratio = (point.second.toFloat() / maximum).coerceIn(0f, 1f)
        Offset(x, height - inset - ratio * span)
    }
}

/**
 * Monotone cubic Hermite interpolation. Harmonic-mean tangents flatten at local
 * extrema and on plateaus. The Fritsch–Carlson circle bound prevents an interval
 * from inventing a peak or dipping below zero, including very uneven samples.
 */
internal fun trendTangents(points: List<Offset>): FloatArray {
    val m = FloatArray(points.size)
    if (points.size < 2) return m
    val d = FloatArray(points.lastIndex) { i ->
        val x = points[i + 1].x - points[i].x
        if (x > 0f) (points[i + 1].y - points[i].y) / x else 0f
    }
    m[0] = d.first()
    m[m.lastIndex] = d.last()
    for (i in 1 until points.lastIndex) {
        val a = d[i - 1]
        val b = d[i]
        if (a * b > 0f) m[i] = 2f * a * b / (a + b)
    }
    for (i in d.indices) {
        if (d[i] == 0f) {
            m[i] = 0f
            m[i + 1] = 0f
        } else {
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val square = a * a + b * b
            if (square > 9f) {
                val scale = 3f / kotlin.math.sqrt(square)
                m[i] *= scale
                m[i + 1] *= scale
            }
        }
    }
    return m
}

@Composable
internal fun TrendLineChart(
    series: List<Pair<String, Long>>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    cursor: State<Float>? = null,
) {
    val animate = chartMotionEnabled()
    val xPosition = cursor ?: rememberChartCursor(selectedIndex, series.size)
    val controls = remember(series) { ReadingInkMorph.resample(series) }
    val curve = if (animate) remember { TrendInk(controls) }.also { path ->
        LaunchedEffect(controls) { path.moveTo(controls) }
    } else null
    val pointPulse = remember { Animatable(1f) }
    val reveal = remember { Animatable(if (animate) 0f else 1f) }
    if (animate) {
        LaunchedEffect(selectedIndex) {
            if (selectedIndex < 0) return@LaunchedEffect
            pointPulse.snapTo(0f)
            pointPulse.animateTo(1f, spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ))
        }
        LaunchedEffect(Unit) {
            reveal.animateTo(1f, tween(700, easing = CubicBezierEasing(.3f, 0f, .2f, 1f)))
        }
    }
    val primary = MintPrimary
    val peakGold = MintGold
    val paper = MaterialTheme.colorScheme.surface
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .35f)
    val selected = rememberUpdatedState(selectedIndex)
    val ink = remember(series, primary, peakGold, paper, grid, animate, curve, xPosition) {
        Modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val pad = 8.dp.toPx().coerceAtMost(h / 2f)
            val frame = FloatArray(ReadingInkMorph.size)
            var drawnAt = Float.NaN
            val peak = series.indices.maxByOrNull { series[it].second }
                ?.takeIf { series[it].second > 0L }
            val baseline = h - pad
            val rules = List(3) { pad + (h - pad * 2f) * (it + 1) / 4f }
            val line = Path()
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            val crosshair = primary.copy(alpha = .68f)
            val area = Path()
            fun mark(fraction: Float): Offset {
                val x = fraction.coerceIn(0f, 1f)
                return Offset(w * x, pad + (baseline - pad) * ReadingInkMorph.ordinate(frame, x))
            }
            val wash = Brush.verticalGradient(
                listOf(primary.copy(alpha = .26f), primary.copy(alpha = .10f), primary.copy(alpha = 0f)),
                startY = pad, endY = baseline.coerceAtLeast(pad + 1f),
            )
            val stroke = Stroke(width = 1.35.dp.toPx())
            val ruleWidth = .5.dp.toPx().coerceAtLeast(1f)
            val darkRule = grid.copy(alpha = (grid.alpha * 2.2f).coerceAtMost(1f))
            val peakRadius = 3.5.dp.toPx()
            val dot = 2.dp.toPx()
            onDrawBehind {
                if (series.isEmpty() || w <= 0f || h <= 0f) return@onDrawBehind
                val at = curve?.progress ?: 1f
                if (drawnAt != at) {
                    if (curve == null) controls.copyInto(frame) else curve.frame(frame)
                    ReadingInkMorph.trace(frame, line, area, w, pad, baseline)
                    drawnAt = at
                }
                for (y in rules) drawLine(grid, Offset(0f, y), Offset(w, y), ruleWidth)
                drawLine(darkRule, Offset(0f, baseline), Offset(w, baseline), ruleWidth)
                val rv = if (animate) reveal.value else 1f
                val chosen = selected.value
                clipRect(right = w * rv) {
                    if (series.size > 1) {
                        drawPath(area, wash)
                        drawPath(line, primary, style = stroke)
                    }
                    if (chosen !in series.indices) {
                        drawCircle(primary, dot, mark(if (series.size == 1) .5f else 0f))
                        if (series.size > 1) drawCircle(primary, dot, mark(1f))
                    }
                    if (peak != null) {
                        val atPeak = mark(if (series.size == 1) .5f else peak.toFloat() / series.lastIndex)
                        drawCircle(peakGold, peakRadius, atPeak, alpha = at)
                        drawCircle(paper, peakRadius * .43f, atPeak, alpha = at)
                    }
                }
                if (chosen in series.indices) {
                    val p = mark(xPosition.value)
                    drawLine(crosshair, Offset(p.x, pad), Offset(p.x, baseline), ruleWidth, pathEffect = dash)
                    drawLine(crosshair, Offset(0f, p.y), Offset(w, p.y), ruleWidth, pathEffect = dash)
                    val pulse = if (animate) pointPulse.value.coerceIn(0f, 1f) else 1f
                    if (pulse < 1f) drawCircle(
                        primary, radius = dot * (1.25f + 1.75f * pulse),
                        center = p, alpha = .35f * (1f - pulse),
                    )
                    drawCircle(primary, dot * 1.25f, p)
                    drawCircle(paper, dot * .5f, p)
                }
            }
        }
    }
    val description = series.getOrNull(selectedIndex)?.let { "${it.first} · ${chartDuration(it.second)}" }
        ?: tr("阅读趋势")
    Spacer(modifier.chartScrub(series.size, false, selectedIndex, description, onSelectIndex).then(ink))
}

internal fun peakRatios(peak: LongArray): FloatArray {
    val maximum = (peak.maxOrNull() ?: 0L).coerceAtLeast(1L)
    return FloatArray(peak.size) { (peak[it].toFloat() / maximum).coerceIn(.04f, 1f) }
}

/** A single finite clock replaces 24 height and 24 color animators. New totals
 * interpolate from the interrupted frame. Reduced motion doesn't register a clock. */
private class HourInk(initial: FloatArray) {
    private var from = initial
    private var target = initial
    private val progress = Animatable(1f)

    fun ratio(index: Int): Float {
        val total = 420 + (target.size - 1) * 12
        val t = ((progress.value * total - index * 12) / 420f).coerceIn(0f, 1f)
        return from[index] + (target[index] - from[index]) * FastOutSlowInEasing.transform(t)
    }

    suspend fun moveTo(next: FloatArray) {
        if (target.contentEquals(next)) return
        from = FloatArray(next.size) { ratio(it) }
        target = next
        progress.snapTo(0f)
        progress.animateTo(1f, tween(
            durationMillis = 420 + (next.size - 1) * 12,
            easing = androidx.compose.animation.core.LinearEasing,
        ))
    }
}

@Composable
internal fun PeakHoursBars(
    peak: LongArray,
    selectedHour: Int,
    onSelectHour: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val ratios = remember(peak) { peakRatios(peak) }
    val ink = if (chartMotionEnabled()) {
        remember(peak.size) { HourInk(ratios) }.also { bars ->
            LaunchedEffect(ratios) { bars.moveTo(ratios) }
        }
    } else null
    val gold = MintGold
    val primary = MintPrimary
    val selected = rememberUpdatedState(selectedHour)
    val drawing = remember(peak, gold, primary, ink) {
        Modifier.drawWithCache {
            val max = peak.maxOrNull() ?: 0L
            val step = size.width / peak.size.coerceAtLeast(1)
            val bar = (step - 1.dp.toPx()).coerceAtLeast(0f)
            val radius = minOf(2.dp.toPx(), bar / 2f)
            val corner = CornerRadius(radius)
            val highlight = gold.copy(alpha = .95f)
            val peakColor = gold.copy(alpha = .65f)
            val normal = primary.copy(alpha = .55f)
            onDrawBehind {
                val chosen = selected.value
                clipRect {
                    for (hour in peak.indices) {
                        val height = size.height * (ink?.ratio(hour) ?: ratios[hour])
                        val color = when {
                            chosen == hour -> highlight
                            peak[hour] > 0 && peak[hour] == max -> peakColor
                            else -> normal
                        }
                        drawRoundRect(
                            color,
                            topLeft = Offset(step * hour + (step - bar) / 2f, size.height - height),
                            size = Size(bar, height + radius), cornerRadius = corner,
                        )
                    }
                }
            }
        }
    }
    val description = peak.getOrNull(selectedHour)?.let { "$selectedHour:00 · ${chartDuration(it)}" }
        ?: tr("阅读高峰时段")
    Spacer(modifier.chartScrub(peak.size, true, selectedHour, description, onSelectHour).then(drawing))
}
