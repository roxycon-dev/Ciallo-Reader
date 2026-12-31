package com.example.ui.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.comments.CommentMatcher
import com.example.comments.CommentMatcher.MatchSignal
import com.example.comments.CommentSourceBinding
import com.example.comments.NovelCommentRepository
import com.example.comments.SourceScope
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.source.SourceResult
import com.example.ui.CommentSwitch
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PaperTextField
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.design.DesignTokens
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALL_PROVIDERS = ""

private class CommentSearch(val query: String)

private sealed interface CommentSearchStatus {
    data object Idle : CommentSearchStatus
    data object Loading : CommentSearchStatus
    data object Empty : CommentSearchStatus
    data object Failed : CommentSearchStatus
    data class Found(val count: Int) : CommentSearchStatus
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CommentSourceMatchSheet(
    repository: NovelCommentRepository, book: ReaderCommentBook, load: ReaderCommentLoad,
    onChanged: (showComments: Boolean) -> Unit, onClose: () -> Unit, initialProviderId: String? = null,
    isComic: Boolean = false,
) {
    var binding by remember(book) { mutableStateOf(load.comments?.bundle?.binding) }
    val loaded = load.comments
    val multiSource = !isComic && repository.isAggregationEnabled()
    var set by remember(book) { mutableStateOf(loaded?.bundle?.bindingSet) }
    var suggestions by remember(book) { mutableStateOf(repository.cachedDiscoverySuggestions(book.localBookKey)) }
    var smartMatching by remember { mutableStateOf(false) }
    LaunchedEffect(loaded) {
        if (loaded != null) {
            binding = loaded.bundle.binding
            set = loaded.bundle.bindingSet
        }
    }
    LaunchedEffect(book, multiSource, initialProviderId) {
        if (multiSource && initialProviderId == null) {
            val existing = set
            if (existing != null) repository.ensureBindingSet(existing)
            val discovered = repository.discoverAll(book.localBookKey, book.title, book.author, isComic,
                native = existing?.sources?.firstOrNull { it.providerId == book.nativeSourceId && it.remoteBookId == book.nativeBookId },
                localChapters = book.chapterTitles, forceRefresh = true)
            suggestions = repository.cachedDiscoverySuggestions(book.localBookKey)
            if (discovered != existing) {
                set = discovered
                onChanged(false)
            }
        }
    }
    val bound = binding?.takeIf { it.providerId.isNotBlank() }
    val revisions by repository.providerRevisions.collectAsStateWithLifecycle()
    val providers = remember(repository, revisions, isComic, multiSource) {
        val base = if (isComic) repository.comicProviderDescriptors() else repository.novelProviderDescriptors()
        base.filter {
            repository.isProviderEnabled(it.id) && (!multiSource || repository.isDiscoveryProvider(it.id, isComic))
        }
    }
    val allowAllSearch = !isComic && providers.size > 1
    var pickedProvider by remember(book, repository, initialProviderId, allowAllSearch) {
        mutableStateOf(
            when {
                initialProviderId != null -> initialProviderId
                allowAllSearch -> ALL_PROVIDERS
                else -> null
            },
        )
    }
    val providerId = when {
        allowAllSearch && pickedProvider == ALL_PROVIDERS -> ALL_PROVIDERS
        else -> providers.firstOrNull { it.id == pickedProvider }?.id
            ?: if (allowAllSearch && initialProviderId == null) ALL_PROVIDERS
            else providers.firstOrNull { it.id == bound?.providerId }?.id
                ?: providers.firstOrNull()?.id.orEmpty()
    }
    val isAllSelected = providerId == ALL_PROVIDERS && allowAllSearch
    val quickQueries = remember(book.title, book.author) {
        CommentMatcher.searchQueries(book.title, book.author)
    }
    var query by remember(book) {
        mutableStateOf(quickQueries.firstOrNull() ?: book.title)
    }
    var search by remember(book, repository, initialProviderId) { mutableStateOf<CommentSearch?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf(false) }
    var feedbackMessage by remember(book) { mutableStateOf<String?>(null) }
    val revision = if (isAllSelected) revisions else revisions[providerId]
    val canSearch = isAllSelected || providerId.isNotBlank()
    LaunchedEffect(canSearch, bound, initialProviderId, isAllSelected) {
        if (canSearch && (bound == null || initialProviderId != null || isAllSelected) && search == null && query.isNotBlank()) {
            search = CommentSearch(query.trim())
        }
    }
    val request = search
    var searchComplete by remember(providerId, request, revision, canSearch) { mutableStateOf(false) }
    val searchResult by produceState<SourceResult<List<CommentMatcher.BookMatch>>?>(null, providerId, request, revision, canSearch) {
        value = null
        if (request != null && canSearch) {
            value = if (isAllSelected) {
                repository.searchAllNovelProviders(request.query, book.title, book.author)
            } else {
                repository.searchRemoteBooks(providerId, request.query).map { books ->
                    withContext(Dispatchers.Default) {
                        CommentMatcher.rankBooks(book.title.ifBlank { request.query }, book.author, books)
                    }
                }
            }
            searchComplete = true
        }
    }
    val results = searchResult.takeIf { searchComplete }
    val rankedResults = (results as? SourceResult.Success)?.data.orEmpty()
    val suggestionMatches = remember(suggestions, providerId, isAllSelected, request, book.title, book.author) {
        val relevant = suggestions.filter {
            (isAllSelected || it.providerId == providerId) &&
                (request == null || request.query == book.title || request.query in quickQueries)
        }
        if (relevant.isEmpty()) emptyList()
        else CommentMatcher.rankBooks(book.title, book.author, relevant)
    }
    val matches = (rankedResults + suggestionMatches).distinctBy { it.book.providerId to it.book.bookId }
    val boundSources = set?.sources.orEmpty().filter { it.providerId.isNotBlank() }
    val status = when (results) {
        null -> if (request != null && canSearch) CommentSearchStatus.Loading else CommentSearchStatus.Idle
        is SourceResult.Error -> CommentSearchStatus.Failed
        is SourceResult.Success -> if (matches.isEmpty()) CommentSearchStatus.Empty else CommentSearchStatus.Found(matches.size)
    }
    val style = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val imageLoader = remember(context) { GenericCoverLoader.get(context) }

    fun edit(showComments: Boolean = false, block: suspend () -> CommentSourceBinding?) {
        if (busy) return
        busy = true
        editError = false
        scope.launch {
            try {
                binding = block()
                onChanged(showComments)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                editError = true
            } finally {
                busy = false
            }
        }
    }
    suspend fun save(binding: CommentSourceBinding): CommentSourceBinding {
        repository.saveBinding(binding)
        return binding
    }
    fun editSources(block: suspend () -> Unit) {
        edit {
            set?.let { repository.ensureBindingSet(it) }
            block()
            set = repository.getBindingSet(book.localBookKey)
            set?.primaryBinding()
        }
    }
    fun offset(value: Int) {
        if (bound != null && value != bound.chapterOffset) edit {
            save(bound.copy(chapterOffset = value))
        }
    }
    fun runSmartMatch() {
        if (smartMatching || busy || !multiSource) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        smartMatching = true
        editError = false
        scope.launch {
            try {
                val existing = set
                if (existing != null) repository.ensureBindingSet(existing)
                val discovered = repository.discoverAll(
                    book.localBookKey, book.title, book.author, isComic = false,
                    native = existing?.sources?.firstOrNull {
                        it.providerId == book.nativeSourceId && it.remoteBookId == book.nativeBookId
                    },
                    localChapters = book.chapterTitles, forceRefresh = true,
                )
                suggestions = repository.cachedDiscoverySuggestions(book.localBookKey)
                set = discovered
                binding = discovered.primaryBinding()
                feedbackMessage = discovered.primaryBinding()?.let {
                    tr("已绑定 %s · %s").format(tr(shortCommentProvider(it.providerId, it.providerName)), it.remoteBookTitle)
                }
                onChanged(false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                editError = true
            } finally {
                smartMatching = false
            }
        }
    }

    val maxHeight = (LocalConfiguration.current.screenHeightDp * .85f).dp
    val showQuickQueries = quickQueries.size > 1 || (quickQueries.isNotEmpty() && quickQueries.first() != query.trim())

    PullOutBottomSheet(onDismissRequest = onClose, wideMaxWidth = AdaptiveSpec.sheetMaxWidth, fitKeyboard = true) {
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val submit = {
            keyboard?.hide()
            focus.clearFocus()
            search = query.trim().takeIf { it.isNotEmpty() }?.let(::CommentSearch)
        }
        val listState = rememberLazyListState()
        LaunchedEffect(providerId, request, status, canSearch) {
            if (request != null && canSearch) {
                withFrameNanos { }
                val layout = listState.layoutInfo
                val statusIndex = if (multiSource) boundSources.size + (if (editError) 1 else 0) else 1
                val firstIndex = statusIndex + (if (status is CommentSearchStatus.Found) 1 else 0)
                val firstResult = layout.visibleItemsInfo.firstOrNull { it.index == firstIndex }
                if (layout.totalItemsCount > statusIndex && (firstResult == null ||
                        firstResult.offset + firstResult.size > layout.viewportEndOffset)) {
                    listState.scrollToItem(statusIndex)
                }
            }
        }
        Column(
            Modifier.heightIn(max = maxHeight).padding(horizontal = DesignTokens.SpaceLg),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(tr("切换评论源"), style = style.titleLarge, modifier = Modifier.weight(1f))
                    if (multiSource) {
                        Row(
                            Modifier.testTag("comment-smart-match")
                                .clip(CircleShape)
                                .background(colors.primary.copy(alpha = .10f))
                                .combinedClickable(enabled = !smartMatching && !busy, onClick = ::runSmartMatch)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = colors.primary, modifier = Modifier.size(14.dp))
                            Text(tr("智能匹配"), style = style.labelMedium, color = colors.primary, maxLines = 1)
                        }
                    }
                    AppIconButton(Icons.Filled.Close, tr("关闭"), onClose)
                }
                Text(
                    tr(if (multiSource) "管理本书各平台评论绑定，点击下方书目即可绑定或替换" else "选择本书对应的平台书目以加载评论"),
                    style = style.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            feedbackMessage?.let { message ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(PaperCrystal.Control)
                        .background(colors.primary.copy(alpha = .10f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        message,
                        style = style.labelMedium,
                        color = colors.primary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    WenkuTextButton(tr("查看评论"), { onChanged(true) }, compact = true)
                }
            }
            if (canSearch) {
                val railItems = buildList {
                    if (allowAllSearch) add(ALL_PROVIDERS to tr("全部"))
                    providers.forEach { add(it.id to tr(it.name)) }
                }
                val selectedIndex = railItems.indexOfFirst { it.first == providerId }.coerceAtLeast(0)
                val providerList = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
                LaunchedEffect(selectedIndex) {
                    if (providerList.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
                        providerList.scrollToItem(selectedIndex)
                    }
                }
                LazyRow(state = providerList, horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceXs)) {
                    items(railItems, key = { it.first.ifEmpty { "__all__" } }) { (id, label) ->
                        SourceChoice(
                            label = label,
                            motion = motion,
                            providerId = id.takeIf { it.isNotEmpty() },
                            selected = id == providerId,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            pickedProvider = id
                            submit()
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                ) {
                    PaperTextField(
                        query, { query = it.take(150) }, Modifier.weight(1f), singleLine = true,
                        label = { Text(tr("搜索书名")) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                    )
                    WenkuTextButton(tr("搜索"), submit, enabled = query.isNotBlank())
                }
                if (showQuickQueries) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("comment-quick-queries"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (candidate in quickQueries) {
                            val active = candidate == query.trim()
                            Box(
                                Modifier.clip(CircleShape)
                                    .background(if (active) colors.primary.copy(alpha = .14f) else colors.onSurface.copy(alpha = .06f))
                                    .combinedClickable(onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        query = candidate
                                        submit()
                                    })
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
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("comment-match-list"),
                state = listState,
                contentPadding = PaddingValues(bottom = DesignTokens.SpaceLg),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
            ) {
                if (multiSource) {
                    if (boundSources.isNotEmpty()) {
                        item("bound-header") {
                            Text(
                                "${tr("已绑定评论源")} (${boundSources.size})",
                                style = style.labelMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    items(boundSources, key = { "bound:" + it.providerId }) { source ->
                        val shortName = tr(shortCommentProvider(source.providerId, source.providerName))
                        val offsetLabel = if (source.chapterOffset == 0) "0" else "%+d".format(source.chapterOffset)
                        GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Card) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .testTag("comment-bound-" + source.providerId)
                                    .padding(horizontal = DesignTokens.SpaceMd, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    CommentBrandDot(source.providerId)
                                    Text(
                                        shortName,
                                        style = style.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                    )
                                    Text(
                                        source.remoteBookTitle,
                                        style = style.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Switch(
                                        checked = !source.disabled,
                                        onCheckedChange = { checked ->
                                            editSources { repository.setBindingSourceDisabled(book.localBookKey, source.providerId, !checked) }
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.scale(0.80f).semantics {
                                            contentDescription = shortName
                                        },
                                    )
                                    AppIconButton(
                                        Icons.Filled.Close,
                                        tr("移除"),
                                        onClick = {
                                            editSources { repository.removeBindingSource(book.localBookKey, source.providerId) }
                                        },
                                        modifier = Modifier.size(32.dp),
                                        glyphSize = 16.dp,
                                        enabled = !busy,
                                    )
                                }
                                if (source.scope == SourceScope.CHAPTER) {
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(PaperCrystal.Control)
                                            .background(colors.onSurface.copy(alpha = .04f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(tr("章节偏移"), style = style.labelSmall, color = colors.onSurface)
                                        Text(
                                            tr("错位微调"),
                                            style = style.labelSmall,
                                            color = colors.onSurfaceVariant.copy(alpha = .75f),
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        WenkuTextButton("−1", {
                                            editSources { repository.updateBindingSourceOffset(book.localBookKey, source.providerId, -1) }
                                        }, compact = true, enabled = !busy && source.chapterOffset > Int.MIN_VALUE)
                                        Text(
                                            offsetLabel,
                                            style = style.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.widthIn(min = 24.dp),
                                        )
                                        WenkuTextButton("+1", {
                                            editSources { repository.updateBindingSourceOffset(book.localBookKey, source.providerId, 1) }
                                        }, compact = true, enabled = !busy && source.chapterOffset < Int.MAX_VALUE)
                                    }
                                }
                            }
                        }
                    }
                    if (editError) item("save-error") { Icon(Icons.Filled.CloudOff, tr("保存失败"), tint = colors.error) }
                } else item("binding") {
                    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Card) {
                        Column(Modifier.padding(DesignTokens.SpaceMd), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(bound?.remoteBookTitle ?: book.title, style = style.titleMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            if (bound != null) {
                                Text(listOf(tr(bound.providerName), bound.remoteAuthor).filter { it.isNotBlank() }
                                    .joinToString(" · "), style = style.bodySmall, color = colors.onSurfaceVariant)
                            }
                            CommentSwitch(
                                tr("本书评论"), binding?.disabled != true,
                                enabled = !busy && (!load.loading || binding != null),
                            ) { enabled ->
                                edit {
                                    if (bound != null) save(bound.copy(disabled = !enabled))
                                    else repository.setBindingDisabled(book.localBookKey, !enabled)
                                }
                            }
                            if (bound != null && (bound.providerId == "weread" || bound.providerId == "jjwxc" ||
                                    bound.chapterOffset != 0)
                            ) {
                                val chapterOffset = bound.chapterOffset
                                FlowRow(
                                    Modifier.background(colors.onSurface.copy(alpha = .045f), PaperCrystal.Control)
                                        .padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    WenkuTextButton("-1", { offset(chapterOffset - 1) }, compact = true,
                                        enabled = !busy && chapterOffset > Int.MIN_VALUE)
                                    Text("%+d".format(chapterOffset), Modifier.align(Alignment.CenterVertically),
                                        style = style.labelMedium)
                                    WenkuTextButton("+1", { offset(chapterOffset + 1) }, compact = true,
                                        enabled = !busy && chapterOffset < Int.MAX_VALUE)
                                }
                            }
                            if (bound != null) {
                                WenkuTextButton(tr("解绑"), {
                                    edit {
                                        repository.clearBinding(book.localBookKey, keepUnmatched = true)
                                        null
                                    }
                                }, compact = true, enabled = !busy)
                            }
                            if (editError) Icon(Icons.Filled.CloudOff, tr("保存失败"), tint = colors.error)
                        }
                    }
                }
                if (!canSearch) item("no-providers") { CommentStatus() }
                if (canSearch) item("search-status") {
                    AnimatedContent(status, transitionSpec = {
                        if (motion) fadeIn(tween(180)) togetherWith fadeOut(tween(100))
                        else (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    }, label = "comment search status") { displayed ->
                        when (displayed) {
                            CommentSearchStatus.Idle -> Unit
                            CommentSearchStatus.Loading -> CommentLoading()
                            CommentSearchStatus.Empty -> CommentStatus()
                            CommentSearchStatus.Failed -> CommentStatus(Icons.Filled.CloudOff,
                                action = "↻", onAction = submit)
                            is CommentSearchStatus.Found -> Row(
                                Modifier.fillMaxWidth().padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    tr("搜索结果 · %d 本").format(displayed.count),
                                    style = style.labelMedium,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    tr(if (multiSource) "点击绑定或替换" else "点击选择"),
                                    style = style.labelSmall,
                                    color = colors.onSurfaceVariant.copy(alpha = .75f),
                                )
                            }
                        }
                    }
                }
                items(matches, key = { "book:${it.book.providerId}:${it.book.bookId}" }) { match ->
                    val remote = match.book
                    val existing = if (multiSource) set?.sources?.firstOrNull { it.providerId == remote.providerId } else bound
                    val selected = existing?.providerId == remote.providerId && existing.remoteBookId == remote.bookId
                    val placement = if (motion) Modifier.animateItem() else Modifier
                    val confidence = when {
                        match.score >= 0.90 -> tr("精准匹配") to colors.primary
                        match.score >= 0.78 -> tr("高匹配 %d%%").format((match.score * 100).toInt()) to colors.primary
                        match.score >= 0.62 -> tr("参考 %d%%").format((match.score * 100).toInt()) to colors.onSurfaceVariant
                        else -> null
                    }
                    val signalBadges = buildList {
                        if (MatchSignal.TOC_VERIFIED in match.signals) add(tr("目录验证") to colors.primary)
                        if (MatchSignal.TITLE_EXACT in match.signals || MatchSignal.TITLE_CORE_EXACT in match.signals) {
                            add(tr("书名一致") to colors.primary)
                        }
                        if (MatchSignal.AUTHOR_EXACT in match.signals || MatchSignal.AUTHOR_FUZZY in match.signals) {
                            add(tr("作者一致") to colors.primary)
                        }
                        if (MatchSignal.AUTHOR_CONFLICT in match.signals) add(tr("作者不同") to colors.error)
                        if (MatchSignal.SEQUEL_MISMATCH in match.signals || MatchSignal.FANFIC_PENALTY in match.signals) {
                            add(tr("疑似续作或同人") to colors.error)
                        }
                    }.take(3)
                    GlassCard(
                        placement.fillMaxWidth().then(
                            if (selected) Modifier.border(.75.dp, colors.primary.copy(alpha = .45f), PaperCrystal.Card)
                            else Modifier,
                        ),
                        shape = PaperCrystal.Card,
                        onClick = {
                            if (busy || !repository.isProviderEnabled(remote.providerId)) return@GlassCard
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val candidate = CommentSourceBinding(
                                book.localBookKey, remote.providerId, remote.providerName, remote.bookId, remote.title, remote.author,
                                chapterOffset = if (selected) existing?.chapterOffset ?: 0 else 0,
                                disabled = !multiSource && binding?.disabled == true,
                            )
                            if (multiSource) {
                                if (selected) {
                                    onChanged(true)
                                } else editSources {
                                    val updated = repository.addBindingSource(candidate, isComic)
                                    check(updated?.sources?.any { it.providerId == remote.providerId && it.remoteBookId == remote.bookId } == true)
                                    feedbackMessage = tr("已绑定 %s · %s").format(
                                        tr(shortCommentProvider(remote.providerId, remote.providerName)),
                                        remote.title,
                                    )
                                }
                            } else edit(showComments = true) { save(candidate) }
                        },
                    ) {
                        Row(Modifier.padding(DesignTokens.SpaceMd), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(
                                Modifier.size(42.dp, 60.dp).clip(PaperCrystal.Micro)
                                    .background(colors.primary.copy(alpha = .09f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.align(Alignment.CenterStart).width(3.dp).fillMaxHeight()
                                        .background(colors.primary.copy(alpha = .24f)),
                                )
                                Icon(Icons.Rounded.Book, null, tint = colors.primary.copy(alpha = .65f), modifier = Modifier.size(19.dp))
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
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        remote.title, Modifier.weight(1f),
                                        style = style.titleSmall, fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isAllSelected) {
                                        CommentSourceBadge(remote.providerId, compact = true)
                                    }
                                }
                                if (remote.author.isNotBlank()) {
                                    Text(remote.author, style = style.labelMedium, color = colors.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (remote.intro.isNotBlank()) {
                                    Text(remote.intro.trim(), style = style.bodySmall, color = colors.onSurfaceVariant.copy(alpha = .85f),
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (selected) CommentPill(tr(if (multiSource) "已绑定 · 查看评论" else "已绑定"), colors.primary)
                                    else if (multiSource) CommentPill(tr(if (existing != null) "替换此版" else "添加绑定"), colors.primary)
                                    confidence?.let { (label, tint) -> CommentPill(label, tint) }
                                    for ((label, tint) in signalBadges) {
                                        CommentPill(label, tint)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
