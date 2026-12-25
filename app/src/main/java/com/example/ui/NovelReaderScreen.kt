package com.example.ui

import com.example.ui.components.paperOverscroll
import com.example.ui.theme.AppFonts
import com.example.i18n.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ReadingSession
import com.example.data.ListeningChapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.data.spokenParagraphs
import com.example.ui.reader.ReaderListeningPanel
import com.example.ui.reader.ReaderDictionarySheet
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.LocalContext
import com.example.ui.reader.ReaderSelectionSheet
import com.example.ui.reader.readerTextWindow
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.reader.ReaderMark
import com.example.ui.reader.readerTextLongPress
import com.example.ui.reader.ReaderSelectionSurface
import com.example.ui.reader.OnlineNovelMarks
import com.example.ui.reader.NovelImageFullscreenViewer
import com.example.ui.reader.illustrationHold
import androidx.compose.ui.text.buildAnnotatedString
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import com.example.library.OnlineNovelChapterState
import com.example.library.OnlineNovelPage
import com.example.source.NovelChapterBlock
import com.example.source.novelTextBlocks
import com.example.ui.components.AppIconButton
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.pullOutClickable
import com.example.ui.source.openSourceWebsiteAction
import com.example.ui.wenku.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NovelReaderScreen(
    bookTitle: String?,
    listeningBookKey: String,
    ttsManager: TtsManager,
    prefs: PreferencesManager,
    state: OnlineNovelChapterState,
    hasNextChapter: Boolean,
    hasPrevChapter: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLoadPrev: () -> Unit,
    onLoadNext: () -> Unit,
    onRecordTime: (Long) -> Unit = {},
    onSessionEnd: (ReadingSession) -> Unit = {},
    listeningContinuation: (suspend (ListeningChapter) -> ListeningChapter?)? = null,
    onOpenListeningChapter: ((String) -> Unit)? = null,
    listeningWork: com.example.source.SearchBook? = null,
) {
    ReadingTimerEffect(
        bookId = null,
        bookTitle = bookTitle ?: "在线小说",
        onFlush = onRecordTime,
        onSessionEnd = onSessionEnd
    )
    com.example.ui.reader.ReaderPaperScope(prefs.readerTheme, prefs) {
    val page = state.page
    val fanqieSiteUrl = fanqieOfficialReaderUrl(listeningWork?.sourceId, state.requested?.id, state.error != null)
    val officialSiteUrl = fanqieSiteUrl
    var openOfficialSite by remember(officialSiteUrl) { mutableStateOf(false) }
    if (openOfficialSite) {
        fanqieSiteUrl?.let { FanqieOfficialReader(it) { openOfficialSite = false } }
    }
    var fontSizeSp by remember(prefs) { mutableFloatStateOf(prefs.onlineFontSize) }
    var showBars by remember { mutableStateOf(true) }
    val chrome = rememberWenkuReaderChrome(showBars)
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    val colors = MaterialTheme.colorScheme
    val listState = key(listeningBookKey, page?.chapter?.id) { rememberLazyListState() }
    val pane = remember(page, listState) { page?.let { it to listState } }
    val scope = rememberCoroutineScope()
    val canPrevious = hasPrevChapter && !state.loading
    val canNext = hasNextChapter && !state.loading
    val title = page?.chapter?.title ?: state.requested?.title.orEmpty()
    val chapterWordCount = remember(page?.text) {
        com.example.ui.reader.countChapterWords(page?.text.orEmpty())
    }
    var delayedLoading by remember { mutableStateOf(false) }
    LaunchedEffect(state.requested?.id, state.loading, page != null) {
        delayedLoading = false
        if (state.loading && page != null) {
            delay(500)
            delayedLoading = true
        }
    }

    var showListening by remember { mutableStateOf(false) }
    // Different works routinely reuse short chapter ids ("1", "2", ...). An editor
    // and its deferred save must stay attached to the exact same text and work.
    val textSource = remember(listeningBookKey, page?.chapter?.id, page?.text) { Any() }
    val liveTextSource by rememberUpdatedState(textSource)
    var dictionaryPassage by remember(textSource) { mutableStateOf<String?>(null) }
    var dictionaryWord by remember(textSource) { mutableStateOf("") }
    var selection by remember(textSource) { mutableStateOf<ReaderTextSelection?>(null) }
    var previewImage by remember(page?.chapter?.id) { mutableStateOf<Pair<String, Map<String, String>>?>(null) }
    val readerBlocks = remember(page) {
        page?.blocks?.ifEmpty { novelTextBlocks(page.text) }.orEmpty()
    }
    val speechItemIndices = remember(readerBlocks) {
        val indices = mutableListOf<Int>()
        readerBlocks.forEachIndexed { index, block ->
            if (block.text.isNotBlank()) indices += index + 1
        }
        indices
    }
    val context = LocalContext.current
    val aliceWebsiteAction = aliceNovelWebsiteFailureAction(listeningWork, state.requested, state)
    val openOfficial: (() -> Unit)? = when {
        officialSiteUrl != null -> ({ openOfficialSite = true })
        aliceWebsiteAction != null -> ({ openSourceWebsiteAction(context, aliceWebsiteAction) })
        else -> null
    }
    val markStore = remember(context, listeningBookKey, page?.chapter?.id) {
        OnlineNovelMarks(context, listeningBookKey, page?.chapter?.id.orEmpty())
    }
    var marks by remember(markStore) { mutableStateOf(markStore.load()) }
    var showMarks by remember(markStore) { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(showBars && !showListening && !showMarks &&
        selection == null && dictionaryPassage == null && previewImage == null) { showBars = false }
    val visibleMarks = remember(page?.text, marks) {
        val text = page?.text.orEmpty()
        marks.filter { it.mark.start >= 0 && it.mark.end <= text.length &&
            it.mark.start < it.mark.end && text.regionMatches(it.mark.start, it.text, 0, it.text.length) }
            .map { it.mark }
    }
    var followListening by remember(ttsManager) { mutableStateOf(ttsManager.followText) }
    var pendingNext by remember(listeningBookKey) { mutableStateOf<String?>(null) }
    val listening by rememberBodyPlayback(ttsManager.state, listeningBookKey, page?.chapter?.id, followListening)
    val ownsListening = listening.chapter?.bookKey == listeningBookKey
    val isListening = ownsListening && (listening.playing || listening.preparing)
    val listeningChapter = remember(page, listeningBookKey, bookTitle, listeningWork) {
        page?.let { ListeningChapter(listeningBookKey, it.chapter.id, bookTitle.orEmpty(), it.chapter.title,
            spokenParagraphs(it.text), listeningWork?.let { work ->
                com.example.data.ListeningOnlineBook(work.sourceId, work.id, work.author, work.cover)
                    .takeIf { origin -> origin.key == listeningBookKey }
            }) }
    }
    val checkpointRevision by ttsManager.checkpointRevision.collectAsStateWithLifecycle()
    val savedCheckpoint = remember(listeningBookKey, checkpointRevision) {
        ttsManager.savedCheckpoint(listeningBookKey)
    }
    val activeParagraph = listening.paragraph.takeIf {
        isListening && followListening && listening.chapter?.chapterKey == page?.chapter?.id
    }
    val savedParagraphIdx = if (!isListening && savedCheckpoint != null &&
        savedCheckpoint.chapterKey == page?.chapter?.id) savedCheckpoint.paragraphIndex else null
    val activeSentenceRange = if (activeParagraph != null) listening.chunkStart to listening.chunkEnd else null
    val savedSentenceRange = if (savedParagraphIdx != null && savedCheckpoint != null) {
        savedCheckpoint.charStart to savedCheckpoint.charEnd
    } else null
    var pendingCheckpointResume by remember(listeningBookKey) {
        mutableStateOf<com.example.data.ListeningCheckpoint?>(null)
    }

    fun play(from: Int? = null, useReadingPosition: Boolean = false) {
        val existing = listening.chapter?.takeIf { ownsListening && !useReadingPosition }
        if (!useReadingPosition && from == null && existing == null && savedCheckpoint != null) {
            if (savedCheckpoint.chapterKey != page?.chapter?.id) {
                pendingCheckpointResume = savedCheckpoint
                onOpenListeningChapter?.invoke(savedCheckpoint.chapterKey)
                return
            }
            val current = listeningChapter ?: return
            val idx = savedCheckpoint.paragraphIndex.coerceIn(0, (current.paragraphs.size - 1).coerceAtLeast(0))
            ttsManager.play(current, idx, prefs.ttsSpeed, prefs.ttsPitch, listeningContinuation, fromCharOffset = savedCheckpoint.charStart)
            return
        }
        val target = existing ?: listeningChapter ?: return
        val start = from ?: if (useReadingPosition || (existing == null && ttsManager.savedParagraph(target) == null))
            (listState.firstVisibleItemIndex - 1).coerceAtLeast(0) else null
        ttsManager.play(target, start, prefs.ttsSpeed, prefs.ttsPitch, listeningContinuation)
    }

    LaunchedEffect(pendingCheckpointResume, page?.chapter?.id, state.loading) {
        val target = pendingCheckpointResume ?: return@LaunchedEffect
        val current = listeningChapter ?: return@LaunchedEffect
        if (!state.loading && current.chapterKey == target.chapterKey) {
            pendingCheckpointResume = null
            val idx = target.paragraphIndex.coerceIn(0, (current.paragraphs.size - 1).coerceAtLeast(0))
            ttsManager.play(current, idx, prefs.ttsSpeed, prefs.ttsPitch, listeningContinuation, fromCharOffset = target.charStart)
        }
    }

    var observedListeningChapter by remember(listeningBookKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(listening.chapter?.chapterKey, ownsListening) {
        val previous = observedListeningChapter
        val next = listening.chapter?.chapterKey?.takeIf { ownsListening }
        observedListeningChapter = next
        if (next != null && previous == page?.chapter?.id && next != previous) onOpenListeningChapter?.invoke(next)
    }

    LaunchedEffect(listening.completion) {
        val finished = listening.chapter ?: return@LaunchedEffect
        if (!ownsListening || !ttsManager.awaitingChapter(finished)) return@LaunchedEffect
        if (finished.chapterKey == page?.chapter?.id && canNext) {
            pendingNext = finished.chapterKey
            onLoadNext()
        } else ttsManager.finishBook()
    }
    LaunchedEffect(pendingNext, page?.chapter?.id, state.loading, state.error, isListening) {
        val previous = pendingNext ?: return@LaunchedEffect
        if (state.error != null || !isListening) {
            pendingNext = null
            if (ownsListening) ttsManager.finishBook()
        } else if (!state.loading && listeningChapter != null && listeningChapter.chapterKey != previous) {
            pendingNext = null
            ttsManager.continueWith(listeningChapter, prefs.ttsSpeed, prefs.ttsPitch)
        }
    }
    LaunchedEffect(activeParagraph, listState, speechItemIndices) {
        val item = speechItemIndices.getOrNull(activeParagraph ?: return@LaunchedEffect) ?: return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo.any {
            it.index == item && it.offset >= listState.layoutInfo.viewportStartOffset &&
                it.offset < listState.layoutInfo.viewportEndOffset * .75f
        }
        if (!visible) listState.scrollToItem(item)
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        WenkuLoadingHandoff(
            loaded = pane != null,
            modifier = Modifier.fillMaxSize(),
            skeleton = {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    when {
                        state.loading || page != null -> OnlineNovelSkeleton(
                            title = title,
                            modifier = if (state.loading && page == null) {
                                Modifier.semantics { contentDescription = com.example.i18n.AppLocale.t("正在加载正文") }
                            } else Modifier.clearAndSetSemantics { }
                        )
                        state.error != null -> OnlineNovelFailure(
                            state.error, onRetry, Modifier.align(Alignment.Center),
                            onOpenOfficial = openOfficial,
                            officialLabel = aliceWebsiteAction?.label ?: tr("原站验证与阅读"),
                        )
                        else -> Text(tr("本章没有内容"), Modifier.align(Alignment.Center), color = colors.onSurfaceVariant)
                    }
                }
            }
        ) {
            AnimatedContent(
                targetState = pane,
                contentKey = { it?.first?.chapter?.id },
                transitionSpec = {
                    val direction = targetState?.first?.direction ?: 1
                    if (!motion || initialState == null || targetState == null) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        slideInHorizontally(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.plane)) { it * direction } togetherWith
                            slideOutHorizontally(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.plane)) { -it * direction }
                    }
                },
                modifier = Modifier.fillMaxSize().clipToBounds(),
                label = "onlineNovelChapter"
            ) { current ->
                if (current != null) {
                    val (chapter, scroll) = current
                    val active = current == pane
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.example.ui.reader.LocalReaderHold provides
                            com.example.ui.reader.rememberReaderHold(prefs, chapter.chapter.id)
                    ) {
                        OnlineNovelBody(
                            page = chapter,
                            listState = scroll,
                            fontSizeSp = fontSizeSp,
                            motion = motion,
                            active = active,
                            highlighted = (activeParagraph ?: savedParagraphIdx).takeIf { active },
                            highlightRange = if (activeParagraph != null) activeSentenceRange else savedSentenceRange,
                            highlightIsActive = activeParagraph != null,
                            marks = if (active) visibleMarks else emptyList(),
                            onSelect = if (active) ({ value: ReaderTextSelection -> selection = value }) else null,
                            blocks = readerBlocks,
                            onImageTap = if (active) ({ url, headers -> previewImage = url to headers }) else null,
                            canPrevious = canPrevious,
                            canNext = canNext,
                            onToggleChrome = { showBars = !showBars },
                            onPrevious = onLoadPrev,
                            onNext = onLoadNext
                        )
                    }
                } else Spacer(Modifier.fillMaxSize())
            }
        }

        WenkuReaderChromeLayer(chrome, showBars, Modifier.align(Alignment.TopCenter)) {
            TopAppBar(
                modifier = Modifier.displayCutoutPadding(),
                title = {
                    Column {
                        Text(bookTitle ?: "阅读", fontFamily = AppFonts.Serif, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        val barSubtitle = if (chapterWordCount > 0) {
                            "$title · ${com.example.ui.reader.formatChapterWordCount(chapterWordCount)}"
                        } else title
                        Text(
                            barSubtitle,
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = com.example.ui.reader.READER_FIGURES),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background.copy(alpha = .97f)),
                navigationIcon = {
                    AppIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("返回"), onBack, tint = colors.onSurface)
                },
                actions = {
                    if (marks.isNotEmpty()) {
                        AppIconButton(Icons.Filled.Bookmarks, tr("范围批注"), { showMarks = true })
                    }
                    AppIconButton(Icons.AutoMirrored.Filled.MenuBook, tr("词典查词"), {
                        val paragraphs = listeningChapter?.paragraphs.orEmpty()
                        dictionaryPassage = paragraphs.drop((listState.firstVisibleItemIndex - 1).coerceAtLeast(0))
                            .take(6).joinToString("\n") { it.text }.readerTextWindow(1200)
                    }, enabled = page != null)
                    AppIconButton(if (isListening) Icons.AutoMirrored.Filled.VolumeUp else Icons.Filled.Headphones,
                        tr("听书模式"), { followListening = ttsManager.followText; showListening = true },
                        enabled = page != null, active = isListening,
                        tint = if (isListening) colors.primary else colors.onSurface)
                    PullOutTextButton(
                        onClick = { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(12f); prefs.onlineFontSize = fontSizeSp },
                        enabled = fontSizeSp > 12f,
                        modifier = Modifier.semantics { contentDescription = com.example.i18n.AppLocale.t("缩小字号") }
                    ) { Text("A−") }
                    PullOutTextButton(
                        onClick = { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(26f); prefs.onlineFontSize = fontSizeSp },
                        enabled = fontSizeSp < 26f,
                        modifier = Modifier.semantics { contentDescription = com.example.i18n.AppLocale.t("放大字号") }
                    ) { Text("A+") }
                }
            )
        }

        if (page != null) {
            OnlineNovelControls(
                chrome = chrome,
                visible = showBars,
                title = title,
                scroll = listState,
                canPrevious = canPrevious,
                canNext = canNext,
                onPrevious = onLoadPrev,
                onNext = onLoadNext,
                onSeek = { index -> scope.launch { listState.scrollToItem(index) } },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
            val showNotice = (state.loading && delayedLoading) || state.error != null
            val notice = when {
                state.error != null -> state.error to true
                state.loading && delayedLoading -> tr("正在准备章节，当前正文仍可阅读") to false
                else -> null
            }
            var displayedNotice by remember { mutableStateOf("" to false) }
            if (notice != null) displayedNotice = notice
            AnimatedVisibility(
                visible = showNotice,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 68.dp),
                enter = if (motion) slideInVertically(tween(240, easing = WenkuMotion.ease)) { -it / 2 } else EnterTransition.None,
                exit = if (motion) slideOutVertically(tween(180, easing = WenkuMotion.ease)) { -it / 2 } else ExitTransition.None
            ) {
                Row(
                    Modifier.padding(horizontal = 20.dp)
                        .wenkuReaderCapsule(colors.surface, colors.outlineVariant)
                        .then(if (showNotice) Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            else Modifier.clearAndSetSemantics { }.wenkuBlockPointer())
                        .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(displayedNotice.first, modifier = Modifier.weight(1f, fill = false), fontSize = 13.sp, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                    if (displayedNotice.second) {
                        if (openOfficial != null) {
                            TextButton(onClick = openOfficial) { Text(aliceWebsiteAction?.label ?: tr("原站阅读")) }
                        }
                        AppIconButton(Icons.Filled.Refresh, tr("重试"), onRetry, enabled = state.error != null, tint = colors.primary)
                    }
                }
            }
        }
        previewImage?.let { (url, headers) ->
            val request = remember(url, headers) {
                ImageRequest.Builder(context).data(url).apply { headers.forEach { (key, value) -> addHeader(key, value) } }.build()
            }
            NovelImageFullscreenViewer(
                url, { previewImage = null }, request,
                sourceId = listeningWork?.sourceId, comicId = listeningWork?.id,
            )
        }
        if (showListening) {
            ReaderListeningPanel(ttsManager,
                listeningBookKey,
                listeningChapter, prefs, followListening,
                onFollow = { followListening = it; ttsManager.followText = it },
                onPlay = { play(it) }, onPlayFromReading = { play(useReadingPosition = true) },
                onDismiss = { showListening = false })
        }
        if (showMarks) {
            var close by remember { mutableStateOf(false) }
            var target by remember { mutableStateOf<Int?>(null) }
            WenkuSheetDialog(
                panelEdge = com.example.ui.wenku.rememberReaderPanelEdge(), railWidth = 400.dp, portraitMaxWidth = 600.dp, centerTabletKeyboard = false,
                onDismissRequest = {
                    showMarks = false
                    val offset = target
                    val paragraphs = listeningChapter?.paragraphs.orEmpty()
                    if (offset != null && paragraphs.isNotEmpty()) scope.launch {
                        val index = paragraphs.indexOfLast { it.start <= offset }.coerceAtLeast(0)
                        speechItemIndices.getOrNull(index)?.let { listState.scrollToItem(it) }
                    }
                }, requestDismiss = close
            ) {
                Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("范围批注"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        AppIconButton(Icons.Filled.Close, tr("关闭"), { close = true })
                    }
                    marks.forEachIndexed { idx, item ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(PaperCrystal.Control)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(PaperCrystal.Control)
                                    .pullOutClickable {
                                        showBars = false
                                        target = item.mark.start
                                        close = true
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(item.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (item.note.isNotBlank()) Text(
                                    item.note, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                )
                            }
                            AppIconButton(
                                Icons.Filled.DeleteOutline,
                                tr("删除"),
                                { marks = markStore.remove(marks, item.id) },
                                tint = colors.error.copy(alpha = 0.82f),
                            )
                        }
                        if (idx < marks.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.outlineVariant.copy(alpha = 0.35f),
                            )
                        }
                    }
                }
            }
        }
        selection?.let {
            ReaderSelectionSheet(it, bookTitle.orEmpty(), title,
                onDismiss = { selection = null },
                onDictionary = { word -> dictionaryWord = word; dictionaryPassage = word },
                onMark = { start, end, text, note, underline ->
                    val raw = page?.text
                    if (liveTextSource === textSource && raw != null &&
                        start >= 0 && end in (start + 1)..raw.length && end - start == text.length &&
                        raw.regionMatches(start, text, 0, text.length)) {
                        marks = markStore.save(marks, start, end, text, note, underline)
                    }
                })
        }
        dictionaryPassage?.let { ReaderDictionarySheet(it, dictionaryWord,
            onDismiss = { dictionaryPassage = null; dictionaryWord = "" }) }
    }
    } // reader paper scope
}

private data class OnlineNovelRow(
    val block: NovelChapterBlock,
    val offset: Int,
    val speechIndex: Int?,
)

@Composable
private fun OnlineNovelBody(
    page: OnlineNovelPage,
    listState: LazyListState,
    fontSizeSp: Float,
    motion: Boolean,
    active: Boolean,
    highlighted: Int?,
    highlightRange: Pair<Int, Int>? = null,
    highlightIsActive: Boolean = true,
    blocks: List<NovelChapterBlock>,
    marks: List<ReaderMark>,
    onSelect: ((ReaderTextSelection) -> Unit)?,
    onImageTap: ((String, Map<String, String>) -> Unit)?,
    canPrevious: Boolean,
    canNext: Boolean,
    onToggleChrome: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val chapterWordCount = remember(page.text) { com.example.ui.reader.countChapterWords(page.text) }
    val selectionSurface = remember(page) { ReaderSelectionSurface(page.text, 0) }
    val rows = remember(page, blocks) {
        var cursor = 0
        var speechIndex = -1
        blocks.map { block ->
            if (!block.imageUrl.isNullOrBlank()) {
                OnlineNovelRow(block, cursor, null)
            } else {
                val offset = page.text.indexOf(block.text, cursor).takeIf { it >= 0 } ?: cursor
                speechIndex += 1
                cursor = offset + block.text.length
                OnlineNovelRow(block, offset, speechIndex)
            }
        }
    }
    val input = if (active) Modifier.pullOutClickable(onClickLabel = tr("切换阅读控件"), onClick = onToggleChrome)
        else Modifier.clearAndSetSemantics { }.wenkuBlockPointer()
    val body = com.example.ui.reader.readerBodyStyle(
        MaterialTheme.typography.bodyLarge, AppFonts.ReadingSansSerif, fontSizeSp, fontSizeSp * 1.75f,
        colors.onSurface, com.example.ui.theme.LocalAppDarkTheme.current, android.os.Build.VERSION.SDK_INT,
    )
    WenkuLoadedContentSequence(contentKey = page.chapter.id, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().then(input)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val textMargin = com.example.ui.reader.readerColumnPadding(maxWidth, 20.dp)
        LazyColumn(
            state = listState,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxSize()
                .paperOverscroll(enabled = active),
            contentPadding = PaddingValues(start = textMargin, end = textMargin, top = 80.dp, bottom = 132.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "title") {
                Column(if (motion) Modifier.wenkuReveal(0) else Modifier) {
                    Text(page.chapter.title, fontFamily = AppFonts.Serif, fontSize = (fontSizeSp + 4).sp, fontWeight = FontWeight.Bold,
                        color = colors.onSurface)
                    if (chapterWordCount > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${com.example.ui.reader.formatChapterWordCount(chapterWordCount)} · ${tr("约")} ${com.example.ui.reader.estimatedChapterMinutes(chapterWordCount)} ${tr("分钟")}",
                            color = colors.onSurfaceVariant.copy(alpha = .68f),
                            fontSize = 12.sp,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = com.example.ui.reader.READER_FIGURES),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = .4f))
                }
            }
            itemsIndexed(rows, key = { index, row -> "block-$index-${row.block.imageUrl ?: row.block.text.hashCode()}" }) { index, row ->
                val imageUrl = row.block.imageUrl
                if (!imageUrl.isNullOrBlank()) {
                    OnlineNovelBlockImage(
                        url = imageUrl,
                        headers = row.block.headers,
                        enabled = active,
                        motion = motion,
                        revealIndex = index + 1,
                        onTap = { onImageTap?.invoke(imageUrl, row.block.headers) },
                    )
                } else {
                    val paragraph = row.block.text
                    val offset = row.offset
                    var layout by remember(paragraph, offset) { mutableStateOf<TextLayoutResult?>(null) }
                    val isDarkTheme = com.example.ui.theme.LocalAppDarkTheme.current
                    val highlightColor = when {
                        highlightIsActive && !isDarkTheme -> Color(0xFFDFB985).copy(alpha = 0.42f)
                        highlightIsActive -> colors.primary.copy(alpha = 0.24f)
                        !isDarkTheme -> Color(0xFFDFB985).copy(alpha = 0.26f)
                        else -> colors.primary.copy(alpha = 0.14f)
                    }
                    Text(
                        buildAnnotatedString {
                            append(paragraph)
                            if (highlighted == row.speechIndex) {
                                val start = (highlightRange?.first ?: 0).coerceIn(0, length)
                                val end = (highlightRange?.second?.takeIf { it > start } ?: length).coerceIn(start, length)
                                if (start < end) addStyle(SpanStyle(background = highlightColor), start, end)
                            }
                        }, style = body,
                        fontWeight = if (row.block.isHeading) FontWeight.SemiBold else body.fontWeight,
                        color = colors.onSurface.copy(alpha = .9f),
                        onTextLayout = { layout = it },
                        modifier = (if (motion) Modifier.wenkuReveal(index + 1) else Modifier)
                            .readerTextLongPress(paragraph, offset, { layout }, selectionSurface, marks, onSelect)
                    )
                }
            }
            if (rows.isEmpty()) item(key = "empty") { Text(tr("本章没有内容"), color = colors.onSurfaceVariant) }
            item(key = "nav") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    WenkuPillButton("上一章", onPrevious, primary = false, enabled = active && canPrevious,
                        icon = Icons.Filled.SkipPrevious)
                    WenkuPillButton("下一章", onNext, primary = false, enabled = active && canNext,
                        icon = Icons.Filled.SkipNext)
                }
            }
        }
        }
        }
    }
}

@Composable
private fun OnlineNovelBlockImage(
    url: String,
    headers: Map<String, String>,
    enabled: Boolean,
    motion: Boolean,
    revealIndex: Int,
    onTap: () -> Unit,
) {
    val context = LocalContext.current
    val request = remember(url, headers) {
        ImageRequest.Builder(context).data(url).apply {
            headers.forEach { (key, value) -> addHeader(key, value) }
        }.build()
    }
    val modifier = (if (motion) Modifier.wenkuReveal(revealIndex) else Modifier)
        .fillMaxWidth()
        .clip(PaperCrystal.Control)
        .then(if (enabled) Modifier.illustrationHold(url, onTap).clickable(onClick = onTap) else Modifier)
    SubcomposeAsyncImage(
        model = request,
        contentDescription = tr("章节插图"),
        modifier = modifier,
        contentScale = ContentScale.Fit,
    ) {
        when (painter.state) {
            is coil.compose.AsyncImagePainter.State.Loading -> Box(
                Modifier.fillMaxWidth().height(180.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
            is coil.compose.AsyncImagePainter.State.Error -> Box(
                Modifier.fillMaxWidth().height(120.dp),
                contentAlignment = Alignment.Center,
            ) { Text(tr("图片加载失败"), color = MaterialTheme.colorScheme.error) }
            else -> SubcomposeAsyncImageContent(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
            )
        }
    }
}

@Composable
private fun OnlineNovelControls(
    chrome: State<Float>,
    visible: Boolean,
    title: String,
    scroll: LazyListState,
    canPrevious: Boolean,
    canNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    var preview by remember(scroll, visible) { mutableStateOf<Float?>(null) }
    Column(
        modifier.widthIn(max = com.example.ui.reader.readerDockWidth()).fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        WenkuReaderChromeLayer(chrome, visible, part = WenkuReaderChromePart.Progress) {
            val onstage by remember(chrome) { derivedStateOf { chrome.value > WenkuReaderChromePart.Progress.start } }
            val lastItem = if (onstage) (scroll.layoutInfo.totalItemsCount - 1).coerceAtLeast(0) else 0
            val scrollable = onstage && (scroll.canScrollForward || scroll.canScrollBackward)
            val value = preview ?: when {
                !scrollable -> 0f
                !scroll.canScrollForward -> 1f
                else -> scroll.firstVisibleItemIndex.toFloat() / lastItem.coerceAtLeast(1)
            }
            Row(
                Modifier.fillMaxWidth().wenkuReaderCapsule(colors.background.copy(alpha = .97f), colors.outlineVariant)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIconButton(Icons.Filled.SkipPrevious, tr("上一章"), onPrevious, enabled = canPrevious, tint = colors.onSurface)
                WenkuReaderProgressSlider(
                    value = value, label = tr("本章进度"), format = { "${(it * 100).roundToInt()}%" },
                    tint = colors.onSurface, enabled = scrollable, modifier = Modifier.weight(1f),
                    showThumbCallout = false, onCancel = { preview = null },
                    onValueChange = { preview = it },
                    onCommit = {
                        val target = preview
                        preview = null
                        if (target != null && lastItem > 0) onSeek((target * lastItem).roundToInt())
                    }
                )
                AppIconButton(Icons.Filled.SkipNext, tr("下一章"), onNext, enabled = canNext, tint = colors.onSurface)
            }
        }
        WenkuReaderChromeLayer(chrome, visible, part = WenkuReaderChromePart.Dock) {
            com.example.ui.reader.ReaderProgressDock(
                preview = preview?.let { com.example.ui.reader.previewLabel(it, pages = 0) },
                paper = colors.background.copy(alpha = .97f), outline = colors.outlineVariant,
                ink = colors.onSurface,
            ) {
                Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurface, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun OnlineNovelSkeleton(title: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 80.dp)) {
        Text(title, fontFamily = AppFonts.Serif, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(16.dp))
        repeat(12) { index ->
            WenkuSkeletonBlock(
                Modifier.fillMaxWidth(if (index % 4 == 3) .64f else .94f)
                    .padding(start = if (index % 4 == 0) 24.dp else 0.dp).height(11.dp)
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun OnlineNovelFailure(
    error: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenOfficial: (() -> Unit)? = null,
    officialLabel: String,
) {
    Column(modifier.padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        WenkuPillButton("重试", onRetry, icon = Icons.Filled.Refresh)
        if (onOpenOfficial != null) TextButton(onClick = onOpenOfficial) { Text(officialLabel) }
    }
}
