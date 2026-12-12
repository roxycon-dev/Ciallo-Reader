package com.example.library

import com.example.i18n.tr

import android.app.Application
import android.graphics.BitmapFactory
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BookRepository
import com.example.data.AppDatabase
import com.example.download.DownloadManager
import com.example.download.DownloadRequest
import com.example.download.DownloadState
import com.example.download.DownloadTaskEntity
import com.example.source.*
import com.example.source.impl.MangaDexSource
import com.example.source.js.JsSourceRepo
import com.example.source.zlibrary.ZLibrarySource
import com.example.source.zlibrary.guessFileFormatFromUrl
import com.example.source.storage.SharedPreferencesSourceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.flow
import com.example.source.keyword.KeywordRepository
import com.example.source.keyword.KeywordKeys
import com.example.source.keyword.KeywordVariants
import com.example.source.keyword.KeywordProviderState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

import com.example.ui.components.AppToast

// 阅读器无法打开的格式（与 BookRepository.unsupportedBinaryExtensions 对齐）：
// PDF 不拦——下载后由 ComicParser 逐页位图渲染，以翻页模式打开；
// KFX/DJVU/DOC/RTF/CHM 无任何阅读管线，下载前拦截。
internal val READER_UNSUPPORTED_FORMATS = setOf("kfx", "djvu", "doc", "rtf", "chm")

/** 过滤掉阅读器不支持的下载格式（PDF / KFX / DJVU / DOC / RTF / CHM）。 */
internal fun filterReadableFormats(formats: List<BookFormat>): List<BookFormat> =
    formats.filter { it.format.trim().lowercase() !in READER_UNSUPPORTED_FORMATS }

internal data class OnlineNovelPage(
    val chapter: ComicChapter,
    val text: String,
    val direction: Int,
    val blocks: List<NovelChapterBlock> = novelTextBlocks(text),
)

internal data class OnlineNovelChapterState(
    val page: OnlineNovelPage? = null,
    val requested: ComicChapter? = null,
    val loading: Boolean = false,
    val error: String? = null
)

class LibraryViewModel private constructor(
    application: Application,
    private val sharedLibrary: LibraryViewModel?,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, null)

    // Navigation entries own their search/detail state while sharing app services.
    internal constructor(sharedLibrary: LibraryViewModel) :
        this(sharedLibrary.getApplication<Application>(), sharedLibrary)

    val sourceManager: SourceManager = sharedLibrary?.sourceManager ?: SourceManager(SharedPreferencesSourceStorage(application))
    private val _sourcesReady: MutableStateFlow<Boolean> = sharedLibrary?._sourcesReady ?: MutableStateFlow(false)
    val sourcesReady = _sourcesReady.asStateFlow()
    val downloadManager: DownloadManager = sharedLibrary?.downloadManager ?: DownloadManager(application)
    internal val downloadedCovers = AppDatabase.getDatabase(application).bookDao().getAllBooks()
        .map { books ->
            books.mapNotNull { book ->
                book.coverUri?.let { book.filePath.removePrefix("file://") to it }
            }.toMap()
        }
    val downloadedNovelKeys = AppDatabase.getDatabase(application).bookDao().getAllBooks().map { books ->
        books.filter { !it.isComic && it.sourceId != null && it.comicId != null }
            .map { DownloadManager.taskId(it.sourceId.orEmpty(), it.comicId.orEmpty()) }.toSet()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    private val database = AppDatabase.getDatabase(application)
    private val repository = BookRepository(application, database.bookDao())

    private val sessionSource = MutableStateFlow(sharedLibrary?.currentSource?.value)
    val currentSource: StateFlow<BookSource?> =
        if (sharedLibrary == null) sourceManager.activeSource else sessionSource.asStateFlow()
    val availableSources: StateFlow<List<BookSource>> = sourceManager.availableSources

    val prefs: com.example.data.PreferencesManager = sharedLibrary?.prefs ?: com.example.data.PreferencesManager(application)
    val hasSeenWelcome: MutableStateFlow<Boolean> = sharedLibrary?.hasSeenWelcome ?: MutableStateFlow(prefs.hasSeenWelcome)
    val hasConfiguredSource: MutableStateFlow<Boolean> = sharedLibrary?.hasConfiguredSource ?: MutableStateFlow(prefs.hasConfiguredSource)
    val hasImportedLocalBook: MutableStateFlow<Boolean> = sharedLibrary?.hasImportedLocalBook ?: MutableStateFlow(prefs.hasImportedLocalBook)

    // 阅读统计先复用原阅读入口/本地元数据，旧记录才限量并发查找。
    private val _recordCovers = MutableStateFlow<Map<Int, String>>(emptyMap())
    val recordCovers: StateFlow<Map<Int, String>> = _recordCovers.asStateFlow()
    private val _recordBooks = MutableStateFlow<Map<Int, SearchBook>>(emptyMap())
    val recordBooks: StateFlow<Map<Int, SearchBook>> = _recordBooks.asStateFlow()

    // 下载格式选择：多格式书源（Z-Library）下载前先弹选择
    private val _formatPickerBook = MutableStateFlow<SearchBook?>(null)
    val formatPickerBook: StateFlow<SearchBook?> = _formatPickerBook.asStateFlow()
    private val _pendingFormats = MutableStateFlow<List<BookFormat>>(emptyList())
    val pendingFormats: StateFlow<List<BookFormat>> = _pendingFormats.asStateFlow()
    private val _formatLoading = MutableStateFlow(false)
    val formatLoading: StateFlow<Boolean> = _formatLoading.asStateFlow()

    private val sourceSearches: SourceSearchCoordinator = sharedLibrary?.sourceSearches ?: SourceSearchCoordinator(
        onLoaded = { source, elapsed ->
            viewModelScope.launch { sourceManager.recordSourceLoad(source, elapsed) }
        },
    )
    private val recordResolver = ReadingRecordResolver(sourceSearches)
    private var recordResolveJob: Job? = null
    private val _recordCoverHeaders = MutableStateFlow<Map<Int, Map<String, String>>>(emptyMap())
    val recordCoverHeaders: StateFlow<Map<Int, Map<String, String>>> = _recordCoverHeaders.asStateFlow()

    fun resolveMissingRecordCovers(records: List<com.example.data.ReadingRecord>) {
        recordResolveJob?.cancel()
        recordResolveJob = viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val legacy = context.getSharedPreferences("record_cover_cache", android.content.Context.MODE_PRIVATE)
            val activeIds = records.map { it.id }.toSet()
            _recordBooks.update { it.filterKeys(activeIds::contains) }
            _recordCovers.update { it.filterKeys(activeIds::contains) }
            _recordCoverHeaders.update { it.filterKeys(activeIds::contains) }
            val missing = records.filter { it.id !in _recordBooks.value }
            if (missing.isEmpty()) return@launch
            val sources = sourceManager.availableSources.value
            recordResolver.resolve(missing, database.bookDao().getAllBooksSync(),
                database.favoriteDao().allFavoritesSync(), sources,
                cached = { record ->
                    ReadingRecordMetadata.find(context, record)
                        ?: ReadingRecordMetadata.decode(legacy.getString(record.id.toString(), null), record.bookTitle)
                },
                publish = { record, book ->
                    ReadingRecordMetadata.remember(context, book.copy(title = record.bookTitle), record.bookId, record.id)
                    _recordBooks.update { it + (record.id to book) }
                    book.cover?.takeIf { it.isNotBlank() }?.let { cover ->
                        _recordCovers.update { it + (record.id to cover) }
                    }
                })
        }
    }

    fun resolveRecordCoverHeaders(records: List<com.example.data.ReadingRecord>) {
        records.forEach { record ->
            val book = _recordBooks.value[record.id] ?: return@forEach
            val cover = book.cover ?: return@forEach
            if (!cover.startsWith("http") || record.id in _recordCoverHeaders.value) return@forEach
            // Mark pending first, so recomposition cannot enqueue the same JS call again.
            _recordCoverHeaders.update { it + (record.id to emptyMap()) }
            viewModelScope.launch(Dispatchers.IO) {
                val source = sourceManager.getSource(book.sourceId) as? ComicSource
                val headers = withTimeoutOrNull(3_000) { source?.getCoverHeaders(cover) }.orEmpty()
                if (_recordBooks.value[record.id] == book) {
                    _recordCoverHeaders.update { it + (record.id to headers) }
                }
            }
        }
    }

    private val _isCurrentSourceLoggedIn = MutableStateFlow(false)
    val isCurrentSourceLoggedIn: StateFlow<Boolean> = _isCurrentSourceLoggedIn

    private val _comicBook = MutableStateFlow<SearchBook?>(null)
    val comicBook: StateFlow<SearchBook?> = _comicBook.asStateFlow()
    private var chaptersRequestSeq = 0L
    private var imagesRequestSeq = 0L
    private var novelRequestSeq = 0L
    private var novelLoadJob: Job? = null
    private var novelPrefetchJob: Job? = null
    private val _novelPages = MutableStateFlow<Map<String, OnlineNovelPage>>(emptyMap())
    internal val novelPages = _novelPages.asStateFlow()

    private fun rememberNovelPage(page: OnlineNovelPage, active: String) {
        val entries = LinkedHashMap(_novelPages.value)
        entries.remove(page.chapter.id)
        entries[page.chapter.id] = page
        var chars = entries.values.sumOf { it.text.length }
        while (entries.size > 6 || chars > 600_000 && entries.size > 1) {
            val key = entries.keys.firstOrNull { it != active } ?: break
            chars -= entries.remove(key)?.text?.length ?: 0
        }
        _novelPages.value = entries
    }

    /** 章节页是否为文本小说模式（Legado 网文源：点击章节进入文字阅读而非图片阅读） */
    private val _comicIsTextMode = MutableStateFlow(false)
    val comicIsTextMode: StateFlow<Boolean> = _comicIsTextMode.asStateFlow()

    private val _onlineNovelChapter = MutableStateFlow(OnlineNovelChapterState())
    internal val onlineNovelChapter = _onlineNovelChapter.asStateFlow()
    private val _comicChapters = MutableStateFlow<List<ComicChapter>>(emptyList())
    val comicChapters: StateFlow<List<ComicChapter>> = _comicChapters.asStateFlow()

    private val _comicChaptersLoading = MutableStateFlow(false)
    val comicChaptersLoading: StateFlow<Boolean> = _comicChaptersLoading.asStateFlow()

    private val _comicChaptersError = MutableStateFlow<String?>(null)
    val comicChaptersError: StateFlow<String?> = _comicChaptersError.asStateFlow()

    private val _comicChapterImages = MutableStateFlow<List<String>>(emptyList())
    val comicChapterImages: StateFlow<List<String>> = _comicChapterImages.asStateFlow()

    private val _comicChapterHeaders = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val comicChapterHeaders: StateFlow<Map<String, Map<String, String>>> = _comicChapterHeaders.asStateFlow()

    private val _comicChapterLoading = MutableStateFlow(false)
    val comicChapterLoading: StateFlow<Boolean> = _comicChapterLoading.asStateFlow()

    private val _comicChapterError = MutableStateFlow<String?>(null)
    val comicChapterError: StateFlow<String?> = _comicChapterError.asStateFlow()

    private val _activeComicChapter = MutableStateFlow<ComicChapter?>(null)
    val activeComicChapter: StateFlow<ComicChapter?> = _activeComicChapter.asStateFlow()

    /** 漫画下载统一由应用级 ComicDownloadManager 管理：切页面不中断、失败可重试。 */
    val comicDownloadTasks: StateFlow<Map<String, ComicDownloadTask>> = ComicDownloadManager.tasks

    val comicDownloading: StateFlow<Set<String>> = ComicDownloadManager.tasks
        .combine(comicBook) { tasks, book -> tasks.values.filter { it.book.sourceId == book?.sourceId && it.book.id == book?.id && it.status == ComicDownloadStatus.DOWNLOADING }.map { it.chapterId }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val comicDownloadProgress: StateFlow<Map<String, Float>> = ComicDownloadManager.tasks
        .combine(comicBook) { tasks, book -> tasks.values.filter { it.book.sourceId == book?.sourceId && it.book.id == book?.id }.associate { it.chapterId to it.progress } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val comicPaused: StateFlow<Set<String>> = ComicDownloadManager.tasks
        .combine(comicBook) { tasks, book -> tasks.values.filter { it.book.sourceId == book?.sourceId && it.book.id == book?.id && it.status == ComicDownloadStatus.PAUSED }.map { it.chapterId }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val comicMessage: StateFlow<String?> = ComicDownloadManager.message

    private val _searchHistory: MutableStateFlow<List<String>> = sharedLibrary?._searchHistory ?: MutableStateFlow(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    init {
        if (sharedLibrary == null) {
            initializeLibrary(application)
        } else {
            viewModelScope.launch {
                availableSources.collect { sources ->
                    sessionSource.value = sources.firstOrNull { it.id == sessionSource.value?.id }
                        ?: sources.firstOrNull { it.id == sharedLibrary.currentSource.value?.id }
                        ?: sources.firstOrNull()
                }
            }
            viewModelScope.launch { currentSource.collect { checkSourceLoginStatus() } }
        }
    }

    private fun initializeLibrary(application: Application) {
        ComicDownloadManager.initialize(application)
        _searchHistory.value = prefs.searchHistory
        // 漫画下载完成后刷新“已导入本地书”状态
        val notifiedSuccess = mutableSetOf<String>()
        viewModelScope.launch {
            ComicDownloadManager.tasks.collect { tasks ->
                tasks.forEach { (id, t) ->
                    if (t.status == ComicDownloadStatus.SUCCESS && notifiedSuccess.add(id)) {
                        markLocalBookImported()
                    }
                }
            }
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // 第十轮：内置 AniList 多语言标题库导入（幂等，首启一次性；
            // 数据随 APK 分发，用户零拉取、离线可用）
            com.example.data.diagnosedStartupTask(application, "bundled-titles") {
                com.example.data.AppDatabase.ensureBundledTitlesImported(application)
            }
            com.example.data.diagnosedStartupTask(application, "source-settings") {
                sourceManager.initialize()
            }
            com.example.data.diagnosedStartupTask(application, "source-registration") {
                sourceManager.registerSource(ZLibrarySource(application))
                sourceManager.registerSource(com.example.source.impl.AutoNovelSource(application))
                sourceManager.registerSource(com.example.source.impl.Wenku8LibrarySource(application))
                sourceManager.registerSource(com.example.source.impl.IxdzsSource(application))
                com.example.source.impl.PublicNovelSources.all(application).forEach { sourceManager.registerSource(it) }
                com.example.source.impl.additionalNovelSources(application).forEach { sourceManager.registerSource(it) }
                sourceManager.registerSource(MangaDexSource(context = application))
                // 书阁（po18 系成人小说）：始终注册，不跟随成人源开关
                sourceManager.registerSource(com.example.source.impl.XbookcnSource(application))
                // 爱丽丝书屋（alicesw）：多线路自动切换，同样始终注册
                sourceManager.registerSource(com.example.source.impl.AliceSwSource(application))
                sourceManager.registerSource(com.example.source.impl.CopyMangaNovelSource(application))

                // 一次性清理上一版内置的社区漫画源（comic_* 自定义书源）
                if (prefs.hasImportedCommunityComics) {
                    sourceManager.availableSources.value
                        .filter { it.id.startsWith("comic_") }
                        .forEach { sourceManager.unregisterSource(it.id) }
                    prefs.hasImportedCommunityComics = false
                }

                // Venera 兼容 JS 源：优先本地缓存，无缓存时从远程仓库安装
                com.example.source.js.ImportedComicSources.load(application).forEach { source ->
                    if (sourceManager.getSource(source.id) == null) sourceManager.registerSource(source)
                }
                val cachedJsSources = JsSourceRepo.loadCached(application, prefs.showAdultSources)
                val refreshedJsSources = if (cachedJsSources.isEmpty() ||
                    JsSourceRepo.needsRepair(application, prefs.showAdultSources)
                ) {
                    JsSourceRepo.install(application, prefs.jsSourceRepoUrl, prefs.showAdultSources)
                } else emptyList()
                val jsSources = (cachedJsSources + refreshedJsSources)
                    .associateBy { it.sourceKey }.values.toList()
                jsSources.forEach { source ->
                    sourceManager.registerSource(source, defaultEnabled = true)
                }
                Log.i(
                    "JsRepo",
                    "JS sources ready: ${jsSources.size} (${jsSources.joinToString { it.name }})"
                )
            }
            _sourcesReady.value = true

            sourceManager.activeSource.collect { source ->
                checkSourceLoginStatus()
            }
        }
    }

    fun openComic(book: SearchBook) {
        novelRequestSeq++
        novelLoadJob?.cancel()
        novelPrefetchJob?.cancel()
        _onlineNovelChapter.value = OnlineNovelChapterState()
        _novelPages.value = emptyMap()
        imagesRequestSeq++
        comicPrefetchJobs.values.forEach { it.cancel() }
        comicPrefetchJobs.clear()
        comicPrefetchCache.clear()
        _comicBook.value = book
        _comicIsTextMode.value = sourceManager.availableSources.value
            .firstOrNull { it.id == book.sourceId }?.capabilities?.supportOnlineText == true
        _comicChapters.value = emptyList()
        _comicChaptersError.value = null
        _comicChapterImages.value = emptyList()
        _comicChapterHeaders.value = emptyMap()
        _comicChapterError.value = null
        loadChapters(book)
    }

    internal fun onlineListeningContinuation(book: SearchBook?):
        (suspend (com.example.data.ListeningChapter) -> com.example.data.ListeningChapter?)? {
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book?.sourceId } as? ComicSource
            ?: return null
        val chapters = com.example.data.favorite.ComicReadingLogic.ordered(_comicChapters.value).map { it.chapter }
        return { previous ->
            val index = chapters.indexOfFirst { it.id == previous.chapterKey }
            val next = chapters.getOrNull(index + 1)?.takeIf { index >= 0 && !it.external }
            if (next == null) null else when (val text = source.getChapterText(next.id)) {
                is SourceResult.Error -> throw text.exception
                is SourceResult.Success -> com.example.data.ListeningChapter(previous.bookKey, next.id,
                    previous.bookTitle, next.title, com.example.data.spokenParagraphs(text.data))
            }
        }
    }

    /** 文本小说源：加载章节正文 */
    fun loadChapterText(chapter: ComicChapter) {
        val previous = _onlineNovelChapter.value
        if (previous.loading && previous.requested?.id == chapter.id) return
        val request = ++novelRequestSeq
        novelLoadJob?.cancel()
        novelPrefetchJob?.cancel()
        val book = _comicBook.value
        val source = sourceManager.availableSources.value
            .firstOrNull { it.id == book?.sourceId } as? ComicSource
        val pending = OnlineNovelChapterState(
            page = previous.page,
            requested = chapter,
            loading = source != null,
            error = if (source == null) tr("当前书源不可用") else null
        )
        _onlineNovelChapter.value = pending
        if (source == null) return

        val chapters = com.example.data.favorite.ComicReadingLogic.ordered(_comicChapters.value).map { it.chapter }
        val index = chapters.indexOfFirst { it.id == chapter.id }
        val previousIndex = chapters.indexOfFirst { it.id == previous.page?.chapter?.id }
        val direction = if (index >= 0 && previousIndex > index) -1 else 1
        novelLoadJob = viewModelScope.launch {
            try {
                val cached = _novelPages.value[chapter.id]
                val result = if (cached != null) SourceResult.Success(NovelChapterContent(cached.text, cached.blocks))
                    else source.getChapterContent(chapter.id)
                if (request != novelRequestSeq || _comicBook.value?.id != book?.id || _comicBook.value?.sourceId != book?.sourceId) return@launch
                when (result) {
                    is SourceResult.Success -> {
                        val page = OnlineNovelPage(chapter, result.data.text, direction, result.data.blocks)
                        rememberNovelPage(page, chapter.id)
                        _onlineNovelChapter.value = pending.copy(page = page, loading = false)
                        // Do not visit external chapters or prefetch a second large illustrated volume.
                        val next = chapters.getOrNull(index + 1)
                        if (index >= 0 && next != null && !next.external && next.id !in _novelPages.value &&
                            page.text.length < 100_000 && page.blocks.none { it.imageUrl != null }) {
                            novelPrefetchJob = viewModelScope.launch {
                                try {
                                    kotlinx.coroutines.delay(350)
                                    val ahead = withContext(Dispatchers.IO) { source.getChapterContent(next.id) }
                                    if (request == novelRequestSeq && ahead is SourceResult.Success) {
                                        rememberNovelPage(OnlineNovelPage(next, ahead.data.text, 1, ahead.data.blocks), chapter.id)
                                    }
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { /* A speculative failure must never replace the current text. */ }
                            }
                        }
                    }
                    is SourceResult.Error -> {
                        _onlineNovelChapter.value = pending.copy(
                            loading = false,
                            error = result.exception.message ?: com.example.i18n.tr("章节加载失败")
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == novelRequestSeq) {
                    _onlineNovelChapter.value = pending.copy(loading = false, error = e.message ?: com.example.i18n.tr("章节加载失败"))
                }
            }
        }
    }
    private val _aggregateMode = MutableStateFlow(true)
    val aggregateMode: StateFlow<Boolean> = _aggregateMode.asStateFlow()

    /** 聚合搜索类别："comic" 漫画源 / "novel" 小说源 */
    private val _aggregateKind = MutableStateFlow("comic")
    val aggregateKind: StateFlow<String> = _aggregateKind.asStateFlow()

    data class DetailSearchRequest(val keyword: String, val token: Long)
    private val _detailSearchRequest = MutableStateFlow<DetailSearchRequest?>(null)
    val detailSearchRequest = _detailSearchRequest.asStateFlow()
    private var detailSearchToken = 0L

    fun requestAggregateSearch(keyword: String, textMode: Boolean = false) {
        if (keyword.isBlank()) return
        setAggregateMode(true)
        setAggregateKind(if (textMode) "novel" else "comic")
        _detailSearchRequest.value = DetailSearchRequest(keyword.trim(), ++detailSearchToken)
    }

    fun consumeDetailSearch(token: Long) {
        if (_detailSearchRequest.value?.token == token) _detailSearchRequest.value = null
    }

    fun setAggregateMode(enabled: Boolean) {
        searchRequestSeq++
        if (_aggregateMode.value != enabled) resetSearchResults()
        _aggregateMode.value = enabled
    }

    fun setAggregateKind(kind: String) {
        require(kind == "comic" || kind == "novel") { tr("未知的聚合搜索类型") }
        if (_aggregateKind.value == kind) return
        searchRequestSeq++
        resetSearchResults()
        _aggregateKind.value = kind
    }

    private fun cancelAggregateSearch() {
        aggregateSearchSeq++
        aggregateSearchJob?.cancel()
        aggregateSearchJob = null
        singleSearchJob?.cancel()
        singleSearchJob = null
    }

    private fun resetSearchResults() {
        cancelAggregateSearch()
        _uiState.value = LibraryUiState.Empty
        errorMessage.value = null
        _searchKeywords.value = emptyList()
        _keywordStatus.value = ""
        _keywordOrigins.value = emptyMap()
        _keywordDispatches.value = emptyMap()
        _keywordProviders.value = emptyList()
    }

    /* ── 多语言搜索开关（第十一轮第 6 条）：UI 可见可控，驱动 expandVariants ── */
    private val _multiLanguageSearch: MutableStateFlow<Boolean> = sharedLibrary?._multiLanguageSearch ?: MutableStateFlow(prefs.multiLanguageSearch)
    val multiLanguageSearch: StateFlow<Boolean> = _multiLanguageSearch.asStateFlow()

    fun setMultiLanguageSearch(enabled: Boolean) {
        prefs.multiLanguageSearch = enabled
        _multiLanguageSearch.value = enabled
    }

    private var aggregateSearchSeq = 0L
    private var aggregateSearchJob: Job? = null
    private var singleSearchJob: Job? = null
    private val aggregateSearchSlots = Semaphore(4)
    // JS sources can perform several network requests, including transport fallback.
    // A 20-second aggregate deadline cut those searches off before their own timeouts.
    private val comicAggregateSearch = ComicAggregateSearch(
        searches = sourceSearches, requestTimeoutMs = 60_000L, onDispatched = ::recordKeywordDispatch,
    )
    private var searchRequestSeq = 0L

    // Local keyword mappings are emitted first; structured online names supplement later.
    private val keywordRepository: KeywordRepository by lazy {
        sharedLibrary?.keywordRepository ?: KeywordRepository(getApplication<Application>())
    }
    private val _searchKeywords = MutableStateFlow<List<String>>(emptyList())
    val searchKeywords: StateFlow<List<String>> = _searchKeywords.asStateFlow()
    private val _keywordStatus = MutableStateFlow("")
    val keywordStatus: StateFlow<String> = _keywordStatus.asStateFlow()
    private val _keywordOrigins = MutableStateFlow<Map<String, String>>(emptyMap())
    val keywordOrigins: StateFlow<Map<String, String>> = _keywordOrigins.asStateFlow()
    private val _keywordDispatches = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val keywordDispatches: StateFlow<Map<String, Set<String>>> = _keywordDispatches.asStateFlow()
    private val _keywordProviders = MutableStateFlow<List<KeywordProviderState>>(emptyList())
    internal val keywordProviders: StateFlow<List<KeywordProviderState>> = _keywordProviders.asStateFlow()

    private fun startKeywordPreview(keyword: String) {
        _searchKeywords.value = listOf(keyword)
        _keywordStatus.value = if (prefs.multiLanguageSearch) tr("正在查找本地名称") else ""
        _keywordOrigins.value = mapOf(KeywordKeys.query(keyword) to com.example.i18n.tr("原词"))
        _keywordDispatches.value = emptyMap()
        _keywordProviders.value = emptyList()
    }

    private fun recordKeywordDispatch(source: BookSource, keyword: String) {
        val key = KeywordKeys.query(keyword)
        if (_searchKeywords.value.none { KeywordKeys.query(it) == key }) return
        _keywordDispatches.update { rows -> rows + (key to (rows[key].orEmpty() + source.id)) }
    }
    private val _onlineKeywordLookup: MutableStateFlow<Boolean> = sharedLibrary?._onlineKeywordLookup ?: MutableStateFlow(prefs.multiLanguageOnlineLookup)
    val onlineKeywordLookup: StateFlow<Boolean> = _onlineKeywordLookup.asStateFlow()

    fun setOnlineKeywordLookup(enabled: Boolean) {
        prefs.multiLanguageOnlineLookup = enabled
        _onlineKeywordLookup.value = enabled
    }

    private fun keywordExpansion(keyword: String, forceRefresh: Boolean = false, valid: () -> Boolean): Flow<List<String>> = flow {
        if (!prefs.multiLanguageSearch) return@flow
        keywordRepository.observe(keyword, forceRefresh).collect { update ->
            val batch = update.added
            if (valid() && prefs.multiLanguageSearch) {
                _searchKeywords.update { words ->
                    (words + batch).distinctBy(KeywordKeys::query).take(KeywordVariants.LIMIT)
                }
                _keywordStatus.value = update.status
                _keywordProviders.value = update.providers
                _keywordOrigins.update { it + update.origins }
                if (batch.isNotEmpty()) emit(batch)
            }
        }
    }

    private val novelAggregateSearch = ComicAggregateSearch(
        slots = aggregateSearchSlots, searches = sourceSearches, onDispatched = ::recordKeywordDispatch,
        timeoutFor = { if (it.id == "zlibrary") 55_000L else 20_000L },
    )
    // Single-source transport already owns its timeout (EH cold connections can take >20s).
    private val singleSourceSearch = ComicAggregateSearch(
        searches = sourceSearches, requestTimeoutMs = Long.MAX_VALUE, onDispatched = ::recordKeywordDispatch,
    )

    fun aggregateSearch(keyword: String, forceKeywordRefresh: Boolean = false) {
        searchRequestSeq++
        cancelAggregateSearch()
        val seq = aggregateSearchSeq
        val novel = _aggregateKind.value == "novel"
        val sources = sourceManager.availableSources.value.filter {
            it.capabilities.supportSearch && !it.capabilities.environmentOnly &&
                if (novel) it.isNovelSource else it.isComicSource
        }
        startKeywordPreview(keyword)
        if (sources.isEmpty())
            _keywordStatus.value = com.example.i18n.tr("没有可用的搜索书源")
        if (sources.isEmpty()) {
            _uiState.value = LibraryUiState.Error(LibraryError.SourceUnavailable)
            return
        }
        aggregateSearchJob = viewModelScope.launch {
            errorMessage.value = null
            _uiState.value = LibraryUiState.AggregateResults(sources.map { source ->
                LibraryUiState.AggregateGroup(source.id, source.name, emptyList(), null, loading = true)
            }, running = true)
            val runner = if (novel) novelAggregateSearch else comicAggregateSearch
            runner.searchExpanded(sources, keyword, keywordExpansion(keyword, forceKeywordRefresh) { seq == aggregateSearchSeq }) { group ->
                if (seq == aggregateSearchSeq) _uiState.update { current ->
                    if (current is LibraryUiState.AggregateResults) current.withComicSearchGroup(group) else current
                }
            }
        }
    }

    fun loadChapters(book: SearchBook) {
        val requestSeq = ++chaptersRequestSeq
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId } as? ComicSource
        if (source == null) {
            _comicChaptersError.value = com.example.i18n.tr("该漫画的书源已停用或不支持漫画")
            _comicChaptersLoading.value = false
            return
        }
        viewModelScope.launch {
            if (requestSeq != chaptersRequestSeq) return@launch
            _comicChaptersLoading.value = true
            _comicChaptersError.value = null
            try {
                val result = source.getChapters(book.id)
                if (requestSeq != chaptersRequestSeq) return@launch
                when (result) {
                    is SourceResult.Success -> {
                        _comicChapters.value = result.data
                        if (!_comicIsTextMode.value) {
                            viewModelScope.launch(Dispatchers.IO) {
                                try {
                                    ComicDownloadCatalog.reconcile(database, book, result.data)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w("ComicDetail", "Could not update offline chapter positions", e)
                                }
                            }
                        }
                        database.favoriteDao().updateSourceHealth(book.sourceId, book.id, true)
                        if (result.data.isEmpty()) _comicChaptersError.value = com.example.i18n.tr("暂无可用章节")
                    }
                    is SourceResult.Error -> {
                        _comicChaptersError.value = result.exception.message ?: com.example.i18n.tr("章节加载失败")
                    }
                }
                // Enrich every comic source's search snapshot. JS reuses the loadInfo request above.
                _comicChaptersLoading.value = false
                val isText = _comicIsTextMode.value
                if (!isText || book.novelInfo == null) {
                    val detail = try {
                        withTimeoutOrNull(15_000) { if (isText) novelDetail(book) else source.getDetail(book.id) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("ComicDetail", "Metadata unavailable for ${book.sourceId}", e)
                        null
                    }
                    if (requestSeq != chaptersRequestSeq) return@launch
                    if (detail is SourceResult.Success) {
                        _comicBook.value = if (isText) detail.data else book.withComicDetail(detail.data)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == chaptersRequestSeq) _comicChaptersError.value = e.message ?: com.example.i18n.tr("章节加载失败")
            } finally {
                if (requestSeq == chaptersRequestSeq) _comicChaptersLoading.value = false
            }
        }
    }

    fun loadChapterImages(chapter: ComicChapter) {
        val requestSeq = ++imagesRequestSeq
        val source = sourceManager.availableSources.value
            .firstOrNull { it.id == _comicBook.value?.sourceId } as? ComicSource
        if (source == null) {
            _comicChapterError.value = com.example.i18n.tr("该漫画的书源已停用")
            _comicChapterLoading.value = false
            return
        }
        viewModelScope.launch {
            if (requestSeq != imagesRequestSeq) return@launch
            _activeComicChapter.value = chapter
            _comicChapterLoading.value = true
            _comicChapterError.value = null
            _comicChapterImages.value = emptyList()
            try {
                // 下一章预取命中：图片列表零网络直接上屏（对齐 Mihon/Kotatsu 预载策略）
                val prefetched = comicPrefetchCache[chapter.id]
                if (prefetched != null) {
                    if (requestSeq != imagesRequestSeq) return@launch
                    _comicChapterImages.value = prefetched
                    _comicChapterHeaders.value = runCatching {
                        source.getChapterImageHeaders(chapter.id, prefetched)
                    }.getOrDefault(emptyMap())
                    return@launch
                }
                val result = source.getChapterImages(chapter.id)
                if (requestSeq != imagesRequestSeq) return@launch
                when (result) {
                    is SourceResult.Success -> {
                        val headers = source.getChapterImageHeaders(chapter.id, result.data)
                        if (requestSeq != imagesRequestSeq) return@launch
                        _comicChapterImages.value = result.data
                        _comicChapterHeaders.value = headers
                    }
                    is SourceResult.Error -> {
                        _comicChapterError.value = result.exception.message ?: com.example.i18n.tr("图片加载失败")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == imagesRequestSeq) _comicChapterError.value = e.message ?: com.example.i18n.tr("图片加载失败")
            } finally {
                if (requestSeq == imagesRequestSeq) _comicChapterLoading.value = false
            }
        }
    }

    /** 供阅读器按页懒加载：把 e-hentai 图片页 URL 解析成真实图片 URL（带缓存）。 */
    suspend fun resolveComicImage(url: String): String? = withContext(Dispatchers.IO) {
        val source = sourceManager.availableSources.value
            .firstOrNull { it.id == _comicBook.value?.sourceId } as? ComicSource
        source?.resolveChapterImage(url)
    }

    /** 供阅读器按页懒加载：真实图片 URL 需要的请求头。 */
    suspend fun resolveComicImageHeaders(url: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            val source = sourceManager.availableSources.value
                .firstOrNull { it.id == _comicBook.value?.sourceId } as? ComicSource
            source?.getResolvedHeaders(url) ?: emptyMap()
        }

    /* ── 下一章预取（对齐 Mihon/Kotatsu：读到章尾自动预载下一章） ── */

    // 插入序缓存（近 6 章）；预取命中后切章零网络
    private val comicPrefetchCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val comicPrefetchJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val comicPrefetchInFlight =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** 读到章尾时预取下一章：图片列表进内存缓存，前两页图片进阅读器磁盘缓存。 */
    fun prefetchNextComicChapter(chapter: ComicChapter?) {
        val ch = chapter ?: return
        if (comicPrefetchCache.containsKey(ch.id)) return
        if (!comicPrefetchInFlight.add(ch.id)) return
        val selected = _comicBook.value ?: return
        val source = sourceManager.availableSources.value.firstOrNull { it.id == selected.sourceId } as? ComicSource ?: return
        comicPrefetchJobs[ch.id] = viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                    source.getChapterImages(ch.id)
                }
                if (result is SourceResult.Success && result.data.isNotEmpty() && _comicBook.value == selected) {
                    // 近 6 章上限：超出时挤掉最早的
                    if (comicPrefetchCache.size >= 6) {
                        comicPrefetchCache.remove(comicPrefetchCache.keys.first())
                    }
                    comicPrefetchCache[ch.id] = result.data
                    val headers = runCatching {
                        source.getChapterImageHeaders(ch.id, result.data)
                    }.getOrDefault(emptyMap())
                    // 前两页直接进阅读器加载器（磁盘缓存 512MB）：切章首屏零网络
                    result.data.take(2).forEach { url ->
                        com.example.ui.warmComicPage(url, headers[url].orEmpty())
                    }
                }
            } catch (e: Exception) {
                if(e is CancellationException) throw e
                // 预取失败静默：切章时按正常流程加载
            } finally {
                comicPrefetchInFlight.remove(ch.id)
                comicPrefetchJobs.remove(ch.id)
            }
        }
    }

    fun downloadComicChapter(book: SearchBook, chapter: ComicChapter) {
        if (chapter.external) {
            AppToast.makeText(
                getApplication(),
                com.example.i18n.tr("站外链接章节暂不支持下载"),
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        val source = sourceManager.availableSources.value
            .firstOrNull { it.id == book.sourceId } as? ComicSource
        if (source == null) {
            AppToast.makeText(
                getApplication(),
                com.example.i18n.tr("当前书源不支持漫画"),
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        ComicDownloadManager.start(getApplication(), database, book, chapter, source, catalogFor(book))
    }

    private fun catalogFor(book: SearchBook): List<ComicChapter> {
        val current = _comicBook.value
        return if (current?.sourceId == book.sourceId && current.id == book.id) _comicChapters.value else emptyList()
    }

    fun downloadComicChapters(book: SearchBook, chapters: List<ComicChapter>) {
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId } as? ComicSource
        if (source == null) {
            AppToast.makeText(getApplication(), tr("当前书源不支持漫画"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        ComicDownloadManager.startBatch(getApplication(), database, book, chapters, source, catalogFor(book))
    }

    fun retryComicChapter(book: SearchBook, chapter: ComicChapter) {
        downloadComicChapter(book, chapter)
    }

    fun pauseComicChapter(chapterId: String) {
        ComicDownloadManager.pause(chapterId, _comicBook.value)
    }

    fun cancelComicChapter(chapterId: String) {
        ComicDownloadManager.cancel(chapterId, _comicBook.value)
    }

    fun clearComicMessage() {
        ComicDownloadManager.clearMessage()
    }

    fun recordSearch(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        val updated = (listOf(q) + _searchHistory.value.filter { it != q }).take(20)
        _searchHistory.value = updated
        prefs.searchHistory = updated
    }

    /** 单条删除搜索历史（搜索历史卡长按编辑态的 × 按钮使用）。 */
    fun removeSearchHistory(query: String) {
        val updated = _searchHistory.value.filter { it != query }
        _searchHistory.value = updated
        prefs.searchHistory = updated
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        prefs.searchHistory = emptyList()
    }

    /**
     * 远程触发的逐源冒烟测试（adb am start -n ... --ez smoke_test true）：
     * 对每个 JS 漫画源 + MangaDex 依次做 搜索 → 章节 → 图片列表 → 真实拉取第一张图并解码，
     * 结果输出到 Logcat 的 SmokeTest 标签，用于排查“黑屏”问题。
     */
    /**
     * picacg 登录子项的凭据由开发者经 adb intent extras 现场传入
     * （--es smoke_user <u> --es smoke_pass <p>），不再写入源码；未提供则跳过该子项。
     */
    fun runSourceSmokeTest(
        filter: String = "",
        keyword: String = "",
        smokeUser: String? = null,
        smokePassword: String? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            Log.i("SmokeTest", "=== smoke test start ===")
            val client = com.example.source.SharedHttpTransport.builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .followRedirects(true)
                .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
                .dns(com.example.source.js.SourceDns.dns())
                .build()
            val prefs = com.example.data.PreferencesManager(getApplication())
            var jsSources = JsSourceRepo.loadCached(getApplication(), includeAdult = true)
            if (jsSources.isEmpty()) {
                jsSources = JsSourceRepo.install(getApplication(), prefs.jsSourceRepoUrl, includeAdult = true)
            }
            val all = jsSources + listOf(MangaDexSource(context = getApplication()))
            all.forEach { source ->
                val name = (source as? com.example.source.js.JsComicSource)?.name ?: source.id
                if (filter.isNotBlank() && !source.id.contains(filter, ignoreCase = true) &&
                    !name.contains(filter, ignoreCase = true)
                ) {
                    return@forEach
                }
                val started = System.currentTimeMillis()
                try {
                    if (source.id == "js_picacg") {
                        val user = smokeUser
                        val pass = smokePassword
                        if (user.isNullOrBlank() || pass.isNullOrBlank()) {
                            Log.i("SmokeTest", "$name|login=SKIP|需 adb 传入 --es smoke_user / smoke_pass")
                        } else {
                            val loginResult = source.login(LoginCredential(username = user, password = pass))
                            Log.i("SmokeTest", "$name|login=${loginResult is SourceResult.Success}")
                        }
                    }
                    var books = emptyList<SearchBook>()
                    var second: SourceResult<List<SearchBook>>? = null
                    val searchTimeout = if (name.contains("ehentai", ignoreCase = true)) 50000L else 15000L
                    val first = if (keyword.isNotBlank()) {
                        withTimeoutOrNull(searchTimeout) { sourceSearches.search(source, keyword) }
                    } else {
                        withTimeoutOrNull(searchTimeout) { sourceSearches.search(source, "海贼王") }
                    }
                    if (first is SourceResult.Success && first.data.isNotEmpty()) {
                        books = first.data
                    } else if (keyword.isBlank()) {
                        second = withTimeoutOrNull(searchTimeout) { sourceSearches.search(source, "one piece") }
                        if (second is SourceResult.Success) books = second.data
                    }
                    if (books.isEmpty()) {
                        val err1 = (first as? SourceResult.Error)?.exception?.message
                        val err2 = if (first is SourceResult.Success) "" else (second as? SourceResult.Error)?.exception?.message ?: ""
                        Log.i("SmokeTest", "$name|FAIL|search empty ($err1 / $err2)|${System.currentTimeMillis() - started}ms")
                        return@forEach
                    }
                    val chapters = when (val r = withTimeoutOrNull(20000) { source.getChapters(books.first().id) }) {
                        is SourceResult.Success -> r.data
                        is SourceResult.Error -> {
                            Log.i("SmokeTest", "$name|FAIL|chapters err: ${r.exception.message}|${System.currentTimeMillis() - started}ms")
                            return@forEach
                        }
                        else -> emptyList()
                    }
                    if (chapters.isEmpty()) {
                        Log.i("SmokeTest", "$name|FAIL|chapters empty|${System.currentTimeMillis() - started}ms")
                        return@forEach
                    }
                    val chapter = chapters.first()
                    Log.i("SmokeTest", "  first chapter id: ${chapter.id.take(120)}")
                    val imgTimeout = if (name.contains("hitomi", ignoreCase = true) || name.contains("ehentai", ignoreCase = true)) 60000L else 25000L
                    val urls = when (val r = withTimeoutOrNull(imgTimeout) { source.getChapterImages(chapter.id) }) {
                        is SourceResult.Success -> r.data
                        is SourceResult.Error -> {
                            Log.i("SmokeTest", "$name|FAIL|images err: ${r.exception.message}|${System.currentTimeMillis() - started}ms")
                            return@forEach
                        }
                        else -> emptyList()
                    }
                    if (urls.isEmpty()) {
                        Log.i("SmokeTest", "$name|FAIL|images empty|${System.currentTimeMillis() - started}ms")
                        return@forEach
                    }
                    var fetchTarget = urls.first()
                    val resolved = source.resolveChapterImage(fetchTarget)
                    if (resolved != null && resolved != fetchTarget) fetchTarget = resolved
                    val baseHeaders = source.getChapterImageHeaders(chapter.id, urls)[urls.first()] ?: emptyMap()
                    val resolvedHeaders = source.getResolvedHeaders(fetchTarget)
                    val headers = baseHeaders + resolvedHeaders
                    val ok = fetchAndDecode(client, fetchTarget, headers)
                    if (ok) {
                        Log.i("SmokeTest", "$name|OK|pages=${urls.size}|${System.currentTimeMillis() - started}ms")
                    } else {
                        Log.i("SmokeTest", "$name|FAIL|image fetch/decode|pages=${urls.size}|${System.currentTimeMillis() - started}ms")
                    }
                } catch (e: Exception) {
                    Log.i("SmokeTest", "$name|FAIL|${e.javaClass.simpleName}: ${e.message}|${System.currentTimeMillis() - started}ms")
                }
            }
            Log.i("SmokeTest", "=== smoke test done ===")
        }
    }

    private suspend fun fetchAndDecode(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>
    ): Boolean = withTimeoutOrNull(30000) {
        var lastErr: Exception? = null
        for (attempt in 1..3) {
            try {
                return@withTimeoutOrNull fetchOnce(client, url, headers)
            } catch (e: Exception) {
                lastErr = e
                Log.i("SmokeTest", "  fetch attempt $attempt failed: ${e.javaClass.simpleName}: ${e.message} url=${url.take(120)}")
                kotlinx.coroutines.delay(1000L * attempt)
            }
        }
        Log.i("SmokeTest", "  fetch all attempts failed: ${lastErr?.message}")
        false
    } ?: false

    private suspend fun fetchOnce(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>
    ): Boolean {
        if (url.startsWith("file:")) {
            val f = java.io.File(java.net.URI.create(url))
            if (!f.exists() || f.length() == 0L) return false
            val raw = f.readBytes()
            val bmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size)
            val ok = bmp != null && bmp.width > 0
            Log.i("SmokeTest", "  file fetch ${f.name}: ${raw.size} bytes, decode ok=$ok")
            return ok
        }
        val builder = Request.Builder().url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
            )
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (headers.keys.none { it.equals("Accept", ignoreCase = true) }) {
            builder.header("Accept", "image/webp,image/jpeg,image/png,*/*;q=0.8")
        }
        val cookie = com.example.source.js.JsCookieJar.cookieHeader(getApplication(), url)
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                Log.i("SmokeTest", "  fetch ${url.take(90)} -> HTTP ${response.code}")
                return false
            }
            val raw = response.body?.bytes() ?: return false
            Log.i(
                "SmokeTest",
                "  fetch ${url.take(90)} -> HTTP 200, ${raw.size} bytes, type=${response.header("Content-Type")}"
            )
            var bytes = ImageBytes.normalizeImage(raw, response.header("Content-Encoding"), response.request.url.toString())
            val magicAfter = bytes.take(12).joinToString(" ") { "%02X".format(it) }
            Log.i("SmokeTest", "  after normalize: ${bytes.size} bytes, magic=$magicAfter")
            if (ImageBytes.isAvif(bytes) && !ImageBytes.decodeOk(bytes)) {
                for (candidate in ImageBytes.webpVariants(url)) {
                    try {
                        val rb = Request.Builder().url(candidate)
                            .header(
                                "User-Agent",
                                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
                            )
                        client.newCall(rb.build()).execute().use { r2 ->
                            if (r2.isSuccessful) {
                                val b2 = r2.body?.bytes()
                                if (b2 != null) {
                                    val p2 = ImageBytes.normalizeImage(b2, r2.header("Content-Encoding"), r2.request.url.toString())
                                    if (!ImageBytes.isAvif(p2) && ImageBytes.decodeOk(p2)) {
                                        Log.i("SmokeTest", "  webp fallback OK: $candidate")
                                        bytes = p2
                                    }
                                }
                            }
                        }
                        if (!ImageBytes.isAvif(bytes) && ImageBytes.decodeOk(bytes)) break
                    } catch (e: Exception) {
                        // 尝试下一个候选
                    }
                }
            }
            bytes = if (MhttuImageDecryptor.isEncryptedHost(
                    try { java.net.URL(url).host } catch (e: Exception) { "" }
                )
            ) {
                MhttuImageDecryptor.decryptIfNeeded(bytes)
            } else {
                bytes
            }
            val transformed = com.example.source.js.JsImageProcessor.transform(url, bytes)
            if (transformed != null) {
                Log.i("SmokeTest", "  modifyImage applied: ${raw.size} -> ${transformed.size} bytes")
                bytes = transformed
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val ok = bmp != null && bmp.width > 0 && bmp.height > 0
            Log.i("SmokeTest", "  decode ok=$ok size=${bmp?.width}x${bmp?.height}")
            return ok
        }
    }

    fun clearComicState() {
        novelRequestSeq++
        novelLoadJob?.cancel()
        novelPrefetchJob?.cancel()
        _novelPages.value = emptyMap()
        _onlineNovelChapter.value = OnlineNovelChapterState()
        chaptersRequestSeq++
        imagesRequestSeq++
        comicPrefetchJobs.values.forEach { it.cancel() }
        comicPrefetchJobs.clear()
        comicPrefetchCache.clear()
        _comicBook.value = null
        _comicChapters.value = emptyList()
        _comicChaptersError.value = null
        _comicChapterImages.value = emptyList()
        _comicChapterHeaders.value = emptyMap()
        _comicChapterError.value = null
        _activeComicChapter.value = null
    }

    fun markWelcomeSeen() {
        prefs.hasSeenWelcome = true
        hasSeenWelcome.value = true
    }

    fun markSourceConfigured() {
        prefs.hasConfiguredSource = true
        hasConfiguredSource.value = true
    }

    fun markLocalBookImported() {
        prefs.hasImportedLocalBook = true
        hasImportedLocalBook.value = true
    }

    fun checkSourceLoginStatus() {
        val source = currentSource.value
        if (source != null) {
            viewModelScope.launch {
                val loggedIn = com.example.data.optionalStartupTask({
                    com.example.data.StartupDiagnostics.record(getApplication(), "source-login-state", it)
                }) { source.isLoggedIn() } ?: false
                if (currentSource.value === source) _isCurrentSourceLoggedIn.value = loggedIn
            }
        } else {
            _isCurrentSourceLoggedIn.value = false
        }
    }

    private val _uiState = MutableStateFlow<LibraryUiState>(LibraryUiState.Empty)
    val uiState: StateFlow<LibraryUiState> = _uiState

    data class DownloadPreparation(val book: SearchBook, val state: DownloadState = DownloadState.Pending, val selected: Set<String>? = null)
    private val preparations: MutableStateFlow<Map<String, DownloadPreparation>> = sharedLibrary?.preparations ?: MutableStateFlow(emptyMap())
    private val downloadJobs: MutableMap<String, Job> = sharedLibrary?.downloadJobs ?: mutableMapOf()
    val preparingDownloads = preparations.asStateFlow()
    private val downloadScope get() = sharedLibrary?.viewModelScope ?: viewModelScope

    // One eagerly shared ledger prevents a cold sheet from anchoring on comics
    // before Room's novel records arrive, and avoids duplicate Room observers.
    val allDownloadTasks: StateFlow<List<DownloadTaskEntity>> = sharedLibrary?.allDownloadTasks
        ?: downloadManager.allTasksFlow.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val downloadStates: StateFlow<Map<String, DownloadState>> = kotlinx.coroutines.flow.combine(
        downloadManager.downloadStates, allDownloadTasks, preparations
    ) { states, tasks, preparing ->
        tasks.associate { task ->
            DownloadManager.taskId(task.sourceId, DownloadManager.originalBookId(task.id, task.sourceId)) to
                (states[task.id]?.takeIf { task.status == com.example.download.DownloadStatus.DOWNLOADING && it is DownloadState.Downloading } ?: when (task.status) {
                    com.example.download.DownloadStatus.COMPLETED -> DownloadState.Success(task.filePath, task.errorMessage)
                    com.example.download.DownloadStatus.DOWNLOADING -> DownloadState.Downloading(task.downloadedBytes, task.totalBytes,
                        task.progress)
                    com.example.download.DownloadStatus.PAUSED -> DownloadState.Paused(task.downloadedBytes, task.totalBytes)
                    com.example.download.DownloadStatus.FAILED -> DownloadState.Error(task.errorMessage ?: com.example.i18n.tr("下载失败"))
                    else -> DownloadState.Pending
                })
        } + preparing.mapValues { it.value.state }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val errorMessage = MutableStateFlow<String?>(null)

    fun search(keyword: String, forceKeywordRefresh: Boolean = false) {
        cancelAggregateSearch()
        val source = currentSource.value ?: return
        val requestSeq = ++searchRequestSeq
        singleSearchJob = viewModelScope.launch {
            if (requestSeq != searchRequestSeq) return@launch
            _uiState.value = LibraryUiState.Searching
            errorMessage.value = null
            startKeywordPreview(keyword)
            val collected = ArrayList<SearchBook>(32)
            var firstError: SourceException? = null
            singleSourceSearch.searchExpanded(
                listOf(source), keyword, keywordExpansion(keyword, forceKeywordRefresh) { requestSeq == searchRequestSeq },
            ) { group ->
                if (requestSeq == searchRequestSeq) {
                    collected.clear()
                    collected.addAll(group.books)
                    firstError = group.error?.let { group.failure ?: SourceException.NetworkError(it) }
                    if (group.books.isNotEmpty()) {
                        _uiState.value = LibraryUiState.SearchResults(group.books, loading = group.loading)
                    }
                }
            }
            if (requestSeq != searchRequestSeq) return@launch
            if (collected.isNotEmpty()) {
                val merged = collected.distinctBy { it.id }
                _uiState.value = LibraryUiState.SearchResults(merged)
                if (source.id == "mangadex" && merged.isNotEmpty()) {
                    enrichMangaDexAuthors(merged, source, requestSeq)
                }
            } else {
                val e = firstError
                val error = when (e) {
                    null -> LibraryError.Unknown(com.example.i18n.tr("没有找到相关结果"))
                    is SourceException.NetworkError -> {
                        val msg = e.message ?: ""
                        com.example.source.SourceLog.log(source.name, "搜索「$keyword」失败: $msg")
                        when {
                            msg.contains("Cloudflare") || msg.contains("DiamWall") -> LibraryError.CloudflareBlocked
                            msg.contains("Z-Library 当前节点不可用") -> LibraryError.SourceUnavailable
                            msg.isNotBlank() -> LibraryError.NetworkDetail(msg)
                            else -> LibraryError.NetworkUnavailable
                        }
                    }
                    is SourceException.LoginRequired -> LibraryError.AuthenticationRequired
                    is SourceException.ParseError -> LibraryError.ParseFailed(e.message ?: com.example.i18n.tr("解析失败"))
                    else -> LibraryError.Unknown(e.message ?: com.example.i18n.tr("未知错误"), e)
                }
                _uiState.value = LibraryUiState.Error(error)
                errorMessage.value = error.message ?: com.example.i18n.tr("发生错误")
            }
        }
    }

    private suspend fun enrichMangaDexAuthors(books: List<SearchBook>, source: BookSource, requestSeq: Long) {
        val semaphore = Semaphore(5)
        val enriched = books.map { book ->
            semaphore.withPermit {
                val detail = source.getDetail(book.id).getOrNull()
                if (detail != null) {
                    book.copy(
                        author = detail.author.takeIf { it.isNotBlank() && it != "MangaDex" } ?: book.author,
                        description = detail.description ?: book.description,
                        cover = book.cover ?: detail.cover
                    )
                } else {
                    book
                }
            }
        }
        withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (requestSeq == searchRequestSeq && enriched.isNotEmpty()) {
                _uiState.value = LibraryUiState.SearchResults(enriched)
            }
        }
    }

    fun selectSource(sourceId: String) {
        searchRequestSeq++
        resetSearchResults()
        _aggregateMode.value = false
        viewModelScope.launch {
            if (sharedLibrary == null) {
                sourceManager.setActiveSource(sourceId)
            } else {
                sessionSource.value = availableSources.value.firstOrNull { it.id == sourceId }
            }
        }
    }

    fun startDownload(book: SearchBook) {
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId }
            ?: currentSource.value
            ?: return
        val key = DownloadManager.taskId(book.sourceId, book.id)
        if (downloadJobs[key]?.isActive == true) return
        preparations.update { it + (key to DownloadPreparation(book)) }
        // Z-Library 支持多格式：先取格式列表，多个格式时弹选择框
        if (source is ZLibrarySource) {
            downloadJobs[key] = downloadScope.launch {
                _formatPickerBook.value = book
                _formatLoading.value = true
                val fetched = when (val result = source.getAvailableFormats(book)) {
                    is SourceResult.Success -> result.data.filter { it.format.isNotBlank() }
                    is SourceResult.Error -> emptyList()
                }
                _formatLoading.value = false
                // 过滤阅读器不支持的格式（PDF 等），避免下载后书架出现打不开的书
                val formats = filterReadableFormats(fetched)
                when {
                    formats.size > 1 -> _pendingFormats.value = formats
                    formats.size == 1 -> {
                        _formatPickerBook.value = null
                        _pendingFormats.value = emptyList()
                        downloadBook(book, source, formats.first().format)
                    }
                    fetched.isNotEmpty() -> {
                        // 全部格式都不支持阅读：不再下载，提示换其他版本
                        _formatPickerBook.value = null
                        _pendingFormats.value = emptyList()
                        errorMessage.value = com.example.i18n.tr("该书仅有 ") +
                            fetched.joinToString(" / ") { it.format.uppercase() } +
                            " 格式，App 内暂不支持阅读，请换其他版本"
                        preparations.update { it + (key to DownloadPreparation(book, DownloadState.Error(errorMessage.value.orEmpty()))) }
                    }
                    else -> {
                        // 格式获取失败：按默认格式下载
                        _formatPickerBook.value = null
                        _pendingFormats.value = emptyList()
                        downloadBook(book, source, null)
                    }
                }
            }
        } else {
            downloadBook(book, source, null)
        }
    }

    // One book owns one EPUB. Coalesce consecutive taps while the current batch is importing.
    internal val waitingNovelChapters: MutableStateFlow<Map<String, Set<String>>> =
        sharedLibrary?.waitingNovelChapters ?: MutableStateFlow(emptyMap())
    private val waitingJobs: MutableMap<String, Job> = sharedLibrary?.waitingJobs ?: mutableMapOf()

    fun downloadNovelChapters(book: SearchBook, chapters: List<ComicChapter>) {
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId } ?: return
        if (!WholeBookNovelSources.contains(book.sourceId) || !source.capabilities.supportDownload) return
        val ids = chapters.filterNot { it.external }.mapTo(linkedSetOf()) { it.id }
        if (ids.isEmpty()) return
        val key = DownloadManager.taskId(book.sourceId, book.id)
        waitingNovelChapters.update { it + (key to (it[key].orEmpty() + ids)) }
        if (waitingJobs[key]?.isActive == true) return
        waitingJobs[key] = downloadScope.launch {
            while (true) {
                kotlinx.coroutines.delay(200)
                val state = downloadStates.first { ledger ->
                    val current = ledger[key]
                    current != DownloadState.Pending && current !is DownloadState.Downloading && current !is DownloadState.Paused
                }[key]
                val batch = waitingNovelChapters.value[key].orEmpty()
                if (batch.isEmpty()) break
                waitingNovelChapters.update { it - key }
                downloadBook(book, source, "epub", replaceNovel = true, chapterIds = batch)
                downloadJobs[key]?.join()
                if (preparations.value[key]?.state is DownloadState.Error) {
                    waitingNovelChapters.update { it - key }
                    break
                }
                // Let Room observe the replacement, even if the last task was already completed.
                downloadStates.first { ledger ->
                    val next = ledger[key]
                    next == null || next is DownloadState.Error || next is DownloadState.Success && next != state
                }
                if (waitingNovelChapters.value[key].isNullOrEmpty()) break
            }
            waitingJobs.remove(key)
        }
    }

    fun cancelWaitingChapter(task: String, chapter: String) {
        waitingNovelChapters.update { map ->
            val rest = map[task].orEmpty() - chapter
            if (rest.isEmpty()) map - task else map + (task to rest)
        }
    }

    /** 用户选定格式后下载（格式为空表示用默认格式）。 */
    fun startDownload(book: SearchBook, format: String?) {
        _formatPickerBook.value = null
        _pendingFormats.value = emptyList()
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId }
            ?: currentSource.value
            ?: return
        // 默认格式走软件自研 /dl/ + Cookie 方案，非默认格式走 eapi 多格式；
        // 具体路由由 getDownloadInfo 内部按 preferredFormat 决定，这里统一交给下载器。
        downloadBook(book, source, format)
    }

    fun dismissFormatPicker() {
        _formatPickerBook.value?.let { book ->
            val key = DownloadManager.taskId(book.sourceId, book.id)
            downloadJobs.remove(key)?.cancel()
            preparations.update { it - key }
        }
        _formatPickerBook.value = null
        _pendingFormats.value = emptyList()
    }

    private data class RecentDetail(val book: SearchBook, val searchCover: String?, val at: Long)
    @Volatile private var lastNovelDetail: RecentDetail? = null

    private fun downloadBook(book: SearchBook, source: BookSource, format: String?, replaceNovel: Boolean = false,
        chapterIds: Set<String>? = null) {
        val key = DownloadManager.taskId(book.sourceId, book.id)
        preparations.update { it + (key to DownloadPreparation(book, selected = chapterIds)) }
        downloadJobs[key] = downloadScope.launch {
            try {
            // A freshly opened detail sheet already holds the metadata needed for this task.
            // Search cards, retries with incomplete data and stale sheets still fetch a fresh snapshot.
            val detailed = lastNovelDetail?.takeIf {
                it.book == book && android.os.SystemClock.elapsedRealtime() - it.at in 0..60_000L
            }
            val snapshot = if (WholeBookNovelSources.contains(book.sourceId) && !replaceNovel && detailed == null) {
                (novelDetail(book) as? SourceResult.Success)?.data ?: book
            } else book
            when (val result = if (source is ZLibrarySource) source.getDownloadInfo(book, format)
                else source.getDownloadInfo(book.id, preferredFormat = format)) {
                is SourceResult.Success -> {
                    val finalFormat = result.data.format.ifBlank { book.format }
                    // 统一兜底：阅读器不支持的格式（PDF 等）不下载，避免书架出现打不开的书
                    if (finalFormat.lowercase() in READER_UNSUPPORTED_FORMATS) {
                        errorMessage.value = "该书文件为 ${finalFormat.uppercase()} 格式，App 内暂不支持阅读，请换其他版本"
                        preparations.update { it + (key to DownloadPreparation(book, DownloadState.Error(errorMessage.value.orEmpty()))) }
                        return@launch
                    }
                    val request = DownloadRequest(
                        bookId = book.id,
                        title = snapshot.title,
                        author = snapshot.author,
                        sourceId = book.sourceId,
                        downloadUrl = result.data.url,
                        format = finalFormat,
                        coverUrl = detailed?.searchCover ?: book.cover ?: snapshot.cover,
                        novelSnapshot = snapshot.takeIf { WholeBookNovelSources.contains(it.sourceId) },
                        replaceExistingNovel = replaceNovel, chapterIds = chapterIds
                    )
                    val enqueue = downloadManager.enqueueDownload(request, result.data.referer, result.data.headers)
                    try {
                        enqueue.join()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        enqueue.cancel()
                        withContext(kotlinx.coroutines.NonCancellable) { enqueue.join() }
                        throw cancelled
                    }
                    preparations.update { it - key }
                }
                is SourceResult.Error -> {
                    errorMessage.value = result.exception.message ?: com.example.i18n.tr("获取下载信息失败")
                    preparations.update { it + (key to DownloadPreparation(book, DownloadState.Error(errorMessage.value.orEmpty()))) }
                    if (replaceNovel) _novelUpdate.value?.takeIf {
                        it.local.sourceId == book.sourceId && it.local.comicId == book.id
                    }?.let { _novelUpdate.value = it.copy(error = errorMessage.value) }
                }
            }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = e.message ?: com.example.i18n.tr("准备下载失败，请重试")
                preparations.update { it + (key to DownloadPreparation(book, DownloadState.Error(message))) }
                errorMessage.value = message
            }
        }
    }

    suspend fun novelDetail(book: SearchBook): SourceResult<SearchBook> {
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId && it.isNovelSource }
            ?: return SourceResult.Error(SourceException.ParseError(com.example.i18n.tr("此小说源已停用")))
        return when (val result = source.getDetail(book.id)) {
            is SourceResult.Error -> result
            is SourceResult.Success -> SourceResult.Success(result.data.copy(
                id = book.id, sourceId = book.sourceId,
                title = result.data.title.ifBlank { book.title }, author = result.data.author.ifBlank { book.author },
                cover = result.data.cover ?: book.cover, language = result.data.language ?: book.language,
                size = result.data.size ?: book.size, description = result.data.description ?: book.description,
                eapiId = result.data.eapiId ?: book.eapiId, eapiHash = result.data.eapiHash ?: book.eapiHash,
                novelInfo = result.data.novelInfo ?: book.novelInfo).also { full ->
                lastNovelDetail = RecentDetail(full, book.cover, android.os.SystemClock.elapsedRealtime())
            })
        }
    }

    suspend fun localNovel(book: SearchBook): com.example.data.Book? = withContext(Dispatchers.IO) {
        AppDatabase.getDatabase(getApplication()).bookDao().getBookBySourceResource(book.sourceId, book.id)
    }

    data class NovelUpdate(val local: com.example.data.Book, val sourceName: String, val loading: Boolean = true,
        val remote: SearchBook? = null, val changed: Boolean? = null, val error: String? = null)
    private val _novelUpdate = MutableStateFlow<NovelUpdate?>(null)
    val novelUpdate = _novelUpdate.asStateFlow()
    private var novelUpdateJob: Job? = null

    fun dismissNovelUpdate() { novelUpdateJob?.cancel(); _novelUpdate.value = null }

    fun checkNovelUpdate(local: com.example.data.Book) {
        if (!WholeBookNovelSources.contains(local.sourceId) || local.isComic || local.comicId.isNullOrBlank()) return
        novelUpdateJob?.cancel()
        val source = sourceManager.availableSources.value.firstOrNull { it.id == local.sourceId } as? UpdatableNovelSource
        _novelUpdate.value = NovelUpdate(local, source?.name ?: "小说源")
        novelUpdateJob = viewModelScope.launch {
            if (source == null) { _novelUpdate.value = NovelUpdate(local, "小说源", loading = false, error = com.example.i18n.tr("此小说源已停用")); return@launch }
            try {
                when (val result = source.refreshNovelDetail(local.comicId)) {
                    is SourceResult.Success -> {
                        val baseline = com.example.download.NovelDownloadStore(getApplication()).baseline(source.id, local.comicId)?.novelInfo
                        val remote = result.data.novelInfo
                        val changed = if (baseline?.hasRevision == true && remote?.hasRevision == true) baseline.revision != remote.revision else null
                        _novelUpdate.value = NovelUpdate(local, source.name, loading = false, remote = result.data, changed = changed)
                    }
                    is SourceResult.Error -> _novelUpdate.value = NovelUpdate(local, source.name, loading = false, error = result.exception.message ?: com.example.i18n.tr("检查失败，请重试"))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _novelUpdate.value = NovelUpdate(local, source.name, loading = false, error = e.message ?: "检查失败，请重试") }
        }
    }

    fun downloadNovelUpdate(book: SearchBook) {
        val source = sourceManager.availableSources.value.firstOrNull { it.id == book.sourceId && WholeBookNovelSources.contains(it.id) } ?: return
        downloadBook(book, source, book.format, replaceNovel = true)
    }

    /**
     * WebView 会话下载入口：真实文件 URL 来自隐藏 WebView 的 DownloadListener，
     * Cookie 头来自该会话（含 __diamwall / 登录凭证）。
     */
    fun startWebViewDownload(book: SearchBook?, realUrl: String, cookieHeader: String) {
        if (book == null || realUrl.isBlank()) return
        val format = guessFileFormatFromUrl(realUrl) ?: book.format.ifBlank { "epub" }
        // 阅读器不支持的格式（如 PDF）不再入下载队列，避免书架出现打不开的书
        if (format.lowercase() in READER_UNSUPPORTED_FORMATS) {
            errorMessage.value = "该书文件为 ${format.uppercase()} 格式，App 内暂不支持阅读，请换其他版本"
            return
        }
        val request = DownloadRequest(
            bookId = book.id,
            title = book.title,
            author = book.author,
            sourceId = book.sourceId,
            downloadUrl = realUrl,
            format = format,
            coverUrl = book.cover
        )
        downloadManager.enqueueDownload(
            request,
            referer = "https://${ZLibraryNodeConfig.domain}/",
            headers = mapOf("Cookie" to cookieHeader)
        )
    }

    fun pauseDownload(bookId: String) {
        downloadManager.pauseDownload(bookId)
    }

    fun resumeDownload(bookId: String) {
        downloadManager.resumeDownload(bookId)
    }

    fun cancelDownload(bookId: String) {
        val task = allDownloadTasks.value.firstOrNull { it.id == bookId }
        val key = task?.let { DownloadManager.taskId(it.sourceId, DownloadManager.originalBookId(it.id, it.sourceId)) }
            ?: bookId
        waitingJobs.remove(key)?.cancel()
        waitingNovelChapters.update { it - key }
        val removing = downloadJobs.remove(key)
        removing?.cancel()
        preparations.update { it - key }
        downloadScope.launch {
            removing?.join()
            downloadManager.cancelDownload(bookId)
        }
    }
}
