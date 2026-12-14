package com.example.ui.components

import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.example.i18n.tr

import androidx.compose.animation.AnimatedContent
import com.example.ui.components.AppIconButton
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.layout
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import com.example.ui.wenku.WenkuSymbol
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import java.util.Calendar

/**
 * 阅读日历：可横滑的月视图 + 全年周列热力图。月份标签下钻，日期方格打开明细。
 * 点击任意一天回调 dateStr（yyyy-MM-dd）。
 */
@Composable
fun ReadingCalendarCard(
    dailyTotals: Map<String, Long>,
    onDayClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    yearState: androidx.compose.runtime.MutableState<Boolean> =
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
) {
    val today = rememberTodayCalendar()
    val thisMonth = today.get(Calendar.YEAR) * 12 + today.get(Calendar.MONTH)
    // Null follows today. Browsing an earlier month is deliberate and must not
    // be reset by a timezone notification or a midnight while inspecting history.
    var browsing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) }
    val period = browsing ?: thisMonth
    val viewYear = period / 12
    val viewMonth = period % 12
    var showYear by yearState
    var originX by remember { mutableFloatStateOf(.5f) }
    fun choose(next: Int) {
        browsing = next.coerceIn(FirstMonth, LastMonth).takeUnless { it == thisMonth }
    }

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            ReadingPatternHeader(
                title = tr("阅读日历"), icon = WenkuSymbol.Calendar,
                options = listOf(0 to tr("月"), 1 to tr("年")), selected = if (showYear) 1 else 0,
                onSelect = { originX = .5f; showYear = it == 1 }, tag = "reading_calendar_period",
            )

            Spacer(modifier = Modifier.height(8.dp))

            val historical = viewYear != today.get(Calendar.YEAR) ||
                (!showYear && viewMonth != today.get(Calendar.MONTH))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stack = maxWidth < 132.dp + with(LocalDensity.current) { 154.sp.toDp() }
                @Composable fun todayAction() {
                    PullOutTextButton(onClick = { browsing = null }) {
                        Text(tr("回到今天"), fontSize = 12.sp)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconButton(
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = tr("上个月/年"),
                            onClick = {
                                choose(period - if (showYear) 12 else 1)
                            }
                        )
                        Text(
                            text = if (showYear) com.example.i18n.yearLabel("$viewYear") else com.example.i18n.yearMonthLabel("$viewYear", viewMonth + 1),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center
                        )
                        AppIconButton(
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = tr("下个月/年"),
                            onClick = {
                                choose(period + if (showYear) 12 else 1)
                            }
                        )
                        if (historical && !stack) todayAction()
                    }
                    if (historical && stack) todayAction()
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val reduce = !rememberWenkuAccessibility().decorativeMotion ||
                !LocalRenderQuality.current.decorativeEffects || !LocalWenkuPaneVisible.current
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            // 0 denotes the persistent pager, not a specific month. Advancing
            // a page must not create an incoming and an outgoing pager.
            AnimatedContent(
                targetState = if (showYear) viewYear else 0,
                transitionSpec = {
                    val easing = com.example.ui.wenku.WenkuMotion.plane
                    when {
                        reduce -> (EnterTransition.None togetherWith ExitTransition.None).using(null)
                        targetState == 0 || initialState == 0 -> {
                            val intoMonth = targetState == 0
                            val pivot = TransformOrigin(originX, .12f)
                            (scaleIn(tween(290, easing = easing), if (intoMonth) .52f else 1.22f, pivot) +
                                fadeIn(tween(185))) togetherWith
                                (scaleOut(tween(240, easing = easing), if (intoMonth) 1.32f else .66f, pivot) +
                                    fadeOut(tween(145)))
                        }
                        else -> {
                            val direction = if ((targetState > initialState) xor rtl) 1 else -1
                            slideInHorizontally(tween(280, easing = easing)) { it * direction } togetherWith
                                slideOutHorizontally(tween(280, easing = easing)) { -it * direction }
                        }
                    }
                },
                label = "calendarSwitch",
            ) { targetYear ->
                if (targetYear != 0) {
                    YearHeatmap(
                        dailyTotals, targetYear, viewMonth,
                        onDayClick = { if (showYear && targetYear == viewYear) onDayClick(it) },
                        onMonthClick = { month, pivot ->
                            if (showYear && targetYear == viewYear) {
                                originX = pivot
                                choose(targetYear * 12 + month)
                                showYear = false
                            }
                        },
                    )
                } else {
                    MonthBrowser(
                        dailyTotals, period, reduce, rtl,
                        onMonth = { if (!showYear) choose(it) },
                        onDayClick = { if (!showYear) onDayClick(it) },
                    )
                }
            }
        }
    }
}

// Bounded to the 4-digit year accepted by reading-record keys.
private const val FirstMonth = 12
private const val LastMonth = 9999 * 12 + 11

internal fun calendarSwipe(distance: Float, width: Int, density: Float, rtl: Boolean): Int {
    if (!distance.isFinite() || width <= 0 || !density.isFinite() || density <= 0f) return 0
    val threshold = (width * .16f).coerceIn(36f * density, 72f * density)
    if (abs(distance) < threshold) return 0
    return if ((distance < 0f) xor rtl) 1 else -1
}

@Composable
private fun MonthBrowser(
    daily: Map<String, Long>, period: Int, reduce: Boolean, rtl: Boolean,
    onMonth: (Int) -> Unit, onDayClick: (String) -> Unit,
) {
    val select by rememberUpdatedState(onMonth)
    val surface = Modifier.fillMaxWidth().testTag("reading_month_grid")
    if (reduce) {
        // No offscreen grids, inertial animation or delayed snap on low-end hosts.
        Box(surface.pointerInput(period, rtl) {
            var distance = 0f
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onHorizontalDrag = { change, dx -> change.consume(); distance += dx },
                onDragCancel = { distance = 0f },
                onDragEnd = {
                    val delta = calendarSwipe(distance, size.width, density, rtl)
                    if (delta != 0) select(period + delta)
                },
            )
        }) { MonthGrid(daily, period / 12, period % 12, onDayClick) }
        return
    }
    val page = period - FirstMonth
    val pager = rememberPagerState(initialPage = page) { LastMonth - FirstMonth + 1 }
    LaunchedEffect(page, pager) {
        // A user may take over an in-flight arrow animation. Cancel the child
        // scroll, not observation of the page that eventually settles.
        if (page != pager.settledPage) launch {
            if (abs(page - pager.currentPage) <= 1) pager.animateScrollToPage(page)
            else pager.scrollToPage(page)
        }.join()
        snapshotFlow { if (pager.isScrollInProgress) null else pager.currentPage }.collect { settled ->
            if (settled != null && settled != page) select(settled + FirstMonth)
        }
    }
    HorizontalPager(
        state = pager, modifier = surface, verticalAlignment = Alignment.Top,
        flingBehavior = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = .25f),
    ) { index ->
        val month = index + FirstMonth
        MonthGrid(daily, month / 12, month % 12) { date ->
            if (!pager.isScrollInProgress && pager.currentPage == index) onDayClick(date)
        }
    }
}

@Composable
private fun MonthGrid(
    dailyTotals: Map<String, Long>,
    year: Int,
    month: Int,
    onDayClick: (String) -> Unit
) {
    // 2026-09-21：改用跨天自动更新的“今天”，否则 App 跨过午夜后
    // 今日高亮仍停在上一次启动的那一天。
    val todayCal = rememberTodayCalendar()
    val todayStr = remember(todayCal) { dateStrOf(todayCal) }
    val first = remember(year, month, todayCal.timeZone) {
        Calendar.getInstance(todayCal.timeZone).apply {
            set(year, month, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
    val leading = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Mon=0

    // 当月峰值日：金色圆点标记，让"这个月哪天读得最多"一眼可见
    val peakSeconds = remember(dailyTotals, year, month, daysInMonth) {
        (1..daysInMonth)
            .mapNotNull { d -> dailyTotals["%04d-%02d-%02d".format(java.util.Locale.ROOT, year, month + 1, d)] }
            .maxOrNull()
            ?.takeIf { it > 0L }
    }

    Column {
        Row(Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").map { com.example.i18n.weekdayShort(it) }.forEach {
                Text(
                    text = it,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        val rows = (leading + daysInMonth + 6) / 7
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0..6) {
                    val day = r * 7 + col - leading + 1
                    if (day in 1..daysInMonth) {
                        val dateStr = "%04d-%02d-%02d".format(java.util.Locale.ROOT, year, month + 1, day)
                        val seconds = dailyTotals[dateStr] ?: 0L
                        val isToday = dateStr == todayStr
                        DayCell(
                            day = day,
                            date = dateStr,
                            seconds = seconds,
                            isToday = isToday,
                            isPeak = seconds > 0 && seconds == peakSeconds,
                            onClick = { onDayClick(dateStr) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    date: String,
    seconds: Long,
    isToday: Boolean,
    isPeak: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val alpha = heatAlpha(seconds)
    val shape = RoundedCornerShape(8.dp)
    val ink = calendarHeatInk(MintPrimary, MaterialTheme.colorScheme.surface, seconds)
    Box(
        modifier = modifier
            .clickableWithFeedback(onClick = onClick)
            .padding(2.dp)
            // A weighted column has a tight width; aspectRatio can otherwise
            // measure outside a shorter heightIn on wide tablet cells.
            .layout { child, constraints ->
                val height = minOf(constraints.maxWidth, 44.dp.roundToPx())
                    .coerceIn(constraints.minHeight, constraints.maxHeight)
                val slot = child.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(slot.width, slot.height) { slot.placeRelative(0, 0) }
            }
            .clip(shape)
            .background(
                if (seconds > 0) {
                    MintPrimary.copy(alpha = alpha)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                }
            )
            .then(
                if (isToday) {
                    Modifier.border(1.5.dp, MintPrimary, shape)
                } else {
                    Modifier
                }
            )
            .semantics {
                role = androidx.compose.ui.semantics.Role.Button
                contentDescription = date
                stateDescription = formatShortDuration(seconds)
            },
        contentAlignment = Alignment.Center
    ) {
        // 当月峰值日：右上角金色圆点
        if (isPeak) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(MintGold)
            )
        }
        Text(
            text = "$day", fontSize = 12.sp, maxLines = 1,
            fontWeight = if (seconds > 0) FontWeight.Bold else FontWeight.Normal,
            color = if (seconds > 0) ink else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 年视图：GitHub 贡献图布局 —— 列 = 周（约 53 列），行 = 星期（7 行，周一起始）。
 *
 * 为什么重写：原先是「12 行 x 31 列」矩阵，在手机上每一格只有约 9.5dp 宽，
 * 却要塞进 8sp 的日期数字，横轴标签互相挤压重叠、根本看不清写的是什么；
 * 单元格 .height(20.dp) 配 weight(1f)，宽 9.5 高 20 —— 就是「长方形不好看」。
 *
 * 改成周列布局后：
 * - 单元格用 size(cell) 强制正方形，手机上最小 16dp，宽屏自动放大铺满；
 * - 横轴变成「月份」标签（1月…12月），每个横跨约 4 周，宽度足够、看得清；
 * - 窄屏放不下全年时横向滚动，并自动定位到今天所在的周。
 */
@Composable
private fun YearHeatmap(
    dailyTotals: Map<String, Long>,
    year: Int,
    focusMonth: Int,
    onDayClick: (String) -> Unit,
    onMonthClick: (Int, Float) -> Unit,
) {
    // 2026-09-21：改用跨天自动更新的“今天”，否则 App 跨过午夜后
    // 今日高亮仍停在上一次启动的那一天。
    val todayCal = rememberTodayCalendar()
    val todayStr = remember(todayCal) { dateStrOf(todayCal) }
    val heatColor = MintPrimary
    val todayGold = MintGold
    val cellGap = 3.dp
    val minCell = 16.dp          // 手机上保证可点、视觉舒坦的最小边长
    val weekdayLabelWidth = 20.dp

    // 该年全部日期预计算成 (列 x 行) 网格，避免组合期反复创建 Calendar
    val grid = remember(year, todayCal.timeZone) { buildYearGrid(year, todayCal) }

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val weekdayWidthPx = with(LocalDensity.current) { weekdayLabelWidth.roundToPx() }
    val monthLabelHeight = maxOf(48.dp, with(LocalDensity.current) { 18.sp.toDp() + 8.dp })

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val avail = maxWidth - weekdayLabelWidth
        val minStep = minCell + cellGap
        // 宽屏（平板 / 横屏 / 折叠屏展开）：整年铺满，格子自动变大；
        // 窄屏：保持最小边长，横向滚动查看全年。
        // Compute the cell in integer pixels. Rounding every week independently
        // could otherwise push the last week off screen by up to half a column.
        val fitYear = avail >= 620.dp
        val cell = if (fitYear) with(LocalDensity.current) {
            ((avail.roundToPx() + cellGap.roundToPx()) / grid.columns - cellGap.roundToPx())
                .coerceAtLeast(1).toDp()
        } else minStep - cellGap

        // Keep the source month stationary while the incoming grid zooms from its label.
        val initialMonth = remember(year) { (focusMonth - 1).coerceAtLeast(0) }
        val months = androidx.compose.foundation.lazy.rememberLazyListState(initialMonth)
        LaunchedEffect(year, initialMonth, fitYear) { months.scrollToItem(if (fitYear) 0 else initialMonth) }
        val emptyColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .10f)

        Column {
            Row {
                // 左侧星期标签：只标 一/三/五/日，避免小屏挤成一团
                Column(verticalArrangement = Arrangement.spacedBy(cellGap)) {
                    Spacer(Modifier.height(monthLabelHeight))
                    for (r in 0..6) {
                        Box(
                            modifier = Modifier.height(cell),
                            contentAlignment = Alignment.Center
                        ) {
                            if (r == 0 || r == 2 || r == 4 || r == 6) {
                                Text(
                                    text = com.example.i18n.weekdayShort(WEEKDAY_LABELS[r]),
                                    fontSize = 9.sp,
                                    lineHeight = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.width(weekdayLabelWidth)
                                )
                            }
                        }
                    }
                }

                // Group consecutive week columns under one real 48dp header.
                // Only visible months are composed, with day actions kept separate.
                androidx.compose.foundation.lazy.LazyRow(
                    modifier = Modifier.weight(1f).testTag("reading_year_heatmap"),
                    state = months,
                    horizontalArrangement = Arrangement.spacedBy(cellGap),
                ) {
                    items(12, key = { it }) { month ->
                        val start = grid.monthStartColumn[month]
                        val end = grid.monthStartColumn.getOrNull(month + 1) ?: grid.columns
                        val caption = com.example.i18n.yearMonthLabel("$year", month + 1)
                        val monthWidth = cell * (end - start) + cellGap * (end - start - 1)
                        Column(if (fitYear) Modifier.width(monthWidth) else Modifier.width(IntrinsicSize.Max),
                            verticalArrangement = Arrangement.spacedBy(cellGap)) {
                            Box(Modifier.fillMaxWidth().height(monthLabelHeight)
                                .testTag("year_month_${month + 1}")
                                .clip(RoundedCornerShape(10.dp))
                                .semantics { contentDescription = caption }
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                    val info = months.layoutInfo
                                    val item = info.visibleItemsInfo.firstOrNull { it.index == month }
                                    val pivot = if (item == null) .5f else calendarDrillOrigin(
                                        item.offset, item.size, info.viewportEndOffset, weekdayWidthPx, rtl,
                                    )
                                    onMonthClick(month, pivot)
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(com.example.i18n.monthName(month + 1),
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, color = MaterialTheme.colorScheme.primary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                                for (col in start until end) {
                                    val days = remember(grid, col) { List(7) { grid.cellDate(col, it) } }
                                    Column(
                                        Modifier.drawWithCache {
                                            val side = cell.roundToPx().toFloat()
                                            val stride = side + cellGap.roundToPx()
                                            val radius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
                                            val square = androidx.compose.ui.geometry.Size(side, side)
                                            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx())
                                            val colors = days.map { date ->
                                                val seconds = dailyTotals[date] ?: 0L
                                                if (seconds > 0) heatColor.copy(alpha = heatAlpha(seconds)) else emptyColor
                                            }
                                            onDrawBehind {
                                                days.forEachIndexed { row, date ->
                                                    if (date != null) {
                                                        val origin = androidx.compose.ui.geometry.Offset(0f, row * stride)
                                                        drawRoundRect(colors[row], origin, square, radius)
                                                        if (date == todayStr) drawRoundRect(todayGold, origin, square, radius, style = stroke)
                                                    }
                                                }
                                            }
                                        },
                                        verticalArrangement = Arrangement.spacedBy(cellGap)
                                    ) {
                                        days.forEach { date ->
                                            if (date == null) Spacer(Modifier.requiredSize(cell))
                                            else {
                                                val duration = formatShortDuration(dailyTotals[date] ?: 0L)
                                                Box(Modifier.requiredSize(cell).testTag("year_heat_cell")
                                                    .semantics { contentDescription = "$date $duration" }
                                                    .clickable(interactionSource = null, indication = null,
                                                        role = androidx.compose.ui.semantics.Role.Button) { onDayClick(date) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 图例
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("少"), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HEAT_LEVELS.forEach { a ->
                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MintPrimary.copy(alpha = a))
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(tr("多"), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun calendarDrillOrigin(offset: Int, width: Int, viewport: Int, leading: Int, rtl: Boolean): Float {
    if (width <= 0 || viewport <= 0 || leading < 0) return .5f
    val a = offset.coerceIn(0, viewport)
    val b = (offset.toFloat() + width).coerceIn(0f, viewport.toFloat())
    val center = (leading + (a + b) / 2f) / (leading.toFloat() + viewport)
    return if (rtl) 1f - center else center
}

private val WEEKDAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

/** 年视图网格：列 = 周，行 = 星期（周一起始）。 */
private class YearGrid(
    val columns: Int,
    val monthStartColumn: IntArray
) {
    private val cells: Array<String?> = arrayOfNulls(columns * 7)

    fun put(index: Int, value: String) {
        cells[index] = value
    }

    fun cellDate(col: Int, row: Int): String? {
        val i = col * 7 + row
        return if (i in cells.indices) cells[i] else null
    }
}

private fun buildYearGrid(year: Int, today: Calendar): YearGrid {
    val first = Calendar.getInstance(today.timeZone).apply {
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, Calendar.JANUARY)
        set(Calendar.DAY_OF_MONTH, 1)
    }
    val jan1Dow = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Mon=0
    val daysInYear = first.getActualMaximum(Calendar.DAY_OF_YEAR)
    val columns = (jan1Dow + daysInYear + 6) / 7

    val monthStartColumn = IntArray(12)
    for (m in 0..11) {
        val c = Calendar.getInstance(today.timeZone).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, m)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        monthStartColumn[m] = (jan1Dow + c.get(Calendar.DAY_OF_YEAR) - 1) / 7
    }

    val grid = YearGrid(columns, monthStartColumn)
    val c = Calendar.getInstance(today.timeZone).apply {
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, Calendar.JANUARY)
        set(Calendar.DAY_OF_MONTH, 1)
    }
    for (d in 1..daysInYear) {
        grid.put(
            jan1Dow + d - 1,
            "%04d-%02d-%02d".format(java.util.Locale.ROOT, year, c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        )
        c.add(Calendar.DAY_OF_MONTH, 1)
    }
    return grid
}

/**
 * 分钟数 -> 颜色 alpha（0/1-9/10-29/30-59/60+）。
 *
 * 2026-09-21 调整：最低档原本只有 0.2，在浅色卡片上几乎看不出是绿色，
 * “读了 5 分钟”和“没读”在视觉上分不开 —— 这也是年视图看起来一片空白的原因之一。
 * 对照 GitHub 贡献图的最低档（明显的浅绿），把四档整体抬到 0.32/0.52/0.72/0.95，
 * 保证最低档也与空格子的灰底有清晰区分。
 */
internal fun calendarHeatInk(heat: Color, paper: Color, seconds: Long): Color {
    val background = heat.copy(alpha = heatAlpha(seconds)).compositeOver(paper)
    return com.example.ui.theme.legibleThemeInk(Color.Black, Color.White, background, 0f)
}

internal fun heatAlpha(seconds: Long): Float = when {
    seconds <= 0 -> 0f
    seconds < 600 -> HEAT_LEVELS[0]
    seconds < 1800 -> HEAT_LEVELS[1]
    seconds < 3600 -> HEAT_LEVELS[2]
    else -> HEAT_LEVELS[3]
}

/**
 * 四档热力 alpha（由浅到深）。格子配色与底部图例共用同一份数据，
 * 避免以前那种“图例写死 0.2/0.4/0.65/0.9、格子另算”导致图例和实际颜色对不上的问题。
 */
private val HEAT_LEVELS = listOf(0.32f, 0.52f, 0.72f, 0.95f)
