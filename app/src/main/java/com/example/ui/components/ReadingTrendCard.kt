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

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ReadingSession
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import java.util.Calendar

/**
 * 阅读趋势：折线+面积图（周/月/年三档）+ 高峰时段分布（24 小时条形）。
 * 图表用 Canvas 手绘，不引入额外依赖。
 */
@Composable
fun ReadingTrendCard(
    dailyTotals: Map<String, Long>,
    sessions: List<ReadingSession>,
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableIntStateOf(0) } // 0=周 1=月 2=年
    var selectedPoint by remember { mutableIntStateOf(-1) }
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
    val seriesLabel = listOf("近14天", "近30天", "近12个月")[tab]

    val peakFrom = remember(today) { (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -29) } }
    val peak = remember(sessions, today) { peakHourTotals(sessions, peakFrom, today) }
    val peakMaxHour = peak.indices.maxByOrNull { peak[it] }
    val peakTotal = peak.sum()

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 统计卡统一图标语言：36dp 圆形浅底 + 20dp 图标（与本周趋势卡一致）
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = MintPrimary.copy(alpha = 0.12f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.ShowChart,
                            contentDescription = null,
                            tint = MintPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(tr("阅读趋势"), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(tr("时长走势与高峰时段"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(modifier = Modifier.weight(1f))
                SegmentedPillSelector(
                    options = listOf(0 to tr("周"), 1 to tr("月"), 2 to tr("年")),
                    selected = tab,
                    onSelect = { if (tab != it) { selectedPoint = -1; tab = it } },
                    // A7：原固定 150.dp，窄屏 / 大字体下会把标题挤到换行。
                    // 改为"最多 150dp"，空间不足时自动让给标题。
                    modifier = Modifier.widthIn(max = 150.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row {
                Text("阅读时长 · $seriesLabel", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "峰值 ${formatShortDuration(series.maxOfOrNull { it.second } ?: 0)}",
                    fontSize = 11.sp,
                    color = MintPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))

            val maxSeconds = series.maxOfOrNull { it.second } ?: 0L
            val point = series.getOrNull(selectedPoint)
            ChartReadout(point?.let { (date, sec) -> "$date · ${chartDuration(sec)}" }, MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.height(150.dp).padding(end = 8.dp), horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.SpaceBetween) {
                    if (maxSeconds > 0L) {
                        AxisLabel(formatShortDuration(maxSeconds))
                        AxisLabel(formatShortDuration(maxSeconds / 2))
                        AxisLabel("0")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth().height(150.dp)) {
                        TrendLineChart(series, selectedPoint, { selectedPoint = it },
                            Modifier.fillMaxSize().testTag("reading_trend_scrub"))
                        if (maxSeconds <= 0L) {
                            Text(tr("还没有阅读时长——去读一页，让曲线开始生长"),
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
                        text = "高峰 ${peakMaxHour}:00 - ${peakMaxHour + 1}:00",
                        fontSize = 11.sp,
                        color = MintGold,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (peakTotal > 0) {
                ChartReadout(peak.getOrNull(selectedHour)?.let {
                    "$selectedHour:00 – ${selectedHour + 1}:00 · ${chartDuration(it)}"
                }, MaterialTheme.colorScheme.tertiary)
                PeakHoursBars(
                    peak = peak,
                    selectedHour = selectedHour,
                    onSelectHour = { selectedHour = it },
                    modifier = Modifier.fillMaxWidth().height(72.dp).testTag("reading_hour_scrub")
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
private fun ChartReadout(value: String?, ink: Color) {
    // Reserve a line so a tap or scrub never pushes the chart away from the finger.
    Box(Modifier.fillMaxWidth().heightIn(min = 28.dp), contentAlignment = Alignment.Center) {
        if (value != null) Text(value, color = ink, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.background(ink.copy(alpha = .1f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

internal fun chartSlot(x: Float, width: Int, count: Int, bars: Boolean): Int {
    if (width <= 0 || count <= 1 || !x.isFinite()) return 0
    val fraction = (x / width).coerceIn(0f, 1f)
    return if (bars) (fraction * count).toInt().coerceAtMost(count - 1)
    else (fraction * (count - 1)).roundToInt()
}

@Composable
private fun Modifier.chartScrub(
    count: Int, bars: Boolean, selected: Int, description: String,
    select: (Int) -> Unit
): Modifier {
    if (count <= 1) return this
    val latest by rememberUpdatedState(select)
    return semantics {
        stateDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(selected.coerceAtLeast(0).toFloat(), 0f..(count - 1f), count - 2)
        setProgress { value ->
            latest(value.roundToInt().coerceIn(0, count - 1))
            true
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
private fun TrendLineChart(
    series: List<Pair<String, Long>>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    // 复用全软件统一弹簧（AppBottomTabBar/DownloadGlassCard 同款：
    // MediumBouncy + StiffnessMediumLow），选中点切换时做一次扩散脉冲反馈。
    val reduce = com.example.ui.feedback.LocalReduceMotion.current
    val pointPulse = remember { Animatable(0f) }
    LaunchedEffect(selectedIndex, reduce) {
        if (reduce || selectedIndex < 0) { pointPulse.snapTo(1f); return@LaunchedEffect }
        pointPulse.snapTo(0f)
        pointPulse.animateTo(
            1f,
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }
    val maxVal = (series.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
    val primary = MintPrimary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val peakIndex = series.indices.maxByOrNull { series[it].second }

    // 先纸后墨：数据自左向右描绘进场；流畅档直接定格终态
    val lowQuality = LocalRenderQuality.current <= RenderQuality.LOW
    val reveal = remember { Animatable(1f) }
    LaunchedEffect(lowQuality, reduce) {
        if (lowQuality || reduce) {
            reveal.snapTo(1f)
        } else {
            reveal.snapTo(0f)
            reveal.animateTo(1f, tween(700, easing = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)))
        }
    }

    val description = series.getOrNull(selectedIndex)?.let { "${it.first} · ${chartDuration(it.second)}" }
        ?: tr("阅读趋势")
    Canvas(modifier.chartScrub(series.size, false, selectedIndex, description, onSelectIndex)) {
        if (series.size < 2) return@Canvas
        val w = size.width
        val h = size.height
        val topPad = 8.dp.toPx()
        val bottomPad = 8.dp.toPx()

        // 先纸：水平参考网格 + 基线（静态骨架，不参与 reveal）
        for (g in 1..3) {
            val gy = topPad + (h - topPad - bottomPad) * g / 4f
            drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
        }
        drawLine(
            color = gridColor.copy(alpha = gridColor.alpha * 2.2f),
            start = Offset(0f, h - bottomPad),
            end = Offset(w, h - bottomPad),
            strokeWidth = 1f
        )

        val stepX = w / (series.size - 1)
        val points = series.mapIndexed { i, (_, v) ->
            Offset(i * stepX, h - bottomPad - (v.toFloat() / maxVal) * (h - topPad - bottomPad))
        }
        val linePath = Path().apply {
            points.forEachIndexed { i, p ->
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
        }
        val fillPath = Path().apply {
            addPath(linePath)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }

        // 后墨：折线/面积/峰值随 reveal 因果生长（峰值点在描绘经过时才落墨）
        val rv = reveal.value
        clipRect(left = 0f, top = 0f, right = w * rv, bottom = h) {
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(primary.copy(alpha = 0.30f), Color.Transparent)
                )
            )
            drawPath(path = linePath, color = primary, style = Stroke(width = 2.5f))
            peakIndex?.let { pi ->
                drawCircle(MintGold, radius = 7f, center = points[pi])
                drawCircle(Color.White, radius = 3f, center = points[pi])
            }
            if (selectedIndex !in points.indices) {
                drawCircle(primary, radius = 4f, center = points.first())
                drawCircle(primary, radius = 4f, center = points.last())
            }
        }

        // 选中点脉冲：始终即时响应点击（不参与 reveal）
        if (selectedIndex in points.indices) {
            val p = points[selectedIndex]
            drawCircle(
                color = primary.copy(alpha = 0.35f * (1f - pointPulse.value)),
                radius = 5f + 7f * pointPulse.value,
                center = p
            )
            drawCircle(primary, radius = 5f, center = p)
            drawCircle(Color.White, radius = 2f, center = p)
        }
    }
}

@Composable
private fun PeakHoursBars(
    peak: LongArray,
    selectedHour: Int,
    onSelectHour: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val max = (peak.maxOrNull() ?: 1L).coerceAtLeast(1L)
    val description = peak.getOrNull(selectedHour)?.let { "$selectedHour:00 · ${chartDuration(it)}" }
        ?: tr("阅读高峰时段")
    Row(modifier = modifier.chartScrub(peak.size, true, selectedHour, description, onSelectHour),
        verticalAlignment = Alignment.Bottom) {
        for (hour in 0 until 24) {
            val v = peak[hour]
            val ratio = v.toFloat() / max
            val isMax = v > 0 && v == max
            // B4：原先 fillMaxHeight(ratio) 是即时计算，切「周/月/年」时 24 根柱
            // 全部瞬间跳变——与同文件 TrendLineChart 的 reveal 生长动画落差极大。
            // 改为每根柱独立过渡，并按小时错峰 12ms 形成"波浪式"刷新。
            val animatedRatio by animateFloatAsState(
                targetValue = ratio.coerceAtLeast(0.04f),
                animationSpec = tween(
                    durationMillis = 420,
                    delayMillis = hour * 12,
                    easing = FastOutSlowInEasing
                ),
                label = "peakBar_$hour"
            )
            // 选中/峰值高亮也过渡，避免点选小时时颜色硬切
            val barColor by animateColorAsState(
                targetValue = if (selectedHour == hour) {
                    MintGold.copy(alpha = 0.95f)
                } else if (isMax) {
                    MintGold.copy(alpha = 0.65f)
                } else {
                    MintPrimary.copy(alpha = 0.55f)
                },
                animationSpec = tween(260),
                label = "peakColor_$hour"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.BottomCenter
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 0.5.dp)
                        .fillMaxHeight(animatedRatio)
                        .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                        .background(barColor)
                )
            }
        }
    }
}
