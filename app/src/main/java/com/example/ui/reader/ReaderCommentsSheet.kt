package com.example.ui.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.comments.ChapterCommentSummary
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentReplyPage
import com.example.comments.NovelCommentRepository
import com.example.comments.isWeReadHighlight
import com.example.i18n.tr
import com.example.source.SourceResult
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.design.DesignTokens
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.launch
import java.text.NumberFormat

@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderCommentsSheet(
    repository: NovelCommentRepository, book: ReaderCommentBook, target: CommentSheetTarget, load: ReaderCommentLoad,
    onRefresh: () -> Unit, onBindingChanged: () -> Unit, onMatch: (String?) -> Unit, onClose: () -> Unit,
    onLoginProvider: ((String) -> Unit)? = null,
    isComic: Boolean = false,
) {
    val paragraph = target as? CommentSheetTarget.Paragraph
    val initialTab = (target as? CommentSheetTarget.Chapter)?.initialTab
    var selectedTab by remember(target) { mutableStateOf<ChapterCommentTab?>(null) }
    val bundle = load.comments?.bundle
    val binding = bundle?.binding
    val comicLogin = onLoginProvider?.let { login ->
        binding?.providerId?.takeIf { isComic && CommentLoginTarget.forProvider(it) != null }?.let { providerId ->
            { login(providerId) }
        }
    }
    val summary = bundle?.summary
    val tabs = commentTabCounts(summary, isComic)
    val tab = listOfNotNull(selectedTab, initialTab).firstOrNull { option -> tabs.any { it.tab == option } }
        ?: if (isComic) tabs.firstOrNull()?.tab ?: ChapterCommentTab.Chapter else defaultChapterCommentTab(summary)
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val maxHeight = (LocalConfiguration.current.screenHeightDp * .8f).dp
    val motion = rememberWenkuAccessibility().decorativeMotion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val revisions by repository.providerRevisions.collectAsStateWithLifecycle()
    val weReadLoggedIn by produceState<Boolean?>(null, repository, revisions["weread"], onLoginProvider != null) {
        if (onLoginProvider != null) value = repository.isProviderLoggedIn("weread")
    }
    val providers = remember(repository, revisions, isComic) {
        repository.providerDescriptors(isComic).filter {
            repository.isProviderEnabled(it.id) && (!isComic || it.id in NovelCommentRepository.COMIC_AUTO_MATCH_PROVIDERS)
        }
    }
    var showSources by remember { mutableStateOf(false) }
    var switchingTo by remember { mutableStateOf<String?>(null) }
    var switchError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    fun selectProvider(providerId: String) {
        if (switchingTo != null) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        switchingTo = providerId
        switchError = false
        scope.launch {
            try {
                when (val result = repository.quickSwitchProvider(book.localBookKey, book.title, book.author, providerId, isComic)) {
                    is SourceResult.Success -> {
                        showSources = false
                        if (result.data == null) onMatch(providerId) else {
                            selectedTab = null
                            onBindingChanged()
                        }
                    }
                    is SourceResult.Error -> switchError = true
                }
            } finally {
                switchingTo = null
            }
        }
    }

    PullOutBottomSheet(onDismissRequest = onClose, wideMaxWidth = AdaptiveSpec.sheetMaxWidth) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight)
            .padding(horizontal = DesignTokens.SpaceLg).padding(bottom = DesignTokens.SpaceMd)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!isComic) Text(tr(if (paragraph == null) "想法与书评" else "想法"), style = style.titleLarge)
                    CommentSourcePill(binding?.providerId, binding?.providerName?.takeIf { it.isNotBlank() } ?: "评论源",
                        showSources, motion) {
                        showSources = !showSources
                    }
                }
                CommentRefreshButton(load.loading, motion, onRefresh)
                AppIconButton(Icons.Filled.Close, tr("关闭"), onClose, glyphSize = 19.dp)
            }
            AnimatedVisibility(showSources, enter = if (motion) expandVertically() + fadeIn() else EnterTransition.None,
                exit = if (motion) shrinkVertically() + fadeOut() else ExitTransition.None) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (provider in providers) {
                            val switching = switchingTo == provider.id
                            SourceChoice(tr(provider.name), providerId = provider.id, selected = provider.id == binding?.providerId || switching,
                                loading = switching, enabled = switchingTo == null, motion = motion) { selectProvider(provider.id) }
                        }
                        SourceChoice(tr("搜索匹配"), enabled = switchingTo == null, motion = motion, search = true) {
                            onMatch(null)
                        }
                    }
                    if (switchError) Text(tr("切换失败"), color = colors.error, style = style.bodySmall)
                }
            }
            if (paragraph == null) {
                if (tabs.size > 1) CommentTabs(tab, tabs, motion) { selectedTab = it }
                tabs.singleOrNull()?.let {
                    val text = if (isComic) "${tr(it.label)}  ${formatCommentCount(it.count)}" else commentCountText(it)
                    Text(text, Modifier.padding(vertical = 6.dp), style = style.labelMedium,
                        color = colors.onSurfaceVariant)
                }
            }
            AnimatedContent(
                targetState = tab,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                transitionSpec = {
                    if (!motion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    else {
                        val direction = if ((targetState.ordinal > initialState.ordinal) != rtl) 1 else -1
                        (fadeIn(tween(170)) + slideInHorizontally(tween(220, easing = WenkuMotion.ease)) { direction * it / 12 }
                            togetherWith fadeOut(tween(120)) +
                            slideOutHorizontally(tween(180, easing = WenkuMotion.ease)) { -direction * it / 12 })
                            .using(SizeTransform(clip = true))
                    }
                },
                label = "comment tab content",
            ) { displayedTab ->
                key(displayedTab, target, load, revisions[summary?.providerId]) {
                    val staticHighlights = paragraph == null && displayedTab == ChapterCommentTab.Highlights
                    val loadPage = summary != null && !staticHighlights &&
                        (paragraph != null || tabs.any { it.tab == displayedTab })
                    var page by remember { mutableStateOf<NovelCommentPage?>(null) }
                    var loadingPage by remember { mutableStateOf(false) }
                    var pageError by remember { mutableStateOf(false) }
                    var request by remember { mutableIntStateOf(0) }
                    var cursor by remember { mutableStateOf<String?>(null) }
                    var retryPage by remember { mutableStateOf(false) }
                    if (loadPage) {
                        LaunchedEffect(bundle, request) {
                            loadingPage = true
                            pageError = false
                            val next = when {
                                paragraph != null -> repository.loadParagraphComments(checkNotNull(bundle), paragraph.paragraphIndex, cursor, retryPage)
                                displayedTab == ChapterCommentTab.Book -> repository.loadBookReviews(checkNotNull(bundle), cursor, retryPage)
                                else -> repository.loadChapterComments(checkNotNull(bundle), cursor, retryPage)
                            }
                            when (next) {
                                is SourceResult.Success -> page = next.data.copy(
                                    items = (page?.items.orEmpty() + next.data.items).distinctBy { it.id },
                                )
                                is SourceResult.Error -> pageError = true
                            }
                            loadingPage = false
                        }
                    }
                    val entries = if (staticHighlights) summary?.highlights.orEmpty() else page?.items.orEmpty()
                    val loginRow = if (paragraph != null && weReadLoggedIn == false && onLoginProvider != null)
                        entries.indexOfFirst { it.isWeReadHighlight } else -1
                    LazyColumn(
                        Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = DesignTokens.SpaceSm),
                    ) {
                        if (paragraph != null) item("quote") {
                            CommentQuote(paragraph.excerpt.trim())
                        }
                        when {
                            load.loading -> item("loading") { CommentLoading() }
                            binding?.disabled == true -> item("disabled") {
                                CommentStatus(tr("本书评论已关闭"), action = tr("本书评论"), onAction = { onMatch(null) })
                            }
                            bundle?.notice != null -> item("summary-notice") {
                                if (binding != null && !repository.isProviderEnabled(binding.providerId)) {
                                    CommentStatus(tr("评论源已关闭"), action = tr("换一个源"), onAction = { showSources = true })
                                } else if (bundle.requiresLogin && comicLogin != null) {
                                    CommentStatus(tr("加载失败"), action = tr("登录"), onAction = comicLogin)
                                } else CommentStatus(tr("加载失败"), action = tr("重试"), onAction = onRefresh)
                            }
                        }
                        itemsIndexed(entries, key = { _, entry -> "comment:${entry.id}" }) { index, entry ->
                            Column(if (motion) Modifier.animateItem() else Modifier) {
                                if (index > 0) HorizontalDivider(thickness = .5.dp, color = colors.outlineVariant.copy(alpha = .45f))
                                NovelCommentRow(entry, showHighlightQuote = paragraph == null,
                                    onLogin = onLoginProvider?.takeIf { index == loginRow }?.let { login ->
                                        { login("weread") }
                                    }) { cursor ->
                                    repository.loadCommentReplies(checkNotNull(bundle), entry.id, cursor, entry.paragraphAnchorId)
                                }
                            }
                        }
                        if (loadingPage) item("page-loading") { CommentLoading() }
                        if (pageError) item("page-error") {
                            CommentStatus(tr("加载失败"), action = tr("重试"), onAction = { retryPage = true; request++ })
                        }
                        if (!load.loading && binding?.disabled != true && entries.isEmpty() && !loadingPage && !pageError &&
                            bundle?.notice == null && page?.hasMore != true && (!loadPage || page != null)) {
                            item("empty") { CommentStatus(tr("暂无评论"), action = tr("换一个源"), onAction = { showSources = true }) }
                        }
                        val nextCursor = page?.nextCursor
                        if (page?.hasMore == true && nextCursor != null && !pageError) item("more") {
                            WenkuTextButton(tr("加载更多"), { retryPage = false; cursor = nextCursor; request++ }, enabled = !loadingPage)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentTabs(
    tab: ChapterCommentTab, tabs: List<CommentTabCount>, motion: Boolean, onSelect: (ChapterCommentTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val haptics = LocalHapticFeedback.current
    val gap = 3.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().selectableGroup()
            .background(colors.onSurface.copy(alpha = .055f), PaperCrystal.Control).padding(gap),
    ) {
        val segmentWidth = (maxWidth - gap * (tabs.size - 1)).coerceAtLeast(0.dp) / tabs.size
        val targetOffset = (segmentWidth + gap) * tabs.indexOfFirst { it.tab == tab }.coerceAtLeast(0)
        val offset by animateDpAsState(targetOffset,
            if (motion) spring(dampingRatio = .82f, stiffness = 480f) else snap(), label = "comment tab indicator")
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset(x = if (motion) offset else targetOffset).width(segmentWidth).fillMaxHeight()
                .background(colors.primary.copy(alpha = .14f), PaperCrystal.Control))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for ((option, label, count) in tabs) {
                val selected = tab == option
                val labelTint by animateColorAsState(if (selected) colors.primary else colors.onSurface,
                    if (motion) tween(160) else snap(), label = "comment tab label")
                val countTint by animateColorAsState(if (selected) colors.primary else colors.onSurfaceVariant,
                    if (motion) tween(160) else snap(), label = "comment tab count")
                Column(Modifier.weight(1f).clip(PaperCrystal.Control)
                    .selectable(selected, role = Role.Tab) {
                        if (!selected) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(option)
                        }
                    }
                    .heightIn(min = 44.dp).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(tr(label), style = style.labelMedium, color = labelTint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatCommentCount(count), style = style.labelSmall, color = countTint)
                }
            }
        }
    }
}

private data class CommentTabCount(val tab: ChapterCommentTab, val label: String, val count: Int)

private fun commentTabCounts(summary: ChapterCommentSummary?, isComic: Boolean = false): List<CommentTabCount> = if (summary == null) emptyList() else listOf(
    CommentTabCount(ChapterCommentTab.Chapter, "章评", summary.chapterCommentCount),
    CommentTabCount(ChapterCommentTab.Highlights, "热门划线", if (isComic) 0 else summary.highlights.size),
    CommentTabCount(ChapterCommentTab.Book, if (isComic) "评论" else "书评", summary.bookReviewCount),
).filter { it.count > 0 }

private fun formatCommentCount(count: Int) = NumberFormat.getIntegerInstance().format(count)

private fun commentCountText(tab: CommentTabCount) = tr(when (tab.tab) {
    ChapterCommentTab.Chapter -> "%s 条章评"
    ChapterCommentTab.Highlights -> "%s 条热门划线"
    ChapterCommentTab.Book -> "%s 条书评"
}).format(formatCommentCount(tab.count))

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
        AppIconButton(Icons.Filled.Refresh, tr("刷新"), onClick, glyphSize = 19.dp)
        return
    }
    AppIconButton(onClick, enabled = false) {
        val rotation = if (motion) {
            val transition = rememberInfiniteTransition(label = "comment refresh")
            transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1_400, easing = LinearEasing)),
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
    onLogin: (() -> Unit)? = null,
    loadReplies: suspend (String?) -> SourceResult<NovelCommentReplyPage>,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val motion = rememberWenkuAccessibility().decorativeMotion
    if (item.isWeReadHighlight) {
        Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showHighlightQuote) CommentQuote(item.quoteText ?: item.content, maxLines = Int.MAX_VALUE)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val avatars = item.highlightAvatars.take(3)
                    if (avatars.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy((-5).dp)) {
                            for (url in avatars) {
                                AsyncImage(url, null, Modifier.size(22.dp).clip(CircleShape)
                                    .background(colors.surfaceVariant).border(1.5.dp, colors.surface, CircleShape),
                                    contentScale = ContentScale.Crop)
                            }
                        }
                    }
                    Text(tr("%s 人划线").format(formatCommentCount(item.likes)), style = style.labelSmall,
                        color = colors.onSurfaceVariant)
                }
                if (onLogin != null) {
                    val interaction = remember { MutableInteractionSource() }
                    Row(
                        Modifier.commentPressScale(motion, interaction).clip(CircleShape)
                            .background(colors.tertiary.copy(alpha = .13f))
                            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onLogin)
                            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(tr("登录查看想法"), style = style.labelMedium, color = colors.onSurface)
                        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp), tint = colors.tertiary)
                    }
                }
            }
        }
        return
    }
    val name = item.author.ifBlank { tr("读者") }
    var expanded by remember(item.id) { mutableStateOf(false) }
    val replyAngle by animateFloatAsState(if (expanded) 180f else 0f,
        if (motion) WenkuMotion.spring() else snap(), label = "reply disclosure")
    var remoteReplies by remember(item.id) { mutableStateOf<List<NovelCommentReply>>(emptyList()) }
    var cursor by remember(item.id) { mutableStateOf<String?>(null) }
    var hasFetched by remember(item.id) { mutableStateOf(false) }
    var loading by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf(false) }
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
    val resize = if (motion) Modifier.animateContentSize(spring(dampingRatio = .86f, stiffness = 420f)) else Modifier
    Column(modifier.fillMaxWidth().then(resize).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
            CommentAvatar(name, item.avatarUrl)
            Column(Modifier.weight(1f)) {
                Text(name, style = style.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        Text(item.content, style = style.bodyMedium, maxLines = if (reviewExpanded) Int.MAX_VALUE else 5,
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
                    CommentMetric(Icons.Rounded.ChatBubbleOutline,
                        if (expanded) tr("收起回复") else if (replyCount > 0) tr("查看回复（%d）").format(replyCount) else tr("查看回复"),
                        Modifier.commentPressScale(motion, interaction).clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = .05f))
                            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                            expanded = !expanded
                            if (expanded && replies.isEmpty() && !hasFetched && !error) fetchReplies()
                        }.padding(horizontal = 8.dp), disclosureAngle = replyAngle)
                } else if (replyCount > 0 || item.hasReplies) {
                    CommentMetric(Icons.Rounded.ChatBubbleOutline,
                        if (replyCount > 0) formatCommentCount(replyCount) else tr("有回复"))
                }
            }
        }
        AnimatedVisibility(expanded,
            enter = if (motion) expandVertically(WenkuMotion.spring()) + fadeIn(tween(170)) else EnterTransition.None,
            exit = if (motion) shrinkVertically(WenkuMotion.spring()) + fadeOut(tween(120)) else ExitTransition.None) {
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
                if (loading) CommentProgress(colors.primary, motion, Modifier.size(16.dp))
                if (error) {
                    CommentStatus(tr("加载失败"), action = tr("重试"), onAction = ::fetchReplies)
                } else if (hasMore && !loading) {
                    WenkuTextButton(tr("加载更多回复"), ::fetchReplies, compact = true)
                } else if (replies.isEmpty() && !loading) {
                    Text(tr("暂无回复"), style = style.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CommentAvatar(name: String, avatarUrl: String?) {
    val colors = MaterialTheme.colorScheme
    val tints = listOf(colors.primary, colors.secondary, colors.tertiary)
    val tint = tints[(name.hashCode() and Int.MAX_VALUE) % tints.size]
    Box(Modifier.size(32.dp).clip(CircleShape).background(Brush.linearGradient(listOf(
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
private fun CommentSourcePill(providerId: String?, provider: String, expanded: Boolean, motion: Boolean, onClick: () -> Unit) {
    val tint = MaterialTheme.colorScheme.primary
    val interaction = remember { MutableInteractionSource() }
    val angle by animateFloatAsState(if (expanded) 180f else 0f,
        if (motion) WenkuMotion.spring() else snap(), label = "comment source disclosure")
    Row(
        Modifier.commentPressScale(motion, interaction).clip(CircleShape).background(tint.copy(alpha = .09f))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button,
                onClickLabel = tr("切换评论源"), onClick = onClick)
            .heightIn(min = 32.dp).padding(start = 10.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!providerId.isNullOrBlank()) CommentBrandDot(providerId)
        Text(tr(provider), Modifier.weight(1f, fill = false), color = tint, style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Rounded.ExpandMore, null, tint = tint,
            modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = angle })
    }
}

@Composable
internal fun CommentLoading() {
    val colors = MaterialTheme.colorScheme
    val breathing = if (rememberWenkuAccessibility().decorativeMotion) {
        val transition = rememberInfiniteTransition(label = "comment skeleton")
        transition.animateFloat(.65f, 1f, infiniteRepeatable(tween(920, easing = WenkuMotion.ease), RepeatMode.Reverse),
            label = "skeleton ink opacity")
    } else null
    val ink = lerp(colors.onSurface, colors.tertiary, .28f).copy(alpha = .11f)
    Column(Modifier.fillMaxWidth().semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
        verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
        repeat(3) {
            Column(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = .03f), PaperCrystal.Card)
                .border(.5.dp, colors.outlineVariant.copy(alpha = .55f), PaperCrystal.Card)
                .padding(DesignTokens.SpaceMd).graphicsLayer { alpha = breathing?.value ?: 1f },
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.size(36.dp).background(ink, CircleShape))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Spacer(Modifier.size(82.dp, 9.dp).background(ink, PaperCrystal.Micro))
                        Spacer(Modifier.size(52.dp, 6.dp).background(ink, PaperCrystal.Micro))
                    }
                }
                for (width in listOf(1f, .88f, .62f)) {
                    Spacer(Modifier.fillMaxWidth(width).height(7.dp).background(ink, PaperCrystal.Micro))
                }
            }
        }
    }
}

@Composable
internal fun CommentStatus(
    title: String, action: String? = null, onAction: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceXs),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (action != null) WenkuTextButton(action, onAction, compact = true)
    }
}

@Composable
internal fun ChapterCommentFooter(
    load: ReaderCommentLoad?, ink: Color, compact: Boolean = false, onClick: () -> Unit,
) {
    val bundle = load?.comments?.bundle
    val binding = bundle?.binding
    val motion = rememberWenkuAccessibility().decorativeMotion
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (motion && pressed) .985f else 1f,
        if (motion) WenkuMotion.spring() else snap(), label = "comment footer press")
    val detail = when {
        load?.loading == true -> tr("加载评论中")
        binding?.disabled == true -> tr("查看书评")
        else -> commentTabCounts(bundle?.summary).joinToString(" · ", transform = ::commentCountText)
            .ifEmpty { tr("查看书评") }
    }
    // ContinuousChapter already allocated exactly 56 dp for the terminal row.
    val frame = if (compact) Modifier.widthIn(max = 180.dp).padding(end = 8.dp)
        else Modifier.fillMaxWidth().height(56.dp).padding(top = 6.dp)
    Column(frame) {
        if (!compact) HorizontalDivider(thickness = .5.dp, color = ink.copy(alpha = .18f))
        Row(Modifier.then(if (compact) Modifier else Modifier.fillMaxSize())
            .graphicsLayer { scaleX = if (motion) scale else 1f; scaleY = scaleX }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 3.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(detail, color = ink.copy(alpha = .82f), style = MaterialTheme.typography.labelMedium,
                fontSize = if (compact) DesignTokens.TypeMicro else MaterialTheme.typography.labelMedium.fontSize,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = !compact))
            Icon(Icons.Rounded.ChevronRight, null, tint = ink.copy(alpha = .60f),
                modifier = Modifier.size(if (compact) 12.dp else 16.dp))
        }
    }
}
