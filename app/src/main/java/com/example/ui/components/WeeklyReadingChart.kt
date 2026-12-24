package com.example.ui.components

import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.EditorialCover
import com.example.ui.theme.AppFonts
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.Offset
import com.example.i18n.tr


import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import com.example.ui.feedback.AppMotion
import com.example.ui.wenku.PaperCrystal
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.Book
import com.example.data.ReadingRecord
import com.example.ui.components.AcrylicDialog
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuMotion
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.MintSecondary
import com.example.ui.theme.MintSecondary
import me.trishiraj.shadowglow.consistentShadow
import kotlinx.coroutines.delay

/**
 * Reusable Weekly Reading Duration Bar Chart Component (周一至周日阅读时长统计图)
 *
 * @param minutesPerDay Reading minutes for Monday to Sunday (7 integers, default 0s)
 * @param bookTitlesPerDay Titles of books read on corresponding days (7 strings, default empty)
 * @param todayIndex Index of current day of week (0 = Monday ... 6 = Sunday)
 */
@Composable
fun WeeklyReadingChart(
    minutesPerDay: List<Int> = listOf(0, 0, 0, 0, 0, 0, 0),
    bookTitlesPerDay: List<String> = listOf("", "", "", "", "", "", ""),
    dayRecords: List<List<ReadingRecord>> = emptyList(),
    books: List<Book> = emptyList(),
    recordCovers: Map<Int, String> = emptyMap(),
    recordBooks: Map<Int, com.example.source.SearchBook> = emptyMap(),
    recordCoverHeaders: Map<Int, Map<String, String>> = emptyMap(),
    onDeleteRecord: (ReadingRecord) -> Unit = {},
    onOpenRecordDetail: (com.example.source.SearchBook) -> Unit = {},
    onOpenBook: (Book) -> Unit = {},
    todayIndex: Int = (rememberTodayCalendar().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7,
    modifier: Modifier = Modifier,
    dailyGoalMinutes: Int = 0
) {
    val dayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    val dayNamesShown = dayNames.map { com.example.i18n.weekdayName(it) }
    var selectedDayIndex by remember(todayIndex) { mutableIntStateOf(todayIndex.coerceIn(0, 6)) }
    
    val totalMinutes = remember(minutesPerDay) { minutesPerDay.sum() }
    val maxMinutes = maxOf(1, dailyGoalMinutes, minutesPerDay.maxOrNull() ?: 0)
    val goalInk = MaterialTheme.colorScheme.tertiary
    val chartPrimary = MaterialTheme.colorScheme.primary
    val chartSecondary = MaterialTheme.colorScheme.secondary
    // 本周峰值日（阅读时长最长的一天）：金色强调，让"重点"第一眼可见
    val lowQuality = LocalRenderQuality.current <= RenderQuality.LOW
    // 系统「动画缩放」被关掉 / 开启减少动态效果时也要跳过生长动画：
    // 否则用户眼里动画根本不播，柱子却要等 320+400ms 才定格，看着像"卡了一下"。
    val reduceMotion = LocalReduceMotion.current
    val peakDayIdx = remember(minutesPerDay) {
        minutesPerDay.indices
            .maxByOrNull { minutesPerDay[it] }
            ?.takeIf { minutesPerDay.getOrElse(it) { 0 } > 0 }
    }

    val animateBars = !lowQuality && !reduceMotion
    val entrance = remember { Animatable(if (animateBars) 0f else 1f) }
    LaunchedEffect(animateBars) {
        if (animateBars && entrance.value < 1f) {
            entrance.animateTo(1f, tween(WenkuMotion.ENTER_MS, easing = LinearEasing))
        } else entrance.snapTo(1f)
    }

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = PaperCrystal.Card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            // Header Row: Title & Total Minutes
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = MintPrimary.copy(alpha = 0.12f),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            WenkuIcon(WenkuSymbol.ChartBar, size = 20.dp, tint = MintPrimary, entrance = false)
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = tr("本周阅读趋势"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (dailyGoalMinutes > 0) {
                            Text(
                                text = tr("目标") + " · " + com.example.i18n.minutesValue("$dailyGoalMinutes"),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Surface(
                    shape = PaperCrystal.Pill,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = com.example.i18n.weekMinutes(totalMinutes),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MintPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val split = maxWidth >= 760.dp &&
                    com.example.ui.adaptive.rememberWindowPosture() == com.example.ui.adaptive.WindowPosture.TABLET_LANDSCAPE
                val barHeight = if (split) 148.dp else 100.dp
                val barWidth = if (split) (maxWidth * .038f).coerceIn(32.dp, 40.dp) else 22.dp
                @Composable fun bars() {
                    // Chart Bars Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .drawWithCache {
                                val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                                val y = 24.dp.toPx() + barHeight.toPx() * (1f - dailyGoalMinutes.toFloat() / maxMinutes)
                                onDrawWithContent {
                                    drawContent()
                                    if (dailyGoalMinutes > 0) drawLine(goalInk, Offset(0f, y), Offset(size.width, y),
                                        strokeWidth = 1.dp.toPx(), pathEffect = dash)
                                }
                            },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        dayNamesShown.forEachIndexed { index, dayName ->
                            val mins = minutesPerDay.getOrElse(index) { 0 }
                            val isToday = index == todayIndex
                            val isSelected = index == selectedDayIndex

                            val rawFraction = if (maxMinutes <= 0 || mins <= 0) 0f else (mins.toFloat() / maxMinutes.toFloat()).coerceIn(0.04f, 1f)
                            val animatedRaw = animateFloatAsState(
                                targetValue = rawFraction,
                                animationSpec = tween(if (animateBars) 450 else 0, easing = FastOutSlowInEasing),
                                label = "barValue_$index"
                            )
                            val scaleState = animateFloatAsState(
                                targetValue = if (isSelected) 1.08f else 1.0f,
                                animationSpec = tween(if (animateBars) 150 else 0),
                                label = "barScale"
                            )
                            val from = WenkuMotion.listStart(index)
                            val to = WenkuMotion.listEnd(index)

                            val mutedTrack = MaterialTheme.colorScheme.outlineVariant
                            val barGradient = when {
                                isToday || isSelected -> listOf(chartSecondary, chartPrimary)
                                index == peakDayIdx && mins > 0 -> listOf(MintGold.copy(alpha = 0.80f), MintGold.copy(alpha = 0.50f))
                                mins > 0 -> listOf(
                                    chartSecondary.copy(alpha = 0.65f),
                                    chartPrimary.copy(alpha = 0.45f)
                                )
                                else -> listOf(mutedTrack.copy(alpha = 0.50f), mutedTrack.copy(alpha = 0.25f))
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .pullOutClickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        selectedDayIndex = index
                                    }
                            ) {
                                // 1. Top duration label box aligned at 20.dp height
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(20.dp),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    Text(
                                        text = if (mins > 0) com.example.i18n.minutesShort(mins) else "-",
                                        fontSize = 10.sp,
                                        fontWeight = when {
                                            index == peakDayIdx && mins > 0 -> FontWeight.Bold
                                            isSelected || isToday -> FontWeight.Bold
                                            else -> FontWeight.Normal
                                        },
                                        color = when {
                                            isToday -> MintPrimary
                                            index == peakDayIdx && mins > 0 -> MintGold
                                            isSelected -> MintSecondary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                        },
                                        maxLines = 1,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                // 2. Bar Container using the same height as the goal line
                                Box(
                                    modifier = Modifier
                                        .width(barWidth)
                                        .height(barHeight),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    // Baseline for 0-minute days
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .background(
                                                color = mutedTrack.copy(alpha = 0.50f),
                                                shape = PaperCrystal.Pill
                                            )
                                    )

                                    // Animated bar inside a fixed-height container
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                                .then(
                                                    if (isSelected) {
                                                        Modifier.consistentShadow(
                                                            elevation = 6.dp,
                                                            shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp),
                                                            ambientColor = chartPrimary.copy(alpha = 0.30f),
                                                            spotColor = chartPrimary.copy(alpha = 0.30f)
                                                        )
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .graphicsLayer {
                                                    val phase = ((entrance.value - from) / (to - from)).coerceIn(0f, 1f)
                                                    scaleX = scaleState.value
                                                    scaleY = animatedRaw.value * WenkuMotion.ease.transform(phase)
                                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                                                }
                                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                                .background(brush = Brush.verticalGradient(colors = barGradient))
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                // 3. Day label tag at bottom
                                val dayChipBg by animateColorAsState(
                                    when {
                                        isToday -> MintPrimary
                                        isSelected -> MintSecondary.copy(alpha = 0.18f)
                                        else -> Color.Transparent
                                    },
                                    animationSpec = AppMotion.press(),
                                    label = "weekDayChipBg",
                                )
                                Surface(
                                    shape = PaperCrystal.Small,
                                    color = dayChipBg
                                ) {
                                    Text(
                                        text = dayName,
                                        fontSize = 11.sp,
                                        fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = when {
                                            isToday -> MaterialTheme.colorScheme.onPrimary
                                            isSelected -> MintSecondary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                @Composable fun details() {
                    // Detail Popover Card for Selected Day
                    val selMins = minutesPerDay.getOrElse(selectedDayIndex) { 0 }
                    val selRecords = dayRecords.getOrElse(selectedDayIndex) { emptyList() }
                    val selDayName = dayNamesShown.getOrElse(selectedDayIndex) { "" }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = PaperCrystal.Control,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.48f),
                        border = androidx.compose.foundation.BorderStroke(
                            0.5.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                WenkuIcon(WenkuSymbol.Book, size = 16.dp, tint = MintPrimary, entrance = false)
                                Text(
                                    text = com.example.i18n.dayReadLog(selDayName),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (selMins > 0 && selRecords.isNotEmpty()) {
                                        com.example.i18n.dayRecordSummary(selRecords.size)
                                    } else if (selMins > 0) {
                                        com.example.i18n.tr("自选阅读")
                                    } else {
                                        com.example.i18n.tr("无阅读记录")
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selMins > 0) MintPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Text(
                                text = if (selMins > 0) com.example.i18n.minutesTotal(selMins) else tr("0 分钟"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // 选中日封面轮播：周几阅读记录直接接入漫画封面
                    DayCoverCarousel(
                        records = dayRecords.getOrElse(selectedDayIndex) { emptyList() },
                        books = books,
                        recordCovers = recordCovers,
                        recordBooks = recordBooks,
                        recordCoverHeaders = recordCoverHeaders,
                        onDeleteRecord = onDeleteRecord,
                        onOpenRecordDetail = onOpenRecordDetail,
                        onOpenBook = onOpenBook
                    )
                }
                if (split) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(.6f)) { bars() }
                        Column(Modifier.weight(.4f)) { details() }
                    }
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        bars()
                        Spacer(Modifier.height(16.dp))
                        details()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayCoverCarousel(
    records: List<ReadingRecord>,
    books: List<Book>,
    recordCovers: Map<Int, String>,
    recordBooks: Map<Int, com.example.source.SearchBook>,
    recordCoverHeaders: Map<Int, Map<String, String>>,
    onDeleteRecord: (ReadingRecord) -> Unit,
    onOpenRecordDetail: (com.example.source.SearchBook) -> Unit,
    onOpenBook: (Book) -> Unit
) {
    if (records.isEmpty()) return
    val listState = rememberLazyListState()
    // 5 秒无操作后自动平滑滚动；用户拖动时暂停。
    // 流畅档（渲染画质=低）：关闭自动轮播，只保留手动滑动。
    val carouselAutoScroll = LocalRenderQuality.current > RenderQuality.LOW
    val allowCarousel = carouselAutoScroll && !LocalReduceMotion.current
    LaunchedEffect(records.size, allowCarousel) {
        if (records.size <= 1 || !allowCarousel) return@LaunchedEffect
        while (true) {
            delay(5000)
            if (listState.isScrollInProgress) continue
            val next = (listState.firstVisibleItemIndex + 1) % records.size
            listState.animateScrollToItem(next)
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    LazyRow(
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(records, key = { it.id }) { record ->
            DayCoverCard(
                record = record,
                books = books,
                recordCovers = recordCovers,
                recordBooks = recordBooks,
                recordCoverHeaders = recordCoverHeaders,
                onDeleteRecord = onDeleteRecord,
                onOpenRecordDetail = onOpenRecordDetail,
                onOpenBook = onOpenBook
            )
        }
    }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayCoverCard(
    record: ReadingRecord,
    books: List<Book>,
    recordCovers: Map<Int, String>,
    recordBooks: Map<Int, com.example.source.SearchBook>,
    recordCoverHeaders: Map<Int, Map<String, String>>,
    onDeleteRecord: (ReadingRecord) -> Unit,
    onOpenRecordDetail: (com.example.source.SearchBook) -> Unit,
    onOpenBook: (Book) -> Unit
) {
    val book = books.firstOrNull { it.id == record.bookId }
    val recordBook = recordBooks[record.id]?.takeIf { it.sourceId.isNotBlank() }
    var showMenu by remember { mutableStateOf(false) }
    var showDetail by remember { mutableStateOf(false) }
    val cardCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var menuAnchor by remember { mutableStateOf<Rect?>(null) }
    val remoteCover = recordCovers[record.id] ?: recordBook?.cover
    Column(
        modifier = Modifier
            .width(84.dp)
            .onGloballyPositioned { cardCoordinates[0] = it }
            .pullOutCombinedClickable(
                onClick = {
                    when {
                        book != null -> onOpenBook(book)
                        recordBook != null -> onOpenRecordDetail(recordBook)
                        else -> showDetail = true
                    }
                },
                onLongClick = {
                    menuAnchor = cardCoordinates[0]?.takeIf { it.isAttached }?.boundsInWindow()
                    showMenu = true
                }
            )
    ) {
        BookCoverFrame(Modifier.width(84.dp).height(112.dp)) {
            val path = book?.effectiveCoverUri
            val coverData = remember(path, book?.isCoverValid, remoteCover) {
                when {
                    path.isNullOrBlank() -> remoteCover
                    path.startsWith("content://") -> android.net.Uri.parse(path)
                    book?.isCoverValid == true -> java.io.File(path.removePrefix("file://"))
                    else -> null
                }
            }
            if (coverData != null) {
                ReadingRecordCover(
                    cover = coverData,
                    sourceId = recordBook?.sourceId,
                    headers = recordCoverHeaders[record.id].orEmpty(),
                    contentDescription = record.bookTitle,
                    modifier = Modifier.fillMaxSize(),
                    fallbackAuthor = book?.author ?: recordBook?.author.orEmpty(), fallbackTag = "BOOK"
                )
            } else {
                EditorialCover(record.bookTitle, book?.author ?: recordBook?.author.orEmpty(), "BOOK")
            }
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp),
                shape = PaperCrystal.Pill,
                color = Color.Black.copy(alpha = 0.42f)
            ) {
                Text(
                    // 2026-09-21：原来 (seconds / 60).coerceAtLeast(1) 会把 20 秒
                    // 显示成“1分”——与“没读却 197 分钟”同源的虚报。改用统一格式化，
                    // 不足 1 分钟就显示秒。
                    text = formatShortDuration(record.durationSeconds),
                    fontSize = 9.sp,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = record.bookTitle,
            fontFamily = AppFonts.Serif,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface
        )
    }

    com.example.ui.components.PullOutDropdownMenu(
        expanded = showMenu,
        onDismissRequest = { showMenu = false },
        anchorInWindow = menuAnchor
    ) {
        com.example.ui.components.PullOutDropdownMenuItem(
            text = { Text(tr("前往阅读")) },
            leadingIcon = { com.example.ui.wenku.WenkuIcon(com.example.ui.wenku.WenkuSymbol.Book, entrance = false) },
            enabled = book != null || recordBook != null,
            onClick = com.example.ui.components.paperOpen {
                if (book != null) onOpenBook(book)
                else if (recordBook != null) onOpenRecordDetail(recordBook)
            }
        )
        com.example.ui.components.PullOutDropdownMenuItem(
            text = { Text(tr("阅读详情")) },
            leadingIcon = { com.example.ui.wenku.WenkuIcon(com.example.ui.wenku.WenkuSymbol.Info, entrance = false) },
            onClick = com.example.ui.components.paperOpen { showDetail = true }
        )
        com.example.ui.components.PullOutDropdownMenuItem(
            text = { Text(tr("删除阅读历史"), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { com.example.ui.wenku.WenkuIcon(com.example.ui.wenku.WenkuSymbol.Delete,
                tint = MaterialTheme.colorScheme.error, entrance = false) },
            onClick = com.example.ui.components.paperDismiss { onDeleteRecord(record) }
        )
    }

    if (showDetail) {
        AcrylicDialog(
            onDismissRequest = { showDetail = false },
            title = {
                Text(
                    text = record.bookTitle,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column {
                    Text(com.example.i18n.readDateOf(record.dateStr))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(com.example.i18n.durationOf(formatShortDuration(record.durationSeconds)))
                    if (book == null && recordBook == null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = tr("该书已不在书库中"),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                val closeOverlay = com.example.ui.components.LocalOverlayClose.current
                PullOutTextButton(onClick = { closeOverlay { showDetail = false } }) { Text(tr("关闭")) }
            }
        )
    }
}
