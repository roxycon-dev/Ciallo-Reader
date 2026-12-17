package com.example.ui

import com.example.ui.wenku.awaitPaneSelection
import com.example.R
import com.example.i18n.readerStringResource
import com.example.i18n.tr

import com.example.ui.components.ReadingGoalControl
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuIcon
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.pullOutClickable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.Book
import com.example.data.ShelfMembershipAccess
import com.example.data.PublicationIndex
import com.example.data.ReadingRecord
import com.example.data.ReadingSession
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.components.GlassCard
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.components.TabScreenHeader
import com.example.ui.components.rememberHeaderCollapsedSource
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.wenkuPagePart
import com.example.ui.components.ReadingCalendarCard
import com.example.ui.components.ReadingTrendCard
import com.example.ui.components.WeeklyReadingChart
import com.example.ui.components.dailySeries
import com.example.ui.components.dateStrOf
import com.example.ui.components.rememberTodayCalendar
import com.example.ui.components.daysReadBetween
import com.example.ui.components.formatReadDuration
import com.example.ui.components.formatSessionTime
import com.example.ui.components.formatShortDuration
import com.example.ui.components.monthlySeries
import com.example.ui.components.readingRecordsToDailyTotals
import com.example.ui.components.streakEndingAt
import com.example.ui.components.sumSecondsBetween
import com.example.ui.components.todayCalendar
import com.example.ui.components.weekDatesOf
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.MintSecondary
import com.example.ui.theme.glassTitleColor
import com.example.ui.theme.LocalAppBottomInset
import com.example.ui.mascot.MascotSpriteSheet
import java.util.Calendar
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.widthIn
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.design.DesignTokens
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal data class VisibleStatistics(
    val books: List<Book>,
    val records: List<ReadingRecord>,
    val sessions: List<ReadingSession>,
)

/** History is not a PIN surface. Filter before merging by title, resolving remote
 * covers or computing totals. An online title alone cannot prove a public origin. */
internal fun publicStatistics(
    books: List<Book>, records: List<ReadingRecord>, sessions: List<ReadingSession>,
    categories: List<com.example.data.CategoryEntity>, index: PublicationIndex?, favoritesProtected: Boolean,
): VisibleStatistics {
    if (index == null || categories.isEmpty()) return VisibleStatistics(emptyList(), emptyList(), emptyList())
    val policy = ShelfMembershipAccess(categories)
    val visible = books.filter { policy.allows(it) && index.allowsLocal(it.id, it.isComic) }
    val byId = visible.associateBy { it.id }
    val allowUnattributed = !favoritesProtected && !index.hasPrivateCopies && categories.none { it.isProtected }
    fun allowed(id: Int?, title: String): Boolean =
        if (id == null) allowUnattributed else byId[id]?.title == title
    return VisibleStatistics(visible, records.filter { allowed(it.bookId, it.bookTitle) },
        sessions.filter { allowed(it.bookId, it.bookTitle) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatisticsScreen(
    books: List<Book>,
    totalReadTimeSecondsFlow: kotlinx.coroutines.flow.StateFlow<Long>,
    readingRecords: List<ReadingRecord> = emptyList(),
    readingSessions: List<ReadingSession> = emptyList(),
    onGoToShelf: () -> Unit = {},
    onDeleteRecord: (ReadingRecord) -> Unit = {},
    recordCovers: Map<Int, String> = emptyMap(),
    recordBooks: Map<Int, com.example.source.SearchBook> = emptyMap(),
    recordCoverHeaders: Map<Int, Map<String, String>> = emptyMap(),
    onResolveRecordCoverHeaders: (List<ReadingRecord>) -> Unit = {},
    onResolveRecordCovers: (List<ReadingRecord>) -> Unit = {},
    onOpenRecordDetail: (com.example.source.SearchBook) -> Unit = {},
    onOpenBook: (Book) -> Unit = {},
    dailyGoalMinutes: Int = 60,
    onGoalChange: (Int) -> Unit = {},
    /* ── 神回排行榜（紧随核心数据卡片之后） ── */
    godMoments: List<com.example.god.GodMomentEntity> = emptyList(),
    godStyle: com.example.god.GodRankingStyle = com.example.god.GodRankingStyle.PODIUM,
    godGyroEnabled: Boolean = true,
    onGodStyleChange: ((com.example.god.GodRankingStyle) -> Unit)? = null,
    onOpenGodRanking: () -> Unit = {},
    onGodMomentClick: (com.example.god.GodMomentEntity) -> Unit = {},
    onEditGodMoment: (com.example.god.GodMomentEntity) -> Unit = {},
    onDeleteGodMoment: (com.example.god.GodMomentEntity) -> Unit = {},
    plateCategories: List<com.example.data.CategoryEntity> = emptyList(),
    plateIncognito: Boolean = true,
    visibleFavorites: List<com.example.data.favorite.FavoriteEntity> = emptyList(),
    plateEligibleIds: kotlinx.coroutines.flow.Flow<Set<Int>>? = null,
    privacyModel: com.example.MainViewModel? = null,
) {
    val privacy = privacyModel?.privacyModeEnabled?.collectAsState()?.value == true
    val index = if (privacy) privacyModel?.publicationIndex?.collectAsState()?.value else null
    val favoritesProtected = privacy && privacyModel?.favoritesProtected?.collectAsState()?.value == true
    val shown = remember(privacy, books, readingRecords, readingSessions, plateCategories, index, favoritesProtected) {
        if (privacy) publicStatistics(books, readingRecords, readingSessions, plateCategories, index, favoritesProtected)
        else VisibleStatistics(books, readingRecords, readingSessions)
    }
    val totalReadTimeSeconds = if (privacy) remember(shown.records) { shown.records.sumOf { it.durationSeconds } }
        else totalReadTimeSecondsFlow.collectAsStateWithLifecycle().value
    val finishedCount = shown.books.count { it.isFinished }

    // Statistics is not an unlock surface. Never expose a private custom image
    // while Room is loading categories or after the shelf has been relocked.
    val recordShelf = remember(shown.books, plateCategories) {
        if (shown.books.none { it.hasCustomCover }) shown.books else {
            val policy = ShelfMembershipAccess(plateCategories)
            shown.books.map { book ->
                if (book.hasCustomCover && !policy.allows(book)) book.copy(customCoverUri = null) else book
            }
        }
    }

    // Keep custom artwork out of persisted history and remote detail requests.
    // Only an exact, currently visible favorite may override an online record.
    val shownCovers = remember(visibleFavorites, recordBooks, recordCovers, shown.records) {
        val artwork = visibleFavorites.mapNotNull { favorite ->
            favorite.customCoverPath?.takeIf { it.isNotBlank() }?.let {
                (favorite.sourceId to favorite.comicId) to it
            }
        }.toMap()
        if (artwork.isEmpty()) recordCovers else recordCovers.toMutableMap().apply {
            for (record in shown.records) {
                if (record.bookId != null) continue
                val work = recordBooks[record.id] ?: continue
                val id = work.comicId?.takeIf(String::isNotBlank) ?: work.id
                artwork[work.sourceId to id]?.let { put(record.id, it) }
            }
        }
    }

    // 已删除书籍的封面补抓
    val paneLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(shown.records, paneLifecycle) {
        paneLifecycle.awaitPaneSelection()
        onResolveRecordCovers(shown.records)
    }

    LaunchedEffect(shown.records, recordBooks, paneLifecycle) {
        paneLifecycle.awaitPaneSelection()
        onResolveRecordCoverHeaders(shown.records)
    }

    val dailyTotals = remember(shown.records) {
        readingRecordsToDailyTotals(shown.records)
    }

    var selectedDate by remember { mutableStateOf<String?>(null) }

    androidx.compose.runtime.CompositionLocalProvider(
        com.example.ui.components.LocalReadingDay provides rememberTodayCalendar()
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (LocalAppBackgroundActive.current) Color.Transparent
                else MaterialTheme.colorScheme.background
            )
    ) {
        // 滚动联动折叠头部：此前 LazyColumn 无 state 可挂，先补 state（代理B方案挂点）
        val statisticsListState = rememberLazyGridState()
        val statsHeaderCollapsedSource = rememberHeaderCollapsedSource(statisticsListState)
        val calendarYear = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TabScreenHeader(
                    collapsedSource = statsHeaderCollapsedSource, maxWidth = 1120.dp,
                    modifier = Modifier.statusBarsPadding(),
                    title = readerStringResource(R.string.reading_stats),
                    subtitle = "STATISTICS & INSIGHTS",
                    titleColor = glassTitleColor()
                )
            }
        ) { padding ->
            // 性能优化（视觉零变化）：原为普通 Column+verticalScroll，
            // 5 张玻璃卡 + 3 个图表在滚动时全部参与绘制命令录制（低端机卡顿主因）。
            // 改 LazyColumn 后屏幕外的卡片/图表不再组合与绘制，布局顺序间距完全一致。
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val columns = if (maxWidth >= 720.dp && LocalDensity.current.fontScale < 1.3f) 2 else 1
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = statisticsListState,
                modifier = Modifier
                .widthIn(max = if (columns == 2) 1120.dp else AdaptiveSpec.pageContentMaxWidth)
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = DesignTokens.SpacePage),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                // 底部避让放进 contentPadding：contentPadding 区不做裁剪，
                // 卡片滚动到 tab 栏背后时玻璃背景/内容照常渲染（与其他页一致）。
                // A2：原 120.dp magic number → 统一避让值
                contentPadding = PaddingValues(top = 12.dp, bottom = LocalAppBottomInset.current)
            ) {
                if (totalReadTimeSeconds == 0L) {
                    item(key = "stats_empty", span = { GridItemSpan(maxLineSpan) }) {
                        com.example.ui.components.MascotEmptyState(
                            mascotResId = com.example.ui.mascot.MascotSpriteSheet.sadDrawable,
                            title = com.example.i18n.AppLocale.t("「暂无阅读统计记录」"),
                            description = tr("您最近还没有在本软件中阅读过小说哦。Roxy 已经乖乖为您备好了专属书签，快去读一章，开启您的阅读旅程并点亮统计图表吧！"),
                            actionLabel = com.example.i18n.AppLocale.t("立即前往书架阅读"),
                            onActionClick = onGoToShelf,
                            testTagPrefix = "stats_empty_state"
                        )
                    }
                } else {
                    // ---------- 周期总览 ----------
                    item(key = "stats_period", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().wenkuPagePart(1)) {
                            PeriodOverviewCard(
                                dailyTotals = dailyTotals,
                                books = shown.books,
                                plateRecords = shown.records,
                                plateCategories = plateCategories,
                                plateIncognito = plateIncognito,
                                plateEligibleIds = plateEligibleIds,
                                finishedCount = finishedCount,
                                dailyGoalMinutes = dailyGoalMinutes,
                                onGoalChange = onGoalChange
                            )
                        }
                    }

                    item(key = "stats_patterns", span = { GridItemSpan(maxLineSpan) }) {
                        val label = if (com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN)
                            "Reading patterns" else "阅读足迹"
                        WenkuSectionHeader("02", "READING PATTERNS", label)
                    }

                    // ---------- 日历视图 ----------
                    item(key = "stats_calendar", span = { GridItemSpan(if (calendarYear.value) maxLineSpan else 1) }) {
                        Box(Modifier.fillMaxWidth().wenkuPagePart(2)) {
                            ReadingCalendarCard(
                                yearState = calendarYear,
                                dailyTotals = dailyTotals,
                                onDayClick = { selectedDate = it }
                            )
                        }
                    }

                    // ---------- 趋势图表 ----------
                    item(key = "stats_trend", span = { GridItemSpan(if (calendarYear.value) maxLineSpan else 1) }) {
                        Box(Modifier.fillMaxWidth().wenkuPagePart(3)) {
                            ReadingTrendCard(
                                dailyTotals = dailyTotals,
                                sessions = shown.sessions
                            )
                        }
                    }

                    // ---------- 神回排行榜（核心数据卡片之后） ----------
                    item(key = "stats_god_ranking", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().wenkuPagePart(4)) {
                            // A re-lock also disposes the open note/menu and old cover painters.
                            key(godMoments) {
                                com.example.god.GodRankingCard(
                                    moments = godMoments,
                                    style = godStyle,
                                    onStyleChange = onGodStyleChange,
                                    gyroEnabled = godGyroEnabled,
                                    reduceMotion = com.example.god.rememberReduceMotion(),
                                    onOpenAll = onOpenGodRanking,
                                    onItemClick = onGodMomentClick,
                                    onEdit = onEditGodMoment,
                                    onDelete = onDeleteGodMoment,
                                )
                            }
                        }
                    }

                    // ---------- 本周明细（保留原周视图 + 封面轮播/删除） ----------
                    item(key = "stats_weekly_header", span = { GridItemSpan(maxLineSpan) }) {
                        WenkuSectionHeader("03", "READING LOG", com.example.i18n.AppLocale.t("本周阅读明细"))
                    }

                    item(key = "stats_weekly", span = { GridItemSpan(maxLineSpan) }) {
                        // 2026-09-21 修复：原来两处都是无 key 的 remember，只在首次组合算一次 ——
                        // 跨过午夜/跨周后不刷新，“这周过了不重置”。改用跨天自动更新的今天。
                        val todayCal = rememberTodayCalendar()
                        val todayIdx = remember(todayCal) {
                            (todayCal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
                        }
                        val weekDates = remember(todayCal) {
                            weekDatesOf(todayCal).map { dateStrOf(it) }
                        }
                        // 2026-09-21 修复：原实现在本周无任何阅读记录时，把「历史累计总时长」
                        // 整个塞进“今天”那一格（表现为“今天读了 197 分钟，但我根本没看”），
                        // 并凭空把书架第一本书当成今天读的书。这是凭空伪造数据，一律删除：
                        // 没有记录就是 0，空状态交给 WeeklyReadingChart 自己呈现。
                        val recordsByDay = remember(shown.records, weekDates) {
                            com.example.ui.components.readingRecordsForDates(shown.records, weekDates)
                        }
                        val minutesList = remember(recordsByDay, weekDates) {
                            weekDates.map { date ->
                                (recordsByDay[date].orEmpty()
                                    .sumOf { it.durationSeconds } / 60).toInt()
                            }
                        }
                        val booksList = remember(recordsByDay, weekDates) {
                            weekDates.map { date ->
                                val daily = recordsByDay[date].orEmpty()
                                if (daily.isEmpty()) "" else daily.map { it.bookTitle }.distinct().joinToString(", ")
                            }
                        }
                        val dayRecords = remember(recordsByDay, weekDates) {
                            weekDates.map { date ->
                                recordsByDay[date].orEmpty()
                                    .sortedByDescending { it.id }
                                    .let { mergeDuplicateReadingRecords(it) }
                            }
                        }

                        WeeklyReadingChart(
                            minutesPerDay = minutesList,
                            dailyGoalMinutes = dailyGoalMinutes,
                            bookTitlesPerDay = booksList,
                            todayIndex = todayIdx,
                            dayRecords = dayRecords,
                            books = recordShelf,
                            recordCovers = shownCovers,
                            recordBooks = recordBooks,
                            recordCoverHeaders = recordCoverHeaders,
                            onDeleteRecord = onDeleteRecord,
                            onOpenRecordDetail = onOpenRecordDetail,
                            onOpenBook = onOpenBook
                        )
                    }
                }
            }
            }
        }
    }

    }
    selectedDate?.let { date ->
        DayDetailSheet(
            date = date,
            totalSeconds = dailyTotals[date] ?: 0L,
            records = shown.records.filter { it.dateStr == date }.let { mergeDuplicateReadingRecords(it) },
            sessions = shown.sessions.filter { it.dateStr == date }.sortedBy { it.startTimeMs },
            recordCovers = shownCovers,
            recordBooks = recordBooks,
            recordCoverHeaders = recordCoverHeaders,
            books = recordShelf,
            onOpenRecordDetail = onOpenRecordDetail,
            onOpenBook = onOpenBook,
            onDeleteRecord = onDeleteRecord,
            onDismiss = { selectedDate = null }
        )
    }
}

/** 周期总览卡：周/月/年切换、周期时长、日均、同比、目标环、阅读天数/连续天数。 */
@Composable
private fun PeriodOverviewCard(
    dailyTotals: Map<String, Long>,
    books: List<Book>,
    plateRecords: List<ReadingRecord>,
    plateCategories: List<com.example.data.CategoryEntity>,
    plateIncognito: Boolean,
    plateEligibleIds: kotlinx.coroutines.flow.Flow<Set<Int>>?,
    finishedCount: Int,
    dailyGoalMinutes: Int = 60,
    onGoalChange: (Int) -> Unit = {}
) {
    var period by remember { mutableIntStateOf(0) } // 0=周 1=月 2=年
    val today = rememberTodayCalendar()

    val range = remember(period, today) {
        val start: Calendar
        val end = today.clone() as Calendar
        val prevStart: Calendar
        val prevEnd: Calendar
        when (period) {
            0 -> {
                val week = weekDatesOf(today)
                start = week.first().clone() as Calendar
                val prevMonday = (week.first().clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }
                prevStart = prevMonday.clone() as Calendar
                prevEnd = (week.first().clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
            }
            1 -> {
                start = (today.clone() as Calendar).apply {
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                val prevMonthStart = (start.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
                prevStart = prevMonthStart.clone() as Calendar
                prevEnd = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
            }
            else -> {
                start = (today.clone() as Calendar).apply {
                    set(Calendar.MONTH, Calendar.JANUARY); set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                prevStart = (start.clone() as Calendar).apply { add(Calendar.YEAR, -1) }
                prevEnd = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
            }
        }
        PeriodRange(start, end, prevStart, prevEnd)
    }

    val periodTotal = remember(dailyTotals, range) {
        sumSecondsBetween(dailyTotals, range.start, range.end)
    }
    val prevTotal = remember(dailyTotals, range) {
        sumSecondsBetween(dailyTotals, range.prevStart, range.prevEnd)
    }
    val daysInPeriod = remember(range) {
        ((range.end.timeInMillis - range.start.timeInMillis) / 86_400_000L + 1L).toInt().coerceAtLeast(1)
    }
    val avgDaily = periodTotal / daysInPeriod
    val daysRead = remember(dailyTotals, range) {
        daysReadBetween(dailyTotals, range.start, range.end)
    }
    val streak = remember(dailyTotals, today) { streakEndingAt(dailyTotals, today) }
    val deltaPct = remember(periodTotal, prevTotal) {
        when {
            prevTotal <= 0 && periodTotal > 0 -> 100
            prevTotal <= 0 -> 0
            else -> ((periodTotal - prevTotal) * 100 / prevTotal).toInt()
        }
    }
    val animatedPeriodTotal by animateFloatAsState(
        targetValue = periodTotal.toFloat(),
        animationSpec = com.example.ui.feedback.AppMotion.settle(),
        label = "periodTotal"
    )
    val periodName = listOf(com.example.i18n.AppLocale.t("本周"), com.example.i18n.AppLocale.t("本月"), com.example.i18n.AppLocale.t("今年"))[period]
    val prevName = listOf(com.example.i18n.AppLocale.t("上周"), com.example.i18n.AppLocale.t("上月"), com.example.i18n.AppLocale.t("去年"))[period]

    var preview by remember { mutableStateOf(false) }
    if (preview) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val english = com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN
        val report = remember(period, dailyTotals, range, streak, english) {
            readingPlate(period, dailyTotals, range.start, range.end, streak, english)
        }
        ReadingPlatePreview(
            report, books, plateRecords, plateCategories, plateIncognito,
            eligibleIds = plateEligibleIds,
            onClose = { preview = false }, launchChooser = { context.startActivity(it) },
        )
    }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 672.dp && LocalDensity.current.fontScale <= 1.3f &&
                com.example.ui.adaptive.rememberWindowPosture().isTablet
            val periodControlWidth = (maxWidth * .27f).coerceIn(160.dp, 240.dp)
            @Composable fun switchPeriod(modifier: Modifier) {
                SegmentedPillSelector(
                    options = listOf(0 to com.example.i18n.AppLocale.t("周"), 1 to com.example.i18n.AppLocale.t("月"), 2 to com.example.i18n.AppLocale.t("年")),
                    selected = period,
                    onSelect = { period = it },
                    modifier = modifier
                )
            }
            @Composable fun share() {
                WenkuIconButton(
                    Icons.Filled.Share, tr("分享%s阅读报告").format(periodName), { preview = true },
                    wenkuSymbol = WenkuSymbol.Share,
                )
            }
            @Composable fun totals() {
                if (wide) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("阅读总览"), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        switchPeriod(Modifier.width(periodControlWidth))
                        share()
                    }
                } else {
                    WenkuSectionHeader("01", "READING OVERVIEW", tr("阅读总览"), trailing = { share() })
                    Spacer(Modifier.height(6.dp))
                    switchPeriod(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(if (wide) 8.dp else 16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(com.example.i18n.readDurationOf(periodName), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = formatReadDuration(animatedPeriodTotal.toLong()),
                            fontSize = 30.sp,
                            fontFamily = com.example.ui.theme.AppFonts.Serif,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val avgDailyText = if (avgDaily in 1..59) com.example.i18n.AppLocale.t("不足1分钟") else formatShortDuration(avgDaily)
                        val prevText = if (prevTotal <= 0 && periodTotal > 0) com.example.i18n.AppLocale.t("首次记录") else "$deltaPct%"
                        val prevColor = when {
                            prevTotal <= 0 && periodTotal > 0 -> MintGold
                            deltaPct > 0 -> MintPrimary
                            deltaPct < 0 -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MintGold
                        }
                        Text(
                            text = com.example.i18n.dailyAverage(avgDailyText, prevName, prevText),
                            fontSize = 11.sp,
                            color = prevColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    WenkuIcon(WenkuSymbol.Timer, size = 32.dp, tint = MintPrimary, entrance = false)
                }
                if (!wide) Spacer(modifier = Modifier.height(12.dp))
            }
            @Composable fun goals() {
                ReadingGoalControl(dailyGoalMinutes, avgDaily, onGoalChange)

                Spacer(modifier = Modifier.height(if (wide) 8.dp else 14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 16.dp)
                ) {
                    MiniStatCard(
                        icon = { WenkuIcon(WenkuSymbol.Book, size = 18.dp, tint = MintSecondary, entrance = false) },
                        label = if (period == 0) com.example.i18n.AppLocale.t("本周阅读天数") else com.example.i18n.AppLocale.t("周期阅读天数"),
                        value = com.example.i18n.daysCount(daysRead),
                        modifier = Modifier.weight(1f)
                    )
                    MiniStatCard(
                        icon = { WenkuIcon(WenkuSymbol.CheckCircle, size = 18.dp, tint = MintGold, entrance = false) },
                        label = com.example.i18n.AppLocale.t("当前连续"),
                        value = com.example.i18n.daysCount(streak),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            @Composable fun dayStrip() {
                if (period == 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(com.example.i18n.AppLocale.t("本周点亮"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(6.dp))
                        val today = rememberTodayCalendar()
                        val weekDates = remember(today) { weekDatesOf(today).map { dateStrOf(it) } }
                        weekDates.forEach { date ->
                            val lit = (dailyTotals[date] ?: 0L) > 0
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .size(16.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .then(
                                        if (lit) Modifier.background(
                                            Brush.linearGradient(listOf(MintPrimary, MintSecondary))
                                        ) else Modifier
                                    )
                                    .background(
                                        if (!lit) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f) else Color.Transparent
                                    )
                                    .then(
                                        if (!lit) Modifier.border(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                            RoundedCornerShape(5.dp)
                                        ) else Modifier
                                    )
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Text(tr("%d 本藏书 · %d 本读完").format(books.size, finishedCount), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (wide) 12.dp else 20.dp)) {
                if (wide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(.55f)) { totals(); dayStrip() }
                        Column(Modifier.weight(.45f)) { goals() }
                    }
                } else {
                    totals()
                    goals()
                    dayStrip()
                }

                // 数据很少时给一点情感引导，避免页面空洞
                if (periodTotal in 1 until 300) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MintPrimary.copy(alpha = 0.08f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                painter = painterResource(id = MascotSpriteSheet.readingDrawable),
                                contentDescription = null,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    com.example.i18n.periodReadOnly(periodName, formatShortDuration(periodTotal)),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintPrimary
                                )
                                Text(
                                    tr("Roxy 捧着魔法书等你翻开第一页～"),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class PeriodRange(
    val start: Calendar,
    val end: Calendar,
    val prevStart: Calendar,
    val prevEnd: Calendar
)

@Composable
private fun MiniStatCard(
    icon: @Composable () -> Unit,
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    GlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) { icon() }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, fontFamily = com.example.ui.theme.AppFonts.Serif, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** 某天详情：可拖动的阅读明细面板，展示当天书籍时长与阅读时段。 */
@Composable
private fun DayDetailSheet(
    date: String,
    totalSeconds: Long,
    records: List<ReadingRecord>,
    sessions: List<ReadingSession>,
    recordCovers: Map<Int, String>,
    recordBooks: Map<Int, com.example.source.SearchBook>,
    recordCoverHeaders: Map<Int, Map<String, String>>,
    books: List<Book>,
    onOpenRecordDetail: (com.example.source.SearchBook) -> Unit,
    onOpenBook: (Book) -> Unit,
    onDeleteRecord: (ReadingRecord) -> Unit,
    onDismiss: () -> Unit
) {
    WenkuSheetDialog(onDismissRequest = onDismiss) {
        val close = com.example.ui.components.LocalOverlayClose.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 20.dp, bottom = 32.dp)
        ) {
            Text(tr("%s 阅读明细").format(date), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = com.example.i18n.totalOf(formatReadDuration(totalSeconds)),
                fontSize = 13.sp,
                color = MintPrimary,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (records.isEmpty() && sessions.isEmpty()) {
                Text(com.example.i18n.AppLocale.t("这一天没有阅读记录"), fontFamily = com.example.ui.theme.AppFonts.Serif, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            records.forEach { record ->
                val localBook = books.firstOrNull { it.id == record.bookId }
                val recordBook = recordBooks[record.id]?.takeIf { it.sourceId.isNotBlank() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .pullOutClickable(enabled = localBook != null || recordBook != null) {
                            if (localBook != null) close { onOpenBook(localBook) }
                            else if (recordBook != null) close { onOpenRecordDetail(recordBook) }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val cover = localBook?.effectiveCoverUri?.takeIf(String::isNotBlank) ?: recordCovers[record.id]
                    val author = localBook?.author ?: recordBook?.author.orEmpty()
                    com.example.ui.wenku.BookCoverFrame(
                        modifier = Modifier.size(40.dp, 54.dp),
                        reflected = Color(com.example.ui.wenku.coverCloth(record.bookTitle)),
                    ) {
                        if (!cover.isNullOrBlank()) {
                            com.example.ui.components.ReadingRecordCover(
                                cover = cover,
                                sourceId = recordBooks[record.id]?.sourceId,
                                headers = recordCoverHeaders[record.id].orEmpty(),
                                contentDescription = record.bookTitle,
                                modifier = Modifier.fillMaxSize(),
                                fallbackAuthor = author,
                                fallbackTag = "BOOK",
                            )
                        } else {
                            com.example.ui.wenku.EditorialCover(record.bookTitle, author, "BOOK")
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            record.bookTitle,
                            fontFamily = com.example.ui.theme.AppFonts.Serif,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            formatReadDuration(record.durationSeconds),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    PullOutTextButton(onClick = { onDeleteRecord(record) }) {
                        Text(com.example.i18n.AppLocale.t("删除"), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (sessions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(com.example.i18n.AppLocale.t("阅读时段"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                sessions.forEach { session ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            tr("%s 起").format(formatSessionTime(session)),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            formatShortDuration(session.durationSeconds),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * 合并同一天内同一本书的多条阅读记录（本地书按 bookId，在线书按书名），
 * 时长累加、保留第一条的 id，避免周几阅读记录里同一本书重复显示。
 */
private fun mergeDuplicateReadingRecords(records: List<ReadingRecord>): List<ReadingRecord> {
    if (records.size <= 1) return records
    val merged = LinkedHashMap<String, ReadingRecord>()
    for (record in records) {
        val key = record.bookId?.let { "book:$it" } ?: "title:${record.bookTitle}"
        val existing = merged[key]
        if (existing == null) {
            merged[key] = record
        } else {
            merged[key] = existing.copy(durationSeconds = existing.durationSeconds + record.durationSeconds)
        }
    }
    return merged.values.toList()
}

