package com.example.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.comments.ChapterCommentUiBundle
import com.example.comments.ChapterCommentSummary
import com.example.comments.NovelCommentRepository
import com.example.data.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class ChapterCommentTab { Chapter, Highlights, Book }

internal fun defaultChapterCommentTab(summary: ChapterCommentSummary?): ChapterCommentTab = when {
    summary == null || summary.chapterCommentCount > 0 -> ChapterCommentTab.Chapter
    summary.highlights.isNotEmpty() -> ChapterCommentTab.Highlights
    summary.bookReviewCount > 0 -> ChapterCommentTab.Book
    else -> ChapterCommentTab.Chapter
}

internal sealed interface CommentSheetTarget {
    data class Paragraph(
        val paragraphIndex: Int, val excerpt: String,
        val focusQuoteKey: String? = null, val focusQuoteText: String? = null,
    ) : CommentSheetTarget
    data class Chapter(val initialTab: ChapterCommentTab? = null) : CommentSheetTarget
    data class MatchSource(val initialProviderId: String? = null, val returnTo: CommentSheetTarget? = null) : CommentSheetTarget
}

internal data class ReaderCommentBook(
    val localBookKey: String, val title: String, val author: String,
    val nativeSourceId: String?, val nativeBookId: String?,
    val chapterTitles: List<String> = emptyList(),
)

internal data class ReaderCommentChapter(
    val index: Int, val title: String, val formatted: String, val nativeChapterId: String?,
)

internal class ReaderCommentState {
    data class Sheet(val chapter: Int, val target: CommentSheetTarget)
    data class Refresh(val chapter: Int, val nonce: Long, val force: Boolean)

    var sheet by mutableStateOf<Sheet?>(null)
        private set
    private var refreshNonce = 0L
    var refresh by mutableStateOf<Refresh?>(null)
        private set
    var bindingRevision by mutableStateOf(0L)
        private set
    private var consumedNonce = 0L

    fun open(chapter: Int, target: CommentSheetTarget) { sheet = Sheet(chapter, target) }
    fun close() { sheet = null }
    fun reload(chapter: Int, force: Boolean) { refresh = Refresh(chapter, ++refreshNonce, force) }
    fun bindingChanged() { bindingRevision++ }

    fun takeForce(request: Refresh?): Boolean {
        if (request == null || request.nonce <= consumedNonce) return false
        consumedNonce = request.nonce
        return request.force
    }
}

internal data class ReaderChapterComments(
    val index: ChapterCommentParagraphs,
    val bundle: ChapterCommentUiBundle,
)

internal class ReaderCommentLoad(loading: Boolean) {
    var refreshGeneration by mutableStateOf(0)
    var comments by mutableStateOf<ReaderChapterComments?>(null)
    var loading by mutableStateOf(loading)
}

@Composable
internal fun rememberReaderChapterComments(
    repository: NovelCommentRepository, book: ReaderCommentBook, chapter: ReaderCommentChapter?,
    state: ReaderCommentState, revisions: Map<String, Long>, refresh: ReaderCommentState.Refresh? = null,
    isComic: Boolean = false,
): ReaderCommentLoad {
    val expired = !isComic && repository.weReadProvider?.sessionExpired?.collectAsStateWithLifecycle()?.value == true
    val context = LocalContext.current
    val prefs = remember(context) { PreferencesManager(context.applicationContext) }
    var aggregate by remember(repository) { mutableStateOf(repository.isAggregationEnabled()) }
    DisposableEffect(repository, prefs) {
        val stop = prefs.observeCommentAvailability { aggregate = repository.isAggregationEnabled() }
        aggregate = repository.isAggregationEnabled()
        onDispose(stop)
    }
    val load = remember(repository, book, chapter, isComic) { ReaderCommentLoad(chapter != null) }
    if (chapter != null) {
        LaunchedEffect(load, revisions, refresh, state.bindingRevision, expired, aggregate) {
            load.loading = load.comments == null || refresh?.force == true
            val index = if (isComic) ChapterCommentParagraphs(emptyList()) else withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                chapterCommentParagraphs(chapter.formatted, context::ensureActive)
            }
            val force = state.takeForce(refresh)
            if (force) {
                load.refreshGeneration++
                load.comments = null
            }
            val bundle = repository.loadChapterSummary(
                book.localBookKey, book.title, book.author, chapter.index, chapter.title, index.paragraphs,
                book.nativeSourceId, book.nativeBookId, chapter.nativeChapterId, forceRefresh = force, isComic = isComic,
                localChapters = book.chapterTitles,
                onUpdate = { update ->
                    load.comments = ReaderChapterComments(index, update)
                    load.loading = update.summary == null && update.providerStatus.values.any {
                        it == com.example.comments.ProviderStatus.LOADING
                    }
                },
            )
            load.comments = ReaderChapterComments(index, bundle)
            load.loading = false
        }
    }
    return load
}

@Composable
internal fun ComicReaderCommentHost(
    repository: NovelCommentRepository?, book: ReaderCommentBook, chapter: ReaderCommentChapter,
    content: @Composable (onComments: (() -> Unit)?, commentCount: Int) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { PreferencesManager(context.applicationContext) }
    var enabled by remember(prefs) { mutableStateOf(prefs.novelCommentsEnabled) }
    if (repository != null) {
        DisposableEffect(prefs) {
            val stop = prefs.observeCommentAvailability { enabled = prefs.novelCommentsEnabled }
            enabled = prefs.novelCommentsEnabled
            onDispose(stop)
        }
    }
    val activeRepository = repository?.takeIf { enabled }
    val state = remember(activeRepository, book, chapter) { ReaderCommentState() }
    val load = if (activeRepository != null) {
        val revisions by activeRepository.providerRevisions.collectAsStateWithLifecycle()
        rememberReaderChapterComments(activeRepository, book, chapter, state, revisions, state.refresh, isComic = true)
    } else null
    val bundle = load?.comments?.bundle
    val count = (bundle?.chapterCommentCount ?: 0).coerceAtLeast(bundle?.bookReviewCount ?: 0)
    val onComments = if (load != null) ({ state.open(chapter.index, CommentSheetTarget.Chapter()) }) else null
    content(onComments, count)
    if (activeRepository == null || load == null) return

    var loginProvider by remember(state) { mutableStateOf<String?>(null) }
    when (val target = state.sheet?.target) {
        is CommentSheetTarget.MatchSource ->
            CommentSourceMatchSheet(activeRepository, book, load, onChanged = { showComments ->
                state.bindingChanged()
                if (showComments) state.open(chapter.index, CommentSheetTarget.Chapter())
            }, onClose = state::close, initialProviderId = target.initialProviderId, isComic = true)
        is CommentSheetTarget.Chapter ->
            ReaderCommentsSheet(activeRepository, book, target, load,
                onRefresh = { state.reload(chapter.index, force = true) },
                onBindingChanged = state::bindingChanged,
                onMatch = { state.open(chapter.index, CommentSheetTarget.MatchSource(it)) }, onClose = state::close,
                    chapterKey = chapter.index,
                onLoginProvider = { loginProvider = it }, isComic = true)
        else -> Unit
    }
    loginProvider?.let { providerId ->
        CommentWebLoginDialog(providerId, activeRepository, onOutcome = { ok, _ ->
            loginProvider = null
            if (ok) state.reload(chapter.index, force = true)
        }, onDismiss = { loginProvider = null })
    }
}

internal data class CommentParagraph(val index: Int, val offset: Int, val text: String) {
    val end: Int get() = offset + text.length
}

internal class ChapterCommentParagraphs(private val entries: List<CommentParagraph>) {
    val paragraphs: List<String> = entries.map { it.text }

    fun paragraph(index: Int): CommentParagraph? = entries.getOrNull(index)

    fun at(offset: Int): CommentParagraph? {
        val match = entries.binarySearchBy(offset) { it.offset }
        return entries.getOrNull(if (match < 0) -match - 2 else match)?.takeIf { offset < it.end }
    }

    fun inRange(start: Int, end: Int): Sequence<CommentParagraph> {
        val match = entries.binarySearchBy(start) { it.end }
        val first = if (match < 0) -match - 1 else match + 1
        return entries.subList(first, entries.size).asSequence().takeWhile { it.offset < end }
    }
}

/** The paginator uses these same blocks. Images and delimiters have no text index.
 * Measure-window and lazy-row cuts may start inside a paragraph. Look up their absolute
 * UTF-16 offset in the full chapter instead of numbering the slices or the lazy rows. */
internal fun chapterCommentParagraphs(
    formattedContent: String, checkActive: () -> Unit = {},
): ChapterCommentParagraphs = ChapterCommentParagraphs(
    readerParagraphBlocks(formattedContent, 0, 1f, 1f, 1f, checkActive)
        .asSequence().filter { it.image == null && it.text.isNotBlank() }
        .mapIndexed { i, block -> CommentParagraph(i, block.offset, block.text) }.toList()
)
