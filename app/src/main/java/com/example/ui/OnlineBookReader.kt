package com.example.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.example.data.*
import com.example.data.favorite.ComicReadingLogic
import com.example.data.favorite.ChapterReadEntity
import com.example.data.favorite.novelBookmarks
import com.example.library.OnlineNovelChapterState
import com.example.library.OnlineNovelPage
import com.example.source.ComicChapter
import com.example.source.NovelChapterBlock
import com.example.source.SearchBook
import com.example.source.SourceWebsiteAction
import com.example.source.impl.AliceSwOfficialMetadata
import com.example.ui.source.openSourceWebsiteAction
import com.example.ui.pageturn.PageTurnType
import com.example.ui.reader.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Online text is untrusted. Only tokens issued here may address the image renderer. */
internal fun onlineReaderText(page: OnlineNovelPage, index: Int, images: MutableMap<String, NovelChapterBlock>): String {
    fun literal(s: String) = s.replace("[IMG:", "[IMG\u200B:")
    if (page.blocks.none { it.imageUrl != null }) return literal(page.text)
    return page.blocks.mapIndexedNotNull { pos, block ->
        if (block.imageUrl == null) literal(block.text)
        else if (block.imageUrl.startsWith("https://") || block.imageUrl.startsWith("http://")) {
            val key = "online-image:$index:$pos"
            images[key] = block
            "[IMG:$key|800|1100]"
        } else null
    }.joinToString("\n\n")
}

private val fanqieOfficialChapter = Regex("https://fanqienovel\\.com/reader/[0-9]{18,20}")

/** A direct handoff to the publisher, never to the optional chapter transport. */
internal fun officialNovelFailureLink(sourceId: String, chapterId: String): String? =
    chapterId.takeIf { sourceId == "fanqie" && fanqieOfficialChapter.matches(it) }

/** A manual website action belongs to the current failed book and chapter only. */
internal fun aliceNovelWebsiteFailureAction(
    work: SearchBook?,
    chapter: ComicChapter?,
    state: OnlineNovelChapterState,
): SourceWebsiteAction? {
    val failure = state.websiteFailure ?: return null
    val requested = state.requested ?: return null
    if (work?.sourceId != "alicesw" || work.id != failure.bookId ||
        chapter == null || chapter.external || requested.external || requested.id != chapter.id ||
        state.loading || state.error.isNullOrBlank()
    ) return null
    return failure.action.takeIf { AliceSwOfficialMetadata.isBrowserDestination(it.officialHttpsUrl) }
}

/** Share the complete local reader without creating temporary rows in the library. */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
internal fun OnlineBookReader(
    work: SearchBook,
    catalog: List<ComicChapter>,
    state: OnlineNovelChapterState,
    pages: Map<String, OnlineNovelPage>,
    marked: Set<String>,
    prefs: PreferencesManager,
    tts: TtsManager,
    load: (ComicChapter) -> Unit,
    openExternal: (ComicChapter) -> Unit,
    bookmark: ((ComicChapter, Int, Boolean) -> Unit)? = null,
    position: (ComicChapter, Int, Int, Int, Boolean) -> Unit,
    continuation: (suspend (ListeningChapter) -> ListeningChapter?)?,
    onRecord: (Long) -> Unit,
    onSession: (ReadingSession) -> Unit,
    onBack: () -> Unit,
    pageStates: List<ChapterReadEntity> = emptyList(),
    bookmarkPage: ((ComicChapter, Int, Int, Boolean) -> Unit)? = null,
    commentRepository: com.example.comments.NovelCommentRepository? = null,
) {
    val context = LocalContext.current
    val key = "online:${work.sourceId}:${work.id}"
    val ordered = remember(catalog) { ComicReadingLogic.ordered(catalog).map { it.chapter } }
    val keys = remember(ordered) { ordered.map { it.id } }
    val initial = remember(key, keys) {
        keys.indexOf(state.requested?.id ?: state.page?.chapter?.id).coerceAtLeast(0)
    }
    var current by remember(key, keys) { mutableIntStateOf(initial) }
    val offsets = remember { context.getSharedPreferences("online_reader_positions", 0) }
    val offsetKeys = remember(key, keys) { mutableMapOf<Int, String>() }
    fun offsetKey(index: Int) = offsetKeys.getOrPut(index) {
        com.example.download.downloadSha256("$key\u0000${keys[index]}".toByteArray())
    }
    fun mode() = if (prefs.pageTurnMode == PageTurnType.SCROLL.id) "scroll" else "paged"
    val book = remember(key, keys) {
        val hash = com.example.download.downloadSha256(key.toByteArray())
        Book(id = hash.take(8).toLong(16).toInt() or Int.MIN_VALUE, title = work.title,
            filePath = "", author = work.author, coverUri = work.cover, currentChapterIndex = initial,
            totalChapters = keys.size, sourceId = work.sourceId, comicId = work.id,
            scrollOffset = if (prefs.incognitoBrowsingEnabled) 0 else offsets.getInt(mode() + offsetKey(initial), 0))
    }
    val metadata = remember(ordered, book) {
        ordered.mapIndexed { i, c -> Chapter(id = i + 1, bookId = book.id, chapterOrder = i, title = c.title, content = "") }
    }
    val rendered = remember(metadata, pages) {
        val chapters = metadata.toMutableList()
        val images = mutableMapOf<String, NovelChapterBlock>()
        val ready = mutableSetOf<Int>()
        pages.forEach { (id, page) ->
            val idx = keys.indexOf(id)
            if (idx >= 0) {
                chapters[idx] = metadata[idx].copy(content = onlineReaderText(page, idx, images))
                ready += idx
            }
        }
        Triple(chapters, images, ready)
    }
    val (chapters, images, ready) = rendered
    // The catalogue keeps a chapter flag, while each novel page uses its own original
    // text offset. Stable ids prevent a delayed delete from targeting a reordered row.
    val markIds = remember(key, keys) { mutableMapOf<Pair<Int, Int>, Int>() }
    val bookmarks = remember(marked, keys, pageStates, rendered) {
        val byChapter = pageStates.filter { it.bookmarked }.associateBy { it.chapterId }
        buildList {
            ordered.forEachIndexed { i, c ->
                if (c.id !in marked) return@forEachIndexed
                val entry = byChapter[c.id]
                for (raw in entry?.novelBookmarks() ?: listOf(0)) {
                    val id = markIds.getOrPut(i to raw) { markIds.size + 1 }
                    add(Bookmark(id, book.id, i, 0, c.title, bookmarkSnippet(chapters[i].content, raw),
                        entry?.updatedAt ?: 0L, raw))
                }
            }
        }
    }
    fun changePageBookmark(mark: Bookmark, enabled: Boolean) {
        val i = mark.chapterIndex
        val c = ordered.getOrNull(i) ?: return
        if (bookmarkPage != null) bookmarkPage(c, i, mark.rawOffset ?: 0, enabled)
        else bookmark?.invoke(c, i, enabled)
    }
    var revision by remember { mutableIntStateOf(0) }
    val marks = remember(ready, keys, revision) {
        ready.flatMap { i -> OnlineNovelMarks(context, key, keys[i]).load().map { i to it } }
    }
    val highlights = remember(marks) {
        marks.mapIndexed { i, (chapter, item) ->
            Highlight(i + 1, book.id, chapter, item.text, item.note, startOffset = item.mark.start,
                endOffset = item.mark.end, markStyle = if (item.mark.underline) "underline" else "highlight")
        }
    }
    fun save(index: Int, start: Int, end: Int, selected: String, note: String, underline: Boolean) {
        val store = OnlineNovelMarks(context, key, keys[index])
        store.save(store.load(), start, end, selected, note, underline)
        revision++
    }
    var query by remember { mutableStateOf("") }
    val term = query
    var results by remember(term, rendered) {
        mutableStateOf<List<SearchResultItem>?>(if (term.isBlank()) emptyList() else null)
    }
    LaunchedEffect(term, rendered) {
        if (term.isBlank()) return@LaunchedEffect
        delay(150)
        results = withContext(Dispatchers.Default) {
            SearchLocator.buildResults(ready.map(chapters::get), term, { it }, { chapters[it].title })
        }
    }
    val selected = ordered[current]
    val error = when {
        selected.external -> "此章节需要在源站阅读"
        current in ready -> null
        state.requested?.id == selected.id -> state.error
        else -> null
    }
    val showOfficialAction = error != null && !selected.external
    val aliceWebsiteAction = if (showOfficialAction) aliceNovelWebsiteFailureAction(work, selected, state) else null
    val fanqieOfficial = fanqieOfficialReaderUrl(work.sourceId, selected.id, showOfficialAction)
    var openOfficialReader by remember(fanqieOfficial) { mutableStateOf(false) }
    if (openOfficialReader) {
        fanqieOfficial?.let { FanqieOfficialReader(it) { openOfficialReader = false } }
    }
    val savedOffsets = remember(key) { mutableMapOf<Int, Int>() }
    CompositionLocalProvider(LocalOnlineImages provides images) {
        ReaderScreen(
            book = book, bookTitle = work.title, chapters = chapters, prefs = prefs, ttsManager = tts,
            commentRepository = commentRepository, localBookKey = key, commentAuthor = work.author,
            nativeSourceId = work.sourceId, nativeBookId = work.id, nativeChapterId = ordered.getOrNull(current)?.id,
            readerLoading = current !in ready && error == null, loadedChapterIndices = ready, readerLoadError = error,
            onEnsureChapterLoaded = { _, index ->
                current = index
                val c = ordered[index]
                if (!c.external && state.requested?.id != c.id) load(c)
            },
            onRetryLoad = { if (selected.external) openExternal(selected) else load(selected) },
            onOpenOfficialChapter = when {
                fanqieOfficial != null -> ({ openOfficialReader = true })
                aliceWebsiteAction != null -> ({ openSourceWebsiteAction(context, aliceWebsiteAction) })
                showOfficialAction -> officialNovelFailureLink(work.sourceId, selected.id)?.let { chapterUrl ->
                    { openExternal(selected.copy(externalUrl = chapterUrl)) }
                }
                else -> null
            },
            onOpenOfficialChapterLabel = aliceWebsiteAction?.label ?: "在番茄官网打开",
            onReturnToLoaded = if (error == null) null else ({
                val index = keys.indexOf(state.page?.chapter?.id)
                if (index >= 0) current = index
                index
            }),
            onBack = onBack,
            onUpdateProgress = { _, i, raw, _ ->
                if (i in ready && raw >= 0 && raw != Int.MAX_VALUE && !prefs.incognitoBrowsingEnabled) {
                    val slot = mode() + offsetKey(i)
                    if (savedOffsets[i] != raw || offsets.getInt(slot, -1) != raw) {
                        savedOffsets[i] = raw
                        offsets.edit().putInt(slot, raw).apply()
                    }
                }
            },
            onlineBookKey = key, onlineChapterKeys = keys,
            onOnlinePosition = { i, page, count, finished ->
                if (!prefs.incognitoBrowsingEnabled) position(ordered[i], i, page, count, finished)
            },
            listeningContinuation = { continuation },
            bookmarks = bookmarks, highlights = highlights,
            onAddPageBookmark = { changePageBookmark(it, true) },
            onDeleteBookmark = { id -> bookmarks.firstOrNull { it.id == id }?.let { changePageBookmark(it, false) } },
            onAddRangeHighlight = { _, i, start, end, text, note, underline -> save(i, start, end, text, note, underline) },
            onAddHighlight = { _, i, text, note, _ ->
                val start = chapters[i].content.indexOf(text)
                if (start >= 0) save(i, start, start + text.length, text, note, false)
            },
            onDeleteHighlight = { id ->
                marks.getOrNull(id - 1)?.let { (i, mark) ->
                    val store = OnlineNovelMarks(context, key, keys[i])
                    store.remove(store.load(), mark.id)
                    revision++
                }
            },
            searchResults = results.orEmpty(), isSearching = results == null, onSearch = { query = it },
            onRecordTime = onRecord, onSessionEnd = onSession,
        )
    }
}
