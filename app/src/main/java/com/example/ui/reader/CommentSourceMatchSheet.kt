package com.example.ui.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.comments.CommentMatcher
import com.example.comments.CommentRemoteBook
import com.example.comments.CommentSourceBinding
import com.example.comments.NovelCommentRepository
import com.example.i18n.tr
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

private class CommentSearch(val query: String)

private sealed interface CommentSearchStatus {
    data object Idle : CommentSearchStatus
    data object Loading : CommentSearchStatus
    data object Empty : CommentSearchStatus
    data object Failed : CommentSearchStatus
    data class Found(val count: Int) : CommentSearchStatus
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CommentSourceMatchSheet(
    repository: NovelCommentRepository, book: ReaderCommentBook, load: ReaderCommentLoad,
    onChanged: (showComments: Boolean) -> Unit, onClose: () -> Unit, initialProviderId: String? = null,
    isComic: Boolean = false,
) {
    var binding by remember(book) { mutableStateOf(load.comments?.bundle?.binding) }
    val loaded = load.comments
    LaunchedEffect(loaded) {
        if (loaded != null) binding = loaded.bundle.binding
    }
    val bound = binding?.takeIf { it.providerId.isNotBlank() }
    val revisions by repository.providerRevisions.collectAsStateWithLifecycle()
    val providers = remember(repository, revisions, isComic) {
        repository.providerDescriptors(isComic).filter { repository.isProviderEnabled(it.id) }
    }
    var pickedProvider by remember(book, repository, initialProviderId) { mutableStateOf(initialProviderId) }
    val providerId = providers.firstOrNull { it.id == pickedProvider }?.id
        ?: providers.firstOrNull { it.id == bound?.providerId }?.id
        ?: providers.firstOrNull()?.id.orEmpty()
    var query by remember(book) { mutableStateOf(book.title) }
    var search by remember(book, repository, initialProviderId) { mutableStateOf<CommentSearch?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf(false) }
    val revision = revisions[providerId]
    val canSearch = providerId.isNotBlank()
    LaunchedEffect(canSearch, bound, initialProviderId) {
        if (canSearch && (bound == null || initialProviderId != null) && search == null && query.isNotBlank()) {
            search = CommentSearch(query.trim())
        }
    }
    val request = search
    var searchComplete by remember(providerId, request, revision, canSearch) { mutableStateOf(false) }
    val searchResult by produceState<SourceResult<List<CommentRemoteBook>>?>(null, providerId, request, revision, canSearch) {
        value = null
        if (request != null && canSearch) {
            value = repository.searchRemoteBooks(providerId, request.query).map { books ->
                withContext(Dispatchers.Default) {
                    CommentMatcher.rankBooks(request.query, book.author, books).map { it.book }
                }
            }
            searchComplete = true
        }
    }
    val results = searchResult.takeIf { searchComplete }
    val books = (results as? SourceResult.Success)?.data.orEmpty().distinctBy { it.bookId }
    val status = when (results) {
        null -> if (request != null && canSearch) CommentSearchStatus.Loading else CommentSearchStatus.Idle
        is SourceResult.Error -> CommentSearchStatus.Failed
        is SourceResult.Success -> if (books.isEmpty()) CommentSearchStatus.Empty else CommentSearchStatus.Found(books.size)
    }
    val style = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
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
    fun offset(value: Int) {
        if (bound != null && value != bound.chapterOffset) edit {
            save(bound.copy(chapterOffset = value))
        }
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * .8f).dp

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
                val firstIndex = if (status is CommentSearchStatus.Found) 2 else 1
                val firstResult = layout.visibleItemsInfo.firstOrNull { it.index == firstIndex }
                if (layout.totalItemsCount > 1 && (firstResult == null ||
                        firstResult.offset + firstResult.size > layout.viewportEndOffset)) {
                    listState.scrollToItem(1)
                }
            }
        }
        Column(Modifier.heightIn(max = maxHeight).padding(horizontal = DesignTokens.SpaceLg),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("切换评论源"), style = style.titleLarge, modifier = Modifier.weight(1f))
                AppIconButton(Icons.Filled.Close, tr("关闭"), onClose)
            }
            if (canSearch) {
                val selectedIndex = providers.indexOfFirst { it.id == providerId }
                val providerList = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
                LaunchedEffect(selectedIndex) {
                    if (providerList.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
                        providerList.scrollToItem(selectedIndex)
                    }
                }
                LazyRow(state = providerList, horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceXs)) {
                    items(providers, key = { it.id }) { source ->
                        SourceChoice(tr(source.name), motion, providerId = source.id, selected = source.id == providerId) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            pickedProvider = source.id
                            submit()
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                    PaperTextField(query, { query = it.take(150) }, Modifier.weight(1f), singleLine = true,
                        label = { Text(tr("搜索书名")) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }))
                    WenkuTextButton(tr("搜索"), submit, enabled = query.isNotBlank())
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = listState,
                contentPadding = PaddingValues(bottom = DesignTokens.SpaceLg),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                item("binding") {
                    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Card) {
                        Column(Modifier.padding(DesignTokens.SpaceMd), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(bound?.remoteBookTitle ?: book.title, style = style.titleMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            if (bound != null) {
                                Text(listOf(tr(bound.providerName), bound.remoteAuthor).filter { it.isNotBlank() }
                                    .joinToString(" · "), style = style.bodySmall, color = colors.onSurfaceVariant)
                            }
                            CommentSwitch(tr("本书评论"), binding?.disabled != true,
                                enabled = !busy && (!load.loading || binding != null)) { enabled ->
                                edit {
                                    if (bound != null) save(bound.copy(disabled = !enabled))
                                    else repository.setBindingDisabled(book.localBookKey, !enabled)
                                }
                            }
                            if (bound != null && (bound.providerId == "weread" || bound.providerId == "jjwxc" ||
                                    bound.chapterOffset != 0)) {
                                val chapterOffset = bound.chapterOffset
                                FlowRow(Modifier.background(colors.onSurface.copy(alpha = .045f), PaperCrystal.Control)
                                    .padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                            is CommentSearchStatus.Found -> Text(formatPillCount(displayed.count),
                                Modifier.padding(top = 4.dp), style = style.labelLarge, color = colors.onSurfaceVariant)
                        }
                    }
                }
                items(books, key = { "book:${it.providerId}:${it.bookId}" }) { remote ->
                    val selected = bound?.providerId == remote.providerId && bound.remoteBookId == remote.bookId
                    val placement = if (motion) Modifier.animateItem() else Modifier
                    GlassCard(placement.fillMaxWidth().then(if (selected) Modifier.border(.75.dp,
                        colors.primary.copy(alpha = .45f), PaperCrystal.Card) else Modifier),
                        shape = PaperCrystal.Card, onClick = {
                        if (busy || !repository.isProviderEnabled(remote.providerId)) return@GlassCard
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        edit(showComments = true) {
                            save(CommentSourceBinding(
                                book.localBookKey, remote.providerId, remote.providerName, remote.bookId,
                                remote.title, remote.author,
                                chapterOffset = if (selected) bound?.chapterOffset ?: 0 else 0,
                                disabled = binding?.disabled == true,
                            ))
                        }
                    }) {
                        Row(Modifier.padding(DesignTokens.SpaceMd), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(42.dp, 60.dp).clip(PaperCrystal.Micro)
                                .background(colors.primary.copy(alpha = .09f)), contentAlignment = Alignment.Center) {
                                Box(Modifier.align(Alignment.CenterStart).width(3.dp).fillMaxHeight()
                                    .background(colors.primary.copy(alpha = .24f)))
                                Icon(Icons.Rounded.Book, null, tint = colors.primary.copy(alpha = .65f),
                                    modifier = Modifier.size(19.dp))
                                if (!remote.coverUrl.isNullOrBlank()) AsyncImage(remote.coverUrl, null,
                                    Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(remote.title, style = style.titleSmall, fontWeight = FontWeight.SemiBold,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (remote.author.isNotBlank()) Text(remote.author, style = style.labelMedium,
                                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (selected) CommentPill(tr("已绑定"), colors.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
