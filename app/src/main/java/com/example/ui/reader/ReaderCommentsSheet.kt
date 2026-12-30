package com.example.ui.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.comments.ChapterCommentSummary
import com.example.comments.CommentLoginTarget
import com.example.comments.CommentBindingMode
import com.example.comments.ProviderStatus
import com.example.comments.aggregationPriority
import com.example.comments.reviewScoped
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentReplyPage
import com.example.comments.NovelCommentRepository
import com.example.comments.ParagraphCommentSummary
import com.example.comments.isWeReadHighlight
import com.example.i18n.tr
import com.example.source.SourceResult
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.design.DesignTokens
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.launch
import java.text.NumberFormat
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.example.comments.AnchorKind
import com.example.comments.CommentHeat
import com.example.comments.CommentMatcher
import com.example.comments.PillKind
import com.example.comments.QuoteSpan
import com.example.comments.WeReadCommentProvider
import com.example.comments.ResolvedParagraphComments
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.rememberCommentMotion

@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderCommentsSheet(
    repository: NovelCommentRepository, book: ReaderCommentBook, target: CommentSheetTarget, load: ReaderCommentLoad,
    onRefresh: () -> Unit, onBindingChanged: () -> Unit, onMatch: (String?) -> Unit, onClose: () -> Unit,
    onLoginProvider: ((String) -> Unit)? = null,
    isComic: Boolean = false,
    onLocate: ((Int) -> Unit)? = null,
    chapterKey: Int = 0,
) {
    val paragraph = target as? CommentSheetTarget.Paragraph
    var quoteFilter by remember(chapterKey, target) { mutableStateOf(paragraph?.focusQuoteText) }
    val initialTab = (target as? CommentSheetTarget.Chapter)?.initialTab
    var selectedTab by remember(chapterKey, target) { mutableStateOf<ChapterCommentTab?>(null) }
    val bundle = load.comments?.bundle
    val bindingSet = bundle?.bindingSet
    val aggregateMode = repository.isAggregationEnabled() && bindingSet?.mode == CommentBindingMode.AGGREGATE
    val aggregated = bundle?.isAggregated == true || aggregateMode && bindingSet?.effective(true).orEmpty().count {
        repository.isProviderEnabled(it.providerId)
    } >= 2
    val statuses = bundle?.providerStatus.orEmpty()
    val binding = bundle?.binding?.takeIf { it.providerId.isNotBlank() }
    val providerLogin = onLoginProvider?.let { login ->
        (binding?.providerId ?: bundle?.summary?.providerId)?.takeIf { CommentLoginTarget.forProvider(it) != null }?.let { providerId ->
            { login(providerId) }
        }
    }
    val summary = bundle?.summary
    var remoteParagraph by remember(chapterKey, target) { mutableStateOf<ParagraphCommentSummary?>(null) }
    val unanchored = bundle?.unanchoredSummaries.orEmpty()
    val remoteTargets = remember(bundle) {
        unanchored.filter { it.count > 0 && (it.paragraphIndex != null || (it.providerId.ifBlank { summary?.providerId.orEmpty() }) == "zongheng" && it.anchorId != null) }
    }
    val unanchoredThoughts = remember(bundle) {
        val ids = unanchored.mapNotNull { it.anchorId }.toSet()
        (bundle?.sourceSummaries?.values?.flatMap { it.quotedComments } ?: summary?.quotedComments.orEmpty()).filter { it.id in ids }
    }
    val unanchoredCount = (remoteTargets.sumOf { it.count.toLong() } + unanchoredThoughts.size)
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val gallery = remember(bundle) { commentGallery(bundle) }
    val reviewSources = bindingSet?.effective(true).orEmpty().filter { repository.isProviderEnabled(it.providerId) }.reviewScoped()
    val tabSummary = if (aggregated && summary != null) summary.copy(
        chapterCommentCount = bundle?.chapterCommentCount ?: 0,
        bookReviewCount = bundle?.sourceSummaries.orEmpty().values.sumOf { it.bookReviewCount },
    ) else summary
    val tabs = commentTabCounts(tabSummary, isComic, unanchoredCount, gallery.size, reviewSources.isNotEmpty())
    val paragraphBook = paragraph != null && selectedTab == ChapterCommentTab.Book
    var inferredTab by remember(chapterKey, target, bindingSet?.mode,
        binding?.providerId.takeUnless { aggregateMode }) { mutableStateOf<ChapterCommentTab?>(null) }
    val defaultTab = when {
        bindingSet != null && tabSummary?.providerId in setOf("douban", "bangumi", "anilist", "kitsu") &&
            bundle?.sourceSummaries.orEmpty().isEmpty() ->
            ChapterCommentTab.Book
        isComic -> tabs.firstOrNull()?.tab ?: ChapterCommentTab.Chapter
        unanchoredCount > 0 -> ChapterCommentTab.Chapter
        else -> defaultChapterCommentTab(tabSummary)
    }
    LaunchedEffect(defaultTab, summary) {
        if (summary != null && inferredTab == null) inferredTab = defaultTab
    }
    val tab = if (paragraphBook) ChapterCommentTab.Book else if (paragraph != null) ChapterCommentTab.Chapter
        else listOfNotNull(selectedTab, initialTab, inferredTab).firstOrNull { option -> tabs.any { it.tab == option } }
            ?: defaultTab
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val motionSpec = rememberCommentMotion()
    val motion = motionSpec.decorative
    var expanded by remember(chapterKey, target) { mutableStateOf(false) }
    val height = LocalConfiguration.current.screenHeightDp.dp
    val sheetHeight by animateDpAsState(height * if (expanded) .92f else .45f,
        motionSpec.sheetSpring(), label = "comment sheet detent")
    val openCircuits by repository.openCircuitProviders.collectAsStateWithLifecycle()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val revisions by repository.providerRevisions.collectAsStateWithLifecycle()
    val webExpired = repository.weReadProvider?.sessionExpired?.collectAsStateWithLifecycle()?.value == true
    val resolvedParagraph = paragraph?.let { bundle?.paragraphs?.get(it.paragraphIndex) }
    val highlightCount = resolvedParagraph?.highlightCount?.takeIf { it > 0 } ?: resolvedParagraph?.summaries.orEmpty()
        .filter { it.pillKind == PillKind.HIGHLIGHT }.maxOfOrNull { it.count } ?: 0
    val hasParagraphComments = (resolvedParagraph?.commentCount ?: 0) > 0 || resolvedParagraph?.summaries.orEmpty()
        .any { it.pillKind == PillKind.COMMENT && it.providerId != "weread" && it.count > 0 }
    val isWeRead = (summary?.providerId ?: binding?.providerId) == "weread" ||
        aggregated && resolvedParagraph?.refs.orEmpty().any { it.providerId == "weread" }
    val weReadLoggedIn by produceState<Boolean?>(null, repository, revisions["weread"], webExpired, isWeRead) {
        value = if (isWeRead) repository.isProviderLoggedIn("weread") else null
    }
    val stale = if (aggregated) isWeRead && (webExpired || bundle?.sourceSummaries?.get("weread")?.sessionStale == true)
        else bundle?.sessionStale == true || webExpired
    val guestHighlight = paragraph != null && isWeRead && (weReadLoggedIn != true || stale) &&
        (!aggregated || statuses["weread"] == ProviderStatus.LOGIN || highlightCount > 0)
    var emptyRealComments by remember(chapterKey, target, resolvedParagraph?.refs) { mutableStateOf(false) }
    val guestWeRead = guestHighlight && (!aggregated || !hasParagraphComments || emptyRealComments)
    val alternate = remember(guestWeRead, binding, revisions, aggregated) {
        if (!aggregated && guestWeRead && binding?.manual == true) repository.cachedGuestWeReadAlternative(book.title, book.author)
        else null
    }
    val reviewBundle = remember(bundle, guestWeRead) {
        if (guestWeRead && bundle?.summary == null && binding != null) {
            bundle?.copy(summary = ChapterCommentSummary(binding.providerId, binding.providerName,
                binding.remoteBookId, WeReadCommentProvider.PUBLIC_CHAPTER_ID))
        } else bundle
    }
    val focus = remember(bundle, paragraph, quoteFilter, guestWeRead, aggregated, hasParagraphComments) {
        val resolved = paragraph?.let { bundle?.paragraphs?.get(it.paragraphIndex) }
        val span = quoteFilter?.let { selected ->
            resolved?.spans?.firstOrNull { it.key == paragraph?.focusQuoteKey }
                ?: resolved?.spans?.firstOrNull { quoteMatches(it.quoteText, selected) }
        }
        val anchor = span?.let { quote ->
            resolved?.summaries?.firstOrNull { it.anchorId == quote.key.substringBeforeLast(':') }
        }
        val galleryQuote = quoteFilter?.let { quote -> gallery.firstOrNull { quoteMatches(it.text, quote) } }
        val kind = when {
            guestWeRead -> PillKind.HIGHLIGHT
            aggregated && hasParagraphComments -> PillKind.COMMENT
            else -> anchor?.pillKind ?: span?.pillKind ?: resolved?.pillKind ?: PillKind.COMMENT
        }
        val relevant = resolved?.summaries.orEmpty().filter { it.pillKind == kind }
        val count = when {
            span != null && kind == PillKind.HIGHLIGHT -> span.count
            anchor?.pillKind == PillKind.COMMENT && kind == PillKind.COMMENT -> anchor.count
            span?.pillKind == kind -> span.count
            aggregated && kind == PillKind.COMMENT -> resolved?.commentCount ?: 0
            guestWeRead && resolved?.pillKind == PillKind.COMMENT -> resolved.spans.distinctBy { it.key }.sumOf { it.count }
            else -> resolved?.totalCount ?: galleryQuote?.count ?: 0
        }
        val avatars = span?.avatars?.takeIf { it.isNotEmpty() } ?: if (quoteFilter != null) galleryQuote?.avatars.orEmpty()
            else relevant.flatMap { it.quotes.flatMap { quote -> quote.avatars } }.distinct().take(3)
        GalleryQuote(quoteFilter ?: paragraph?.excerpt.orEmpty(), count, avatars,
            paragraph?.paragraphIndex, span?.heat ?: galleryQuote?.heat ?: CommentHeat.HOT, kind)
    }
    val providers = remember(repository, revisions, isComic) {
        repository.providerDescriptors(isComic).filter {
            repository.isProviderEnabled(it.id) && (!isComic || it.id in NovelCommentRepository.COMIC_AUTO_MATCH_PROVIDERS)
        }
    }
    val drawerProviders = if (bindingSet == null) providers else
        (bindingSet.sources.filter { it.providerId.isNotBlank() }.map {
            com.example.comments.CommentProviderDescriptor(it.providerId, it.providerName)
        } + providers.filter { repository.isDiscoveryProvider(it.id, isComic) }).distinctBy { it.id }
    val dotIds = if (aggregated) bindingSet?.effective(true).orEmpty().map { it.providerId }
        .filter(repository::isProviderEnabled).ifEmpty { bundle?.sourceSummaries.orEmpty().keys.toList() }
        else emptyList()
    var showSources by remember(chapterKey, target) { mutableStateOf(false) }
    var switchingTo by remember { mutableStateOf<String?>(null) }
    var failedProvider by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val haptic = rememberCommentHaptic()
    fun setDetent(value: Boolean) {
        if (expanded != value) {
            haptic()
            expanded = value
        }
    }
    fun selectProvider(providerId: String) {
        if (switchingTo != null) return
        haptic()
        switchingTo = providerId
        failedProvider = null
        scope.launch {
            try {
                val saved = bindingSet?.sources?.firstOrNull { it.providerId == providerId }
                if (saved != null) {
                    repository.ensureBindingSet(checkNotNull(bindingSet))
                    if (saved.disabled) repository.setBindingSourceDisabled(book.localBookKey, providerId, false)
                    repository.setBindingMode(book.localBookKey, CommentBindingMode.SINGLE, providerId)
                    selectedTab = null
                    showSources = false
                    onBindingChanged()
                    return@launch
                }
                when (val result = repository.quickSwitchProvider(book.localBookKey, book.title, book.author, providerId, isComic)) {
                    is SourceResult.Success -> {
                        showSources = false
                        if (result.data == null) onMatch(providerId) else {
                            selectedTab = null
                            onBindingChanged()
                        }
                    }
                    is SourceResult.Error -> failedProvider = providerId
                }
            } finally {
                switchingTo = null
            }
        }
    }

    fun selectAggregate() {
        val set = bindingSet ?: return
        scope.launch {
            repository.ensureBindingSet(set)
            repository.setBindingMode(book.localBookKey, CommentBindingMode.AGGREGATE)
            showSources = false
            onBindingChanged()
        }
    }

    PullOutBottomSheet(onDismissRequest = onClose, wideMaxWidth = AdaptiveSpec.sheetMaxWidth, dragHandle = null) {
        Column(Modifier.fillMaxWidth().height(sheetHeight)
            .padding(horizontal = DesignTokens.SpaceLg).padding(bottom = 6.dp)) {
            CommentDetentHandle(expanded, ::setDetent)
            Row(Modifier.fillMaxWidth().padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                if (remoteParagraph != null || paragraphBook) AppIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("返回"),
                    onClick = {
                        remoteParagraph = null
                        selectedTab = null
                    }, modifier = Modifier.size(36.dp))
                Box(Modifier.weight(1f)) {
                    val providerId = binding?.providerId ?: summary?.providerId
                    val providerName = binding?.providerName?.takeIf { it.isNotBlank() } ?: summary?.providerName
                    if (providerId != null && providerName != null) {
                        CommentSourcePill(providerId, providerName, showSources, providerId in openCircuits, motion,
                            dotIds, statuses) {
                            haptic()
                            showSources = !showSources
                        }
                    }
                }
                CommentRefreshButton(load.loading, motion, onRefresh)
                AppIconButton(Icons.Filled.Close, tr("关闭"), onClose, modifier = Modifier.size(36.dp), glyphSize = 19.dp)
            }
            AnimatedVisibility(showSources, enter = if (motion) expandVertically(motionSpec.sheetSpring()) + fadeIn(motionSpec.standard()) else EnterTransition.None,
                exit = if (motion) shrinkVertically(motionSpec.sheetSpring()) + fadeOut(motionSpec.standard()) else ExitTransition.None) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val choices: @Composable () -> Unit = {
                        if (bindingSet != null && repository.isAggregationEnabled()) {
                            SourceChoice(tr("聚合"), providerId = "", selected = aggregateMode, motion = motion,
                                enabled = switchingTo == null, onClick = ::selectAggregate)
                        }
                        for (provider in drawerProviders) {
                            val switching = switchingTo == provider.id
                            val name = if (bindingSet == null) provider.name else shortCommentProvider(provider.id, provider.name)
                            SourceChoice(tr(name), providerId = provider.id,
                                selected = (!aggregateMode && provider.id == binding?.providerId) || switching,
                                loading = switching, enabled = switchingTo == null && repository.isProviderEnabled(provider.id),
                                motion = motion) { selectProvider(provider.id) }
                        }
                        SourceChoice(tr(if (bindingSet == null) "搜索匹配" else "匹配"), enabled = switchingTo == null,
                            motion = motion, search = true) { onMatch(null) }
                    }
                    if (bindingSet != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) { choices() }
                    else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { choices() }
                    failedProvider?.let { failed -> CommentStatus(Icons.Filled.CloudOff, "↻") { selectProvider(failed) } }
                }
            }
            if (paragraph == null && remoteParagraph == null) {
                if (tabs.isNotEmpty()) CommentTabs(tab, tabs, motion) { selectedTab = it }
            }
            AnimatedContent(
                targetState = tab,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                transitionSpec = {
                    if (!motion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    else {
                        val direction = if ((targetState.ordinal > initialState.ordinal) != rtl) 1 else -1
                        (fadeIn(motionSpec.standard()) + slideInHorizontally(motionSpec.emphasized()) { direction * it / 12 }
                            togetherWith fadeOut(motionSpec.standard()) +
                            slideOutHorizontally(motionSpec.standard()) { -direction * it / 12 })
                            .using(SizeTransform(clip = true))
                    }
                },
                label = "comment tab content",
            ) { displayedTab ->
                key(chapterKey, displayedTab, target, remoteParagraph?.let { Triple(it.providerId, it.anchorId, it.paragraphIndex) }) {
                    val remote = remoteParagraph
                    val chapterSheet = paragraph == null && remote == null && displayedTab == ChapterCommentTab.Chapter
                    val staticHighlights = paragraph == null && remote == null && displayedTab == ChapterCommentTab.Highlights
                    val bookView = paragraphBook && displayedTab == ChapterCommentTab.Book
                    val showParagraph = paragraph != null && !bookView && remote == null
                    val showGuest = showParagraph && guestWeRead
                    var selectedScope by remember(quoteFilter) { mutableStateOf<CommentScope?>(null) }
                    val chapterScope = showParagraph && !showGuest && aggregated && selectedScope == CommentScope.Chapter
                    val sentenceAvailable = aggregated && quoteFilter != null && resolvedParagraph?.let {
                        repository.paragraphRefs(it, quoteFilter).any { ref ->
                            !guestHighlight || ref.pillKind == PillKind.COMMENT && statuses[ref.providerId] != ProviderStatus.LOGIN
                        }
                    } == true
                    val sentenceScope = showParagraph && !showGuest && sentenceAvailable &&
                        (selectedScope == null || selectedScope == CommentScope.Sentence)
                    val bookFeed = bookView || showGuest || displayedTab == ChapterCommentTab.Book
                    val loadPage = !staticHighlights && when {
                        bookView -> reviewBundle?.summary != null
                        remote != null -> summary != null
                        showGuest -> reviewBundle?.summary != null && (aggregated || weReadLoggedIn != null || stale)
                        showParagraph -> summary != null
                        chapterSheet -> (tabSummary?.chapterCommentCount ?: 0) > 0 || aggregated && bundle?.sourceSummaries?.isNotEmpty() == true
                        else -> summary != null && tabs.any { it.tab == displayedTab }
                    }
                    val sourceIdentity = if (aggregateMode || aggregated) null else
                        Triple(summary?.providerId, summary?.remoteBookId, summary?.remoteChapterId)
                    val pageKey = listOf(sourceIdentity, if (aggregateMode || aggregated) "aggregate" else "single",
                        showGuest, chapterScope, sentenceScope, quoteFilter.takeIf { sentenceScope },
                        revisions[summary?.providerId ?: binding?.providerId])
                    var providerFilter by remember(pageKey) { mutableStateOf<String?>(null) }
                    var page by remember(pageKey, providerFilter) { mutableStateOf<NovelCommentPage?>(null) }
                    var allCounts by remember(pageKey) { mutableStateOf<Map<String, Int>>(emptyMap()) }
                    var loadingPage by remember(pageKey, providerFilter) { mutableStateOf(false) }
                    var pageError by remember(pageKey, providerFilter) { mutableStateOf(false) }
                    var request by remember(pageKey, providerFilter) { mutableIntStateOf(0) }
                    var cursor by remember(pageKey, providerFilter) { mutableStateOf<String?>(null) }
                    var retryPage by remember(pageKey, providerFilter) { mutableStateOf(false) }
                    val listState = rememberLazyListState()
                    val pageProviders = when {
                        !aggregateMode && !aggregated -> emptySet()
                        bookFeed -> reviewSources.map { it.providerId }.toSet()
                        showParagraph && !chapterScope -> resolvedParagraph?.refs.orEmpty().map { it.providerId }.toSet()
                        else -> bundle?.sourceSummaries.orEmpty().keys.toSet()
                    }
                    val singleSnapshot = summary.takeUnless { aggregateMode || aggregated }
                    if (loadPage) {
                        LaunchedEffect(pageKey, request, providerFilter, pageProviders, singleSnapshot) {
                            loadingPage = true
                            pageError = false
                            val position = if (retryPage || providerFilter != null) cursor else page?.aggregateCursor ?: cursor
                            val next = when {
                                bookFeed -> repository.loadBookReviews(checkNotNull(reviewBundle), position, retryPage, providerFilter)
                                showParagraph && !chapterScope -> repository.loadParagraphComments(checkNotNull(bundle),
                                    paragraph.paragraphIndex, position, retryPage, providerFilter,
                                    quoteFilter = quoteFilter.takeIf { sentenceScope })
                                remote != null -> repository.loadUnanchoredParagraphComments(checkNotNull(bundle), remote, position, retryPage)
                                else -> repository.loadChapterComments(checkNotNull(bundle), position, retryPage, providerFilter)
                            }
                            when (next) {
                                is SourceResult.Success -> {
                                    val items = (page?.items.orEmpty() + next.data.items).distinctBy { it.providerId to it.id }
                                    page = next.data.copy(items = items)
                                    if (aggregated && guestHighlight && showParagraph && !showGuest && !chapterScope &&
                                        !sentenceScope && providerFilter == null && !next.data.hasMore &&
                                        items.none { !it.isWeReadHighlight }) emptyRealComments = true
                                    if (providerFilter == null) {
                                        val counts = items.filterNot { it.isWeReadHighlight }.groupingBy { it.providerId }.eachCount()
                                        allCounts = counts.mapValues { (id, count) ->
                                            maxOf(count, next.data.providerCounts[id] ?: 0, allCounts[id] ?: 0)
                                        }
                                    }
                                }
                                is SourceResult.Error -> pageError = true
                            }
                            loadingPage = false
                        }
                    }
                    val unfiltered = when {
                        staticHighlights -> emptyList()
                        chapterSheet || chapterScope -> (unanchoredThoughts.filter {
                            providerFilter == null || it.providerId == providerFilter
                        } + page?.items.orEmpty()).distinctBy { it.providerId to it.id }
                        else -> page?.items.orEmpty()
                    }
                    val paragraphComments = remember(unfiltered) { unfiltered.filterNot { it.isWeReadHighlight } }
                    val scopes = remember(showParagraph, showGuest, paragraphComments, quoteFilter, summary, bundle) {
                        if (!showParagraph || showGuest) emptyMap() else {
                            val resolved = paragraph?.let { bundle?.paragraphs?.get(it.paragraphIndex) }
                            val focusAnchor = resolved?.summaries?.firstOrNull { anchor ->
                                quoteFilter != null && (anchor.anchorId == paragraph?.focusQuoteKey?.substringBeforeLast(':') ||
                                    quoteMatches(anchor.quoteText, quoteFilter))
                            }
                            val chapterUid = summary?.remoteChapterId?.toIntOrNull() ?: focusAnchor?.chapterUid
                                ?: WeReadCommentProvider.bookmarkChapterUid(focusAnchor?.anchorId)
                                ?: resolved?.summaries.orEmpty().mapNotNull { it.chapterUid }.distinct().singleOrNull()
                            val sentence = if (quoteFilter == null) emptyList() else paragraphComments.filter { item ->
                                CommentMatcher.quoteScore(item.quoteText, quoteFilter, item.quoteRange, focusAnchor?.quoteRange,
                                    sameChapter = chapterUid != null && chapterUid == item.chapterUid) >=
                                    CommentMatcher.QUOTE_MATCH_THRESHOLD
                            }
                            val chapter = if (aggregated) paragraphComments else if (!isWeRead) emptyList()
                            else summary?.quotedComments.orEmpty().asSequence()
                                .filterNot { it.isWeReadHighlight }
                                .filter { chapterUid == null || it.chapterUid == null || it.chapterUid == chapterUid }
                                .sortedByDescending { it.likes }.take(20).toList()
                            if (aggregated) buildMap {
                                if (sentenceAvailable) put(CommentScope.Sentence, sentence)
                                put(CommentScope.Paragraph, paragraphComments)
                                put(CommentScope.Chapter, chapter)
                            } else mapOf(CommentScope.Sentence to sentence, CommentScope.Paragraph to paragraphComments,
                                CommentScope.Chapter to chapter).filterValues { it.isNotEmpty() }
                        }
                    }
                    val activeScope = selectedScope?.takeIf { it in scopes } ?: when {
                        sentenceScope -> CommentScope.Sentence
                        aggregated && CommentScope.Paragraph in scopes -> CommentScope.Paragraph
                        else -> scopes.keys.firstOrNull()
                    }
                    val loginFilter = if (guestHighlight && !showGuest && aggregated) "weread" else null
                    val filterCounts = if (loginFilter == null) allCounts else allCounts + (loginFilter to highlightCount)
                    val showFilter = aggregated && filterCounts.size >= 2
                    val filterStatuses = if (bookFeed) page?.providerStatus.orEmpty() else statuses + page?.providerStatus.orEmpty()
                    val onFilter: (String?) -> Unit = { id ->
                        if (id != null && (id == loginFilter || filterStatuses[id] == ProviderStatus.LOGIN)) onLoginProvider?.invoke(id)
                        else providerFilter = id
                    }
                    val entries = when {
                        showGuest -> if (aggregated) paragraphComments else paragraphComments.take(5)
                        showParagraph -> if (sentenceScope || chapterScope) paragraphComments else scopes[activeScope].orEmpty()
                        else -> unfiltered
                    }
                    LazyColumn(
                        Modifier.fillMaxWidth().testTag("comment-list"),
                        state = listState, contentPadding = PaddingValues(bottom = 4.dp),
                    ) {
                        if (showParagraph) item("quote") {
                            Box(Modifier.animateContentSize(motionSpec.sheetSpring()).testTag(
                                if (quoteFilter != null) "comment-quote-focus" else "comment-paragraph-focus",
                            )) {
                                CommentQuoteCard(focus, underline = quoteFilter != null,
                                    extraHighlights = highlightCount.takeIf { guestHighlight && !showGuest && aggregated } ?: 0,
                                    clear = quoteFilter?.let {
                                    { quoteFilter = null }
                                }, locate = if (quoteFilter == null)
                                    onLocate?.let { locate -> { locate(paragraph.paragraphIndex) } } else null)
                            }
                        }
                        if (showGuest) {
                            item("weread-login") {
                                WeReadLoginBar(stale, onLoginProvider?.let { login -> { login("weread") } },
                                    alternate?.let { it.providerName to { selectProvider(it.providerId) } })
                            }
                            item("review-heading") {
                                Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("书评"), Modifier.weight(1f), style = style.labelLarge)
                                    Row(Modifier.clip(CircleShape).clickable(role = Role.Button) {
                                        selectedTab = ChapterCommentTab.Book
                                        setDetent(true)
                                    }, verticalAlignment = Alignment.CenterVertically) {
                                        Text(tr("全部书评"), style = style.labelMedium, color = colors.primary)
                                        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(15.dp), tint = colors.primary)
                                    }
                                }
                            }
                        }
                        val showScopes = scopes.isNotEmpty() && (scopes.size > 1 || quoteFilter != null)
                        if (showScopes || showFilter && !expanded) item("scopes") {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (showScopes) Box(Modifier.weight(1f)) {
                                    CommentScopeChips(scopes, activeScope) { selectedScope = it }
                                } else Spacer(Modifier.weight(1f))
                                if (showFilter && !expanded) CommentProviderFilter(filterCounts, providerFilter,
                                    filterStatuses, loginFilter, false, onFilter)
                            }
                        }
                        if (showFilter && expanded) item("provider-filters") {
                            CommentProviderFilter(filterCounts, providerFilter, filterStatuses, loginFilter, true, onFilter)
                        }
                        remote?.let { it.anchorText ?: it.quoteText ?: it.hotPreview }?.let { excerpt ->
                            item("remote-quote") { CommentQuote(excerpt) }
                        }
                        when {
                            showGuest -> Unit
                            load.loading -> item("loading") { CommentLoading(compact = showParagraph) }
                            binding?.disabled == true || binding == null && summary == null && bundle?.notice == null ->
                                item("bind") { CommentStatus(Icons.Filled.Link, tr("绑定")) { onMatch(null) } }
                            (bundle?.sessionStale == true || bundle?.requiresLogin == true) && providerLogin != null ->
                                item("login") {
                                    CommentStatus(Icons.Filled.Lock, tr("登录"),
                                        brand = (binding?.providerId ?: summary?.providerId)?.let {
                                            it to (binding?.providerName ?: summary?.providerName.orEmpty())
                                        }, onAction = providerLogin)
                                }
                            bundle?.notice != null -> item("summary-notice") {
                                CommentStatus(Icons.Filled.CloudOff, "↻", onAction = onRefresh)
                            }
                        }
                        if (staticHighlights) itemsIndexed(gallery, key = { index, _ -> "quote:$index" }) { _, quote ->
                            Box(Modifier.padding(bottom = 8.dp)) {
                                CommentQuoteCard(quote, locate = quote.paragraph?.let { index ->
                                    onLocate?.let { action -> { action(index) } }
                                })
                            }
                        }
                        if (chapterSheet || chapterScope) itemsIndexed(remoteTargets.filter {
                            providerFilter == null || it.providerId == providerFilter
                        }, key = { index, _ -> "remote-anchor:$index" }) { _, item ->
                            val excerpt = item.anchorText ?: item.quoteText ?: item.hotPreview ?: item.paragraphIndex?.let {
                                tr("第 %d 段").format(it + 1)
                            }
                            Row(Modifier.fillMaxWidth().clickable { remoteParagraph = item }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(excerpt.orEmpty(), Modifier.weight(1f), style = style.bodyMedium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(formatCommentCount(item.count), style = style.labelMedium)
                                Icon(Icons.Rounded.ChevronRight, null)
                            }
                        }
                        itemsIndexed(entries, key = { _, entry -> "comment:" + entry.providerId + ":" + entry.id }) { index, entry ->
                            Column(if (motion) Modifier.animateItem() else Modifier) {
                                if (index > 0) HorizontalDivider(thickness = .5.dp, color = colors.outlineVariant.copy(alpha = .45f))
                                NovelCommentRow(entry, showHighlightQuote = !showParagraph, compact = showParagraph,
                                    showProviderBadge = aggregated && providerFilter == null,
                                    collapsedLines = if (showGuest) 4 else if (showParagraph) 6 else 5) { cursor ->
                                    repository.loadCommentReplies(checkNotNull(if (bookView || showGuest) reviewBundle else bundle), entry, cursor)
                                }
                            }
                        }
                        if (loadingPage && (entries.isEmpty() || !showParagraph)) {
                            item("page-loading") { CommentLoading(compact = showParagraph) }
                        }
                        if (pageError) item("page-error") {
                            CommentStatus(Icons.Filled.CloudOff, "↻", onAction = { retryPage = true; request++ })
                        }
                        if (!showGuest && !load.loading && binding?.disabled != true && (binding != null || summary != null) &&
                            entries.isEmpty() && (!staticHighlights || gallery.isEmpty()) && !loadingPage && !pageError &&
                            bundle?.notice == null && bundle?.sessionStale != true && bundle?.requiresLogin != true &&
                            page?.hasMore != true && (!loadPage || page != null) &&
                            (!chapterSheet || remoteTargets.isEmpty())) {
                            item("empty") { CommentStatus(label = if (showParagraph && isWeRead) tr("暂无想法") else null) }
                        }
                        if (showGuest && page != null && entries.isEmpty() && !loadingPage && !pageError) {
                            item("empty-reviews") { CommentStatus(label = tr("暂无书评")) }
                        }
                        val nextCursor = page?.nextCursor
                        if ((!showGuest || aggregated) && (activeScope != CommentScope.Chapter || aggregated) && page?.hasMore == true &&
                            nextCursor != null && !pageError) item("more") {
                            WenkuTextButton(tr("更多"), { retryPage = false; cursor = nextCursor; request++ }, enabled = !loadingPage)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeReadLoginBar(stale: Boolean, login: (() -> Unit)?, alternate: Pair<String, () -> Unit>?) {
    Row(Modifier.fillMaxWidth().height(44.dp).testTag("login_wall"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { login?.invoke() }, enabled = login != null,
            modifier = Modifier.height(36.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(Icons.Filled.Lock, null, Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(tr(if (stale) "重新登录" else "登录查看想法"), style = MaterialTheme.typography.labelLarge)
        }
        alternate?.let { (name, switch) -> WenkuTextButton("${tr(name)} ›", switch, compact = true) }
    }
}

private enum class CommentScope(val label: String) { Sentence("本句"), Paragraph("本段"), Chapter("本章") }

@Composable
private fun CommentScopeChips(
    scopes: Map<CommentScope, List<NovelCommentItem>>, selectedScope: CommentScope?, onSelect: (CommentScope) -> Unit,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 32.dp) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((scope, items) in scopes) {
                FilterChip(selected = scope == selectedScope, onClick = { onSelect(scope) },
                    label = { Text("${tr(scope.label)} ${formatPillCount(items.size)}") })
            }
        }
    }
}

@Composable
private fun CommentProviderFilter(
    counts: Map<String, Int>, selected: String?, statuses: Map<String, ProviderStatus>,
    guestLogin: String?, expanded: Boolean, onSelect: (String?) -> Unit,
) {
    val ids = listOf<String?>(null) + counts.keys.sortedWith(compareBy({ aggregationPriority(it) }, { it }))
    var open by remember { mutableStateOf(false) }
    val total = counts.filterKeys { it != guestLogin }.values.sum()
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 32.dp) {
        if (expanded) {
            LazyRow(Modifier.fillMaxWidth().testTag("comment-provider-filters"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ids, key = { it ?: "all" }) { id ->
                    FilterChip(selected = id == selected, onClick = { onSelect(id) },
                        modifier = Modifier.testTag("comment-filter-" + (id ?: "all")),
                        label = { CommentFilterLabel(id, counts[id] ?: total, id == guestLogin && id != null ||
                            id != null && statuses[id] == ProviderStatus.LOGIN) })
                }
            }
        } else Box {
            FilterChip(selected = selected != null, onClick = { open = true },
                modifier = Modifier.testTag("comment-provider-dropdown"),
                label = { CommentFilterLabel(selected, counts[selected] ?: total, false) },
                trailingIcon = { Icon(Icons.Rounded.ExpandMore, null, Modifier.size(13.dp)) })
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ids.forEach { id ->
                    DropdownMenuItem(
                        text = { CommentFilterLabel(id, counts[id] ?: total,
                            id != null && (id == guestLogin || statuses[id] == ProviderStatus.LOGIN)) },
                        modifier = Modifier.testTag("comment-filter-" + (id ?: "all")),
                        onClick = { open = false; onSelect(id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentFilterLabel(id: String?, count: Int, login: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (id != null) CommentBrandDot(id)
        Text(tr(id?.let { shortCommentProvider(it) } ?: "全部") + " " + formatPillCount(count), maxLines = 1)
        if (login) Icon(Icons.Filled.Lock, tr("登录"), Modifier.size(11.dp))
    }
}

@Composable
private fun CommentTabs(
    tab: ChapterCommentTab, tabs: List<CommentTabCount>, motion: Boolean, onSelect: (ChapterCommentTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val haptic = rememberCommentHaptic()
    val motionSpec = rememberCommentMotion()
    val gap = 3.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().selectableGroup()
            .background(colors.onSurface.copy(alpha = .055f), PaperCrystal.Control).padding(gap),
    ) {
        val segmentWidth = (maxWidth - gap * (tabs.size - 1)).coerceAtLeast(0.dp) / tabs.size
        val targetOffset = (segmentWidth + gap) * tabs.indexOfFirst { it.tab == tab }.coerceAtLeast(0)
        val offset by animateDpAsState(targetOffset,
            motionSpec.indicator(), label = "comment tab indicator")
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset(x = if (motion) offset else targetOffset).width(segmentWidth).fillMaxHeight()
                .background(colors.primary.copy(alpha = .14f), PaperCrystal.Control))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for ((option, label, count) in tabs) {
                val selected = tab == option
                val labelTint by animateColorAsState(if (selected) colors.primary else colors.onSurface,
                    motionSpec.emphasized(), label = "comment tab label")
                val countTint by animateColorAsState(if (selected) colors.primary else colors.onSurfaceVariant,
                    motionSpec.emphasized(), label = "comment tab count")
                Row(Modifier.weight(1f).clip(PaperCrystal.Control)
                    .selectable(selected, role = Role.Tab) {
                        if (!selected) {
                            haptic()
                            onSelect(option)
                        }
                    }
                    .heightIn(min = 44.dp).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(label), style = style.labelMedium, color = labelTint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatPillCount(count), Modifier.offset(y = (-4).dp),
                        style = style.labelSmall.copy(fontFeatureSettings = "tnum", fontSize = 10.sp),
                        color = countTint, maxLines = 1)
                }
            }
        }
    }
}

private data class CommentTabCount(val tab: ChapterCommentTab, val label: String, val count: Int)

private fun commentTabCounts(
    summary: ChapterCommentSummary?, isComic: Boolean, unanchoredCount: Int, highlights: Int,
    reviewAvailable: Boolean = false,
): List<CommentTabCount> = if (summary == null) emptyList() else listOf(
    CommentTabCount(ChapterCommentTab.Chapter, "章评",
        (summary.chapterCommentCount.toLong() + unanchoredCount).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()),
    CommentTabCount(ChapterCommentTab.Highlights, "划线", if (isComic) 0 else highlights),
    CommentTabCount(ChapterCommentTab.Book, if (isComic) "评论" else "书评", summary.bookReviewCount),
).filter { !isComic || it.count > 0 || it.tab == ChapterCommentTab.Book && reviewAvailable }

private fun formatCommentCount(count: Int) = NumberFormat.getIntegerInstance().format(count)

@Composable
internal fun SourceChoice(
    label: String, motion: Boolean, providerId: String? = null, enabled: Boolean = true,
    selected: Boolean = false, loading: Boolean = false,
    search: Boolean = false, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.primary else colors.onSurfaceVariant
    val interaction = remember { MutableInteractionSource() }
    val selection = if (providerId == null) Modifier else Modifier.semantics { this.selected = selected }
    Row(Modifier.commentPressScale(motion, interaction).clip(CircleShape)
        .background(tint.copy(alpha = if (selected) .12f else .06f)).then(selection)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 40.dp).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (search) Icon(Icons.Rounded.Search, null, tint = tint, modifier = Modifier.size(15.dp))
        if (providerId != null) CommentBrandDot(providerId)
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
        if (loading) CommentProgress(tint, motion, Modifier.size(12.dp))
    }
}

@Composable
private fun CommentProgress(tint: Color, motion: Boolean, modifier: Modifier) {
    if (motion) CircularProgressIndicator(modifier, strokeWidth = 1.5.dp, color = tint)
    else CircularProgressIndicator(progress = { .70f }, modifier.clearAndSetSemantics {
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }, strokeWidth = 1.5.dp, color = tint)
}

@Composable
private fun CommentRefreshButton(loading: Boolean, motion: Boolean, onClick: () -> Unit) {
    if (!loading) {
        AppIconButton(Icons.Filled.Refresh, tr("刷新"), onClick, modifier = Modifier.size(36.dp), glyphSize = 19.dp)
        return
    }
    val motionSpec = rememberCommentMotion()
    AppIconButton(onClick, modifier = Modifier.size(36.dp), enabled = false) {
        val rotation = if (motion) {
            val transition = rememberInfiniteTransition(label = "comment refresh")
            transition.animateFloat(0f, 360f, motionSpec.refresh(),
                label = "refresh rotation")
        } else null
        Icon(Icons.Filled.Refresh, tr("刷新"), tint = LocalContentColor.current.copy(alpha = .55f),
            modifier = Modifier.size(19.dp).graphicsLayer { rotationZ = rotation?.value ?: 0f })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelCommentRow(
    item: NovelCommentItem,
    modifier: Modifier = Modifier,
    showHighlightQuote: Boolean = true,
    compact: Boolean = false,
    collapsedLines: Int = 5,
    showProviderBadge: Boolean = false,
    loadReplies: suspend (String?) -> SourceResult<NovelCommentReplyPage>,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val motionSpec = rememberCommentMotion()
    val motion = motionSpec.decorative
    if (item.isWeReadHighlight) {
        Column(modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (showHighlightQuote) CommentQuote(item.quoteText ?: item.content, maxLines = Int.MAX_VALUE)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CommentAvatarStack(item.highlightAvatars)
                Icon(Icons.Filled.Edit, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                Text(formatPillCount(item.likes), style = style.labelSmall, color = colors.onSurfaceVariant)
            }
        }
        return
    }
    val name = item.author.ifBlank { tr("读者") }
    var expanded by remember(item.id) { mutableStateOf(false) }
    val replyAngle by animateFloatAsState(if (expanded) 180f else 0f,
        motionSpec.sheetSpring(), label = "reply disclosure")
    var remoteReplies by remember(item.id) { mutableStateOf<List<NovelCommentReply>>(emptyList()) }
    var cursor by remember(item.id) { mutableStateOf<String?>(null) }
    var hasFetched by remember(item.id) { mutableStateOf(false) }
    var loading by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf(false) }
    var unavailable by remember(item.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val replies = (item.replies + remoteReplies).distinctBy { it.id }
    val replyCount = maxOf(item.replyCount, replies.size)
    val hasMore = item.canLoadMoreReplies && (!hasFetched || cursor != null)
    fun fetchReplies() {
        if (loading || !hasMore) return
        loading = true
        error = false
        scope.launch {
            try {
                when (val result = loadReplies(cursor)) {
                    is SourceResult.Success -> {
                        unavailable = result.data.status == ProviderStatus.UNAVAILABLE
                        remoteReplies = (remoteReplies + result.data.items).distinctBy { it.id }
                        cursor = result.data.nextCursor
                        hasFetched = true
                    }
                    is SourceResult.Error -> error = true
                }
            } finally {
                loading = false
            }
        }
    }
    val resize = Modifier.animateContentSize(motionSpec.sheetSpring())
    Column(modifier.fillMaxWidth().then(resize).padding(vertical = if (compact) 3.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
            CommentAvatar(name, item.avatarUrl, if (compact) 28.dp else 32.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(name, Modifier.weight(1f, fill = false), style = style.titleSmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    if (showProviderBadge) Row(Modifier.testTag("comment-source-badge-" + item.providerId),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        CommentBrandDot(item.providerId)
                        Text(tr(shortCommentProvider(item.providerId)), fontSize = 10.sp, color = colors.onSurfaceVariant)
                    }
                }
                item.createdAtText?.let { Text(it, style = style.labelSmall, color = colors.onSurfaceVariant) }
            }
            if (item.isHot) CommentPill(tr("热"), colors.tertiary)
            if (item.isAuthor) CommentPill(tr("作者"), colors.primary)
            item.ratingOutOfTen?.let { CommentPill("★ $it.0", colors.tertiary) }
        }
        var reviewExpanded by remember(item.id, item.content) { mutableStateOf(false) }
        var overflows by remember(item.id, item.content) { mutableStateOf(false) }
        val quote = item.quoteText?.takeUnless { it.isBlank() }
        if (showHighlightQuote && quote != null) {
            Text(quote.trim(), style = style.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clip(PaperCrystal.Micro).background(colors.surfaceContainerLow)
                    .commentSpine(1.dp, colors.outlineVariant).padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Text(item.content, style = style.bodyMedium, maxLines = if (reviewExpanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis, onTextLayout = { if (!reviewExpanded) overflows = it.hasVisualOverflow })
        if (overflows || reviewExpanded) {
            val interaction = remember { MutableInteractionSource() }
            Text(tr(if (reviewExpanded) "收起" else "展开"), color = colors.primary, style = style.labelMedium,
                modifier = Modifier.commentPressScale(motion, interaction).clip(CircleShape)
                    .background(colors.primary.copy(alpha = .08f))
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                        reviewExpanded = !reviewExpanded
                    }.padding(horizontal = 8.dp, vertical = 5.dp))
        }
        if (item.likes > 0 || replyCount > 0 || item.hasReplies || hasMore || expanded) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (item.likes > 0) {
                    CommentMetric(Icons.Rounded.ThumbUpOffAlt, formatCommentCount(item.likes))
                }
                if (replies.isNotEmpty() || hasMore || expanded) {
                    val interaction = remember { MutableInteractionSource() }
                    val description = if (expanded) tr("收起回复") else if (replyCount > 0)
                        tr("查看回复（%d）").format(replyCount) else tr("查看回复")
                    CommentMetric(Icons.Rounded.ChatBubbleOutline, if (replyCount > 0) formatPillCount(replyCount) else "…",
                        Modifier.semantics { contentDescription = description }
                            .commentPressScale(motion, interaction).clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = .05f))
                            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                            expanded = !expanded
                            if (expanded && replies.isEmpty() && !hasFetched && !error) fetchReplies()
                        }.padding(horizontal = 8.dp), disclosureAngle = replyAngle)
                } else if (replyCount > 0 || item.hasReplies) {
                    CommentMetric(Icons.Rounded.ChatBubbleOutline,
                        if (replyCount > 0) formatCommentCount(replyCount) else "…")
                }
            }
        }
        AnimatedVisibility(expanded,
            enter = if (motion) expandVertically(motionSpec.sheetSpring()) + fadeIn(motionSpec.standard()) else EnterTransition.None,
            exit = if (motion) shrinkVertically(motionSpec.sheetSpring()) + fadeOut(motionSpec.standard()) else ExitTransition.None) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp).clip(PaperCrystal.Inset)
                .background(colors.onSurface.copy(alpha = .035f)).commentSpine(2.dp, colors.primary.copy(alpha = .24f))
                .padding(10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                for (reply in replies) {
                    val author = reply.author.ifBlank { tr("读者") }
                    val label = reply.replyToAuthor?.takeIf { it.isNotBlank() }
                        ?.let { tr("%s 回复 %s").format(author, it) } ?: author
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(label, style = style.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(reply.content, style = style.bodySmall)
                        val details = listOfNotNull(reply.createdAtText, tr("%d 赞").format(reply.likes).takeIf { reply.likes > 0 })
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = style.labelSmall,
                            color = colors.onSurfaceVariant)
                    }
                }
                if (unavailable) Text(tr("不可用"), style = style.labelSmall, color = colors.onSurfaceVariant)
                if (loading) CommentProgress(colors.primary, motion, Modifier.size(16.dp))
                if (error) {
                    CommentStatus(Icons.Filled.CloudOff, "↻", onAction = ::fetchReplies)
                } else if (hasMore && !loading) {
                    WenkuTextButton(tr("更多"), ::fetchReplies, compact = true)
                }
            }
        }
    }
}

@Composable
private fun CommentAvatar(name: String, avatarUrl: String?, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val tints = listOf(colors.primary, colors.secondary, colors.tertiary)
    val tint = tints[(name.hashCode() and Int.MAX_VALUE) % tints.size]
    Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(
        lerp(colors.surface, tint, .34f), lerp(colors.surface, tint, .15f),
    ))), contentAlignment = Alignment.Center) {
        Text(name.take(Character.charCount(name.codePointAt(0))), style = MaterialTheme.typography.labelLarge,
            color = colors.onSurface)
        if (!avatarUrl.isNullOrBlank()) AsyncImage(avatarUrl, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}

private fun Modifier.commentSpine(width: Dp, tint: Color) = drawBehind {
    val edge = width.toPx().coerceAtMost(size.width)
    val start = if (layoutDirection == LayoutDirection.Rtl) size.width - edge else 0f
    drawRect(tint, Offset(start, 0f), Size(edge, size.height))
}

@Composable
private fun CommentQuote(text: String, maxLines: Int = 3) {
    val colors = MaterialTheme.colorScheme
    Text(text, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().clip(PaperCrystal.Inset)
            .background(colors.tertiary.copy(alpha = .10f)).commentSpine(2.dp, colors.tertiary).padding(12.dp))
}

@Composable
private fun CommentMetric(icon: ImageVector, label: String, modifier: Modifier = Modifier, disclosureAngle: Float? = null) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
        if (disclosureAngle != null) {
            Icon(Icons.Rounded.ExpandMore, null, tint = tint,
                modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = disclosureAngle })
        }
    }
}

@Composable
internal fun CommentPill(label: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.background(tint.copy(alpha = .10f), PaperCrystal.Micro)
            .padding(horizontal = DesignTokens.SpaceSm, vertical = 3.dp))
}

@Composable
private fun CommentSourcePill(providerId: String, provider: String, expanded: Boolean, circuitOpen: Boolean,
    motion: Boolean, providerIds: List<String> = emptyList(), statuses: Map<String, ProviderStatus> = emptyMap(),
    onClick: () -> Unit,
) {
    val tint = MaterialTheme.colorScheme.primary.copy(alpha = if (circuitOpen) .60f else 1f)
    val interaction = remember { MutableInteractionSource() }
    val angle by animateFloatAsState(if (expanded) 180f else 0f,
        rememberCommentMotion().sheetSpring(), label = "comment source disclosure")
    Row(
        Modifier.commentPressScale(motion, interaction).clip(CircleShape).background(tint.copy(alpha = .09f))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button,
                onClickLabel = tr("切换评论源"), onClick = onClick)
            .heightIn(min = 32.dp).padding(start = 10.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (providerIds.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy((-2).dp)) {
                providerIds.take(3).forEach { id -> CommentBrandDot(id, statuses[id], motion) }
            }
            if (providerIds.size > 3) Text("+" + (providerIds.size - 3), style = MaterialTheme.typography.labelSmall)
        } else {
            CommentBrandDot(providerId, statuses[providerId], motion)
            if (circuitOpen) Box(Modifier.size(6.dp).background(Color(0xFFC88932), CircleShape))
        }
        Text(tr(if (providerIds.isEmpty()) provider else "聚合"), Modifier.weight(1f, fill = false), color = tint, style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Rounded.ExpandMore, null, tint = tint,
            modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = angle })
    }
}


@Composable
internal fun CommentLoading(compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberCommentMotion()
    val sweep = if (motion.decorative) {
        rememberInfiniteTransition(label = "comment shimmer").animateFloat(-.35f, 1.35f, motion.shimmer(),
            label = "comment shimmer position")
    } else null
    val ink = colors.onSurface.copy(alpha = .09f)
    val sheen = colors.onSurface.copy(alpha = .07f)
    fun Modifier.placeholder(shape: androidx.compose.ui.graphics.Shape) = clip(shape).drawBehind {
        drawRect(ink)
        if (sweep != null && size.width > 0f) {
            val x = size.width * sweep.value
            drawRect(Brush.linearGradient(listOf(Color.Transparent, sheen, Color.Transparent),
                start = Offset(x - size.width * .3f, 0f), end = Offset(x + size.width * .3f, 0f)))
        }
    }
    Column(Modifier.fillMaxWidth().semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        repeat(if (compact) 1 else 3) {
            Column(Modifier.fillMaxWidth().padding(vertical = if (compact) 4.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.size(32.dp).placeholder(CircleShape))
                    Spacer(Modifier.width(80.dp).height(9.dp).placeholder(PaperCrystal.Micro))
                }
                Spacer(Modifier.fillMaxWidth(.60f).height(8.dp).placeholder(PaperCrystal.Micro))
                Spacer(Modifier.fillMaxWidth(.90f).height(8.dp).placeholder(PaperCrystal.Micro))
            }
        }
    }
}

@Composable
internal fun CommentStatus(
    icon: ImageVector = Icons.Rounded.ChatBubbleOutline, action: String? = null,
    brand: Pair<String, String>? = null, label: String? = null, onAction: () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        brand?.let { (id, name) -> CommentBrandBadge(id, name) }
        Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) WenkuTextButton(action, onAction, compact = true)
        if (label != null) Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ChapterCommentFooter(
    load: ReaderCommentLoad?, ink: Color, compact: Boolean = false, onClick: () -> Unit,
) {
    val bundle = load?.comments?.bundle
    val bound = bundle?.binding?.disabled == false || bundle?.isNativeSource == true
    val count = if (bound) {
        (maxOf(checkNotNull(bundle).chapterCommentCount.toLong(), bundle.paragraphs.values.sumOf { it.totalCount.toLong() }) +
            bundle.summary?.highlights.orEmpty().size + bundle.bookReviewCount).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    } else 0
    val motion = rememberCommentMotion()
    if (!compact && count == 0) {
        Spacer(Modifier.height(56.dp))
        return
    }
    AnimatedVisibility(count > 0, enter = if (motion.decorative) fadeIn(motion.footer()) else EnterTransition.None,
        exit = ExitTransition.None) {
        Box(if (compact) Modifier else Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.CenterEnd) {
            val tint = ink.copy(alpha = .55f)
            Row(Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                .clickable(role = Role.Button, onClickLabel = tr("查看评论"), onClick = onClick)
                .padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                CommentBubble(tint)
                Text(formatPillCount(count), color = tint,
                    style = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum"), maxLines = 1)
            }
        }
    }
}

private data class GalleryQuote(
    val text: String, val count: Int, val avatars: List<String>, val paragraph: Int?,
    val heat: CommentHeat = CommentHeat.HOT,
    val pillKind: PillKind = PillKind.HIGHLIGHT,
)

private fun quoteMatches(candidate: String?, selected: String?): Boolean =
    CommentMatcher.quoteScore(candidate, selected) >= CommentMatcher.QUOTE_MATCH_THRESHOLD

private fun commentGallery(bundle: com.example.comments.ChapterCommentUiBundle?): List<GalleryQuote> {
    val byQuote = linkedMapOf<String, GalleryQuote>()
    for ((index, resolved) in bundle?.paragraphs.orEmpty()) {
        for (span in resolved.spans) {
            val key = CommentMatcher.normalizeAnchorText(span.quoteText)
            byQuote.putIfAbsent(key, GalleryQuote(span.quoteText, span.count, span.avatars, index, span.heat))
        }
    }
    val items = bundle?.summary?.highlights.orEmpty().map { item ->
        val text = item.quoteText?.takeIf(String::isNotBlank) ?: item.content
        val existing = byQuote.remove(CommentMatcher.normalizeAnchorText(text))
        GalleryQuote(text, maxOf(item.likes, existing?.count ?: 0),
            (item.highlightAvatars + existing?.avatars.orEmpty()).distinct(), existing?.paragraph,
            existing?.heat ?: CommentHeat.HOT)
    }
    return items.distinctBy { CommentMatcher.normalizeAnchorText(it.text) } + byQuote.values
}

@Composable
private fun CommentDetentHandle(expanded: Boolean, onDetent: (Boolean) -> Unit) {
    val current by rememberUpdatedState(onDetent)
    val threshold = with(LocalDensity.current) { 18.dp.toPx() }
    Box(Modifier.fillMaxWidth().height(20.dp).testTag("comment-detent")
        .clickable(role = Role.Button, onClickLabel = tr(if (expanded) "收起" else "展开")) { current(!expanded) }
        .pointerInput(threshold) {
            var total = 0f
            detectVerticalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                if (kotlin.math.abs(total) >= threshold) current(total < 0f)
            }) { change, amount ->
                change.consume()
                total += amount
            }
        }, contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(32.dp, 4.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
    }
}

@Composable
private fun CommentQuoteCard(
    quote: GalleryQuote, underline: Boolean = true, clear: (() -> Unit)? = null, locate: (() -> Unit)? = null,
    extraHighlights: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val paper = colors.surfaceContainerLow
    val ink = remember(paper, colors.onSurface) { commentInkFor(paper, colors.onSurface) }
    val text = quote.text.trim()
    val decor = remember(text, quote.heat) {
        val span = QuoteSpan(text.indices, quote.heat, text, quote.count, text)
        CommentDecor("sheet", 0,
            mapOf(0 to ResolvedParagraphComments(0, quote.count, emptyList(), heat = quote.heat,
                spans = listOf(span), kind = AnchorKind.QUOTE)), mapOf(0 to 0), 0,
            showPills = false, showHeatRail = false, paragraphText = mapOf(0 to text))
    }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    var quoteExpanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    val toggle = overflows || quoteExpanded
    val toggleLabel = tr(if (quoteExpanded) "收起" else "展开")
    val textStyle = TextStyle(fontFamily = AppFonts.Serif, fontSize = 14.sp, lineHeight = 22.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))
    Column(Modifier.fillMaxWidth().clip(PaperCrystal.Inset).background(paper)
        .then(if (toggle) Modifier.clickable(role = Role.Button, onClickLabel = toggleLabel) {
            quoteExpanded = !quoteExpanded
        } else Modifier)
        .commentSpine(3.dp, ink.underline).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(text, style = textStyle, maxLines = if (quoteExpanded) 12 else 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().testTag("comment-quote-text")
                .commentDecor(layout, decor.takeIf { underline }, ink, textLeft = 0f, animateReveal = false),
            onTextLayout = {
                layout = it
                if (!quoteExpanded) overflows = it.hasVisualOverflow
            })
        Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            CommentAvatarStack(quote.avatars)
            if (quote.count > 0) {
                val glyph = if (quote.pillKind == PillKind.HIGHLIGHT) Icons.Filled.Edit else Icons.Rounded.ChatBubbleOutline
                Icon(glyph, tr(if (quote.pillKind == PillKind.HIGHLIGHT) "划线" else "评论"),
                    Modifier.size(13.dp), tint = ink.pillText)
                Text(formatPillCount(quote.count), style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                    color = ink.pillText)
            }
            if (extraHighlights > 0) {
                Icon(Icons.Filled.Edit, tr("划线"), Modifier.size(13.dp), tint = ink.pillText)
                Text(formatPillCount(extraHighlights), style = MaterialTheme.typography.labelSmall, color = ink.pillText)
            }
            Spacer(Modifier.weight(1f))
            if (toggle) {
                Text(toggleLabel, style = MaterialTheme.typography.labelSmall, color = ink.pillText,
                    modifier = Modifier.testTag("comment-quote-toggle"))
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(14.dp)
                    .graphicsLayer { rotationZ = if (quoteExpanded) 180f else 0f }, tint = ink.pillText)
            }
            if (locate != null) AppIconButton(Icons.Filled.MyLocation, tr("定位"), locate,
                modifier = Modifier.size(28.dp), glyphSize = 16.dp)
            if (clear != null) AppIconButton(Icons.Filled.Close, tr("清除划线筛选"), clear,
                modifier = Modifier.size(28.dp), glyphSize = 16.dp)
        }
    }
}

@Composable
private fun CommentAvatarStack(avatars: List<String>) {
    if (avatars.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Row(Modifier.testTag("comment-highlight-avatars"), horizontalArrangement = Arrangement.spacedBy((-6).dp),
        verticalAlignment = Alignment.CenterVertically) {
        for (url in avatars.distinct().take(3)) {
            AsyncImage(url, null, Modifier.size(18.dp).clip(CircleShape)
                .background(colors.surfaceVariant).border(1.dp, colors.surface, CircleShape), contentScale = ContentScale.Crop)
        }
    }
}
