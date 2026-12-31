package com.example.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.comments.CommentLoginTarget
import com.example.comments.CommentMatcher
import com.example.comments.CommentSourceBinding
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentRepository
import com.example.comments.ProviderStatus
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.source.SourceResult
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PaperTextField
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.design.DesignTokens
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberCommentMotion
import kotlinx.coroutines.launch
import java.text.NumberFormat

private enum class ComicCommentTab(val label: String) {
    Episode("本话评论"),
    All("全部漫评"),
}

private val htmlTagPattern = Regex("""</?[a-zA-Z][^>]*>|&(?:#\d+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);""")

/**
 * Standalone single-source comic comments sheet.
 * Completely independent from novel multi-source aggregation, paragraphs, and highlights.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ComicCommentsSheet(
    repository: NovelCommentRepository,
    book: ReaderCommentBook,
    chapter: ReaderCommentChapter,
    load: ReaderCommentLoad,
    onRefresh: () -> Unit,
    onBindingChanged: () -> Unit,
    onClose: () -> Unit,
    onLoginProvider: ((String) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val motionSpec = rememberCommentMotion()
    val motion = motionSpec.decorative
    val haptic = rememberCommentHaptic()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val imageLoader = remember(context) { GenericCoverLoader.get(context) }

    val bundle = load.comments?.bundle
    val summary = bundle?.summary
    val binding = bundle?.binding?.takeIf { it.providerId.isNotBlank() && !it.disabled }
    val activeProviderId = binding?.providerId ?: summary?.providerId
    val activeProviderName = binding?.providerName?.takeIf { it.isNotBlank() }
        ?: summary?.providerName?.takeIf { it.isNotBlank() }

    val revisions by repository.providerRevisions.collectAsStateWithLifecycle()
    val comicProviders = remember(repository, revisions) {
        repository.comicProviderDescriptors().filter { repository.isProviderEnabled(it.id) }
    }
    val hasNativeSupport by produceState(false, repository, book.nativeSourceId, revisions) {
        value = repository.hasNativeCommentSupport(book.nativeSourceId)
    }

    var expanded by remember(book.localBookKey, chapter.index) { mutableStateOf(false) }
    var showSwitcher by remember(book.localBookKey) { mutableStateOf(false) }
    var showSearch by remember(book.localBookKey) { mutableStateOf(false) }
    var switchingTo by remember { mutableStateOf<String?>(null) }
    var switchError by remember { mutableStateOf(false) }

    val unbound = !load.loading && activeProviderId == null
    LaunchedEffect(unbound) {
        if (unbound) showSwitcher = true
    }

    // Inline single-source community search state
    val quickQueries = remember(book.title, book.author) {
        CommentMatcher.searchQueries(book.title, book.author)
    }
    var searchProviderId by remember(comicProviders) {
        mutableStateOf(comicProviders.firstOrNull { it.id == activeProviderId }?.id ?: comicProviders.firstOrNull()?.id.orEmpty())
    }
    var searchQuery by remember(book.title) {
        mutableStateOf(quickQueries.firstOrNull() ?: CommentMatcher.cleanSearchTitle(book.title).ifBlank { book.title })
    }
    var submittedQuery by remember(book.localBookKey) { mutableStateOf<String?>(null) }
    var searchBusy by remember { mutableStateOf(false) }
    var searchFailed by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<CommentMatcher.BookMatch>>(emptyList()) }

    LaunchedEffect(showSearch, searchProviderId, submittedQuery, revisions[searchProviderId]) {
        val q = submittedQuery?.trim().orEmpty()
        if (!showSearch || searchProviderId.isBlank() || q.isEmpty()) return@LaunchedEffect
        searchBusy = true
        searchFailed = false
        val primary = repository.searchRemoteBooks(searchProviderId, q)
        val resolved = if (primary is SourceResult.Success && primary.data.isEmpty()) {
            val fallback = (CommentMatcher.searchQueries(q) +
                q.trimEnd('！', '!', '？', '?', '。', '…', ' ', '\u3000'))
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && it != q }
            if (fallback != null) repository.searchRemoteBooks(searchProviderId, fallback) else primary
        } else primary
        when (resolved) {
            is SourceResult.Success -> {
                searchResults = CommentMatcher.rankBooks(book.title.ifBlank { q }, book.author, resolved.data)
            }
            is SourceResult.Error -> {
                searchResults = emptyList()
                searchFailed = true
            }
        }
        searchBusy = false
    }

    val episodeCount = bundle?.chapterCommentCount ?: summary?.chapterCommentCount ?: 0
    val allCount = bundle?.bookReviewCount ?: summary?.bookReviewCount ?: 0
    val hasBothTabs = episodeCount > 0 && allCount > 0
    var selectedTab by remember(book.localBookKey, chapter.index, activeProviderId) { mutableStateOf<ComicCommentTab?>(null) }
    val activeTab = when {
        hasBothTabs -> selectedTab ?: ComicCommentTab.Episode
        episodeCount > 0 -> ComicCommentTab.Episode
        allCount > 0 -> ComicCommentTab.All
        else -> ComicCommentTab.All
    }

    val pageKey = listOf(activeProviderId, summary?.remoteBookId, summary?.remoteChapterId, activeTab, load.refreshGeneration, revisions[activeProviderId])
    var page by remember(pageKey) { mutableStateOf<NovelCommentPage?>(null) }
    var loadingPage by remember(pageKey) { mutableStateOf(false) }
    var pageError by remember(pageKey) { mutableStateOf(false) }
    var cursor by remember(pageKey) { mutableStateOf<String?>(null) }
    var retryToken by remember(pageKey) { mutableIntStateOf(0) }
    var forceNext by remember(pageKey) { mutableStateOf(false) }
    var liveCount by remember(pageKey) { mutableIntStateOf(0) }

    val canFetchPage = summary != null && !load.loading && !showSearch &&
        bundle?.requiresLogin != true && bundle?.sessionStale != true && bundle?.notice == null &&
        (activeTab == ComicCommentTab.Episode && episodeCount > 0 || activeTab == ComicCommentTab.All && allCount > 0)

    LaunchedEffect(pageKey, retryToken, canFetchPage) {
        val activeBundle = bundle ?: return@LaunchedEffect
        if (!canFetchPage) return@LaunchedEffect
        loadingPage = true
        pageError = false
        val result = if (activeTab == ComicCommentTab.Episode) {
            repository.loadChapterComments(activeBundle, cursor, forceRefresh = forceNext)
        } else {
            repository.loadBookReviews(activeBundle, cursor, forceRefresh = forceNext)
        }
        when (result) {
            is SourceResult.Success -> {
                val merged = (page?.items.orEmpty() + result.data.items).distinctBy { it.providerId to it.id }
                page = result.data.copy(items = merged)
                liveCount = maxOf(liveCount, result.data.totalCount ?: 0, merged.size)
            }
            is SourceResult.Error -> pageError = true
        }
        forceNext = false
        loadingPage = false
    }

    val entries = page?.items.orEmpty()
    val isNativeActive = activeProviderId != null && activeProviderId == book.nativeSourceId && bundle?.isNativeSource == true
    val providerLogin = onLoginProvider?.let { login ->
        activeProviderId?.takeIf { CommentLoginTarget.forProvider(it) != null }?.let { id -> { login(id) } }
    }

    fun selectNative() {
        if (switchingTo != null) return
        haptic()
        switchingTo = "__native__"
        switchError = false
        scope.launch {
            try {
                repository.resetComicToNativeSource(book.localBookKey)
                showSwitcher = false
                showSearch = false
                onBindingChanged()
            } catch (_: Exception) {
                switchError = true
            } finally {
                switchingTo = null
            }
        }
    }

    fun selectCommunityProvider(providerId: String) {
        if (switchingTo != null) return
        haptic()
        switchingTo = providerId
        switchError = false
        scope.launch {
            try {
                when (val result = repository.quickSwitchProvider(book.localBookKey, book.title, book.author, providerId, isComic = true)) {
                    is SourceResult.Success -> {
                        if (result.data != null) {
                            showSwitcher = false
                            showSearch = false
                            onBindingChanged()
                        } else {
                            searchProviderId = providerId
                            showSearch = true
                            submittedQuery = searchQuery.trim().takeIf { it.isNotEmpty() }
                        }
                    }
                    is SourceResult.Error -> switchError = true
                }
            } finally {
                switchingTo = null
            }
        }
    }

    fun bindCandidate(match: CommentMatcher.BookMatch) {
        if (switchingTo != null) return
        val remote = match.book
        haptic()
        switchingTo = remote.providerId
        switchError = false
        scope.launch {
            try {
                repository.bindSingleSource(
                    CommentSourceBinding(
                        localBookKey = book.localBookKey,
                        providerId = remote.providerId,
                        providerName = remote.providerName,
                        remoteBookId = remote.bookId,
                        remoteBookTitle = remote.title,
                        remoteAuthor = remote.author,
                        manual = true,
                    ),
                )
                showSearch = false
                showSwitcher = false
                onBindingChanged()
            } catch (_: Exception) {
                switchError = true
            } finally {
                switchingTo = null
            }
        }
    }

    val sheetMaxHeight = LocalConfiguration.current.screenHeightDp.dp
    val sheetHeight by animateDpAsState(
        sheetMaxHeight * if (expanded) 0.90f else 0.50f,
        motionSpec.sheetSpring(),
        label = "comic comment sheet height",
    )

    PullOutBottomSheet(onDismissRequest = onClose, wideMaxWidth = AdaptiveSpec.sheetMaxWidth, dragHandle = null) {
        Column(
            Modifier.fillMaxWidth().height(sheetHeight)
                .padding(horizontal = DesignTokens.SpaceLg)
                .padding(bottom = 8.dp),
        ) {
            ComicCommentDetentHandle(expanded) { value ->
                if (expanded != value) {
                    haptic()
                    expanded = value
                }
            }

            // Header: title + single source pill + refresh + close
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("漫评"), style = style.titleMedium, maxLines = 1)
                Box(Modifier.weight(1f)) {
                    ComicSourcePill(
                        providerId = activeProviderId,
                        label = activeProviderName ?: tr("切换漫评源"),
                        expanded = showSwitcher || showSearch,
                        motion = motion,
                        onClick = {
                            haptic()
                            if (showSearch) {
                                showSearch = false
                                showSwitcher = false
                            } else {
                                showSwitcher = !showSwitcher
                            }
                        },
                    )
                }
                ComicRefreshButton(load.loading || loadingPage, motion, onRefresh)
                AppIconButton(Icons.Filled.Close, tr("关闭"), onClose, modifier = Modifier.size(36.dp), glyphSize = 19.dp)
            }

            // Inline single-source switcher panel (zero aggregation)
            AnimatedVisibility(
                showSwitcher && !showSearch,
                enter = if (motion) expandVertically(motionSpec.sheetSpring()) + fadeIn(motionSpec.standard()) else EnterTransition.None,
                exit = if (motion) shrinkVertically(motionSpec.sheetSpring()) + fadeOut(motionSpec.standard()) else ExitTransition.None,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (hasNativeSupport) {
                            SourceChoice(
                                label = tr("原书源"),
                                motion = motion,
                                providerId = book.nativeSourceId.orEmpty(),
                                selected = isNativeActive,
                                loading = switchingTo == "__native__",
                                enabled = switchingTo == null,
                                onClick = ::selectNative,
                            )
                        }
                        for (provider in comicProviders) {
                            val selected = !isNativeActive && activeProviderId == provider.id
                            SourceChoice(
                                label = tr(shortCommentProvider(provider.id, provider.name)),
                                motion = motion,
                                providerId = provider.id,
                                selected = selected || switchingTo == provider.id,
                                loading = switchingTo == provider.id,
                                enabled = switchingTo == null,
                                onClick = { selectCommunityProvider(provider.id) },
                            )
                        }
                        if (comicProviders.isNotEmpty()) {
                            SourceChoice(
                                label = tr("搜索绑定"),
                                motion = motion,
                                selected = showSearch,
                                enabled = switchingTo == null,
                                search = true,
                                onClick = {
                                    haptic()
                                    showSearch = !showSearch
                                    if (showSearch && submittedQuery == null && searchQuery.isNotBlank()) {
                                        submittedQuery = searchQuery.trim()
                                    }
                                },
                            )
                        }
                    }
                    if (switchError) {
                        CommentStatus(Icons.Filled.CloudOff, label = tr("评论源设置保存失败，请重试"))
                    }
                }
            }

            // Inline single-source community search box
            AnimatedVisibility(
                showSearch && comicProviders.isNotEmpty(),
                enter = if (motion) expandVertically(motionSpec.sheetSpring()) + fadeIn(motionSpec.standard()) else EnterTransition.None,
                exit = if (motion) shrinkVertically(motionSpec.sheetSpring()) + fadeOut(motionSpec.standard()) else ExitTransition.None,
            ) {
                val focus = LocalFocusManager.current
                val keyboard = LocalSoftwareKeyboardController.current
                val submitSearch = {
                    keyboard?.hide()
                    focus.clearFocus()
                    submittedQuery = searchQuery.trim().takeIf { it.isNotEmpty() }
                }
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIconButton(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            tr("返回"),
                            onClick = { showSearch = false },
                            modifier = Modifier.size(34.dp),
                            glyphSize = 18.dp,
                        )
                        for (provider in comicProviders) {
                            SourceChoice(
                                label = tr(shortCommentProvider(provider.id, provider.name)),
                                motion = motion,
                                providerId = provider.id,
                                selected = searchProviderId == provider.id,
                                onClick = {
                                    searchProviderId = provider.id
                                    submittedQuery = searchQuery.trim().takeIf { it.isNotEmpty() }
                                },
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                    ) {
                        PaperTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it.take(150) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text(tr("搜索漫评源")) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                        )
                        WenkuTextButton(tr("搜索"), submitSearch, enabled = searchQuery.isNotBlank())
                    }
                    if (quickQueries.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (candidate in quickQueries) {
                                val active = candidate == searchQuery.trim()
                                Box(
                                    Modifier.clip(CircleShape)
                                        .background(if (active) colors.primary.copy(alpha = .14f) else colors.onSurface.copy(alpha = .06f))
                                        .clickable {
                                            haptic()
                                            searchQuery = candidate
                                            submittedQuery = candidate
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        candidate,
                                        style = style.labelSmall,
                                        color = if (active) colors.primary else colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showSearch) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).testTag("comic-comment-search-list"),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                ) {
                    when {
                        searchBusy -> item("search-loading") { CommentLoading(compact = true) }
                        searchFailed -> item("search-error") {
                            CommentStatus(Icons.Filled.CloudOff, action = tr("重试")) {
                                submittedQuery = searchQuery.trim().takeIf { it.isNotEmpty() }
                            }
                        }
                        searchResults.isEmpty() && submittedQuery != null -> item("search-empty") {
                            CommentStatus(label = tr("未找到匹配的漫画"))
                        }
                        else -> itemsIndexed(searchResults, key = { _, m -> "${m.book.providerId}:${m.book.bookId}" }) { _, match ->
                            val remote = match.book
                            val selected = activeProviderId == remote.providerId && binding?.remoteBookId == remote.bookId
                            GlassCard(
                                modifier = Modifier.fillMaxWidth().then(
                                    if (selected) Modifier.border(.75.dp, colors.primary.copy(alpha = .45f), PaperCrystal.Card)
                                    else Modifier,
                                ),
                                shape = PaperCrystal.Card,
                                onClick = { bindCandidate(match) },
                            ) {
                                Row(
                                    Modifier.padding(DesignTokens.SpaceMd),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier.size(42.dp, 58.dp).clip(PaperCrystal.Micro)
                                            .background(colors.primary.copy(alpha = .09f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Book, null, tint = colors.primary.copy(alpha = .65f), modifier = Modifier.size(18.dp))
                                        if (!remote.coverUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = remote.coverUrl,
                                                imageLoader = imageLoader,
                                                contentDescription = null,
                                                modifier = Modifier.matchParentSize(),
                                                contentScale = ContentScale.Crop,
                                            )
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(remote.title, style = style.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (remote.author.isNotBlank()) {
                                            Text(remote.author, style = style.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (selected) CommentPill(tr("已绑定"), colors.primary)
                                    }
                                }
                            }
                        }
                    }
                }
                return@Column
            }

            // Adaptive tabs: 2 tabs only when both episode and gallery/book comments exist
            if (hasBothTabs) {
                ComicCommentTabs(
                    selected = activeTab,
                    episodeCount = episodeCount,
                    allCount = allCount,
                    motion = motion,
                    onSelect = {
                        haptic()
                        selectedTab = it
                    },
                )
            } else if (summary != null && (episodeCount > 0 || allCount > 0)) {
                val count = if (activeTab == ComicCommentTab.Episode) episodeCount else maxOf(allCount, liveCount)
                Text(
                    text = "${tr(activeTab.label)} ${formatPillCount(count)}",
                    style = style.labelMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            val listState = rememberLazyListState()
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).testTag("comic-comment-list"),
                state = listState,
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                when {
                    load.loading -> item("loading") { CommentLoading() }
                    (bundle?.sessionStale == true || bundle?.requiresLogin == true) && providerLogin != null -> item("login") {
                        CommentStatus(
                            icon = Icons.Filled.Lock,
                            action = tr("登录"),
                            brand = activeProviderId?.let { it to (activeProviderName ?: it) },
                            onAction = providerLogin,
                        )
                    }
                    bundle?.notice != null -> item("notice") {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CommentStatus(Icons.Filled.CloudOff, action = tr("重试"), label = bundle.notice, onAction = onRefresh)
                            if (comicProviders.isNotEmpty()) {
                                WenkuTextButton(tr("切换其他漫评源"), { showSwitcher = true }, compact = true)
                            }
                        }
                    }
                    activeProviderId == null -> item("unbound") {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CommentStatus(label = tr("当前漫画暂不支持原站评论"))
                            if (comicProviders.isNotEmpty()) {
                                WenkuTextButton(tr("切换其他漫评源"), { showSwitcher = true }, compact = true)
                            }
                        }
                    }
                }

                itemsIndexed(entries, key = { _, entry -> "${entry.providerId}:${entry.id}" }) { index, entry ->
                    Column(if (motion) Modifier.animateItem() else Modifier) {
                        if (index > 0) HorizontalDivider(thickness = .5.dp, color = colors.outlineVariant.copy(alpha = .45f))
                        ComicCommentCard(
                            item = entry,
                            imageLoader = imageLoader,
                            motion = motion,
                            loadReplies = { replyCursor ->
                                repository.loadCommentReplies(checkNotNull(bundle), entry, replyCursor)
                            },
                        )
                    }
                }

                if (loadingPage) item("page-loading") { CommentLoading(compact = entries.isNotEmpty()) }

                if (pageError) item("page-error") {
                    CommentStatus(Icons.Filled.CloudOff, action = tr("重试")) {
                        forceNext = true
                        retryToken++
                    }
                }

                if (!load.loading && !loadingPage && !pageError && bundle?.notice == null &&
                    bundle?.requiresLogin != true && bundle?.sessionStale != true &&
                    activeProviderId != null && entries.isEmpty() && (!canFetchPage || page != null)
                ) {
                    item("empty") {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CommentStatus(label = tr("暂无漫评"))
                            if (comicProviders.isNotEmpty() || hasNativeSupport) {
                                WenkuTextButton(tr("切换其他漫评源"), { showSwitcher = true }, compact = true)
                            }
                        }
                    }
                }

                val nextCursor = page?.nextCursor
                if (page?.hasMore == true && nextCursor != null && !pageError && !loadingPage) {
                    item("more") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            WenkuTextButton(tr("加载更多"), {
                                cursor = nextCursor
                                retryToken++
                            }, compact = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComicSourcePill(
    providerId: String?,
    label: String,
    expanded: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (providerId != null) commentBrandColor(providerId, colors.primary) else colors.primary
    val interaction = remember { MutableInteractionSource() }
    val angle by animateFloatAsState(
        if (expanded) 180f else 0f,
        rememberCommentMotion().sheetSpring(),
        label = "comic source pill chevron",
    )
    Row(
        Modifier.testTag("comic-comment-source-pill")
            .commentPressScale(motion, interaction)
            .clip(CircleShape)
            .background(tint.copy(alpha = .10f))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 32.dp)
            .padding(start = 10.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (providerId != null) CommentBrandDot(providerId)
        Text(
            tr(label),
            Modifier.weight(1f, fill = false),
            color = lerp(tint, colors.onSurface, .22f),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            Icons.Rounded.ExpandMore,
            null,
            tint = lerp(tint, colors.onSurface, .22f),
            modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = angle },
        )
    }
}

@Composable
private fun ComicCommentTabs(
    selected: ComicCommentTab,
    episodeCount: Int,
    allCount: Int,
    motion: Boolean,
    onSelect: (ComicCommentTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val motionSpec = rememberCommentMotion()
    val tabs = listOf(ComicCommentTab.Episode to episodeCount, ComicCommentTab.All to allCount)
    val gap = 3.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).selectableGroup()
            .background(colors.onSurface.copy(alpha = .055f), PaperCrystal.Control).padding(gap),
    ) {
        val segmentWidth = (maxWidth - gap).coerceAtLeast(0.dp) / 2
        val targetOffset = (segmentWidth + gap) * tabs.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        val offset by animateDpAsState(targetOffset, motionSpec.indicator(), label = "comic tab indicator")
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.offset(x = if (motion) offset else targetOffset)
                    .width(segmentWidth).fillMaxHeight()
                    .background(colors.primary.copy(alpha = .14f), PaperCrystal.Control),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for ((tab, count) in tabs) {
                val active = tab == selected
                val tint by animateColorAsState(
                    if (active) colors.primary else colors.onSurface,
                    motionSpec.emphasized(),
                    label = "comic tab tint",
                )
                Row(
                    Modifier.weight(1f).clip(PaperCrystal.Control)
                        .selectable(active, role = Role.Tab) { if (!active) onSelect(tab) }
                        .heightIn(min = 40.dp).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr(tab.label), style = style.labelMedium, color = tint, maxLines = 1)
                    Text(
                        formatPillCount(count),
                        style = style.labelSmall.copy(fontFeatureSettings = "tnum", fontSize = 10.sp),
                        color = if (active) colors.primary else colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComicCommentCard(
    item: NovelCommentItem,
    imageLoader: coil.ImageLoader,
    motion: Boolean,
    loadReplies: suspend (String?) -> SourceResult<com.example.comments.NovelCommentReplyPage>,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography
    val motionSpec = rememberCommentMotion()
    val name = item.author.ifBlank { tr("读者") }
    val cleanContent = remember(item.content) {
        if (htmlTagPattern.containsMatchIn(item.content)) CommentMatcher.plainAnchorText(item.content).trim()
        else item.content.trim()
    }
    var contentExpanded by remember(item.id, cleanContent) { mutableStateOf(false) }
    var overflows by remember(item.id, cleanContent) { mutableStateOf(false) }
    var repliesExpanded by remember(item.id) { mutableStateOf(false) }
    var remoteReplies by remember(item.id) { mutableStateOf<List<NovelCommentReply>>(emptyList()) }
    var replyCursor by remember(item.id) { mutableStateOf<String?>(null) }
    var repliesFetched by remember(item.id) { mutableStateOf(false) }
    var repliesLoading by remember(item.id) { mutableStateOf(false) }
    var repliesError by remember(item.id) { mutableStateOf(false) }
    val replyAngle by animateFloatAsState(if (repliesExpanded) 180f else 0f, motionSpec.sheetSpring(), label = "comic reply arrow")
    val scope = rememberCoroutineScope()

    val replies = (item.replies + remoteReplies).distinctBy { it.id }
    val replyCount = maxOf(item.replyCount, replies.size)
    val hasMoreReplies = item.canLoadMoreReplies && (!repliesFetched || replyCursor != null)

    fun fetchReplies() {
        if (repliesLoading || !hasMoreReplies) return
        repliesLoading = true
        repliesError = false
        scope.launch {
            try {
                when (val result = loadReplies(replyCursor)) {
                    is SourceResult.Success -> {
                        remoteReplies = (remoteReplies + result.data.items).distinctBy { it.id }
                        replyCursor = result.data.nextCursor
                        repliesFetched = true
                    }
                    is SourceResult.Error -> repliesError = true
                }
            } finally {
                repliesLoading = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().animateContentSize(motionSpec.sheetSpring()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
        ) {
            ComicCommentAvatar(name, item.avatarUrl, imageLoader, 32.dp)
            Column(Modifier.weight(1f)) {
                Text(name, style = style.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.createdAtText?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = style.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
            item.ratingOutOfTen?.let { CommentPill("★ $it.0", colors.tertiary) }
            if (item.isHot) CommentPill(tr("热"), colors.tertiary)
        }

        Text(
            text = cleanContent,
            style = style.bodyMedium,
            maxLines = if (contentExpanded) Int.MAX_VALUE else 6,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!contentExpanded) overflows = it.hasVisualOverflow },
        )

        if (overflows || contentExpanded) {
            val interaction = remember { MutableInteractionSource() }
            Text(
                tr(if (contentExpanded) "收起" else "展开"),
                color = colors.primary,
                style = style.labelMedium,
                modifier = Modifier.commentPressScale(motion, interaction)
                    .clip(CircleShape)
                    .background(colors.primary.copy(alpha = .08f))
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                        contentExpanded = !contentExpanded
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        if (item.likes > 0 || replyCount > 0 || item.hasReplies || hasMoreReplies || repliesExpanded) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (item.likes > 0) {
                    Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.ThumbUpOffAlt, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(NumberFormat.getIntegerInstance().format(item.likes), style = style.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
                if (replies.isNotEmpty() || hasMoreReplies || repliesExpanded) {
                    val interaction = remember { MutableInteractionSource() }
                    val label = if (repliesExpanded) tr("收起回复")
                        else if (replyCount > 0) tr("查看回复（%d）").format(replyCount) else tr("查看回复")
                    Row(
                        Modifier.semantics { contentDescription = label }
                            .commentPressScale(motion, interaction)
                            .clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = .05f))
                            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                                repliesExpanded = !repliesExpanded
                                if (repliesExpanded && replies.isEmpty() && !repliesFetched && !repliesError) fetchReplies()
                            }
                            .heightIn(min = 28.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.ChatBubbleOutline, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(if (replyCount > 0) formatPillCount(replyCount) else "…", style = style.labelSmall, color = colors.onSurfaceVariant)
                        Icon(Icons.Rounded.ExpandMore, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = replyAngle })
                    }
                }
            }
        }

        AnimatedVisibility(
            repliesExpanded,
            enter = if (motion) expandVertically(motionSpec.sheetSpring()) + fadeIn(motionSpec.standard()) else EnterTransition.None,
            exit = if (motion) shrinkVertically(motionSpec.sheetSpring()) + fadeOut(motionSpec.standard()) else ExitTransition.None,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp)
                    .clip(PaperCrystal.Inset)
                    .background(colors.onSurface.copy(alpha = .035f))
                    .drawBehind {
                        val edge = 2.dp.toPx().coerceAtMost(size.width)
                        val start = if (layoutDirection == LayoutDirection.Rtl) size.width - edge else 0f
                        drawRect(colors.primary.copy(alpha = .24f), Offset(start, 0f), Size(edge, size.height))
                    }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (reply in replies) {
                    val replyAuthor = reply.author.ifBlank { tr("读者") }
                    val replyHeader = reply.replyToAuthor?.takeIf { it.isNotBlank() }
                        ?.let { tr("%s 回复 %s").format(replyAuthor, it) } ?: replyAuthor
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(replyHeader, style = style.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (htmlTagPattern.containsMatchIn(reply.content)) CommentMatcher.plainAnchorText(reply.content).trim()
                            else reply.content.trim(),
                            style = style.bodySmall,
                        )
                    }
                }
                if (repliesLoading) {
                    if (motion) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.5.dp, color = colors.primary)
                    else CircularProgressIndicator(
                        progress = { .70f },
                        modifier = Modifier.size(16.dp).clearAndSetSemantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
                        strokeWidth = 1.5.dp,
                        color = colors.primary,
                    )
                }
                if (repliesError) {
                    CommentStatus(Icons.Filled.CloudOff, action = tr("重试"), onAction = ::fetchReplies)
                } else if (hasMoreReplies && !repliesLoading) {
                    WenkuTextButton(tr("加载更多"), ::fetchReplies, compact = true)
                }
            }
        }
    }
}

@Composable
private fun ComicCommentAvatar(name: String, avatarUrl: String?, imageLoader: coil.ImageLoader, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val tints = listOf(colors.primary, colors.secondary, colors.tertiary)
    val tint = tints[(name.hashCode() and Int.MAX_VALUE) % tints.size]
    Box(
        Modifier.size(size).clip(CircleShape).background(
            Brush.linearGradient(listOf(lerp(colors.surface, tint, .34f), lerp(colors.surface, tint, .15f))),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.take(Character.charCount(name.codePointAt(0))),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurface,
        )
        if (!avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = avatarUrl,
                imageLoader = imageLoader,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun ComicRefreshButton(loading: Boolean, motion: Boolean, onClick: () -> Unit) {
    if (!loading) {
        AppIconButton(Icons.Filled.Refresh, tr("刷新"), onClick, modifier = Modifier.size(36.dp), glyphSize = 19.dp)
        return
    }
    val motionSpec = rememberCommentMotion()
    AppIconButton(onClick, modifier = Modifier.size(36.dp), enabled = false) {
        val rotation = if (motion) {
            rememberInfiniteTransition(label = "comic comment refresh")
                .animateFloat(0f, 360f, motionSpec.refresh(), label = "comic refresh rotation")
        } else null
        Icon(
            Icons.Filled.Refresh,
            tr("刷新"),
            tint = LocalContentColor.current.copy(alpha = .55f),
            modifier = Modifier.size(19.dp).graphicsLayer { rotationZ = rotation?.value ?: 0f },
        )
    }
}

@Composable
private fun ComicCommentDetentHandle(expanded: Boolean, onDetent: (Boolean) -> Unit) {
    val current by rememberUpdatedState(onDetent)
    val motion = rememberCommentMotion()
    val width by animateDpAsState(if (expanded) 40.dp else 32.dp, motion.sheetSpring(), label = "comic detent width")
    val tint by animateColorAsState(
        if (expanded) MaterialTheme.colorScheme.primary.copy(alpha = .55f) else MaterialTheme.colorScheme.outlineVariant,
        motion.standard(),
        label = "comic detent tint",
    )
    val threshold = with(LocalDensity.current) { 18.dp.toPx() }
    Box(
        Modifier.fillMaxWidth().height(20.dp).testTag("comic-comment-detent")
            .clickable(role = Role.Button, onClickLabel = tr(if (expanded) "收起" else "展开")) { current(!expanded) }
            .pointerInput(threshold) {
                var total = 0f
                detectVerticalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                    if (kotlin.math.abs(total) >= threshold) current(total < 0f)
                }) { change, amount ->
                    change.consume()
                    total += amount
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            Modifier.size(if (motion.decorative) width else if (expanded) 40.dp else 32.dp, 4.dp)
                .background(if (motion.decorative) tint else MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
    }
}
